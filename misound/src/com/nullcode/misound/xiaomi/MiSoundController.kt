/*
 * Copyright (C) 2026 The LineageOS Project
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package com.nullcode.misound.xiaomi

import android.content.Context
import android.database.ContentObserver
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioManager.AudioPlaybackCallback
import android.media.AudioPlaybackConfiguration
import android.media.AudioSystem
import android.os.Handler
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import androidx.preference.PreferenceManager
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_3D_SURROUND
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_ENABLED
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_ENGINE
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_MODE
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.EFFECT_PRIORITY
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.ENGINE_BOSE_BALANCED
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.ENGINE_BOSE_CLASSIC
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.ENGINE_SETTING_KEY
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.MISOUND_PARAM_3DSURROUND
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.MISOUND_PARAM_EFFECT_ENABLE
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.MODE_OFF
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.MODE_SETTING_KEY
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.PREF_ENABLE
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_3D_SURROUND
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.dlog

/**
 * Singleton controller that owns the active global 2.1 audio engine on session 0:
 *  - Bose Classic (default): [DolbyAudioEffect] (`libhwdapaidl.so` + `dax-default.xml`)
 *  - Bose Balanced: [MiSoundAudioEffect] (`libmisoundfx_aosp_aidl_ext.so`)
 */
internal class MiSoundController private constructor(
    private val context: Context
) {
    private var dolbyEffect: DolbyAudioEffect? = null
    private var miSoundEffect: MiSoundAudioEffect? = null
    private val audioManager = context.getSystemService(AudioManager::class.java)!!
    private val handler = Handler(context.mainLooper)
    private var settingsObserver: ContentObserver? = null

    @Volatile
    private var currentEngine: Int = DEFAULT_ENGINE

    @Volatile
    private var currentMode: Int = DEFAULT_MODE

    @Volatile
    private var current3dSurround: Int = DEFAULT_3D_SURROUND

    private var lastPushedEngine = -1
    private var lastPushedMode = -1
    private var lastPushed3d = -1
    private var lastPushedInstance: Any? = null

    private val playbackCallback = object : AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
            val isPlaying = configs.any {
                it.playerState == AudioPlaybackConfiguration.PLAYER_STATE_STARTED
            }
            dlog(TAG, "onPlaybackConfigChanged: isPlaying=$isPlaying")
            if (isPlaying) {
                applyCurrentProfile(currentEngine, currentMode, force = false)
            }
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
            dlog(TAG, "onAudioDevicesAdded")
            applyCurrentProfile(currentEngine, currentMode)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
            dlog(TAG, "onAudioDevicesRemoved")
            applyCurrentProfile(currentEngine, currentMode)
        }
    }

    private var registerCallbacks = false
        set(value) {
            if (field == value) return
            field = value
            dlog(TAG, "setRegisterCallbacks($value)")
            if (value) {
                audioManager.registerAudioPlaybackCallback(playbackCallback, handler)
                audioManager.registerAudioDeviceCallback(audioDeviceCallback, handler)
            } else {
                audioManager.unregisterAudioPlaybackCallback(playbackCallback)
                audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
            }
        }

    init {
        dlog(TAG, "initialized")
    }

    fun onBootCompleted() {
        dlog(TAG, "onBootCompleted")
        val enabled = readEnabled()
        val engine = readEngine()
        val mode = readMode()
        current3dSurround = readToggle(SETTING_KEY_3D_SURROUND, DEFAULT_3D_SURROUND)
        dlog(TAG, "onBootCompleted: enabled=$enabled, engine=$engine, mode=$mode, 3d=$current3dSurround")
        applyState(enabled, engine, mode)
    }

    fun registerSettingsObserver() {
        if (settingsObserver != null) return
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                dlog(TAG, "settings observer: onChange")
                current3dSurround = readToggle(SETTING_KEY_3D_SURROUND, DEFAULT_3D_SURROUND)
                applyState(readEnabled(), readEngine(), readMode())
            }
        }
        val resolver = context.contentResolver
        for (key in arrayOf(SETTING_KEY, ENGINE_SETTING_KEY, MODE_SETTING_KEY, SETTING_KEY_3D_SURROUND)) {
            resolver.registerContentObserver(
                Settings.System.getUriFor(key),
                false,
                observer,
                UserHandle.USER_CURRENT,
            )
        }
        settingsObserver = observer
        dlog(TAG, "registered Settings.System observers for all misound keys")
    }

    private fun applyState(enabled: Boolean, engine: Int, mode: Int) {
        currentEngine = engine
        currentMode = mode
        if (enabled) {
            applyCurrentProfile(engine, mode)
            registerCallbacks = true
        } else {
            registerCallbacks = false
            disableAll()
        }
    }

    private fun readEnabled(): Boolean {
        val sysValue = Settings.System.getIntForUser(
            context.contentResolver,
            SETTING_KEY,
            -1,
            UserHandle.USER_CURRENT,
        )
        if (sysValue != -1) {
            return sysValue == 1
        }
        return try {
            PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(PREF_ENABLE, DEFAULT_ENABLED == 1)
        } catch (t: IllegalStateException) {
            DEFAULT_ENABLED == 1
        }
    }

    private fun readEngine(): Int {
        val raw = Settings.System.getIntForUser(
            context.contentResolver,
            ENGINE_SETTING_KEY,
            DEFAULT_ENGINE,
            UserHandle.USER_CURRENT,
        )
        return if (raw in ENGINE_BOSE_CLASSIC..ENGINE_BOSE_BALANCED) raw else DEFAULT_ENGINE
    }

    private fun readMode(): Int {
        val raw = Settings.System.getIntForUser(
            context.contentResolver,
            MODE_SETTING_KEY,
            DEFAULT_MODE,
            UserHandle.USER_CURRENT,
        )
        return if (raw in 0..2) raw else DEFAULT_MODE
    }

    private fun readToggle(key: String, default: Int): Int {
        val raw = Settings.System.getIntForUser(
            context.contentResolver,
            key,
            default,
            UserHandle.USER_CURRENT,
        )
        return if (raw == 1) 1 else 0
    }

    private fun checkDolbyEffect(): DolbyAudioEffect {
        val existing = dolbyEffect
        val alive = try {
            existing?.hasControl() == true
        } catch (_: IllegalStateException) {
            false
        }
        if (alive && existing != null) {
            return existing
        }
        releaseDolby()
        return DolbyAudioEffect(EFFECT_PRIORITY, audioSession = 0).also { dolbyEffect = it }
    }

    private fun checkMiSoundEffect(): MiSoundAudioEffect {
        val existing = miSoundEffect
        val alive = try {
            existing?.hasControl() == true
        } catch (_: IllegalStateException) {
            false
        }
        if (alive && existing != null) {
            return existing
        }
        releaseMiSound()
        return MiSoundAudioEffect(EFFECT_PRIORITY, audioSession = 0).also { miSoundEffect = it }
    }

    private fun applyCurrentProfile(
        engine: Int,
        mode: Int,
        surround: Int = current3dSurround,
        force: Boolean = true,
    ) {
        dlog(TAG, "applyCurrentProfile(engine=$engine, mode=$mode, surround=$surround, force=$force)")
        if (engine == ENGINE_BOSE_CLASSIC) {
            if (applyDolbyClassic(mode, force)) {
                return
            }
            Log.w(TAG, "DolbyAudioEffect unavailable, falling back to MiSound")
        }
        applyMiSoundBalanced(mode, surround, force)
    }

    private fun applyDolbyClassic(mode: Int, force: Boolean): Boolean {
        // Mutual exclusion: turn off MiSound before enabling Dolby DAP
        if (miSoundEffect != null || lastPushedEngine == ENGINE_BOSE_BALANCED) {
            disableMiSound()
        }
        val effect = try {
            checkDolbyEffect()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create DolbyAudioEffect", t)
            return false
        }
        if (!force && effect === lastPushedInstance &&
            lastPushedEngine == ENGINE_BOSE_CLASSIC && mode == lastPushedMode
        ) {
            dlog(TAG, "applyDolbyClassic: unchanged, skipping")
            return true
        }
        return try {
            effect.setDsOn(true)
            when (mode) {
                1 -> {
                    effect.setProfile(DolbyAudioEffect.PROFILE_BASS)
                    effect.setSelectedTuningDevice(DolbyAudioEffect.PORT_INTERNAL_SPEAKER, "speaker_bass")
                    effect.setBassEnhancerEnabled(DolbyAudioEffect.PROFILE_BASS, false)
                    effect.setVirtualBassEnabled(DolbyAudioEffect.PROFILE_BASS, true)
                    setAudioParams("activeEffect=dolby", "speaker_effect_type=movie", "super_effect_type=1")
                }
                2 -> {
                    effect.setProfile(DolbyAudioEffect.PROFILE_LOUDNESS)
                    effect.setSelectedTuningDevice(DolbyAudioEffect.PORT_INTERNAL_SPEAKER, "speaker_loudness")
                    setAudioParams("activeEffect=dolby", "speaker_effect_type=game", "super_effect_type=3")
                }
                else -> {
                    effect.setProfile(DolbyAudioEffect.PROFILE_DEFAULT)
                    effect.setSelectedTuningDevice(DolbyAudioEffect.PORT_INTERNAL_SPEAKER, "large_mode_speaker")
                    effect.setVirtualBassEnabled(DolbyAudioEffect.PROFILE_DEFAULT, true)
                    setAudioParams("activeEffect=dolby", "speaker_effect_type=music", "super_effect_type=0")
                }
            }
            lastPushedInstance = effect
            lastPushedEngine = ENGINE_BOSE_CLASSIC
            lastPushedMode = mode
            lastPushed3d = -1
            true
        } catch (t: Throwable) {
            Log.e(TAG, "applyDolbyClassic failed", t)
            releaseDolby()
            false
        }
    }

    private fun applyMiSoundBalanced(mode: Int, surround: Int, force: Boolean) {
        if (dolbyEffect != null || lastPushedEngine == ENGINE_BOSE_CLASSIC) {
            disableDolby()
        }
        val effect = try {
            checkMiSoundEffect()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create MiSoundAudioEffect", t)
            return
        }
        if (!force && effect === lastPushedInstance &&
            lastPushedEngine == ENGINE_BOSE_BALANCED &&
            mode == lastPushedMode && surround == lastPushed3d
        ) {
            dlog(TAG, "applyMiSoundBalanced: unchanged, skipping")
            return
        }
        try {
            effect.setBooleanParam(MISOUND_PARAM_EFFECT_ENABLE, true)
            effect.setEnabled(true)
            effect.superEffectProfile = mode
            effect.setBooleanParam(MISOUND_PARAM_3DSURROUND, surround == 1)
            setAudioParams("activeEffect=misound", "speaker_effect_type=music")
            lastPushedInstance = effect
            lastPushedEngine = ENGINE_BOSE_BALANCED
            lastPushedMode = mode
            lastPushed3d = surround
        } catch (t: Throwable) {
            Log.e(TAG, "applyMiSoundBalanced failed", t)
        }
    }

    private fun disableDolby() {
        try {
            dolbyEffect?.setDsOn(false)
        } catch (_: Throwable) {
        }
        releaseDolby()
    }

    private fun disableMiSound() {
        try {
            miSoundEffect?.let {
                it.setIntParam(MISOUND_PARAM_3DSURROUND, 0)
                it.superEffectProfile = MODE_OFF
                it.setBooleanParam(MISOUND_PARAM_EFFECT_ENABLE, false)
                it.setEnabled(false)
            }
        } catch (_: Throwable) {
        }
        releaseMiSound()
    }

    private fun disableAll() {
        disableDolby()
        disableMiSound()
        setAudioParams("activeEffect=none")
        lastPushedInstance = null
        lastPushedEngine = -1
        lastPushedMode = -1
        lastPushed3d = -1
    }

    private fun releaseDolby() {
        try {
            dolbyEffect?.release()
        } catch (_: Throwable) {
        } finally {
            dolbyEffect = null
        }
    }

    private fun releaseMiSound() {
        try {
            miSoundEffect?.release()
        } catch (_: Throwable) {
        } finally {
            miSoundEffect = null
        }
    }

    private fun setAudioParams(vararg params: String) {
        for (p in params) {
            try {
                AudioSystem.setParameters(p)
            } catch (t: Throwable) {
                Log.w(TAG, "AudioSystem.setParameters($p) failed", t)
            }
        }
    }

    companion object {
        private const val TAG = "MiSoundController"

        @Volatile
        private var instance: MiSoundController? = null

        fun getInstance(context: Context) =
            instance ?: synchronized(this) {
                instance ?: MiSoundController(context.applicationContext).also { instance = it }
            }
    }
}
