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
import android.os.Handler
import android.os.Looper
import android.telephony.TelephonyManager
import android.widget.Toast
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import com.android.settingslib.widget.SettingsBasePreferenceFragment
import com.xiaomi.settings.R
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

class EsimSettingsFragment : SettingsBasePreferenceFragment(),
        Preference.OnPreferenceChangeListener {
    private lateinit var controller: EsimSlotController
    private lateinit var toggle: SwitchPreferenceCompat
    private var switching = false
    private val mainHandler = Handler(Looper.getMainLooper())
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
            Context.RECEIVER_NOT_EXPORTED,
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
        val fragRef = WeakReference(this)
        executor.execute {
            val available = controller.getSwitchableSlot() >= 0
            val enabled = available && controller.isEsimEnabled()
            mainHandler.post {
                val frag = fragRef.get() ?: return@post
                if (!frag.isAdded) return@post
                frag.toggle.isEnabled = available && !frag.switching
                frag.toggle.isChecked = enabled
                frag.toggle.setSummary(
                    if (available) R.string.esim_enable_summary
                    else R.string.esim_unavailable_summary
                )
            }
        }
    }

    override fun onPreferenceChange(preference: Preference, newValue: Any?): Boolean {
        if (switching) return false
        val enabled = newValue as? Boolean ?: return false
        switching = true
        toggle.isEnabled = false
        val appContext = requireContext().applicationContext
        val fragRef = WeakReference(this)
        executor.execute {
            if (!enabled && controller.hasActiveEsimProfile()) {
                mainHandler.post {
                    val frag = fragRef.get() ?: return@post
                    frag.switching = false
                    if (!frag.isAdded) return@post
                    frag.toggle.isEnabled = true
                    AlertDialog.Builder(frag.requireContext())
                        .setTitle(R.string.esim_in_use_title)
                        .setMessage(R.string.esim_in_use_message)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
                return@execute
            }
            val ok = controller.setEsimEnabled(enabled)
            mainHandler.post {
                val frag = fragRef.get() ?: return@post
                frag.switching = false
                if (frag.isAdded) {
                    if (ok) {
                        frag.toggle.isEnabled = true
                        frag.toggle.isChecked = enabled
                    } else {
                        Toast.makeText(appContext, R.string.esim_switch_failed, Toast.LENGTH_LONG).show()
                        frag.refresh()
                    }
                }
            }
        }
        // Reflect the modem's result rather than persisting a speculative switch state.
        return false
    }
}
