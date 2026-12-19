/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.visdisplay

import android.os.Bundle
import android.widget.Toast
import androidx.preference.ListPreference
import com.android.settingslib.widget.SettingsBasePreferenceFragment
import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity
import com.android.settingslib.collapsingtoolbar.R as SettingsLibR

class VisDisplayAppDetailActivity : CollapsingToolbarBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME)
        if (pkg.isNullOrEmpty()) {
            finish()
            return
        }
        val label = intent.getStringExtra(EXTRA_APP_LABEL).takeIf { !it.isNullOrEmpty() } ?: pkg
        title = label

        if (savedInstanceState == null) {
            val fragment = VisDisplayAppDetailFragment().apply {
                arguments = Bundle().apply {
                    putString(EXTRA_PACKAGE_NAME, pkg)
                }
            }
            supportFragmentManager.beginTransaction()
                .replace(SettingsLibR.id.content_frame, fragment)
                .commit()
        }
    }

    companion object {
        const val EXTRA_PACKAGE_NAME = "package_name"
        const val EXTRA_APP_LABEL = "app_label"
    }
}

class VisDisplayAppDetailFragment : SettingsBasePreferenceFragment() {

    private lateinit var store: VisDisplayStore
    private lateinit var packageNameArg: String

    private lateinit var presetPref: ListPreference
    private lateinit var gexPref: ListPreference
    private lateinit var scalePref: ListPreference

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_visdisplay_app, rootKey)
        store = VisDisplayStore(requireContext())
        packageNameArg = requireArguments().getString(VisDisplayAppDetailActivity.EXTRA_PACKAGE_NAME)
            ?: throw IllegalStateException("Missing package_name")

        presetPref = findPreference("app_preset")!!
        gexPref = findPreference("app_gex_mode")!!
        scalePref = findPreference("app_scale")!!

        val simpleSummary = ListPreference.SimpleSummaryProvider.getInstance()
        presetPref.summaryProvider = simpleSummary
        gexPref.summaryProvider = simpleSummary
        scalePref.summaryProvider = simpleSummary

        presetPref.setOnPreferenceChangeListener { _, value ->
            val raw = value as? String ?: return@setOnPreferenceChangeListener false
            val normalized = if (raw == VisDisplayStore.APP_RULE_AUTO) {
                VisDisplayStore.APP_RULE_AUTO
            } else {
                VisDisplayPreset.fromKey(raw).key
            }
            store.setAppPresetKey(packageNameArg, normalized)
            presetPref.value = normalized
            true
        }

        gexPref.setOnPreferenceChangeListener { _, value ->
            val mode = (value as? String)?.toIntOrNull() ?: return@setOnPreferenceChangeListener false
            store.setAppGexMode(packageNameArg, mode.takeIf { it >= 0 })
            gexPref.value = mode.toString()
            true
        }

        scalePref.setOnPreferenceChangeListener { _, value ->
            val percent = (value as? String)?.toIntOrNull()
                ?: return@setOnPreferenceChangeListener false
            val previous = store.getAppScalePercent(packageNameArg)
            if (!DownscaleController.applyScale(packageNameArg, percent)) {
                Toast.makeText(
                    requireContext(),
                    R.string.visdisplay_app_scale_failed,
                    Toast.LENGTH_SHORT,
                ).show()
                return@setOnPreferenceChangeListener false
            }
            store.setAppScalePercent(packageNameArg, percent)
            scalePref.value = percent.toString()
            if (percent != previous) {
                Toast.makeText(
                    requireContext(),
                    R.string.visdisplay_app_scale_restart_hint,
                    Toast.LENGTH_SHORT,
                ).show()
            }
            true
        }

        refresh()
    }

    private fun refresh() {
        val rawPreset = store.getAppPresetKey(packageNameArg) ?: VisDisplayStore.APP_RULE_AUTO
        val normalizedPreset = if (rawPreset == VisDisplayStore.APP_RULE_AUTO) {
            VisDisplayStore.APP_RULE_AUTO
        } else {
            VisDisplayPreset.fromKey(rawPreset).key
        }
        presetPref.value = normalizedPreset

        val gex = store.getAppGexMode(packageNameArg)
        gexPref.value = (gex ?: -1).toString()

        val scale = store.getAppScalePercent(packageNameArg)
        scalePref.value = scale.toString()
    }
}
