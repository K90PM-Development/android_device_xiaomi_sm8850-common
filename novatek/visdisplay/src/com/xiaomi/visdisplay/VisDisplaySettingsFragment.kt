/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.visdisplay

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat

class VisDisplaySettingsFragment : VisDisplayPreferenceFragment() {

    private lateinit var store: VisDisplayStore
    private val hal = VisDisplayHalClient()

    private lateinit var statusPref: Preference
    private lateinit var togglePref: SwitchPreferenceCompat
    private lateinit var quickPresetPref: ListPreference
    private lateinit var gexModePref: ListPreference
    private lateinit var lutModePref: ListPreference
    private lateinit var autoSwitchPref: SwitchPreferenceCompat
    private lateinit var appsPref: Preference
    private lateinit var defaultGamePref: ListPreference
    private lateinit var defaultVideoPref: ListPreference
    private lateinit var resetPref: Preference

    private val mainHandler = Handler(Looper.getMainLooper())
    private val refreshTask = Runnable { if (isAdded) refresh() }
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (VisDisplayStore.isUiRelevantKey(key)) {
            mainHandler.removeCallbacks(refreshTask)
            mainHandler.post(refreshTask)
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_visdisplay, rootKey)
        store = VisDisplayStore(requireContext())

        statusPref = findPreference("visdisplay_status")!!
        togglePref = findPreference("visdisplay_toggle")!!
        quickPresetPref = findPreference("visdisplay_quick_preset")!!
        gexModePref = findPreference("visdisplay_gex_mode")!!
        lutModePref = findPreference("visdisplay_lut_mode")!!
        autoSwitchPref = findPreference("visdisplay_auto_switch")!!
        appsPref = findPreference("visdisplay_apps")!!
        defaultGamePref = findPreference("visdisplay_default_game")!!
        defaultVideoPref = findPreference("visdisplay_default_video")!!
        resetPref = findPreference("visdisplay_reset")!!

        togglePref.setOnPreferenceChangeListener { _, value ->
            val enabled = value as? Boolean ?: return@setOnPreferenceChangeListener false
            val target = if (enabled) store.quickPreset else VisDisplayPreset.OFF
            VisDisplayService.sendAction(
                requireContext(),
                VisDisplayService.ACTION_APPLY_MANUAL,
                target.key,
            )
            true
        }

        quickPresetPref.setOnPreferenceChangeListener { _, value ->
            val key = value as? String ?: return@setOnPreferenceChangeListener false
            val preset = VisDisplayPreset.fromKey(key)
            if (preset == VisDisplayPreset.OFF) return@setOnPreferenceChangeListener false
            store.quickPreset = preset
            if (store.activePreset != VisDisplayPreset.OFF && store.manualOverrideActive) {
                VisDisplayService.sendAction(
                    requireContext(),
                    VisDisplayService.ACTION_APPLY_MANUAL,
                    preset.key,
                )
            }
            true
        }

        gexModePref.setOnPreferenceChangeListener { _, value ->
            val mode = (value as? String)?.toIntOrNull() ?: return@setOnPreferenceChangeListener false
            store.gexMode = mode
            true
        }

        lutModePref.setOnPreferenceChangeListener { _, value ->
            val mode = (value as? String)?.toIntOrNull() ?: return@setOnPreferenceChangeListener false
            store.lutMode = mode
            true
        }

        autoSwitchPref.setOnPreferenceChangeListener { _, value ->
            val enabled = value as? Boolean ?: return@setOnPreferenceChangeListener false
            store.autoSwitchEnabled = enabled
            true
        }

        appsPref.setOnPreferenceClickListener {
            startActivity(Intent(requireContext(), VisDisplayAppsActivity::class.java))
            true
        }

        defaultGamePref.setOnPreferenceChangeListener { _, value ->
            val key = value as? String ?: return@setOnPreferenceChangeListener false
            store.defaultGamePreset = VisDisplayPreset.fromKey(key)
            true
        }

        defaultVideoPref.setOnPreferenceChangeListener { _, value ->
            val key = value as? String ?: return@setOnPreferenceChangeListener false
            store.defaultVideoPreset = VisDisplayPreset.fromKey(key)
            true
        }

        resetPref.setOnPreferenceClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.visdisplay_reset_title)
                .setMessage(R.string.visdisplay_reset_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.visdisplay_reset_action) { _, _ ->
                    DownscaleController.clearPackages(store.getScaledPackages())
                    store.reset()
                    VisDisplayService.sendAction(
                        requireContext(),
                        VisDisplayService.ACTION_APPLY_MANUAL,
                        VisDisplayPreset.OFF.key,
                    )
                }
                .show()
            true
        }

        refresh()
    }

    override fun onStart() {
        super.onStart()
        store.registerListener(prefListener)
        VisDisplayService.start(requireContext())
        refresh()
    }

    override fun onStop() {
        store.unregisterListener(prefListener)
        mainHandler.removeCallbacks(refreshTask)
        super.onStop()
    }

    private fun refresh() {
        val available = hal.isAvailable()
        val active = store.activePreset
        val error = store.lastError

        statusPref.summary = when {
            !available -> getString(R.string.visdisplay_status_unavailable)
            !error.isNullOrEmpty() -> getString(R.string.visdisplay_status_error, error)
            active == VisDisplayPreset.OFF -> getString(R.string.visdisplay_status_off)
            else -> getString(
                R.string.visdisplay_status_active,
                getString(active.labelRes),
                store.activeUsecaseId,
            )
        }

        togglePref.isEnabled = available
        togglePref.isChecked = available && active != VisDisplayPreset.OFF

        quickPresetPref.isEnabled = available
        quickPresetPref.value = store.quickPreset.key
        quickPresetPref.summary = quickPresetPref.entry

        gexModePref.isEnabled = available
        gexModePref.value = store.gexMode.toString()
        gexModePref.summary = gexModePref.entry

        lutModePref.isEnabled = available
        lutModePref.value = store.lutMode.toString()
        lutModePref.summary = lutModePref.entry

        val autoEnabled = store.autoSwitchEnabled
        autoSwitchPref.isChecked = autoEnabled
        appsPref.isEnabled = autoEnabled
        val configuredCount = store.getConfiguredAppCount()
        appsPref.summary = if (configuredCount == 0) {
            getString(R.string.visdisplay_apps_summary_none)
        } else {
            getString(R.string.visdisplay_apps_summary_count, configuredCount)
        }

        defaultGamePref.isEnabled = autoEnabled
        defaultGamePref.value = store.defaultGamePreset.key
        defaultGamePref.summary = defaultGamePref.entry

        defaultVideoPref.isEnabled = autoEnabled
        defaultVideoPref.value = store.defaultVideoPreset.key
        defaultVideoPref.summary = defaultVideoPref.entry
    }
}
