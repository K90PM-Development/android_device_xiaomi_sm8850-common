/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.visdisplay

import android.content.ContentResolver
import android.content.Context
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.util.Log
import android.view.Display
import kotlin.math.abs

/** Saves and restores display refresh-rate overrides needed by D2 optical-flow MEMC. */
class RefreshRateController(
    context: Context,
    private val store: VisDisplayStore,
) {
    private val cr: ContentResolver = context.contentResolver
    private val displayManager: DisplayManager? = context.getSystemService(DisplayManager::class.java)

    fun lockRefreshRate(targetHz: Float) {
        if (!store.rrLockActive) {
            val minRr = Settings.System.getString(cr, KEY_MIN_RR)
            val peakRr = Settings.System.getString(cr, KEY_PEAK_RR)
            store.saveRefreshRateBackup(minRr, peakRr)
            Log.i(TAG, "Saved refresh rate backup: min=$minRr peak=$peakRr")
        }
        Settings.System.putFloat(cr, KEY_MIN_RR, targetHz)
        Settings.System.putFloat(cr, KEY_PEAK_RR, targetHz)
        waitForRefreshRate(targetHz)
    }

    fun restoreIfLocked() {
        if (!store.rrLockActive) return
        val savedMin = store.readSavedMinRr() ?: DEFAULT_MIN_RR
        val savedPeak = store.readSavedPeakRr()
        Settings.System.putString(cr, KEY_MIN_RR, savedMin)
        Settings.System.putString(cr, KEY_PEAK_RR, savedPeak)
        store.rrLockActive = false
        Log.i(TAG, "Restored refresh rate: min=$savedMin peak=$savedPeak")
    }

    private fun waitForRefreshRate(targetHz: Float) {
        val dm = displayManager ?: return
        val deadline = System.currentTimeMillis() + SETTLE_TIMEOUT_MS
        while (System.currentTimeMillis() <= deadline) {
            val currentHz = dm.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: return
            if (abs(currentHz - targetHz) <= TOLERANCE_HZ) {
                return
            }
            try {
                Thread.sleep(SETTLE_POLL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
        val actualHz = dm.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate
        Log.w(TAG, "Timed out waiting for ${targetHz}Hz (current=${actualHz}Hz)")
    }

    companion object {
        private const val TAG = "VisDisplayRR"
        private const val KEY_MIN_RR = "min_refresh_rate"
        private const val KEY_PEAK_RR = "peak_refresh_rate"
        private const val DEFAULT_MIN_RR = "0.0"
        private const val SETTLE_TIMEOUT_MS = 400L
        private const val SETTLE_POLL_MS = 25L
        private const val TOLERANCE_HZ = 2.0f
    }
}
