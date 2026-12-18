/*
 * Copyright (C) 2026 The LineageOS Project
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package com.nullcode.misound.xiaomi

import android.media.audiofx.AudioEffect
import android.util.Log
import android.util.Xml
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.dlog
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * AudioEffect wrapper for the proprietary Dolby DAP HW effect
 * (`libhwdapaidl.so`, UUID `9d4921da-8225-4f29-aefa-39537a04bcaa`) and
 * `/odm/etc/dolby/dax-default.xml`.
 *
 * Wire protocol matches stock `com.dolby.dax.DolbyAudioEffect` & `DsParams`:
 *  - param 5: `[EFF_EVT, len, ...values]` (little-endian int32)
 *  - param 4: `[port (int32 LE), ...deviceId (US-ASCII)]`
 */
class DolbyAudioEffect(priority: Int, audioSession: Int) : AudioEffect(
    EFFECT_TYPE_NULL,
    EFFECT_TYPE_DOLBY_AUDIO_PROCESSING,
    priority,
    audioSession,
) {

    fun setDsOn(enable: Boolean) {
        dlog(TAG, "setDsOn($enable)")
        checkStatus(setParameter(EFFECT_PARAM_CPDP_VALUES, int32Array(EFFECT_PARAM_EFFECT_ENABLE, 1, if (enable) 1 else 0)))
        checkStatus(super.setEnabled(enable))
    }

    fun setProfile(profile: Int) {
        dlog(TAG, "setProfile($profile)")
        checkStatus(setParameter(EFFECT_PARAM_CPDP_VALUES, int32Array(EFFECT_PARAM_PROFILE, 1, profile)))
    }

    fun setSelectedTuningDevice(port: Int, device: String) {
        dlog(TAG, "setSelectedTuningDevice(port=$port, device=$device)")
        val devBytes = device.toByteArray(Charsets.US_ASCII)
        val buf = ByteBuffer.allocate(4 + devBytes.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(port)
        buf.put(devBytes)
        checkStatus(setParameter(EFFECT_PARAM_SELECTED_TUNING, buf.array()))
    }

    fun setBassEnhancerEnabled(profile: Int, enable: Boolean) {
        setDapParameter(profile, DS_PARAM_BASS_ENABLE, intArrayOf(if (enable) 1 else 0))
    }

    fun setVirtualBassEnabled(profile: Int, enable: Boolean) {
        setDapParameter(profile, DS_PARAM_VIRTUAL_BASS_ENABLE, intArrayOf(if (enable) 1 else 0))
    }

    fun setIeqPreset(profile: Int, preset: Int) {
        setDapParameter(profile, DS_PARAM_IEQ_PRESET, intArrayOf(preset.coerceIn(0, 3)))
    }

    fun setDialogEnhancerEnabled(profile: Int, enable: Boolean) {
        setDapParameter(profile, DS_PARAM_DIALOG_ENHANCER_ENABLE, intArrayOf(if (enable) 1 else 0))
    }

    fun setDialogEnhancerAmount(profile: Int, amount: Int) {
        setDapParameter(profile, DS_PARAM_DIALOG_ENHANCER_AMOUNT, intArrayOf(amount.coerceIn(0, 16)))
    }

    fun setVolumeLevelerEnabled(profile: Int, enable: Boolean) {
        setDapParameter(profile, DS_PARAM_VOLUME_LEVELER_ENABLE, intArrayOf(if (enable) 1 else 0))
    }

    fun setVolumeLevelerAmount(profile: Int, amount: Int) {
        setDapParameter(profile, DS_PARAM_VOLUME_LEVELER_AMOUNT, intArrayOf(amount.coerceIn(0, 10)))
    }

    fun setSpeakerVirtualizerEnabled(profile: Int, enable: Boolean) {
        setDapParameter(profile, DS_PARAM_SPEAKER_VIRTUALIZER, intArrayOf(if (enable) 1 else 0))
    }

    fun setGeqEnabled(profile: Int, enable: Boolean) {
        setDapParameter(profile, DS_PARAM_GEQ_ENABLE, intArrayOf(if (enable) 1 else 0))
    }

    fun setGeqBandGains(profile: Int, gains20: IntArray) {
        require(gains20.size == 20) { "Dolby GEQ requires exactly 20 bands, got ${gains20.size}" }
        val clamped = IntArray(20) { gains20[it].coerceIn(-192, 192) }
        setDapParameter(profile, DS_PARAM_GEQ_BAND_GAINS, clamped)
    }

    /**
     * Pushes the 20-band 4-channel `audio-optimizer-bands` (`aobs`) curve for
     * [AUDIO_DEVICE_OUT_SPEAKER] via `EFFECT_PARAM_SET_VALUES` (param 0).
     */
    fun setAudioOptimizerBands(bands: AudioOptimizerBands) {
        val n = bands.freqs.size
        require(n == 20 && bands.left.size == n && bands.right.size == n &&
            bands.leftSurround.size == n && bands.rightSurround.size == n) {
            "AudioOptimizerBands requires 20 bands per channel"
        }
        val payload = IntArray(5 + 2 + n * 5)
        var idx = 0
        payload[idx++] = AUDIO_DEVICE_OUT_SPEAKER
        payload[idx++] = 1
        payload[idx++] = AUDIO_DEVICE_OUT_SPEAKER
        payload[idx++] = PARAM_AOBS
        payload[idx++] = 2 + n * 5
        payload[idx++] = n
        payload[idx++] = 4
        for (i in 0 until n) payload[idx++] = bands.freqs[i]
        for (i in 0 until n) payload[idx++] = bands.left[i].coerceIn(AOBS_MIN_GAIN, AOBS_MAX_GAIN)
        for (i in 0 until n) payload[idx++] = bands.right[i].coerceIn(AOBS_MIN_GAIN, AOBS_MAX_GAIN)
        for (i in 0 until n) payload[idx++] = bands.leftSurround[i].coerceIn(AOBS_MIN_GAIN, AOBS_MAX_GAIN)
        for (i in 0 until n) payload[idx++] = bands.rightSurround[i].coerceIn(AOBS_MIN_GAIN, AOBS_MAX_GAIN)
        checkStatus(setParameter(EFFECT_PARAM_SET_VALUES, int32Array(*payload)))
    }

    private fun setDapParameter(profile: Int, paramId: Int, values: IntArray) {
        val payload = IntArray(4 + values.size)
        payload[0] = EFFECT_PARAM_PROFILE_PARAMETER
        payload[1] = values.size + 1
        payload[2] = profile
        payload[3] = paramId
        for (i in values.indices) {
            payload[4 + i] = values[i]
        }
        checkStatus(setParameter(EFFECT_PARAM_CPDP_VALUES, int32Array(*payload)))
    }

    private fun int32Array(vararg values: Int): ByteArray {
        val buf = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in values) {
            buf.putInt(v)
        }
        return buf.array()
    }

    companion object {
        private const val TAG = "DolbyAudioEffect"

        val EFFECT_TYPE_DOLBY_AUDIO_PROCESSING: UUID =
            UUID.fromString("9d4921da-8225-4f29-aefa-39537a04bcaa")

        private const val EFFECT_PARAM_EFFECT_ENABLE = 0
        private const val EFFECT_PARAM_SET_VALUES = 0
        private const val EFFECT_PARAM_SELECTED_TUNING = 4
        private const val EFFECT_PARAM_CPDP_VALUES = 5
        private const val EFFECT_PARAM_PROFILE_PARAMETER = 16777216
        private const val EFFECT_PARAM_PROFILE = 167772160

        private const val AUDIO_DEVICE_OUT_SPEAKER = 0x2
        private const val PARAM_AOBS = 0x73626f61 // "aobs"

        const val AOBS_MIN_GAIN = -576
        const val AOBS_MAX_GAIN = 576

        private const val DS_PARAM_SPEAKER_VIRTUALIZER = 102
        private const val DS_PARAM_VOLUME_LEVELER_ENABLE = 103
        private const val DS_PARAM_IEQ_PRESET = 104
        private const val DS_PARAM_DIALOG_ENHANCER_ENABLE = 105
        private const val DS_PARAM_GEQ_ENABLE = 106
        private const val DS_PARAM_DIALOG_ENHANCER_AMOUNT = 108
        private const val DS_PARAM_GEQ_BAND_GAINS = 110
        private const val DS_PARAM_BASS_ENABLE = 111
        private const val DS_PARAM_VIRTUAL_BASS_ENABLE = 112
        private const val DS_PARAM_VOLUME_LEVELER_AMOUNT = 116

        const val PORT_INTERNAL_SPEAKER = 0
        const val PROFILE_DEFAULT = 0
        const val PROFILE_BASS = 1
        const val PROFILE_LOUDNESS = 2

        private val SRC_FREQS_10 = floatArrayOf(
            31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f,
        )
        private val DOLBY_FREQS_20 = floatArrayOf(
            47f, 141f, 234f, 328f, 469f, 656f, 844f, 1031f, 1313f, 1688f,
            2250f, 3000f, 3750f, 4688f, 5813f, 7125f, 9000f, 11250f, 13875f, 19688f,
        )
        private val SRC_LOG_FREQS = FloatArray(SRC_FREQS_10.size) { ln(SRC_FREQS_10[it]) }

        /**
         * Log-frequency linear interpolation of a 10-band dB curve onto Dolby's
         * 20 hardware GEQ bands in Q4 fixed-point (gain * 16, clamped to +-12 dB).
         */
        fun map10BandDbToDolby20(bands10: FloatArray): IntArray {
            val gains = FloatArray(SRC_FREQS_10.size) {
                if (it < bands10.size) bands10[it] else 0f
            }
            return IntArray(DOLBY_FREQS_20.size) { i ->
                val targetLog = ln(DOLBY_FREQS_20[i])
                val db = when {
                    targetLog <= SRC_LOG_FREQS.first() -> gains.first()
                    targetLog >= SRC_LOG_FREQS.last() -> gains.last()
                    else -> {
                        var idx = 0
                        while (idx < SRC_LOG_FREQS.size - 2 && targetLog > SRC_LOG_FREQS[idx + 1]) {
                            idx++
                        }
                        val t = (targetLog - SRC_LOG_FREQS[idx]) /
                            (SRC_LOG_FREQS[idx + 1] - SRC_LOG_FREQS[idx])
                        gains[idx] + t * (gains[idx + 1] - gains[idx])
                    }
                }
                (db * 16f).roundToInt().coerceIn(-192, 192)
            }
        }

        fun loadSpeakerAudioOptimizerTunings(): Map<String, AudioOptimizerBands> {
            val file = listOf(
                File("/odm/etc/dolby/dax-default.xml"),
                File("/vendor/etc/dolby/dax-default.xml"),
            ).firstOrNull { it.isFile && it.canRead() } ?: return emptyMap()

            return try {
                val result = HashMap<String, AudioOptimizerBands>()
                file.inputStream().use { stream ->
                    val parser = Xml.newPullParser()
                    parser.setInput(stream, "UTF-8")

                    var inSpeakerTuning = false
                    var tuningName: String? = null
                    val deviceIds = ArrayList<String>()
                    val freqs = ArrayList<Int>(20)
                    val left = ArrayList<Int>(20)
                    val right = ArrayList<Int>(20)
                    val ls = ArrayList<Int>(20)
                    val rs = ArrayList<Int>(20)

                    var event = parser.eventType
                    while (event != XmlPullParser.END_DOCUMENT) {
                        when (event) {
                            XmlPullParser.START_TAG -> when (parser.name) {
                                "tuning" -> {
                                    val outCh = parser.getAttributeValue(null, "output_channels")
                                    val name = parser.getAttributeValue(null, "name")
                                    inSpeakerTuning = outCh == "4" && name != null
                                    tuningName = name
                                    deviceIds.clear()
                                    freqs.clear()
                                    left.clear()
                                    right.clear()
                                    ls.clear()
                                    rs.clear()
                                }
                                "device_id" -> if (inSpeakerTuning) {
                                    parser.getAttributeValue(null, "id")?.let { deviceIds.add(it) }
                                }
                                "band_optimizer" -> if (inSpeakerTuning) {
                                    val f = parser.getAttributeValue(null, "frequency")?.toIntOrNull()
                                    val gl = parser.getAttributeValue(null, "gain_left")?.toIntOrNull()
                                    val gr = parser.getAttributeValue(null, "gain_right")?.toIntOrNull()
                                    val gls = parser.getAttributeValue(null, "gain_left_surround")?.toIntOrNull()
                                    val grs = parser.getAttributeValue(null, "gain_right_surround")?.toIntOrNull()
                                    if (f != null && gl != null && gr != null && gls != null && grs != null) {
                                        freqs.add(f)
                                        left.add(gl)
                                        right.add(gr)
                                        ls.add(gls)
                                        rs.add(grs)
                                    }
                                }
                            }
                            XmlPullParser.END_TAG -> if (parser.name == "tuning" && inSpeakerTuning) {
                                if (freqs.size == 20) {
                                    val bands = AudioOptimizerBands(
                                        freqs = freqs.toIntArray(),
                                        left = left.toIntArray(),
                                        right = right.toIntArray(),
                                        leftSurround = ls.toIntArray(),
                                        rightSurround = rs.toIntArray(),
                                    )
                                    tuningName?.let { result[it] = bands }
                                    for (id in deviceIds) {
                                        result[id] = bands
                                    }
                                }
                                inSpeakerTuning = false
                            }
                        }
                        event = parser.next()
                    }
                }
                result
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to load audio-optimizer-bands from ${file.path}", t)
                emptyMap()
            }
        }
    }

    data class AudioOptimizerBands(
        val freqs: IntArray,
        val left: IntArray,
        val right: IntArray,
        val leftSurround: IntArray,
        val rightSurround: IntArray,
    )
}
