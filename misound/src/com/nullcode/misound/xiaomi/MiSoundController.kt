/*
 * Copyright (C) 2026 The LineageOS Project
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package com.nullcode.misound.xiaomi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioManager.AudioPlaybackCallback
import android.media.AudioPlaybackConfiguration
import android.media.AudioSystem
import android.media.audiofx.AudioEffect
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.os.SystemProperties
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
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.PROP_BOSE_EFFECT_ENABLE
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_3D_SURROUND
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_DIALOG_AMOUNT
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_DIALOG_ENABLE
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_IEQ
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_SURROUND_VIRTUALIZER
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_VIRTUAL_BASS
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_VOLUME_LEVELER
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_DOLBY_VOLUME_LEVELER_AMOUNT
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_APPLY_BACK
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_BAND_COUNT_BACK
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_ENABLED
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_GAINS_BACK_PREFIX
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_PREAMP_BACK
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_GEQ_BANDS
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_GEQ_ENABLED
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_GEQ_PRESET
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SPEAKER_VOLUME_MAX
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.TUNING_VOL_MEDIUM_MAX
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.TUNING_VOL_SMALL_MAX
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.dlog
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.parseGeqBands
import java.util.concurrent.Executor
import kotlin.math.roundToInt

/**
 * Singleton controller that owns the active global audio engine on session 0:
 *  - Bose Classic (default): [DolbyAudioEffect] (`libhwdapaidl.so` + `dax-default.xml`)
 *  - Bose Balanced: [MiSoundAudioEffect] (`libmisoundfx_aosp_aidl_ext.so`)
 *
 * When `ro.vendor.audio.bose.effect.enable` is true, speaker-only route gating,
 * volume-bucketed Dolby tuning, and MiSound volume index updates are enabled.
 * Handles are retained across route/engine transitions and only released if
 * `audioserver` restarts, avoiding `EffectImpl::close()` churn and control wars
 * with equal-priority session-0 clients.
 */
internal class MiSoundController private constructor(
    private val context: Context,
) {
    private data class AudioConfig(
        val engine: Int,
        val mode: Int,
        val surround3d: Int,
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

    private data class GeqState(
        val enabled: Boolean,
        val bands: List<Float>,
    )

    private data class SubEqState(
        val active: Boolean,
        val preamp: Float,
        val gains: List<Float>,
    )

    private data class DolbyDapState(
        val ieq: Int,
        val dialogEnable: Boolean,
        val dialogAmount: Int,
        val volumeLeveler: Boolean,
        val volumeLevelerAmount: Int,
        val virtualBass: Boolean,
        val surroundVirtualizer: Boolean,
    )

    private class ControlLostException(message: String) : IllegalStateException(message)

    private val audioManager = context.getSystemService(AudioManager::class.java)!!
    private val dolbyBaseAobs: Map<String, DolbyAudioEffect.AudioOptimizerBands> by lazy {
        DolbyAudioEffect.loadSpeakerAudioOptimizerTunings()
    }
    private val boseEnabled =
        SystemProperties.getBoolean(PROP_BOSE_EFFECT_ENABLE, false) ||
            dolbyBaseAobs.containsKey("speaker_bass")
    private val thread = HandlerThread("MiSoundController").apply { start() }
    private val worker = Handler(thread.looper)
    private val executor = Executor { worker.post(it) }

    private val mediaAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    // All mutable state below is confined to `worker`.
    private var dolbyEffect: DolbyAudioEffect? = null
    private var miSoundEffect: MiSoundAudioEffect? = null
    private var expectedDolbyEnabled: Boolean? = null
    private var expectedMiSoundEnabled: Boolean? = null

    private var serverAvailable = true
    private var callbacksRegistered = false
    private var settingsObserver: ContentObserver? = null

    private var lastDolbyProfile: Int? = null
    private var lastDolbyTuning: String? = null
    private var lastDolbyDap: DolbyDapState? = null
    private var lastDolbyGeq: GeqState? = null
    private var lastDolbySubEq: SubEqState? = null

    private var lastMiSoundMode: Int? = null
    private var lastMiSoundSurround: Int? = null
    private var lastMiSoundVolume: Int? = null
    private var lastMiSoundGeq: GeqState? = null

    private val nativeParamWrites = mutableMapOf<String, String>()

    private var retryCount = 0
    private var nextRetryUptime = 0L

    private val applyTask = Runnable { applyStateOnWorker() }
    private val subEqReapplyTask = Runnable { reapplySubEqOnWorker() }

    private val routeListener = AudioManager.OnDevicesForAttributesChangedListener { _, _ ->
        dlog(TAG, "onDevicesForAttributesChanged")
        resetRetry()
        scheduleApply(0L)
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
            dlog(TAG, "onAudioDevicesAdded")
            resetRetry()
            scheduleApply(0L)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
            dlog(TAG, "onAudioDevicesRemoved")
            resetRetry()
            scheduleApply(0L)
        }
    }

    private val playbackCallback = object : AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
            val isPlaying = configs.any {
                it.playerState == AudioPlaybackConfiguration.PLAYER_STATE_STARTED
            }
            if (isPlaying) {
                dlog(TAG, "onPlaybackConfigChanged: playback started")
                scheduleApply()
            }
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val stream = intent.getIntExtra(AudioManager.EXTRA_VOLUME_STREAM_TYPE, -1)
            if (stream == -1 || stream == AudioManager.STREAM_MUSIC) {
                dlog(TAG, "volume/mute changed (${intent.action})")
                scheduleApply(50L)
            }
        }
    }

    private val serverStateCallback = object : AudioManager.AudioServerStateCallback() {
        override fun onAudioServerDown() {
            Log.w(TAG, "audioserver died, releasing effect handles")
            serverAvailable = false
            releaseHandles()
            resetRetry()
        }

        override fun onAudioServerUp() {
            Log.i(TAG, "audioserver restarted, re-applying audio state")
            serverAvailable = true
            resetRetry()
            scheduleApply(0L)
        }
    }

    init {
        Log.i(TAG, "initialized (boseEnabled=$boseEnabled, speakerAobsTunings=${dolbyBaseAobs.size})")
    }

    fun onBootCompleted() {
        dlog(TAG, "onBootCompleted")
        worker.post {
            registerAudioCallbacks()
            resetRetry()
            scheduleApply(0L)
        }
    }

    fun registerSettingsObserver() {
        worker.post {
            if (settingsObserver != null) return@post
            val observer = object : ContentObserver(worker) {
                override fun onChange(selfChange: Boolean) {
                    dlog(TAG, "settings observer: onChange")
                    resetRetry()
                    scheduleApply(0L)
                }
            }
            val resolver = context.contentResolver
            val keys = arrayOf(
                SETTING_KEY,
                ENGINE_SETTING_KEY,
                MODE_SETTING_KEY,
                SETTING_KEY_3D_SURROUND,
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
                SETTING_KEY_EQ_ENABLED,
                SETTING_KEY_EQ_APPLY_BACK,
                SETTING_KEY_EQ_PREAMP_BACK,
                SETTING_KEY_EQ_BAND_COUNT_BACK,
                *(EqBands.MIN_COUNT..EqBands.MAX_COUNT)
                    .map { "$SETTING_KEY_EQ_GAINS_BACK_PREFIX$it" }.toTypedArray(),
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
    }

    private fun registerAudioCallbacks() {
        if (callbacksRegistered) return
        try {
            audioManager.setAudioServerStateCallback(executor, serverStateCallback)
        } catch (t: Throwable) {
            Log.w(TAG, "setAudioServerStateCallback failed", t)
        }
        try {
            audioManager.addOnDevicesForAttributesChangedListener(
                mediaAttributes,
                executor,
                routeListener,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "addOnDevicesForAttributesChangedListener failed", t)
        }
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, worker)
        audioManager.registerAudioPlaybackCallback(playbackCallback, worker)
        val filter = IntentFilter().apply {
            addAction(AudioManager.VOLUME_CHANGED_ACTION)
            addAction(AudioManager.STREAM_MUTE_CHANGED_ACTION)
        }
        context.registerReceiver(volumeReceiver, filter, null, worker, Context.RECEIVER_NOT_EXPORTED)
        callbacksRegistered = true
    }

    private fun scheduleApply(delayMs: Long = 100L) {
        worker.removeCallbacks(applyTask)
        val remaining = (nextRetryUptime - SystemClock.uptimeMillis()).coerceAtLeast(0L)
        worker.postDelayed(applyTask, maxOf(delayMs, remaining))
    }

    private fun resetRetry() {
        retryCount = 0
        nextRetryUptime = 0L
    }

    private fun applyStateOnWorker() {
        if (!serverAvailable) return
        if (SystemClock.uptimeMillis() < nextRetryUptime) {
            scheduleApply()
            return
        }

        val enabled = readEnabled()
        val config = readAudioConfig()

        if (!enabled) {
            dlog(TAG, "master switch off, suspending effects")
            suspendAll(clearActiveEffect = boseEnabled)
            resetRetry()
            return
        }

        if (boseEnabled && !isSpeakerRoute()) {
            dlog(TAG, "media routed away from built-in speakers, suspending Bose effects")
            suspendAll(clearActiveEffect = true)
            resetRetry()
            return
        }

        try {
            val volume = if (boseEnabled) speakerVolume() else 0
            if (config.engine == ENGINE_BOSE_CLASSIC) {
                if (applyDolbyClassic(config, volume)) {
                    resetRetry()
                    return
                }
                Log.w(TAG, "DolbyAudioEffect unavailable, falling back to MiSound")
            }
            applyMiSoundBalanced(config, volume)
            resetRetry()
        } catch (e: ControlLostException) {
            // Do not fight equal-priority session-0 clients (e.g. v4a_aidl) by recreating handles;
            // wait with exponential backoff or until ControlStatusListener notifies us.
            val delay = (5000L shl retryCount.coerceAtMost(4)).coerceAtMost(60000L)
            nextRetryUptime = SystemClock.uptimeMillis() + delay
            retryCount++
            Log.w(TAG, "${e.message}; backing off ${delay}ms")
            scheduleApply(delay)
        } catch (t: Throwable) {
            val delay = (5000L shl retryCount.coerceAtMost(4)).coerceAtMost(60000L)
            nextRetryUptime = SystemClock.uptimeMillis() + delay
            retryCount++
            Log.e(TAG, "applyState failed; backing off ${delay}ms", t)
            scheduleApply(delay)
        }
    }

    private fun isSpeakerRoute(): Boolean {
        val devices = try {
            audioManager.getAudioDevicesForAttributes(mediaAttributes)
        } catch (t: Throwable) {
            Log.w(TAG, "getAudioDevicesForAttributes failed", t)
            return false
        }
        return devices.isNotEmpty() && devices.all {
            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE
        }
    }

    private fun speakerVolume(): Int {
        if (audioManager.isStreamMute(AudioManager.STREAM_MUSIC)) return 0
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return 0
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
        return (current * SPEAKER_VOLUME_MAX + max / 2) / max
    }

    private fun ensureDolbyHandle(): DolbyAudioEffect? {
        dolbyEffect?.let { return it }
        return try {
            DolbyAudioEffect(EFFECT_PRIORITY, audioSession = 0).also { effect ->
                attachListeners(effect)
                dolbyEffect = effect
                expectedDolbyEnabled = null
                invalidateDolbyCaches()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create DolbyAudioEffect", t)
            null
        }
    }

    private fun ensureMiSoundHandle(): MiSoundAudioEffect? {
        miSoundEffect?.let { return it }
        return try {
            MiSoundAudioEffect(EFFECT_PRIORITY, audioSession = 0).also { effect ->
                attachListeners(effect)
                miSoundEffect = effect
                expectedMiSoundEnabled = null
                invalidateMiSoundCaches()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create MiSoundAudioEffect", t)
            null
        }
    }

    private fun attachListeners(effect: AudioEffect) {
        effect.setControlStatusListener { changedEffect, controlOwned ->
            worker.post { onEffectControlChanged(changedEffect, controlOwned) }
        }
        effect.setEnableStatusListener { changedEffect, _ ->
            worker.post { onEffectEnableChanged(changedEffect) }
        }
    }

    private fun onEffectControlChanged(effect: AudioEffect, controlOwned: Boolean) {
        when {
            effect === dolbyEffect -> {
                invalidateDolbyCaches()
                expectedDolbyEnabled = null
            }
            effect === miSoundEffect -> {
                invalidateMiSoundCaches()
                expectedMiSoundEnabled = null
            }
            else -> return
        }
        dlog(TAG, "control changed for ${effect.javaClass.simpleName}: owned=$controlOwned")
        if (controlOwned) {
            nativeParamWrites.clear()
            resetRetry()
            scheduleApply(0L)
        }
    }

    private fun onEffectEnableChanged(effect: AudioEffect) {
        val actual = try {
            effect.enabled
        } catch (_: Throwable) {
            null
        }
        when {
            effect === dolbyEffect -> {
                if (actual != null && actual == expectedDolbyEnabled) return
                expectedDolbyEnabled = null
                invalidateDolbyCaches()
            }
            effect === miSoundEffect -> {
                if (actual != null && actual == expectedMiSoundEnabled) return
                expectedMiSoundEnabled = null
                invalidateMiSoundCaches()
            }
            else -> return
        }
        dlog(TAG, "external enable state change for ${effect.javaClass.simpleName}: actual=$actual")
        scheduleApply()
    }

    private fun applyDolbyClassic(config: AudioConfig, volume: Int): Boolean {
        val dolby = ensureDolbyHandle() ?: return false
        val miSound = if (boseEnabled) ensureMiSoundHandle() else miSoundEffect

        if (!dolby.hasControl()) {
            throw ControlLostException("DolbyAudioEffect does not own control")
        }

        // Disable inactive engine before enabling Dolby.
        val miSoundOwned = miSound != null && runCatching { miSound.hasControl() }.getOrDefault(false)
        if (miSound != null && !miSoundOwned) {
            Log.w(TAG, "MiSoundAudioEffect lacks control; continuing in Dolby Classic mode")
        }
        if (miSound != null && miSoundOwned && expectedMiSoundEnabled != false) {
            disableMiSoundHandle(miSound)
        }

        val justEnabled = expectedDolbyEnabled != true
        if (justEnabled) {
            dolby.setDsOn(true)
            expectedDolbyEnabled = true
        }

        if (boseEnabled && miSound != null && miSoundOwned && lastMiSoundVolume != volume) {
            miSound.setVolume(volume)
            lastMiSoundVolume = volume
        }

        val profile: Int
        val tuning: String?
        if (boseEnabled) {
            when (config.mode) {
                1 -> {
                    profile = DolbyAudioEffect.PROFILE_BASS
                    tuning = "speaker_bass"
                    setAudioParams("activeEffect=dolby", "speaker_effect_type=movie", "super_effect_type=1")
                }
                2 -> {
                    profile = DolbyAudioEffect.PROFILE_LOUDNESS
                    tuning = "speaker_loudness"
                    setAudioParams("activeEffect=dolby", "speaker_effect_type=game", "super_effect_type=3")
                }
                else -> {
                    profile = DolbyAudioEffect.PROFILE_DEFAULT
                    tuning = volumeTuningDevice(volume)
                    setAudioParams("activeEffect=dolby", "speaker_effect_type=music", "super_effect_type=0")
                }
            }
        } else {
            profile = when (config.mode) {
                1 -> DolbyAudioEffect.PROFILE_BASS
                2 -> DolbyAudioEffect.PROFILE_LOUDNESS
                else -> DolbyAudioEffect.PROFILE_DEFAULT
            }
            tuning = null
        }

        val profileChanged = justEnabled || lastDolbyProfile != profile
        if (profileChanged) {
            dolby.setProfile(profile)
            lastDolbyProfile = profile
            if (profile == DolbyAudioEffect.PROFILE_BASS) {
                dolby.setBassEnhancerEnabled(profile, false)
            }
        }

        val tuningChanged = tuning != null && (justEnabled || lastDolbyTuning != tuning)
        if (tuningChanged && tuning != null) {
            dolby.setSelectedTuningDevice(DolbyAudioEffect.PORT_INTERNAL_SPEAKER, tuning)
            lastDolbyTuning = tuning
        }

        // Profile or tuning device changes can reload vendor defaults in Dolby; replay DAP/GEQ afterwards.
        if (profileChanged || tuningChanged) {
            lastDolbyDap = null
            lastDolbyGeq = null
            lastDolbySubEq = null
        }

        var dolbyCoreChanged = profileChanged || tuningChanged
        val desiredDap = DolbyDapState(
            ieq = config.dolbyIeq,
            dialogEnable = config.dolbyDialogEnable,
            dialogAmount = config.dolbyDialogAmount,
            volumeLeveler = config.dolbyVolumeLeveler,
            volumeLevelerAmount = config.dolbyVolumeLevelerAmount,
            virtualBass = config.dolbyVirtualBass,
            surroundVirtualizer = config.dolbySurroundVirtualizer,
        )
        if (lastDolbyDap != desiredDap) {
            dolbyCoreChanged = true
            applyOpt("virtualBass") { dolby.setVirtualBassEnabled(profile, desiredDap.virtualBass) }
            applyOpt("ieqPreset") { dolby.setIeqPreset(profile, desiredDap.ieq) }
            applyOpt("dialogEnable") { dolby.setDialogEnhancerEnabled(profile, desiredDap.dialogEnable) }
            if (desiredDap.dialogEnable) {
                applyOpt("dialogAmount") { dolby.setDialogEnhancerAmount(profile, desiredDap.dialogAmount) }
            }
            applyOpt("volumeLeveler") { dolby.setVolumeLevelerEnabled(profile, desiredDap.volumeLeveler) }
            if (desiredDap.volumeLeveler) {
                applyOpt("volumeLevelerAmount") {
                    dolby.setVolumeLevelerAmount(profile, desiredDap.volumeLevelerAmount)
                }
            }
            applyOpt("speakerVirtualizer") {
                dolby.setSpeakerVirtualizerEnabled(profile, desiredDap.surroundVirtualizer)
            }
            lastDolbyDap = desiredDap
        }

        val desiredGeq = GeqState(
            enabled = config.geqEnabled,
            bands = if (config.geqEnabled) config.geqBands else List(MiSoundConstants.GEQ_BAND_COUNT) { 0f },
        )
        if (lastDolbyGeq != desiredGeq) {
            dolbyCoreChanged = true
            applyOpt("dolbyGeq") {
                if (desiredGeq.enabled) {
                    dolby.setGeqEnabled(profile, true)
                    dolby.setGeqBandGains(
                        profile,
                        DolbyAudioEffect.map10BandDbToDolby20(desiredGeq.bands.toFloatArray()),
                    )
                } else {
                    dolby.setGeqBandGains(profile, IntArray(20))
                    dolby.setGeqEnabled(profile, false)
                }
            }
            lastDolbyGeq = desiredGeq
        }

        val subActive = if (boseEnabled && tuning != null) {
            applySubEq(dolby, tuning, force = false)
        } else {
            false
        }
        worker.removeCallbacks(subEqReapplyTask)
        if (subActive && dolbyCoreChanged) {
            worker.postDelayed(subEqReapplyTask, 200L)
        }

        return true
    }

    private fun applySubEq(dolby: DolbyAudioEffect, tuning: String, force: Boolean): Boolean {
        val base = dolbyBaseAobs[tuning] ?: return false
        val eq = EqSettings(context.contentResolver)
        val subActive = eq.enabled && eq.applyBack
        val desiredSubEq = SubEqState(
            active = subActive,
            preamp = if (subActive) eq.preampOf(2) else 0f,
            gains = if (subActive) eq.gainsOf(2).toList() else emptyList(),
        )
        if (force || lastDolbySubEq != desiredSubEq) {
            if (subActive) {
                val targetFreqs = FloatArray(base.freqs.size) { base.freqs[it].toFloat() }
                val interp = EqBands.interpolateToFreqs(
                    desiredSubEq.gains.toFloatArray(),
                    targetFreqs,
                )
                val adjustedLs = IntArray(base.leftSurround.size) { i ->
                    val deltaQ4 = ((desiredSubEq.preamp + interp[i]) * 16f).roundToInt()
                    (base.leftSurround[i] + deltaQ4)
                        .coerceIn(DolbyAudioEffect.AOBS_MIN_GAIN, DolbyAudioEffect.AOBS_MAX_GAIN)
                }
                applyOpt("dolbySubEq") {
                    dolby.setAudioOptimizerBands(base.copy(leftSurround = adjustedLs))
                }
                Log.i(
                    TAG,
                    "dolbySubEq applied (tuning=$tuning, force=$force, " +
                        "sub47=${adjustedLs[0]}, sub141=${adjustedLs[1]})",
                )
            } else if (lastDolbySubEq?.active == true) {
                applyOpt("dolbySubEqReset") {
                    dolby.setAudioOptimizerBands(base)
                }
            }
            lastDolbySubEq = desiredSubEq
        }
        return subActive
    }

    private fun reapplySubEqOnWorker() {
        if (!serverAvailable || expectedDolbyEnabled != true) return
        val dolby = dolbyEffect ?: return
        val tuning = lastDolbyTuning ?: return
        if (!runCatching { dolby.hasControl() }.getOrDefault(false)) return
        applySubEq(dolby, tuning, force = true)
    }

    private fun applyMiSoundBalanced(config: AudioConfig, volume: Int) {
        val miSound = ensureMiSoundHandle() ?: return
        val dolby = dolbyEffect

        if (!miSound.hasControl()) {
            throw ControlLostException("MiSoundAudioEffect does not own control")
        }

        // Disable inactive engine before enabling MiSound.
        // Skip cleanup if Dolby lost control so MiSound isn't blocked by the inactive engine.
        if (dolby != null && expectedDolbyEnabled != false) {
            if (runCatching { dolby.hasControl() }.getOrDefault(false)) {
                disableDolbyHandle(dolby)
            } else {
                Log.w(TAG, "Skipping Dolby disable: handle does not own control")
            }
        }

        val justEnabled = expectedMiSoundEnabled != true
        if (justEnabled) {
            miSound.setBooleanParam(MISOUND_PARAM_EFFECT_ENABLE, true)
            miSound.setEffectEnabled(true)
            expectedMiSoundEnabled = true
        }

        if (boseEnabled) {
            if (justEnabled || lastMiSoundVolume != volume) {
                miSound.setVolume(volume)
                lastMiSoundVolume = volume
            }
            setAudioParams("activeEffect=misound", "speaker_effect_type=music")
        }

        val modeChanged = justEnabled || lastMiSoundMode != config.mode
        if (modeChanged) {
            miSound.superEffectProfile = config.mode
            lastMiSoundMode = config.mode
            lastMiSoundGeq = null
        }

        if (justEnabled || lastMiSoundSurround != config.surround3d) {
            miSound.setBooleanParam(MISOUND_PARAM_3DSURROUND, config.surround3d == 1)
            lastMiSoundSurround = config.surround3d
        }

        val desiredGeq = GeqState(
            enabled = config.geqEnabled,
            bands = if (config.geqEnabled) config.geqBands else List(MiSoundConstants.GEQ_BAND_COUNT) { 0f },
        )
        if (lastMiSoundGeq != desiredGeq) {
            applyOpt("miSoundGeq") {
                miSound.setAllEqBandLevels(desiredGeq.bands.toFloatArray())
            }
            lastMiSoundGeq = desiredGeq
        }
    }

    private fun volumeTuningDevice(volume: Int): String = when {
        volume <= TUNING_VOL_SMALL_MAX -> "small_mode_speaker"
        volume <= TUNING_VOL_MEDIUM_MAX -> "default_internal_speaker"
        else -> "large_mode_speaker"
    }

    private fun suspendAll(clearActiveEffect: Boolean) {
        worker.removeCallbacks(subEqReapplyTask)
        dolbyEffect?.let { dolby ->
            if (expectedDolbyEnabled != false && runCatching { dolby.hasControl() }.getOrDefault(false)) {
                runCatching { disableDolbyHandle(dolby) }
                    .onFailure { Log.w(TAG, "Failed to suspend DolbyAudioEffect", it) }
            }
        }
        miSoundEffect?.let { miSound ->
            if (expectedMiSoundEnabled != false && runCatching { miSound.hasControl() }.getOrDefault(false)) {
                runCatching { disableMiSoundHandle(miSound) }
                    .onFailure { Log.w(TAG, "Failed to suspend MiSoundAudioEffect", it) }
            }
        }
        if (clearActiveEffect) {
            setAudioParams("activeEffect=none")
        }
    }

    private fun disableDolbyHandle(dolby: DolbyAudioEffect) {
        dolby.setDsOn(false)
        expectedDolbyEnabled = false
    }

    private fun disableMiSoundHandle(miSound: MiSoundAudioEffect) {
        miSound.setIntParam(MISOUND_PARAM_3DSURROUND, 0)
        miSound.superEffectProfile = MODE_OFF
        miSound.setBooleanParam(MISOUND_PARAM_EFFECT_ENABLE, false)
        miSound.setEffectEnabled(false)
        expectedMiSoundEnabled = false
    }

    private fun releaseHandles() {
        worker.removeCallbacks(subEqReapplyTask)
        dolbyEffect?.let { effect ->
            runCatching {
                effect.setControlStatusListener(null)
                effect.setEnableStatusListener(null)
                effect.release()
            }
        }
        dolbyEffect = null
        expectedDolbyEnabled = null
        invalidateDolbyCaches()

        miSoundEffect?.let { effect ->
            runCatching {
                effect.setControlStatusListener(null)
                effect.setEnableStatusListener(null)
                effect.release()
            }
        }
        miSoundEffect = null
        expectedMiSoundEnabled = null
        invalidateMiSoundCaches()

        nativeParamWrites.clear()
    }

    private fun invalidateDolbyCaches() {
        lastDolbyProfile = null
        lastDolbyTuning = null
        lastDolbyDap = null
        lastDolbyGeq = null
        lastDolbySubEq = null
    }

    private fun invalidateMiSoundCaches() {
        lastMiSoundMode = null
        lastMiSoundSurround = null
        lastMiSoundVolume = null
        lastMiSoundGeq = null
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

    private inline fun applyOpt(name: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "$name failed: ${t.message}")
        }
    }

    private fun setAudioParams(vararg params: String) {
        for (p in params) {
            val eq = p.indexOf('=')
            if (eq > 0) {
                val key = p.substring(0, eq)
                val value = p.substring(eq + 1)
                if (nativeParamWrites[key] == value) continue
                try {
                    val status = AudioSystem.setParameters(p)
                    if (status == AudioSystem.AUDIO_STATUS_OK) {
                        nativeParamWrites[key] = value
                    } else {
                        Log.w(TAG, "AudioSystem.setParameters($p) returned $status")
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "AudioSystem.setParameters($p) failed", t)
                }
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
