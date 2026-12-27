/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.battery

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.service.quicksettings.TileService
import android.util.Log
import java.io.File
import java.io.IOException

object BypassChargingUtils {
    private const val TAG = "BypassChargingUtils"
    private const val PREFS_NAME = "bypass_charging"
    private const val KEY_ENABLED = "enabled"
    private const val VOTER_CLIENT = "bypass"
    private const val CMD_BYPASS_ON = "$VOTER_CLIENT all 0"
    private const val CMD_BYPASS_OFF = "$VOTER_CLIENT all 1"

    const val MIN_BATTERY_LEVEL = 10

    private val PRIMARY_NODE = File("/sys/class/xm_power/charger/charge_interface/charge_enable")
    private val FALLBACK_NODE = File("/sys/devices/platform/soc/soc:mca_charge_interface/charge_enable")
    private val EFFECTIVE_CLIENT_REGEX = Regex("""eff_client:\S+\s+(-?\d+)""")

    @Volatile private var batteryMonitor: BroadcastReceiver? = null
    @Volatile private var batteryMonitorContext: Context? = null

    private fun resolveNode(): File =
        if (PRIMARY_NODE.exists()) PRIMARY_NODE else FALLBACK_NODE

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isSupported(): Boolean {
        val node = resolveNode()
        return node.exists() && node.canWrite()
    }

    /*
     * The MCA voter reports the *last* client that voted as the effective
     * client, not the client that decided the result (see mca_vote_and() and
     * mca_vote_or() in mca_voter.c).  The sysfs readback therefore cannot tell
     * us whether our own "bypass" vote is still active, so keep the state here
     * and only use the node for writes.
     */
    fun isBypassEnabled(context: Context): Boolean {
        if (!prefs(context).getBoolean(KEY_ENABLED, false)) return false

        // Our vote is 0, so charging can only be reported as enabled on every
        // charger type if the vote is gone (e.g. after a reboot).
        val results = readEffectiveResults()
        if (results.isNotEmpty() && results.all { it == 1 }) {
            prefs(context).edit().putBoolean(KEY_ENABLED, false).apply()
            return false
        }
        return true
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

    fun setBypassEnabled(context: Context, enabled: Boolean): Boolean {
        if (!writeVote(enabled)) return false
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) {
            startBatteryMonitor(context)
        } else {
            stopBatteryMonitor()
        }
        return true
    }

    fun disableIfActive(context: Context, reason: String) {
        if (!isBypassEnabled(context)) {
            stopBatteryMonitor()
            return
        }
        Log.i(TAG, "Disabling bypass charging ($reason)")
        reset(context)
    }

    fun reset(context: Context) {
        stopBatteryMonitor()
        prefs(context).edit().putBoolean(KEY_ENABLED, false).apply()
        if (isSupported()) {
            writeVote(false)
        }
    }

    @Synchronized
    private fun startBatteryMonitor(context: Context) {
        if (batteryMonitor != null) return
        val appContext = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level < 0 || scale <= 0) return
                val percent = (level * 100) / scale
                if (percent in 0 until MIN_BATTERY_LEVEL) {
                    disableIfActive(appContext, "battery level $percent% < $MIN_BATTERY_LEVEL%")
                    TileService.requestListeningState(
                        appContext,
                        ComponentName(appContext, BypassChargingTileService::class.java),
                    )
                }
            }
        }
        appContext.registerReceiver(
            receiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            Context.RECEIVER_NOT_EXPORTED,
        )
        batteryMonitor = receiver
        batteryMonitorContext = appContext
    }

    @Synchronized
    private fun stopBatteryMonitor() {
        val receiver = batteryMonitor ?: return
        val appContext = batteryMonitorContext
        batteryMonitor = null
        batteryMonitorContext = null
        if (appContext != null) {
            runCatching { appContext.unregisterReceiver(receiver) }
        }
    }

    private fun writeVote(enabled: Boolean): Boolean {
        val node = resolveNode()
        if (!node.exists() || !node.canWrite()) {
            Log.w(TAG, "Sysfs node $node is not writable")
            return false
        }
        val command = if (enabled) CMD_BYPASS_ON else CMD_BYPASS_OFF
        return try {
            node.writeText(command)
            Log.i(TAG, "Bypass charging ${if (enabled) "enabled" else "disabled"} ($command)")
            true
        } catch (e: IOException) {
            Log.e(TAG, "Failed to write '$command' to $node", e)
            false
        }
    }

    private fun readEffectiveResults(): List<Int> {
        val node = resolveNode()
        if (!node.exists() || !node.canRead()) return emptyList()
        return try {
            EFFECTIVE_CLIENT_REGEX.findAll(node.readText())
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .toList()
        } catch (e: IOException) {
            Log.e(TAG, "Failed to read $node", e)
            emptyList()
        }
    }
}
