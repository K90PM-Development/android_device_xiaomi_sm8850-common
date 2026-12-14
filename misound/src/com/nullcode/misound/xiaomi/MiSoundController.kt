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
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_DOLBY_DIALOG_AMOUNT
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_DOLBY_DIALOG_ENABLE
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_DOLBY_IEQ
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_DOLBY_SURROUND_VIRTUALIZER
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_DOLBY_VIRTUAL_BASS
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_DOLBY_VOLUME_LEVELER
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_DOLBY_VOLUME_LEVELER_AMOUNT
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_ENABLED
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_ENGINE
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_GEQ_ENABLED
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_MISOUND_HIFI
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_MISOUND_SCENARIO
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
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_DIALOG_AMOUNT
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_DIALOG_ENABLE
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_IEQ
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_SURROUND_VIRTUALIZER
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_VIRTUAL_BASS
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_VOLUME_LEVELER
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_VOLUME_LEVELER_AMOUNT
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_GEQ_BANDS
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_GEQ_ENABLED
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_GEQ_PRESET
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_MISOUND_HIFI
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_MISOUND_SCENARIO
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.dlog
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.parseGeqBands

/**
 * Singleton controller that owns the active global 2.1 audio engine on session 0:
 *  - Bose Classic (default): [DolbyAudioEffect] (`libhwdapaidl.so` + `dax-default.xml`)
 *  - Bose Balanced: [MiSoundAudioEffect] (`libmisoundfx_aosp_aidl_ext.so`)
 */
internal class MiSoundController private constructor(
    private val context: Context,
) {
    private data class AudioConfig(
        val engine: Int,
        val mode: Int,
        val surround3d: Int,
        val miSoundScenario: Int,
        val miSoundHifi: Boolean,
        val geqEnabled: Boolean,
        val geqBands: List<Float>,
        val dolbyIeq: Int,
        val dolbyDialogEnable: Boolean,
        val dolbyDialogAmount: Int,
        val dolbyVolumeLeveler: Boolean,
        val dolbyVolumeLevelerAmount: Int,
        val dolbyVirtualBass: Boolean,
        val dolbySurroundVirtualizer: Boolean,
    )

    private var dolbyEffect: DolbyAudioEffect? = null
    private var miSoundEffect: MiSoundAudioEffect? = null
    private val audioManager = context.getSystemService(AudioManager::class.java)!!
    private val handler = Handler(context.mainLooper)
    private var settingsObserver: ContentObserver? = null

    @Volatile
    private var currentConfig: AudioConfig = AudioConfig(
        engine = DEFAULT_ENGINE,
        mode = DEFAULT_MODE,
        surround3d = DEFAULT_3D_SURROUND,
        miSoundScenario = DEFAULT_MISOUND_SCENARIO,
        miSoundHifi = DEFAULT_MISOUND_HIFI == 1,
        geqEnabled = DEFAULT_GEQ_ENABLED == 1,
        geqBands = List(MiSoundConstants.GEQ_BAND_COUNT) { 0f },
        dolbyIeq = DEFAULT_DOLBY_IEQ,
        dolbyDialogEnable = DEFAULT_DOLBY_DIALOG_ENABLE == 1,
        dolbyDialogAmount = DEFAULT_DOLBY_DIALOG_AMOUNT,
        dolbyVolumeLeveler = DEFAULT_DOLBY_VOLUME_LEVELER == 1,
        dolbyVolumeLevelerAmount = DEFAULT_DOLBY_VOLUME_LEVELER_AMOUNT,
        dolbyVirtualBass = DEFAULT_DOLBY_VIRTUAL_BASS == 1,
        dolbySurroundVirtualizer = DEFAULT_DOLBY_SURROUND_VIRTUALIZER == 1,
    )

    private var lastPushedInstance: Any? = null
    private var lastPushedConfig: AudioConfig? = null

    private val playbackCallback = object : AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
            val isPlaying = configs.any {
                it.playerState == AudioPlaybackConfiguration.PLAYER_STATE_STARTED
            }
            dlog(TAG, "onPlaybackConfigChanged: isPlaying=$isPlaying")
            if (isPlaying) {
                applyCurrentProfile(currentConfig, force = false)
            }
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
            dlog(TAG, "onAudioDevicesAdded")
            applyCurrentProfile(currentConfig, force = true)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
            dlog(TAG, "onAudioDevicesRemoved")
            applyCurrentProfile(currentConfig, force = true)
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
        val config = readAudioConfig()
        dlog(TAG, "onBootCompleted: enabled=$enabled, engine=${config.engine}, mode=${config.mode}")
        applyState(enabled, config)
    }

    fun registerSettingsObserver() {
        if (settingsObserver != null) return
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                dlog(TAG, "settings observer: onChange")
                applyState(readEnabled(), readAudioConfig())
            }
        }
        val resolver = context.contentResolver
        val keys = arrayOf(
            SETTING_KEY,
            ENGINE_SETTING_KEY,
            MODE_SETTING_KEY,
            SETTING_KEY_3D_SURROUND,
            SETTING_KEY_MISOUND_SCENARIO,
            SETTING_KEY_MISOUND_HIFI,
            SETTING_KEY_GEQ_ENABLED,
            SETTING_KEY_GEQ_PRESET,
            SETTING_KEY_GEQ_BANDS,
            SETTING_KEY_DOLBY_IEQ,
            SETTING_KEY_DOLBY_DIALOG_ENABLE,
            SETTING_KEY_DOLBY_DIALOG_AMOUNT,
            SETTING_KEY_DOLBY_VOLUME_LEVELER,
            SETTING_KEY_DOLBY_VOLUME_LEVELER_AMOUNT,
            SETTING_KEY_DOLBY_VIRTUAL_BASS,
            SETTING_KEY_DOLBY_SURROUND_VIRTUALIZER,
        )
        for (key in keys) {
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

    private fun applyState(enabled: Boolean, config: AudioConfig) {
        currentConfig = config
        if (enabled) {
            applyCurrentProfile(config, force = true)
            registerCallbacks = true
        } else {
            registerCallbacks = false
            disableAll()
        }
    }

    private fun readAudioConfig(): AudioConfig {
        val rawBands = Settings.System.getStringForUser(
            context.contentResolver,
            SETTING_KEY_GEQ_BANDS,
            UserHandle.USER_CURRENT,
        )
        return AudioConfig(
            engine = readInt(ENGINE_SETTING_KEY, DEFAULT_ENGINE)
                .takeIf { it in ENGINE_BOSE_CLASSIC..ENGINE_BOSE_BALANCED } ?: DEFAULT_ENGINE,
            mode = readInt(MODE_SETTING_KEY, DEFAULT_MODE)
                .takeIf { it in 0..2 } ?: DEFAULT_MODE,
            surround3d = readToggle(SETTING_KEY_3D_SURROUND, DEFAULT_3D_SURROUND),
            miSoundScenario = readInt(SETTING_KEY_MISOUND_SCENARIO, DEFAULT_MISOUND_SCENARIO)
                .coerceIn(0, 4),
            miSoundHifi = readToggle(SETTING_KEY_MISOUND_HIFI, DEFAULT_MISOUND_HIFI) == 1,
            geqEnabled = readToggle(SETTING_KEY_GEQ_ENABLED, DEFAULT_GEQ_ENABLED) == 1,
            geqBands = parseGeqBands(rawBands).toList(),
            dolbyIeq = readInt(SETTING_KEY_DOLBY_IEQ, DEFAULT_DOLBY_IEQ).coerceIn(0, 3),
            dolbyDialogEnable = readToggle(
                SETTING_KEY_DOLBY_DIALOG_ENABLE, DEFAULT_DOLBY_DIALOG_ENABLE
            ) == 1,
            dolbyDialogAmount = readInt(
                SETTING_KEY_DOLBY_DIALOG_AMOUNT, DEFAULT_DOLBY_DIALOG_AMOUNT
            ).coerceIn(0, 16),
            dolbyVolumeLeveler = readToggle(
                SETTING_KEY_DOLBY_VOLUME_LEVELER, DEFAULT_DOLBY_VOLUME_LEVELER
            ) == 1,
            dolbyVolumeLevelerAmount = readInt(
                SETTING_KEY_DOLBY_VOLUME_LEVELER_AMOUNT, DEFAULT_DOLBY_VOLUME_LEVELER_AMOUNT
            ).coerceIn(0, 10),
            dolbyVirtualBass = readToggle(
                SETTING_KEY_DOLBY_VIRTUAL_BASS, DEFAULT_DOLBY_VIRTUAL_BASS
            ) == 1,
            dolbySurroundVirtualizer = readToggle(
                SETTING_KEY_DOLBY_SURROUND_VIRTUALIZER, DEFAULT_DOLBY_SURROUND_VIRTUALIZER
            ) == 1,
        )
    }

    private fun readEnabled(): Boolean {
        val sysValue = readInt(SETTING_KEY, -1)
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

    private fun readInt(key: String, default: Int): Int =
        Settings.System.getIntForUser(
            context.contentResolver,
            key,
            default,
            UserHandle.USER_CURRENT,
        )

    private fun readToggle(key: String, default: Int): Int =
        if (readInt(key, default) == 1) 1 else 0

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

    private fun applyCurrentProfile(config: AudioConfig, force: Boolean) {
        dlog(TAG, "applyCurrentProfile(engine=${config.engine}, mode=${config.mode}, force=$force)")
        if (config.engine == ENGINE_BOSE_CLASSIC) {
            if (applyDolbyClassic(config, force)) {
                return
            }
            Log.w(TAG, "DolbyAudioEffect unavailable, falling back to MiSound")
        }
        applyMiSoundBalanced(config, force)
    }

    private fun applyDolbyClassic(config: AudioConfig, force: Boolean): Boolean {
        if (miSoundEffect != null || lastPushedConfig?.engine == ENGINE_BOSE_BALANCED) {
            disableMiSound()
        }
        val effect = try {
            checkDolbyEffect()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create DolbyAudioEffect", t)
            return false
        }
        if (!force && effect === lastPushedInstance && config == lastPushedConfig) {
            dlog(TAG, "applyDolbyClassic: unchanged, skipping")
            return true
        }
        return try {
            effect.setDsOn(true)
            val profile: Int
            when (config.mode) {
                1 -> {
                    profile = DolbyAudioEffect.PROFILE_BASS
                    effect.setProfile(profile)
                    effect.setSelectedTuningDevice(DolbyAudioEffect.PORT_INTERNAL_SPEAKER, "speaker_bass")
                    effect.setBassEnhancerEnabled(profile, false)
                    setAudioParams("activeEffect=dolby", "speaker_effect_type=movie", "super_effect_type=1")
                }
                2 -> {
                    profile = DolbyAudioEffect.PROFILE_LOUDNESS
                    effect.setProfile(profile)
                    effect.setSelectedTuningDevice(DolbyAudioEffect.PORT_INTERNAL_SPEAKER, "speaker_loudness")
                    setAudioParams("activeEffect=dolby", "speaker_effect_type=game", "super_effect_type=3")
                }
                else -> {
                    profile = DolbyAudioEffect.PROFILE_DEFAULT
                    effect.setProfile(profile)
                    effect.setSelectedTuningDevice(DolbyAudioEffect.PORT_INTERNAL_SPEAKER, "large_mode_speaker")
                    setAudioParams("activeEffect=dolby", "speaker_effect_type=music", "super_effect_type=0")
                }
            }

            applyOpt("virtualBass") { effect.setVirtualBassEnabled(profile, config.dolbyVirtualBass) }
            applyOpt("ieqPreset") { effect.setIeqPreset(profile, config.dolbyIeq) }
            applyOpt("dialogEnable") { effect.setDialogEnhancerEnabled(profile, config.dolbyDialogEnable) }
            if (config.dolbyDialogEnable) {
                applyOpt("dialogAmount") { effect.setDialogEnhancerAmount(profile, config.dolbyDialogAmount) }
            }
            applyOpt("volumeLeveler") { effect.setVolumeLevelerEnabled(profile, config.dolbyVolumeLeveler) }
            if (config.dolbyVolumeLeveler) {
                applyOpt("volumeLevelerAmount") {
                    effect.setVolumeLevelerAmount(profile, config.dolbyVolumeLevelerAmount)
                }
            }
            applyOpt("speakerVirtualizer") {
                effect.setSpeakerVirtualizerEnabled(profile, config.dolbySurroundVirtualizer)
            }
            applyOpt("dolbyGeq") {
                if (config.geqEnabled) {
                    effect.setGeqEnabled(profile, true)
                    effect.setGeqBandGains(
                        profile,
                        DolbyAudioEffect.map10BandDbToDolby20(config.geqBands.toFloatArray()),
                    )
                } else {
                    effect.setGeqBandGains(profile, IntArray(20))
                    effect.setGeqEnabled(profile, false)
                }
            }

            lastPushedInstance = effect
            lastPushedConfig = config
            true
        } catch (t: Throwable) {
            Log.e(TAG, "applyDolbyClassic failed", t)
            releaseDolby()
            false
        }
    }

    private fun applyMiSoundBalanced(config: AudioConfig, force: Boolean) {
        if (dolbyEffect != null || lastPushedConfig?.engine == ENGINE_BOSE_CLASSIC) {
            disableDolby()
        }
        val effect = try {
            checkMiSoundEffect()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create MiSoundAudioEffect", t)
            return
        }
        if (!force && effect === lastPushedInstance && config == lastPushedConfig) {
            dlog(TAG, "applyMiSoundBalanced: unchanged, skipping")
            return
        }
        try {
            effect.setBooleanParam(MISOUND_PARAM_EFFECT_ENABLE, true)
            effect.setEnabled(true)
            effect.superEffectProfile = config.mode
            effect.setBooleanParam(MISOUND_PARAM_3DSURROUND, config.surround3d == 1)
            applyOpt("miSoundScenario") { effect.setScenario(config.miSoundScenario) }
            applyOpt("miSoundHifi") { effect.setHifiMode(config.miSoundHifi) }
            applyOpt("miSoundGeq") {
                effect.setAllEqBandLevels(
                    if (config.geqEnabled) config.geqBands.toFloatArray() else FloatArray(10),
                )
            }
            setAudioParams("activeEffect=misound", "speaker_effect_type=music")
            lastPushedInstance = effect
            lastPushedConfig = config
        } catch (t: Throwable) {
            Log.e(TAG, "applyMiSoundBalanced failed", t)
        }
    }

    private inline fun applyOpt(name: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "$name failed: ${t.message}")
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
        lastPushedConfig = null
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
