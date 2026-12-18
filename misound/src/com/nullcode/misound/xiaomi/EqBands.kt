/*
 * Copyright (C) 2026 The LineageOS Project
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package com.nullcode.misound.xiaomi

import kotlin.math.ln
import kotlin.math.sqrt

import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.DEFAULT_EQ_ENABLED
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_APPLY_BACK
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_APPLY_BOTTOM
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_APPLY_EAR
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_AUTO_ROTATE
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_AUTO_SUSPEND
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_BAND_COUNT
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_BAND_COUNT_BACK
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_BAND_COUNT_BOTTOM
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_ENABLED
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_GAINS_BACK_PREFIX
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_GAINS_BOTTOM_PREFIX
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_GAINS_PREFIX
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_PREAMP
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_PREAMP_BACK
import com.nullcode.misound.xiaomi.MiSoundConstants.Companion.SETTING_KEY_EQ_PREAMP_BOTTOM

/**
 * Band grid helpers for the earpiece EQ, ported from the EarpieceEQ app
 * (device/xiaomi/earpiece-eq-v0.12-source).
 *
 * The user edits N "slider" bands logarithmically spaced between 31 Hz and
 * 20 kHz; the gains are interpolated with monotone cubic (PCHIP) onto a
 * fixed internal grid of DynamicsProcessing pre-EQ bands wide enough that
 * every internal band has at least 20 Hz of bandwidth (finer bands would be
 * narrower than the FFT resolution and would silently do nothing).
 */
internal object EqBands {
    const val MIN_COUNT = 1
    const val MAX_COUNT = 32
    const val DEFAULT_COUNT = 10

    /** Gain range per band (dB). */
    const val MIN_DB = -12f
    const val MAX_DB = 12f

    /** Preamp range (dB). */
    const val PRE_MIN_DB = -12f
    const val PRE_MAX_DB = 12f

    /** Upper cutoff of each of the [n] slider bands, log-spaced 31 Hz..20 kHz. */
    fun freqs(n: Int): FloatArray {
        if (n <= 1) return floatArrayOf(20000f)
        val lo = 31.0
        val hi = 20000.0
        return FloatArray(n) { i -> (lo * Math.pow(hi / lo, i.toDouble() / (n - 1))).toFloat() }
    }

    /**
     * Fixed internal DynamicsProcessing pre-EQ grid: 40 Hz .. 20 kHz with
     * each step >= 20 Hz of bandwidth.
     */
    val GRID: FloatArray by lazy { buildGrid() }

    private fun buildGrid(): FloatArray {
        val list = ArrayList<Float>()
        var f = 40.0
        list.add(f.toFloat())
        val ratio = Math.pow(500.0, 1.0 / 39.0)
        while (true) {
            val next = Math.max(f * ratio, f + 20.0)
            if (next >= 19000.0) break
            list.add(next.toFloat())
            f = next
        }
        list.add(20000f)
        return list.toFloatArray()
    }

    /** Representative frequency (geometric band mean) of each internal band. */
    private fun gridCenters(): DoubleArray {
        val g = GRID
        return DoubleArray(g.size) { k ->
            if (k == 0) g[0].toDouble() else sqrt(g[k - 1].toDouble() * g[k].toDouble())
        }
    }

    /**
     * Interpolates the [userGains] slider values onto the internal grid with
     * monotone cubic (PCHIP) interpolation over log-frequency: smooth between
     * control points, no overshoot, edges held flat.
     */
    fun interpolate(userGains: FloatArray): FloatArray =
        interpolateToFreqs(userGains, FloatArray(GRID.size) { gridCenters()[it].toFloat() })

    /**
     * Interpolates [userGains] onto arbitrary [targetFreqs] (Hz) with monotone
     * cubic (PCHIP) interpolation over log-frequency.
     */
    fun interpolateToFreqs(userGains: FloatArray, targetFreqs: FloatArray): FloatArray {
        val n = userGains.size
        if (n <= 1) {
            val v = (if (n == 1) userGains[0] else 0f).coerceIn(MIN_DB, MAX_DB)
            return FloatArray(targetFreqs.size) { v }
        }
        val uf = freqs(n)
        val x = DoubleArray(n) { ln(uf[it].toDouble()) }
        val y = DoubleArray(n) { userGains[it].toDouble() }
        val q = DoubleArray(targetFreqs.size) { ln(targetFreqs[it].toDouble()) }
        val out = EqInterp.pchip(x, y, q)
        return FloatArray(out.size) { out[it].toFloat().coerceIn(MIN_DB, MAX_DB) }
    }
}

/** Monotone cubic Hermite interpolation (PCHIP) — no overshoot between control points. */
private object EqInterp {
    fun pchip(x: DoubleArray, y: DoubleArray, q: DoubleArray): DoubleArray {
        val n = x.size
        val h = DoubleArray(n - 1) { x[it + 1] - x[it] }
        val d = DoubleArray(n - 1) { (y[it + 1] - y[it]) / h[it] }
        val m = DoubleArray(n)
        if (n == 2) {
            m[0] = d[0]
            m[1] = d[0]
        } else {
            for (k in 1 until n - 1) {
                m[k] = if (d[k - 1] * d[k] <= 0.0) 0.0 else {
                    val w1 = 2 * h[k] + h[k - 1]
                    val w2 = h[k] + 2 * h[k - 1]
                    (w1 + w2) / (w1 / d[k - 1] + w2 / d[k])
                }
            }
            m[0] = edge(h[0], h[1], d[0], d[1])
            m[n - 1] = edge(h[n - 2], h[n - 3], d[n - 2], d[n - 3])
        }
        return DoubleArray(q.size) { j ->
            val xq = q[j]
            if (xq <= x[0]) {
                y[0]
            } else if (xq >= x[n - 1]) {
                y[n - 1]
            } else {
                var i = 0
                while (i < n - 2 && xq > x[i + 1]) i++
                val t = (xq - x[i]) / h[i]
                val t2 = t * t
                val t3 = t2 * t
                (2 * t3 - 3 * t2 + 1) * y[i] + (t3 - 2 * t2 + t) * h[i] * m[i] +
                    (-2 * t3 + 3 * t2) * y[i + 1] + (t3 - t2) * h[i] * m[i + 1]
            }
        }
    }

    private fun edge(h0: Double, h1: Double, d0: Double, d1: Double): Double {
        var m = ((2 * h0 + h1) * d0 - h0 * d1) / (h0 + h1)
        if (Math.signum(m) != Math.signum(d0)) {
            m = 0.0
        } else if (Math.signum(d0) != Math.signum(d1) && Math.abs(m) > 3 * Math.abs(d0)) {
            m = 3 * d0
        }
        return m
    }
}

/**
 * Earpiece EQ state for one output profile.
 *
 * With `profileId == ""` this is the built-in speaker profile, stored in the
 * flat `misound_eq_*` Settings.System keys so it stays reachable from
 * `adb shell settings put system ...`. With a route id it is one external
 * device's profile, stored in the [RouteProfiles] JSON blob under the same
 * preference names the standalone app uses ("enabled", "preamp",
 * "band_count", "gains_<n>", "apply_ear", "apply_bottom").
 *
 * Speaker 0 is the earpiece, speaker 1 the bottom speaker; each has its own
 * preamp, band count and gain vector.
 */
internal class EqSettings(
    private val resolver: android.content.ContentResolver,
    val profileId: String = "",
) {

    private val isGlobal = profileId.isEmpty()

    private fun getBool(key: String, default: Boolean) = if (isGlobal) {
        android.provider.Settings.System.getIntForUser(
            resolver, key, if (default) 1 else 0, android.os.UserHandle.USER_CURRENT,
        ) == 1
    } else {
        RouteProfiles.prefInt(resolver, profileId, profileKey(key), if (default) 1 else 0) == 1
    }

    private fun putBool(key: String, value: Boolean) {
        if (isGlobal) {
            android.provider.Settings.System.putIntForUser(
                resolver, key, if (value) 1 else 0, android.os.UserHandle.USER_CURRENT,
            )
        } else {
            RouteProfiles.putPrefInt(resolver, profileId, profileKey(key), if (value) 1 else 0)
        }
    }

    private fun getFloat(key: String, default: Float) = if (isGlobal) {
        android.provider.Settings.System.getFloatForUser(
            resolver, key, default, android.os.UserHandle.USER_CURRENT,
        )
    } else {
        RouteProfiles.prefFloat(resolver, profileId, profileKey(key), default)
    }

    private fun putFloat(key: String, value: Float) {
        if (isGlobal) {
            android.provider.Settings.System.putFloatForUser(
                resolver, key, value, android.os.UserHandle.USER_CURRENT,
            )
        } else {
            RouteProfiles.putPrefFloat(resolver, profileId, profileKey(key), value)
        }
    }

    private fun getInt(key: String, default: Int) = if (isGlobal) {
        android.provider.Settings.System.getIntForUser(
            resolver, key, default, android.os.UserHandle.USER_CURRENT,
        )
    } else {
        RouteProfiles.prefInt(resolver, profileId, profileKey(key), default)
    }

    private fun putInt(key: String, value: Int) {
        if (isGlobal) {
            android.provider.Settings.System.putIntForUser(
                resolver, key, value, android.os.UserHandle.USER_CURRENT,
            )
        } else {
            RouteProfiles.putPrefInt(resolver, profileId, profileKey(key), value)
        }
    }

    private fun getString(key: String): String? = if (isGlobal) {
        android.provider.Settings.System.getStringForUser(
            resolver, key, android.os.UserHandle.USER_CURRENT,
        )
    } else {
        RouteProfiles.prefString(resolver, profileId, profileKey(key))
    }

    private fun putString(key: String, value: String) {
        if (isGlobal) {
            android.provider.Settings.System.putStringForUser(
                resolver, key, value, android.os.UserHandle.USER_CURRENT,
            )
        } else {
            RouteProfiles.putPrefString(resolver, profileId, profileKey(key), value)
        }
    }

    /**
     * Maps a global Settings.System key to the short name used inside a
     * profile, matching the standalone app's preference names.
     */
    private fun profileKey(key: String): String = when (key) {
        SETTING_KEY_EQ_ENABLED -> "enabled"
        SETTING_KEY_EQ_APPLY_EAR -> "apply_ear"
        SETTING_KEY_EQ_APPLY_BOTTOM -> "apply_bottom"
        SETTING_KEY_EQ_PREAMP -> "preamp"
        SETTING_KEY_EQ_BAND_COUNT -> "band_count"
        SETTING_KEY_EQ_PREAMP_BOTTOM -> "b_preamp"
        SETTING_KEY_EQ_BAND_COUNT_BOTTOM -> "b_band_count"
        else -> when {
            key.startsWith(SETTING_KEY_EQ_GAINS_BOTTOM_PREFIX) ->
                "b_gains_" + key.removePrefix(SETTING_KEY_EQ_GAINS_BOTTOM_PREFIX)
            key.startsWith(SETTING_KEY_EQ_GAINS_PREFIX) ->
                "gains_" + key.removePrefix(SETTING_KEY_EQ_GAINS_PREFIX)
            else -> key
        }
    }

    var enabled: Boolean
        get() = getBool(
            SETTING_KEY_EQ_ENABLED,
            // External devices start with processing off: a profile written
            // for one headset must never surprise the next connection.
            if (isGlobal) DEFAULT_EQ_ENABLED == 1 else false,
        )
        set(v) = putBool(SETTING_KEY_EQ_ENABLED, v)

    /** Apply EQ to the earpiece channel (speaker 0). */
    var applyEarpiece: Boolean
        get() = getBool(SETTING_KEY_EQ_APPLY_EAR, true)
        set(v) = putBool(SETTING_KEY_EQ_APPLY_EAR, v)

    /** Apply EQ to the bottom speaker channel (speaker 1). */
    var applyBottom: Boolean
        get() = getBool(SETTING_KEY_EQ_APPLY_BOTTOM, true)
        set(v) = putBool(SETTING_KEY_EQ_APPLY_BOTTOM, v)

    /** Apply EQ to the back speaker / subwoofer (speaker 2, built-in speaker only). */
    var applyBack: Boolean
        get() = isGlobal && getBool(SETTING_KEY_EQ_APPLY_BACK, false)
        set(v) {
            if (isGlobal) putBool(SETTING_KEY_EQ_APPLY_BACK, v)
        }

    /**
     * Auto-swap L/R so the earpiece stays the earpiece in reverse orientations.
     * Rotation only makes sense for the built-in speakers; external outputs
     * are a normal stereo pair and keep a fixed L/R, so the flag is forced off
     * per-profile by [physicalChannel] rather than written here.
     */
    var autoRotate: Boolean
        get() = isGlobal && getBool(SETTING_KEY_EQ_AUTO_ROTATE, true)
        // Device-wide like [autoSuspend]: always written to the global key,
        // never into an external device's profile.
        set(v) {
            android.provider.Settings.System.putIntForUser(
                resolver, SETTING_KEY_EQ_AUTO_ROTATE, if (v) 1 else 0,
                android.os.UserHandle.USER_CURRENT,
            )
        }

    /**
     * Suspend processing while an external output is connected. Device-wide:
     * it always lives in the built-in profile, whichever profile is active,
     * matching [RouteProfiles.autoDisable].
     */
    var autoSuspend: Boolean
        get() = android.provider.Settings.System.getIntForUser(
            resolver, SETTING_KEY_EQ_AUTO_SUSPEND, 1, android.os.UserHandle.USER_CURRENT,
        ) == 1
        set(v) {
            android.provider.Settings.System.putIntForUser(
                resolver, SETTING_KEY_EQ_AUTO_SUSPEND, if (v) 1 else 0,
                android.os.UserHandle.USER_CURRENT,
            )
        }

    private fun preampKey(spk: Int): String = when (spk) {
        0 -> SETTING_KEY_EQ_PREAMP
        1 -> SETTING_KEY_EQ_PREAMP_BOTTOM
        else -> SETTING_KEY_EQ_PREAMP_BACK
    }

    private fun bandCountKey(spk: Int): String = when (spk) {
        0 -> SETTING_KEY_EQ_BAND_COUNT
        1 -> SETTING_KEY_EQ_BAND_COUNT_BOTTOM
        else -> SETTING_KEY_EQ_BAND_COUNT_BACK
    }

    private fun gainsKey(spk: Int, count: Int): String = when (spk) {
        0 -> "$SETTING_KEY_EQ_GAINS_PREFIX$count"
        1 -> "$SETTING_KEY_EQ_GAINS_BOTTOM_PREFIX$count"
        else -> "$SETTING_KEY_EQ_GAINS_BACK_PREFIX$count"
    }

    fun preampOf(spk: Int): Float =
        getFloat(preampKey(spk), 0f)
            .takeIf { it.isFinite() }?.coerceIn(EqBands.PRE_MIN_DB, EqBands.PRE_MAX_DB) ?: 0f

    fun bandCountOf(spk: Int): Int =
        getInt(bandCountKey(spk), EqBands.DEFAULT_COUNT)
            .coerceIn(EqBands.MIN_COUNT, EqBands.MAX_COUNT)

    /**
     * Gains of speaker [spk], stored as a comma-separated string under a key
     * carrying the band count (matching the standalone app's storage scheme).
     */
    fun gainsOf(spk: Int): FloatArray {
        val n = bandCountOf(spk)
        val parsed = getString(gainsKey(spk, n))?.split(",")?.mapNotNull { it.toFloatOrNull() }
        return if (parsed != null && parsed.size == n) {
            FloatArray(n) {
                parsed[it].takeIf { g -> g.isFinite() }?.coerceIn(EqBands.MIN_DB, EqBands.MAX_DB) ?: 0f
            }
        } else {
            FloatArray(n)
        }
    }

    fun setProfile(spk: Int, preamp: Float, gains: FloatArray) {
        val n = gains.size.coerceIn(EqBands.MIN_COUNT, EqBands.MAX_COUNT)
        putString(gainsKey(spk, n), gains.take(n).joinToString(","))
        putFloat(preampKey(spk), preamp)
        putInt(bandCountKey(spk), n)
    }

    /** Settings for the profile of the output currently routed to. */
    companion object {
        fun active(resolver: android.content.ContentResolver) =
            EqSettings(resolver, RouteProfiles.currentId(resolver))
    }
}
