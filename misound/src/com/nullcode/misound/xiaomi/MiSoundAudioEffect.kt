/*
 * Copyright (C) 2026 The LineageOS Project
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package com.nullcode.misound.xiaomi

import android.media.audiofx.AudioEffect
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.EFFECT_TYPE_MISOUND
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.GEQ_BAND_COUNT
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.GEQ_MAX_DB
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.GEQ_MIN_DB
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.MISOUND_PARAM_EQ_LEVEL
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.MISOUND_PARAM_HIFI_MODE
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.MISOUND_PARAM_SCENARIO
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.MISOUND_PARAM_SUPER_EFFECT_PROFILE
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.dlog
import java.util.Locale

/**
 * AudioEffect subclass for the proprietary MiSound AIDL effect
 * (`libmisoundfx_aosp_aidl_ext.so`).
 */
class MiSoundAudioEffect(priority: Int, audioSession: Int) : AudioEffect(
    EFFECT_TYPE_NULL,
    EFFECT_TYPE_MISOUND,
    priority,
    audioSession,
) {

    var superEffectProfile: Int
        get() = getIntParam(MISOUND_PARAM_SUPER_EFFECT_PROFILE)
        set(value) {
            dlog(TAG, "setSuperEffectProfile($value)")
            setIntParam(MISOUND_PARAM_SUPER_EFFECT_PROFILE, value)
        }

    fun setEqBandLevel(band: Int, levelDb: Float) {
        val param = intArrayOf(MISOUND_PARAM_EQ_LEVEL, band.coerceIn(0, GEQ_BAND_COUNT - 1))
        val value = String.format(Locale.US, "%.1f", levelDb.coerceIn(GEQ_MIN_DB, GEQ_MAX_DB))
            .toByteArray(Charsets.US_ASCII)
        checkStatus(setParameter(param, value))
    }

    fun setAllEqBandLevels(levelsDb: FloatArray) {
        for (band in 0 until GEQ_BAND_COUNT) {
            setEqBandLevel(band, if (band < levelsDb.size) levelsDb[band] else 0f)
        }
    }

    fun setScenario(scenario: Int) {
        dlog(TAG, "setScenario($scenario)")
        setIntParam(MISOUND_PARAM_SCENARIO, scenario.coerceIn(0, 4))
    }

    fun setHifiMode(enabled: Boolean) {
        dlog(TAG, "setHifiMode($enabled)")
        setBooleanParam(MISOUND_PARAM_HIFI_MODE, enabled)
    }

    fun setVolume(volume: Int) {
        val clamped = volume.coerceIn(0, MiSoundConstants.SPEAKER_VOLUME_MAX)
        dlog(TAG, "setVolume($clamped)")
        setIntParam(MiSoundConstants.MISOUND_PARAM_VOLUME, clamped)
    }

    fun setEffectEnabled(enabled: Boolean) {
        dlog(TAG, "setEffectEnabled($enabled)")
        checkStatus(super.setEnabled(enabled))
    }

    fun setIntParam(param: Int, value: Int) {
        dlog(TAG, "setIntParam(param=$param, value=$value)")
        checkStatus(setParameter(param, value))
    }

    fun setBooleanParam(param: Int, enabled: Boolean) {
        setIntParam(param, if (enabled) 1 else 0)
    }

    private fun getIntParam(param: Int): Int {
        val buf = ByteArray(4)
        checkStatus(getParameter(param, buf))
        return ((buf[3].toInt() and 0xff) shl 24) or
            ((buf[2].toInt() and 0xff) shl 16) or
            ((buf[1].toInt() and 0xff) shl 8) or
            (buf[0].toInt() and 0xff)
    }

    companion object {
        private const val TAG = "MiSoundAudioEffect"
    }
}
