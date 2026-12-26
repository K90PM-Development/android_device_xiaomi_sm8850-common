/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.battery

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.TileService

class BypassChargingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_POWER_DISCONNECTED -> {
                BypassChargingUtils.disableIfActive(context, "charger disconnected")
            }
            Intent.ACTION_BATTERY_LOW -> {
                BypassChargingUtils.disableIfActive(context, "battery low")
            }
            Intent.ACTION_POWER_CONNECTED -> Unit
            else -> return
        }
        TileService.requestListeningState(
            context,
            ComponentName(context, BypassChargingTileService::class.java),
        )
    }
}
