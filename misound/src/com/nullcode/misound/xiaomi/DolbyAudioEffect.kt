/*
 * Copyright (C) 2026 The LineageOS Project
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package com.nullcode.misound.xiaomi

import android.media.audiofx.AudioEffect
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.dlog
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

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
        super.setEnabled(enable)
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
        private const val EFFECT_PARAM_SELECTED_TUNING = 4
        private const val EFFECT_PARAM_CPDP_VALUES = 5
        private const val EFFECT_PARAM_PROFILE_PARAMETER = 16777216
        private const val EFFECT_PARAM_PROFILE = 167772160

        private const val DS_PARAM_BASS_ENABLE = 111
        private const val DS_PARAM_VIRTUAL_BASS_ENABLE = 112

        const val PORT_INTERNAL_SPEAKER = 0
        const val PROFILE_DEFAULT = 0
        const val PROFILE_BASS = 1
        const val PROFILE_LOUDNESS = 2
    }
}
