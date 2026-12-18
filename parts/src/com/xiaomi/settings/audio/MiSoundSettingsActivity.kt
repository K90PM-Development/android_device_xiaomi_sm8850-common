/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.audio

import android.os.Bundle
import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity
import com.android.settingslib.collapsingtoolbar.R as SettingsLibR
import com.xiaomi.settings.R

class MiSoundSettingsActivity : CollapsingToolbarBaseActivity() {

    companion object {
        private const val TAG = "MiSoundSettingsActivity"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.misound_title)
        if (savedInstanceState == null) {
            supportFragmentManager
                .beginTransaction()
                .replace(SettingsLibR.id.content_frame, MiSoundSettingsFragment(), TAG)
                .commit()
        }
    }
}
