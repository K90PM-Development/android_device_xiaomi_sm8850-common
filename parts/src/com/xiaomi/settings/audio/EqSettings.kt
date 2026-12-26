/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.audio

import android.content.ContentResolver
import android.os.UserHandle
import android.provider.Settings
import org.json.JSONObject

/**
 * Settings.System access for the earpiece EQ, from the settings UI side.
 *
 * Mirrors the XiaomiMiSound app's EqSettings: the built-in speaker profile
 * lives in flat `misound_eq_*` keys, while every external output gets its own
 * profile inside the `misound_eq_profiles` JSON blob, keyed by the route
 * identity. [RouteProfilesUi] decides which one [active] returns.
 */
internal class EqSettings(
    private val resolver: ContentResolver,
    val profileId: String = "",
) {

    private val isGlobal = profileId.isEmpty()

    // ---- built-in (global) keys ----

    private fun getBool(key: String, default: Boolean) =
        Settings.System.getIntForUser(
            resolver, key, if (default) 1 else 0, UserHandle.USER_CURRENT,
        ) == 1

    private fun getFloat(key: String, default: Float) =
        Settings.System.getFloatForUser(resolver, key, default, UserHandle.USER_CURRENT)

    private fun getInt(key: String, default: Int) =
        Settings.System.getIntForUser(resolver, key, default, UserHandle.USER_CURRENT)

    // ---- profile (JSON blob) access ----

    private fun profileKey(key: String): String = when (key) {
        KEY_ENABLED -> "enabled"
        KEY_APPLY_EAR -> "apply_ear"
        KEY_APPLY_BOTTOM -> "apply_bottom"
        KEY_PREAMP -> "preamp"
        KEY_BAND_COUNT -> "band_count"
        KEY_PREAMP_BOTTOM -> "b_preamp"
        KEY_BAND_COUNT_BOTTOM -> "b_band_count"
        else -> key
    }

    private fun prefBool(key: String, default: Boolean) =
        RouteProfilesUi.prefInt(resolver, profileId, profileKey(key), if (default) 1 else 0) == 1

    private fun prefFloat(key: String, default: Float) =
        RouteProfilesUi.prefFloat(resolver, profileId, profileKey(key), default)

    private fun prefInt(key: String, default: Int) =
        RouteProfilesUi.prefInt(resolver, profileId, profileKey(key), default)

    private fun prefString(key: String): String? =
        RouteProfilesUi.prefString(resolver, profileId, profileKey(key))

    private fun putPrefString(key: String, value: String) {
        RouteProfilesUi.putPrefString(resolver, profileId, profileKey(key), value)
    }

    private fun putBool(key: String, value: Boolean) {
        if (isGlobal) {
            Settings.System.putIntForUser(
                resolver, key, if (value) 1 else 0, UserHandle.USER_CURRENT,
            )
        } else {
            RouteProfilesUi.putPrefInt(resolver, profileId, profileKey(key), if (value) 1 else 0)
        }
    }

    var enabled: Boolean
        get() = if (isGlobal) getBool(KEY_ENABLED, false) else prefBool(KEY_ENABLED, false)
        set(v) = putBool(KEY_ENABLED, v)

    var applyEarpiece: Boolean
        get() = if (isGlobal) getBool(KEY_APPLY_EAR, true) else prefBool(KEY_APPLY_EAR, true)
        set(v) = putBool(KEY_APPLY_EAR, v)

    var applyBottom: Boolean
        get() = if (isGlobal) getBool(KEY_APPLY_BOTTOM, true) else prefBool(KEY_APPLY_BOTTOM, true)
        set(v) = putBool(KEY_APPLY_BOTTOM, v)

    var applyBack: Boolean
        get() = isGlobal && getBool(KEY_APPLY_BACK, false)
        set(v) {
            if (isGlobal) putBool(KEY_APPLY_BACK, v)
        }

    fun autoRotate(): Boolean = isGlobal && getBool(KEY_AUTO_ROTATE, true)

    fun autoSuspend(): Boolean = getBool(KEY_AUTO_SUSPEND, true)

    private fun preampKey(spk: Int): String = when (spk) {
        0 -> KEY_PREAMP
        1 -> KEY_PREAMP_BOTTOM
        else -> KEY_PREAMP_BACK
    }

    private fun bandCountKey(spk: Int): String = when (spk) {
        0 -> KEY_BAND_COUNT
        1 -> KEY_BAND_COUNT_BOTTOM
        else -> KEY_BAND_COUNT_BACK
    }

    private fun gainsGlobalKey(spk: Int, count: Int): String = when (spk) {
        0 -> "misound_eq_gains_$count"
        1 -> "misound_eq_gains_bottom_$count"
        else -> "misound_eq_gains_back_$count"
    }

    fun preampOf(spk: Int): Float = (if (isGlobal) {
        getFloat(preampKey(spk), 0f)
    } else {
        prefFloat(preampKey(spk), 0f)
    }).takeIf { it.isFinite() }?.coerceIn(EqBands.PRE_MIN_DB, EqBands.PRE_MAX_DB) ?: 0f

    fun bandCountOf(spk: Int): Int = (if (isGlobal) {
        getInt(bandCountKey(spk), EqBands.DEFAULT_COUNT)
    } else {
        prefInt(bandCountKey(spk), EqBands.DEFAULT_COUNT)
    }).coerceIn(EqBands.MIN_COUNT, EqBands.MAX_COUNT)

    fun gainsOf(spk: Int): FloatArray {
        val n = bandCountOf(spk)
        val key = if (spk == 0) "gains_$n" else "b_gains_$n"
        val raw = if (isGlobal) {
            Settings.System.getStringForUser(
                resolver,
                gainsGlobalKey(spk, n),
                UserHandle.USER_CURRENT,
            )
        } else {
            prefString(key)
        }
        val parsed = raw?.split(",")?.mapNotNull { it.toFloatOrNull() }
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
        val text = gains.take(n).joinToString(",")
        if (isGlobal) {
            val user = UserHandle.USER_CURRENT
            Settings.System.putStringForUser(resolver, gainsGlobalKey(spk, n), text, user)
            Settings.System.putFloatForUser(resolver, preampKey(spk), preamp, user)
            Settings.System.putIntForUser(resolver, bandCountKey(spk), n, user)
        } else {
            val gKey = if (spk == 0) "gains_$n" else "b_gains_$n"
            RouteProfilesUi.putPrefs(
                resolver,
                profileId,
                mapOf(
                    gKey to text,
                    profileKey(preampKey(spk)) to preamp.toDouble(),
                    profileKey(bandCountKey(spk)) to n,
                ),
            )
        }
    }

    companion object {
        private const val KEY_ENABLED = "misound_eq_enabled"
        private const val KEY_APPLY_EAR = "misound_eq_apply_ear"
        private const val KEY_APPLY_BOTTOM = "misound_eq_apply_bottom"
        private const val KEY_APPLY_BACK = "misound_eq_apply_back"
        private const val KEY_AUTO_ROTATE = "misound_eq_auto_rotate"
        private const val KEY_AUTO_SUSPEND = "misound_eq_auto_suspend"
        private const val KEY_PREAMP = "misound_eq_preamp"
        private const val KEY_BAND_COUNT = "misound_eq_band_count"
        private const val KEY_PREAMP_BOTTOM = "misound_eq_preamp_bottom"
        private const val KEY_BAND_COUNT_BOTTOM = "misound_eq_band_count_bottom"
        private const val KEY_PREAMP_BACK = "misound_eq_preamp_back"
        private const val KEY_BAND_COUNT_BACK = "misound_eq_band_count_back"

        /** Settings for the output that is currently routed. */
        fun active(resolver: ContentResolver) =
            EqSettings(resolver, RouteProfilesUi.currentId(resolver))
    }
}

/**
 * Read side of the per-output profile store, for the settings UI.
 *
 * The blob is written by the controller in the XiaomiMiSound app; this app
 * only ever reads the route state and rewrites a single profile when the user
 * edits it from the settings page.
 */
internal object RouteProfilesUi {

    const val KEY_PROFILES = "misound_eq_profiles"
    const val KEY_ROUTE_ACTIVE = "misound_eq_route_active"
    const val KEY_ROUTE_EXTERNAL = "misound_eq_route_external"
    const val KEY_ROUTE_KNOWN = "misound_eq_route_known"
    const val KEY_ROUTE_NAME = "misound_eq_route_name"
    const val KEY_ROUTE_WEAK = "misound_eq_route_weak"

    private val ID_PATTERN = Regex("[0-9a-f]{64}")

    fun currentId(resolver: ContentResolver): String =
        Settings.System.getStringForUser(resolver, KEY_ROUTE_ACTIVE, UserHandle.USER_CURRENT)
            .orEmpty()
            .takeIf { ID_PATTERN.matches(it) }
            .orEmpty()

    fun isExternal(resolver: ContentResolver): Boolean =
        Settings.System.getIntForUser(
            resolver, KEY_ROUTE_EXTERNAL, 0, UserHandle.USER_CURRENT,
        ) == 1

    fun isKnown(resolver: ContentResolver): Boolean =
        Settings.System.getIntForUser(
            resolver, KEY_ROUTE_KNOWN, 1, UserHandle.USER_CURRENT,
        ) == 1

    fun isWeak(resolver: ContentResolver): Boolean =
        Settings.System.getIntForUser(
            resolver, KEY_ROUTE_WEAK, 0, UserHandle.USER_CURRENT,
        ) == 1

    fun activeName(resolver: ContentResolver): String =
        Settings.System.getStringForUser(resolver, KEY_ROUTE_NAME, UserHandle.USER_CURRENT)
            .orEmpty()

    fun readStore(resolver: ContentResolver): JSONObject = try {
        JSONObject(
            Settings.System.getStringForUser(resolver, KEY_PROFILES, UserHandle.USER_CURRENT)
                ?: "{}",
        )
    } catch (t: Throwable) {
        JSONObject()
    }

    private fun writeStore(resolver: ContentResolver, store: JSONObject) {
        Settings.System.putStringForUser(
            resolver, KEY_PROFILES, store.toString(), UserHandle.USER_CURRENT,
        )
    }


    private fun prefs(resolver: ContentResolver, id: String): JSONObject =
        readStore(resolver).optJSONObject(id)?.optJSONObject("prefs") ?: JSONObject()

    fun prefInt(resolver: ContentResolver, id: String, key: String, def: Int): Int =
        prefs(resolver, id).optInt(key, def)

    fun prefFloat(resolver: ContentResolver, id: String, key: String, def: Float): Float =
        prefs(resolver, id).optDouble(key, def.toDouble()).toFloat()

    fun prefString(resolver: ContentResolver, id: String, key: String): String? =
        prefs(resolver, id).takeIf { it.has(key) }?.optString(key)

    private fun put(resolver: ContentResolver, id: String, key: String, value: Any) {
        putPrefs(resolver, id, mapOf(key to value))
    }

    fun putPrefs(resolver: ContentResolver, id: String, updates: Map<String, Any>) {
        val store = readStore(resolver)
        val entry = store.optJSONObject(id) ?: JSONObject().apply {
            val name = activeName(resolver)
            if (name.isNotEmpty()) put("name", name)
        }
        val values = entry.optJSONObject("prefs") ?: JSONObject()
        for ((k, v) in updates) {
            values.put(k, v)
        }
        entry.put("prefs", values)
        store.put(id, entry)
        writeStore(resolver, store)
    }

    fun putPrefInt(resolver: ContentResolver, id: String, key: String, value: Int) =
        put(resolver, id, key, value)

    fun putPrefFloat(resolver: ContentResolver, id: String, key: String, value: Float) =
        put(resolver, id, key, value.toDouble())

    fun putPrefString(resolver: ContentResolver, id: String, key: String, value: String) =
        put(resolver, id, key, value)

    /** Drops a saved profile; the device is recreated flat and disabled next time. */
    fun forget(resolver: ContentResolver, id: String) {
        val store = readStore(resolver)
        if (!store.has(id)) return
        store.remove(id)
        writeStore(resolver, store)
    }
}
