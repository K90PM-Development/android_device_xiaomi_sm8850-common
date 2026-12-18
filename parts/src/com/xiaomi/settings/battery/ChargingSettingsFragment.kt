/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.battery

import android.os.Bundle
import androidx.preference.ListPreference
import androidx.preference.Preference
import com.android.settingslib.widget.SettingsBasePreferenceFragment
import com.xiaomi.settings.R

class ChargingSettingsFragment :
    SettingsBasePreferenceFragment(), Preference.OnPreferenceChangeListener {

    private val cutoffPref by lazy {
        findPreference<ListPreference>(ChargingThermalUtils.SETTING_KEY)!!
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_charging, rootKey)

        val current = ChargingThermalUtils.getCutoff(requireContext())
        cutoffPref.value = current.toString()
        cutoffPref.isEnabled = ChargingThermalUtils.isSupported()
        cutoffPref.onPreferenceChangeListener = this
    }

    override fun onPreferenceChange(preference: Preference, newValue: Any?): Boolean {
        if (preference == cutoffPref) {
            val tempC = (newValue as? String)?.toIntOrNull() ?: return false
            return ChargingThermalUtils.setCutoff(requireContext(), tempC)
        }
        return true
    }
}
