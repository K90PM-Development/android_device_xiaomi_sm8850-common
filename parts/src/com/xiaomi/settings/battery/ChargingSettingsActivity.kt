/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.battery

import android.os.Bundle
import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity
import com.android.settingslib.collapsingtoolbar.R as SettingsLibR
import com.xiaomi.settings.R

class ChargingSettingsActivity : CollapsingToolbarBaseActivity() {

    companion object {
        private const val TAG = "ChargingSettingsActivity"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.charging_temp_cutoff_title)
        if (savedInstanceState == null) {
            supportFragmentManager
                .beginTransaction()
                .replace(SettingsLibR.id.content_frame, ChargingSettingsFragment(), TAG)
                .commit()
        }
    }
}
