/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.battery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.xiaomi.settings.R

class BypassChargingTileService : TileService() {

    private var receiverRegistered = false
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            updateTile()
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        if (!receiverRegistered) {
            registerReceiver(
                batteryReceiver,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                Context.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }
        if (!BypassChargingUtils.isChargerConnected(this)) {
            BypassChargingUtils.disableIfActive(this, "charger disconnected")
        }
        updateTile()
    }

    override fun onStopListening() {
        if (receiverRegistered) {
            unregisterReceiver(batteryReceiver)
            receiverRegistered = false
        }
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (!BypassChargingUtils.isSupported()) {
            renderTile(Tile.STATE_UNAVAILABLE, R.string.bypass_charging_unavailable)
            return
        }

        if (BypassChargingUtils.isBypassEnabled(this)) {
            BypassChargingUtils.setBypassEnabled(this, false)
            updateTile()
            return
        }

        if (!BypassChargingUtils.isChargerConnected(this)) {
            renderTile(Tile.STATE_UNAVAILABLE, R.string.bypass_charging_plug_in)
            return
        }

        val batteryLevel = BypassChargingUtils.getBatteryLevel(this)
        if (batteryLevel in 0 until BypassChargingUtils.MIN_BATTERY_LEVEL) {
            renderTile(Tile.STATE_UNAVAILABLE, R.string.bypass_charging_low_battery)
            return
        }

        BypassChargingUtils.setBypassEnabled(this, true)
        updateTile()
    }

    private fun updateTile() {
        if (!BypassChargingUtils.isSupported()) {
            renderTile(Tile.STATE_UNAVAILABLE, R.string.bypass_charging_unavailable)
            return
        }

        val batteryLevel = BypassChargingUtils.getBatteryLevel(this)
        if (BypassChargingUtils.isBypassEnabled(this)) {
            if (batteryLevel in 0 until BypassChargingUtils.MIN_BATTERY_LEVEL) {
                BypassChargingUtils.disableIfActive(this, "battery level $batteryLevel% < ${BypassChargingUtils.MIN_BATTERY_LEVEL}%")
                renderTile(Tile.STATE_UNAVAILABLE, R.string.bypass_charging_low_battery)
                return
            }
            renderTile(Tile.STATE_ACTIVE, R.string.bypass_charging_on)
            return
        }

        if (!BypassChargingUtils.isChargerConnected(this)) {
            renderTile(Tile.STATE_UNAVAILABLE, R.string.bypass_charging_plug_in)
            return
        }

        if (batteryLevel in 0 until BypassChargingUtils.MIN_BATTERY_LEVEL) {
            renderTile(Tile.STATE_UNAVAILABLE, R.string.bypass_charging_low_battery)
            return
        }

        renderTile(Tile.STATE_INACTIVE, R.string.bypass_charging_off)
    }

    private fun renderTile(state: Int, subtitleRes: Int) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.bypass_charging_tile_label)
        tile.state = state
        tile.subtitle = getString(subtitleRes)
        tile.updateTile()
    }
}
