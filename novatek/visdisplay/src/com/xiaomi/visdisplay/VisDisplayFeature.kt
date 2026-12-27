/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.visdisplay

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemProperties
import android.os.UserHandle

/** Gates VisDisplay UI, QS tile, and controller service on DualDPU hardware support. */
object VisDisplayFeature {
    private const val PROP_DUALDPU_SUPPORT = "ro.vendor.display.dualDPU.support"

    fun isSupported(): Boolean {
        if (UserHandle.myUserId() != 0) return false
        val value = SystemProperties.get(PROP_DUALDPU_SUPPORT, "").trim().lowercase()
        return value.isNotEmpty() && value !in FALSE_VALUES
    }

    private val FALSE_VALUES = setOf("0", "false", "no", "off", "n")

    fun configure(context: Context) {
        val state = if (isSupported()) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        val pm = context.packageManager
        for (cls in listOf(
            VisDisplaySettingsActivity::class.java,
            VisDisplayTileService::class.java,
        )) {
            val component = ComponentName(context, cls)
            if (pm.getComponentEnabledSetting(component) != state) {
                pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            }
        }
    }
}
