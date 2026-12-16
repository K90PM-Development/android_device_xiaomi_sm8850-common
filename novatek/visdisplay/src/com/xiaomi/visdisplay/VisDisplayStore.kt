/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.visdisplay

import android.content.Context
import android.content.SharedPreferences

/** Device-protected settings and runtime state for Novatek D2 VisDisplay. */
class VisDisplayStore(context: Context) {
    private val preferences = context.createDeviceProtectedStorageContext()
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var quickPreset: VisDisplayPreset
        get() = VisDisplayPreset.fromKey(
            preferences.getString(KEY_QUICK_PRESET, VisDisplayPreset.GAME_FULL_60.key)
        ).takeIf { it != VisDisplayPreset.OFF } ?: VisDisplayPreset.GAME_FULL_60
        set(value) {
            val sanitized = if (value == VisDisplayPreset.OFF) {
                VisDisplayPreset.GAME_FULL_60
            } else {
                value
            }
            preferences.edit().putString(KEY_QUICK_PRESET, sanitized.key).apply()
        }

    var autoSwitchEnabled: Boolean
        get() = preferences.getBoolean(KEY_AUTO_SWITCH, true)
        set(value) {
            preferences.edit().putBoolean(KEY_AUTO_SWITCH, value).apply()
        }

    var defaultGamePreset: VisDisplayPreset
        get() = VisDisplayPreset.fromKey(
            preferences.getString(KEY_DEFAULT_GAME, VisDisplayPreset.OFF.key)
        )
        set(value) {
            preferences.edit().putString(KEY_DEFAULT_GAME, value.key).apply()
        }

    var defaultVideoPreset: VisDisplayPreset
        get() = VisDisplayPreset.fromKey(
            preferences.getString(KEY_DEFAULT_VIDEO, VisDisplayPreset.OFF.key)
        )
        set(value) {
            preferences.edit().putString(KEY_DEFAULT_VIDEO, value.key).apply()
        }

    var gexMode: Int
        get() = preferences.getInt(KEY_GEX_MODE, DEFAULT_GEX_MODE).coerceIn(0, 9)
        set(value) {
            preferences.edit().putInt(KEY_GEX_MODE, value.coerceIn(0, 9)).apply()
        }

    var lutMode: Int
        get() = preferences.getInt(KEY_LUT_MODE, DEFAULT_LUT_MODE).coerceIn(0, 6)
        set(value) {
            preferences.edit().putInt(KEY_LUT_MODE, value.coerceIn(0, 6)).apply()
        }

    // Runtime state populated by VisDisplayService.
    val activePreset: VisDisplayPreset
        get() = VisDisplayPreset.fromKey(preferences.getString(KEY_ACTIVE_PRESET, VisDisplayPreset.OFF.key))

    val activeUsecaseId: Int
        get() = preferences.getInt(KEY_ACTIVE_USECASE, -1)

    val lastError: String?
        get() = preferences.getString(KEY_LAST_ERROR, null)

    val manualOverrideActive: Boolean
        get() = preferences.getBoolean(KEY_MANUAL_OVERRIDE, false)

    fun updateRuntime(
        preset: VisDisplayPreset,
        usecaseId: Int,
        manualOverride: Boolean,
        error: String?,
    ) {
        val editor = preferences.edit()
        if (activePreset != preset) editor.putString(KEY_ACTIVE_PRESET, preset.key)
        if (activeUsecaseId != usecaseId) editor.putInt(KEY_ACTIVE_USECASE, usecaseId)
        if (manualOverrideActive != manualOverride) editor.putBoolean(KEY_MANUAL_OVERRIDE, manualOverride)
        if (lastError != error) editor.putString(KEY_LAST_ERROR, error)
        editor.apply()
    }

    // Persistent refresh rate backup across crashes/reboots.
    var rrLockActive: Boolean
        get() = preferences.getBoolean(KEY_RR_LOCK_ACTIVE, false)
        set(value) {
            preferences.edit().putBoolean(KEY_RR_LOCK_ACTIVE, value).apply()
        }

    fun saveRefreshRateBackup(minRr: String?, peakRr: String?) {
        preferences.edit()
            .putString(KEY_SAVED_MIN_RR, minRr ?: UNSET_SENTINEL)
            .putString(KEY_SAVED_PEAK_RR, peakRr ?: UNSET_SENTINEL)
            .putBoolean(KEY_RR_LOCK_ACTIVE, true)
            .apply()
    }

    fun readSavedMinRr(): String? =
        preferences.getString(KEY_SAVED_MIN_RR, UNSET_SENTINEL).takeIf { it != UNSET_SENTINEL }

    fun readSavedPeakRr(): String? =
        preferences.getString(KEY_SAVED_PEAK_RR, UNSET_SENTINEL).takeIf { it != UNSET_SENTINEL }

    fun getAppPresetKey(packageName: String): String? =
        preferences.getString(APP_PREFIX + packageName, null)

    fun setAppPresetKey(packageName: String, presetKey: String?) {
        val editor = preferences.edit()
        val key = APP_PREFIX + packageName
        if (presetKey.isNullOrEmpty() || presetKey == APP_RULE_AUTO) {
            editor.remove(key)
        } else {
            editor.putString(key, presetKey)
        }
        editor.apply()
    }

    fun getAppGexMode(packageName: String): Int? {
        val key = APP_GEX_PREFIX + packageName
        if (!preferences.contains(key)) return null
        return preferences.getInt(key, -1).takeIf { it in 0..9 }
    }

    fun setAppGexMode(packageName: String, mode: Int?) {
        val editor = preferences.edit()
        val key = APP_GEX_PREFIX + packageName
        if (mode == null || mode !in 0..9) {
            editor.remove(key)
        } else {
            editor.putInt(key, mode)
        }
        editor.apply()
    }

    fun getAppScalePercent(packageName: String): Int =
        preferences.getInt(APP_SCALE_PREFIX + packageName, 0)

    fun setAppScalePercent(packageName: String, percent: Int) {
        val editor = preferences.edit()
        val key = APP_SCALE_PREFIX + packageName
        if (percent <= 0 || percent >= 100) {
            editor.remove(key)
        } else {
            editor.putInt(key, percent)
        }
        editor.apply()
    }

    fun getScaledPackages(): Set<String> =
        preferences.all.keys
            .filter { it.startsWith(APP_SCALE_PREFIX) }
            .mapTo(mutableSetOf()) { it.removePrefix(APP_SCALE_PREFIX) }

    fun isAppConfigured(packageName: String): Boolean =
        getAppPresetKey(packageName) != null ||
            getAppGexMode(packageName) != null ||
            getAppScalePercent(packageName) > 0

    fun getConfiguredAppCount(): Int {
        val pkgs = mutableSetOf<String>()
        for ((k, v) in preferences.all) {
            when {
                k.startsWith(APP_PREFIX) && v is String -> pkgs.add(k.removePrefix(APP_PREFIX))
                k.startsWith(APP_GEX_PREFIX) && v is Int -> pkgs.add(k.removePrefix(APP_GEX_PREFIX))
                k.startsWith(APP_SCALE_PREFIX) && v is Int -> pkgs.add(k.removePrefix(APP_SCALE_PREFIX))
            }
        }
        return pkgs.size
    }

    fun reset() {
        val editor = preferences.edit()
        for (k in preferences.all.keys) {
            if (isAppKey(k)) editor.remove(k)
        }
        editor.putString(KEY_QUICK_PRESET, VisDisplayPreset.GAME_FULL_60.key)
            .putBoolean(KEY_AUTO_SWITCH, true)
            .putString(KEY_DEFAULT_GAME, VisDisplayPreset.OFF.key)
            .putString(KEY_DEFAULT_VIDEO, VisDisplayPreset.OFF.key)
            .putInt(KEY_GEX_MODE, DEFAULT_GEX_MODE)
            .putInt(KEY_LUT_MODE, DEFAULT_LUT_MODE)
            .apply()
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        preferences.registerOnSharedPreferenceChangeListener(listener)

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        preferences.unregisterOnSharedPreferenceChangeListener(listener)

    companion object {
        private const val PREFS_NAME = "visdisplay_prefs"
        private const val DEFAULT_GEX_MODE = 1
        private const val DEFAULT_LUT_MODE = 2

        const val KEY_QUICK_PRESET = "quick_preset"
        const val KEY_AUTO_SWITCH = "auto_switch"
        const val KEY_DEFAULT_GAME = "default_game"
        const val KEY_DEFAULT_VIDEO = "default_video"
        const val KEY_GEX_MODE = "gex_mode"
        const val KEY_LUT_MODE = "lut_mode"

        private const val KEY_ACTIVE_PRESET = "active_preset"
        private const val KEY_ACTIVE_USECASE = "active_usecase"
        private const val KEY_LAST_ERROR = "last_error"
        private const val KEY_MANUAL_OVERRIDE = "manual_override"

        private const val KEY_RR_LOCK_ACTIVE = "rr_lock_active"
        private const val KEY_SAVED_MIN_RR = "saved_min_rr"
        private const val KEY_SAVED_PEAK_RR = "saved_peak_rr"
        private const val UNSET_SENTINEL = "__UNSET__"

        const val APP_PREFIX = "app_"
        const val APP_GEX_PREFIX = "gex_app_"
        const val APP_SCALE_PREFIX = "scale_app_"
        const val APP_RULE_AUTO = "auto"

        private val CONFIG_KEYS = setOf(
            KEY_QUICK_PRESET,
            KEY_AUTO_SWITCH,
            KEY_DEFAULT_GAME,
            KEY_DEFAULT_VIDEO,
            KEY_GEX_MODE,
            KEY_LUT_MODE,
        )

        private val UI_KEYS = CONFIG_KEYS + setOf(
            KEY_ACTIVE_PRESET,
            KEY_ACTIVE_USECASE,
            KEY_LAST_ERROR,
            KEY_MANUAL_OVERRIDE,
        )

        private fun isAppKey(key: String?): Boolean =
            key != null && (key.startsWith(APP_PREFIX) ||
                key.startsWith(APP_GEX_PREFIX) ||
                key.startsWith(APP_SCALE_PREFIX))

        fun isConfigKey(key: String?): Boolean =
            key != null && (key in CONFIG_KEYS || isAppKey(key))

        fun isUiRelevantKey(key: String?): Boolean =
            key != null && (key in UI_KEYS || isAppKey(key))
    }
}
