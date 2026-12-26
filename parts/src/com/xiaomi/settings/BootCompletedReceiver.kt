/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import java.util.concurrent.Executors
import com.xiaomi.settings.battery.BypassChargingUtils
import com.xiaomi.settings.battery.ChargingThermalUtils
import com.xiaomi.settings.esim.EsimSettingsActivity
import com.xiaomi.settings.esim.EsimSlotController
import com.xiaomi.settings.touch.TouchReportRateService

class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (DEBUG) Log.d(TAG, "Received boot completed intent: ${intent.action}")
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> onBootCompleted(context)
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> onLockedBootCompleted(context)
        }
    }

    private fun onBootCompleted(context: Context) {
        val pending = goAsync()
        val appContext = context.applicationContext
        val executor = Executors.newSingleThreadExecutor()
        executor.execute {
            try {
                val hasEuicc =
                    appContext.packageManager.hasSystemFeature(
                        PackageManager.FEATURE_TELEPHONY_EUICC
                    ) &&
                        (appContext.resources
                            .getIntArray(com.android.internal.R.array.non_removable_euicc_slots)
                            .isNotEmpty() || EsimSlotController(appContext).getSwitchableSlot() >= 0)
                Log.i(TAG, "eSIM supported: $hasEuicc")
                setComponentEnabled(appContext, EsimSettingsActivity::class.java.name, hasEuicc)
            } finally {
                pending.finish()
                executor.shutdown()
            }
        }
    }

    private fun setComponentEnabled(context: Context, component: String, enabled: Boolean) {
        val name = ComponentName(context, component)
        val pm = context.packageManager
        val newState =
            if (enabled) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
        if (pm.getComponentEnabledSetting(name) != newState) {
            pm.setComponentEnabledSetting(name, newState, PackageManager.DONT_KILL_APP)
        }
    }

    private fun onLockedBootCompleted(context: Context) {
        // Touch
        TouchReportRateService.startService(context)
        // Charging thermal cutoff
        ChargingThermalUtils.restore(context)
        // Clear any stale bypass charging vote on boot
        BypassChargingUtils.disableIfActive("boot")
    }

    companion object {
        private const val TAG = "BootReceiver"
        private val DEBUG = Log.isLoggable(TAG, Log.DEBUG)
    }
}
