/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.visdisplay

import android.app.ActivityManager
import android.content.ContentResolver
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.UserHandle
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
    private var lockedTargetHz: Float? = null
    private var lockedUserId: Int? = null

    fun lockRefreshRate(targetHz: Float) {
        val userId = lockedUserId ?: runCatching { ActivityManager.getCurrentUser() }
            .getOrDefault(UserHandle.USER_CURRENT)
        if (!store.rrLockActive) {
            val minRr = Settings.System.getStringForUser(cr, KEY_MIN_RR, userId)
            val peakRr = Settings.System.getStringForUser(cr, KEY_PEAK_RR, userId)
            store.saveRefreshRateBackup(minRr, peakRr)
            Log.i(TAG, "Saved refresh rate backup (user=$userId): min=$minRr peak=$peakRr")
        }
        lockedUserId = userId
        lockedTargetHz = targetHz
        Settings.System.putFloatForUser(cr, KEY_MIN_RR, targetHz, userId)
        Settings.System.putFloatForUser(cr, KEY_PEAK_RR, targetHz, userId)
        waitForRefreshRate(targetHz)
    }

    fun restoreIfLocked() {
        if (!store.rrLockActive) return
        val userId = lockedUserId ?: UserHandle.USER_CURRENT
        val savedMin = store.readSavedMinRr()
        val savedPeak = store.readSavedPeakRr()
        val locked = lockedTargetHz
        val currentMin = Settings.System.getStringForUser(cr, KEY_MIN_RR, userId)
        val currentPeak = Settings.System.getStringForUser(cr, KEY_PEAK_RR, userId)
        if (locked == null || matchesHz(currentMin, locked)) {
            Settings.System.putStringForUser(cr, KEY_MIN_RR, savedMin, userId)
        }
        if (locked == null || matchesHz(currentPeak, locked)) {
            Settings.System.putStringForUser(cr, KEY_PEAK_RR, savedPeak, userId)
        }
        lockedTargetHz = null
        lockedUserId = null
        store.rrLockActive = false
        Log.i(TAG, "Restored refresh rate (user=$userId): min=$savedMin peak=$savedPeak")
    }

    private fun matchesHz(raw: String?, targetHz: Float): Boolean {
        val parsed = raw?.toFloatOrNull() ?: return false
        return abs(parsed - targetHz) <= 0.1f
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
        private const val SETTLE_TIMEOUT_MS = 400L
        private const val SETTLE_POLL_MS = 25L
        private const val TOLERANCE_HZ = 2.0f
    }
}
