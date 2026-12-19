/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */
package com.xiaomi.settings.esim

import androidx.appcompat.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.telephony.TelephonyManager
import android.widget.Toast
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import com.android.settingslib.widget.SettingsBasePreferenceFragment
import com.xiaomi.settings.R
import java.util.concurrent.Executors

class EsimSettingsFragment : SettingsBasePreferenceFragment(),
        Preference.OnPreferenceChangeListener {
    private lateinit var controller: EsimSlotController
    private lateinit var toggle: SwitchPreferenceCompat
    private var switching = false
    private val executor = Executors.newSingleThreadExecutor()
    private val slotStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!switching && isAdded) {
                refresh()
            }
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_esim, rootKey)
        controller = EsimSlotController(requireContext().applicationContext)
        toggle = findPreference<SwitchPreferenceCompat>("esim_enabled")!!
        toggle.isPersistent = false
        toggle.onPreferenceChangeListener = this
    }

    override fun onStart() {
        super.onStart()
        requireContext().registerReceiver(
            slotStatusReceiver,
            IntentFilter(TelephonyManager.ACTION_SIM_SLOT_STATUS_CHANGED),
            Context.RECEIVER_EXPORTED,
        )
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onStop() {
        requireContext().unregisterReceiver(slotStatusReceiver)
        super.onStop()
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    private fun refresh() {
        val available = controller.getSwitchableSlot() >= 0
        toggle.isEnabled = available && !switching
        toggle.isChecked = available && controller.isEsimEnabled()
        toggle.setSummary(if (available) R.string.esim_enable_summary
                          else R.string.esim_unavailable_summary)
    }

    override fun onPreferenceChange(preference: Preference, newValue: Any?): Boolean {
        if (switching) return false
        val enabled = newValue as? Boolean ?: return false
        if (!enabled && controller.hasActiveEsimProfile()) {
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.esim_in_use_title)
                .setMessage(R.string.esim_in_use_message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return false
        }
        switching = true
        toggle.isEnabled = false
        val appContext = requireContext().applicationContext
        val host = requireActivity()
        executor.execute {
            val ok = controller.setEsimEnabled(enabled)
            host.runOnUiThread {
                switching = false
                if (isAdded) {
                    if (ok) {
                        toggle.isEnabled = true
                        toggle.isChecked = enabled
                    } else {
                        Toast.makeText(appContext, R.string.esim_switch_failed, Toast.LENGTH_LONG).show()
                        refresh()
                    }
                }
            }
        }
        // Reflect the modem's result rather than persisting a speculative switch state.
        return false
    }
}
