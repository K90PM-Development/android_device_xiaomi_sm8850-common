/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.battery

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import java.io.File
import java.io.IOException

object BypassChargingUtils {
    private const val TAG = "BypassChargingUtils"
    private const val VOTER_CLIENT = "bypass"
    private const val CMD_BYPASS_ON = "$VOTER_CLIENT all 0"
    private const val CMD_BYPASS_OFF = "$VOTER_CLIENT all 1"
    private const val ACTIVE_VOTE_MARKER = "eff_client:$VOTER_CLIENT 0"

    const val MIN_BATTERY_LEVEL = 10

    private val PRIMARY_NODE = File("/sys/class/xm_power/charger/charge_interface/charge_enable")
    private val FALLBACK_NODE = File("/sys/devices/platform/soc/soc:mca_charge_interface/charge_enable")

    private fun resolveNode(): File =
        if (PRIMARY_NODE.exists()) PRIMARY_NODE else FALLBACK_NODE

    fun isSupported(): Boolean {
        val node = resolveNode()
        return node.exists() && node.canWrite()
    }

    fun isBypassEnabled(): Boolean {
        val node = resolveNode()
        if (!node.exists() || !node.canRead()) return false
        return try {
            node.readText().lineSequence().any { line ->
                line.trim().endsWith(ACTIVE_VOTE_MARKER)
            }
        } catch (e: IOException) {
            Log.e(TAG, "Failed to read $node", e)
            false
        }
    }

    fun isChargerConnected(context: Context): Boolean {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        return plugged != 0
    }

    fun getBatteryLevel(context: Context): Int {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return -1
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return -1
        return (level * 100) / scale
    }

    fun setBypassEnabled(enabled: Boolean): Boolean {
        val node = resolveNode()
        if (!node.exists() || !node.canWrite()) {
            Log.w(TAG, "Sysfs node $node is not writable")
            return false
        }
        val command = if (enabled) CMD_BYPASS_ON else CMD_BYPASS_OFF
        return try {
            node.writeText(command)
            val actual = isBypassEnabled()
            if (actual != enabled) {
                Log.w(TAG, "Bypass state mismatch after '$command': expected=$enabled actual=$actual")
                return false
            }
            Log.i(TAG, "Bypass charging ${if (enabled) "enabled" else "disabled"} ($command)")
            true
        } catch (e: IOException) {
            Log.e(TAG, "Failed to write '$command' to $node", e)
            false
        }
    }

    fun disableIfActive(reason: String) {
        if (!isSupported()) return
        if (isBypassEnabled()) {
            Log.i(TAG, "Disabling bypass charging ($reason)")
            setBypassEnabled(false)
        }
    }
}
