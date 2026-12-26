/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.esim

import android.content.Context
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.telephony.UiccSlotMapping
import android.util.Log

/**
 * Switches the physical SIM slot that is shared between a SIM tray and the embedded SIM.
 *
 * The modem reports a slot that supports both types through the radio config HAL; the framework
 * changes its active type when a slot mapping carries a new SIM type.
 */
class EsimSlotController(context: Context) {

    private val telephonyManager = context.getSystemService(TelephonyManager::class.java)
    private val subscriptionManager = context.getSystemService(SubscriptionManager::class.java)

    /** Physical index of the slot that can be switched to the eSIM, or -1 if there is none. */
    fun getSwitchableSlot(): Int {
        return try {
            val slots = telephonyManager?.uiccSlotsInfo ?: return -1
            slots.indexOfFirst { slot ->
                slot != null &&
                    slot.supportedSimTypes.contains(TelephonyManager.SIM_TYPE_PHYSICAL) &&
                    slot.supportedSimTypes.contains(TelephonyManager.SIM_TYPE_EMBEDDED)
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "SIM slot information unavailable", e)
            -1
        }
    }

    fun isEsimEnabled(): Boolean {
        return try {
            val slots = telephonyManager?.uiccSlotsInfo ?: return false
            val slot = slots.firstOrNull { s ->
                s != null &&
                    s.supportedSimTypes.contains(TelephonyManager.SIM_TYPE_PHYSICAL) &&
                    s.supportedSimTypes.contains(TelephonyManager.SIM_TYPE_EMBEDDED)
            } ?: return false
            slot.simType == TelephonyManager.SIM_TYPE_EMBEDDED
        } catch (e: RuntimeException) {
            Log.w(TAG, "SIM slot state unavailable", e)
            false
        }
    }

    fun hasActiveEsimProfile(): Boolean = try {
        val manager = subscriptionManager ?: return true
        manager.activeSubscriptionInfoList.orEmpty().any { it.isEmbedded }
    } catch (e: RuntimeException) {
        Log.w(TAG, "Active subscriptions unavailable", e)
        true
    }

    /** Blocking: call off the main thread. Returns true when the modem accepted the change. */
    fun setEsimEnabled(enabled: Boolean): Boolean {
        return try {
            if (!enabled && hasActiveEsimProfile()) return false
            val target = getSwitchableSlot()
            if (target < 0) return false
            val manager = telephonyManager ?: return false
            val currentMapping = manager.simSlotMapping
            if (currentMapping.none { it.physicalSlotIndex == target }) return false
            val mapping =
                currentMapping.map { current ->
                    val physical = current.physicalSlotIndex
                    val simType =
                        if (physical == target) {
                            if (enabled) TelephonyManager.SIM_TYPE_EMBEDDED
                            else TelephonyManager.SIM_TYPE_PHYSICAL
                        } else {
                            current.simType
                        }
                    UiccSlotMapping(
                        current.portIndex,
                        physical,
                        current.logicalSlotIndex,
                        simType,
                    )
                }
            manager.setSimSlotMapping(mapping)
            true
        } catch (e: RuntimeException) {
            Log.e(TAG, "Failed to switch SIM slot to ${if (enabled) "eSIM" else "SIM"}", e)
            false
        }
    }

    companion object {
        private const val TAG = "EsimSlotController"
    }
}
