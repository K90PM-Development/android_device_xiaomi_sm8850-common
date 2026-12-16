/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.visdisplay

import android.app.compat.PackageOverride
import android.content.Context
import android.os.RemoteException
import android.os.ServiceManager
import android.util.Log
import com.android.internal.compat.CompatibilityOverrideConfig
import com.android.internal.compat.CompatibilityOverridesToRemoveConfig
import com.android.internal.compat.IPlatformCompat

/** Applies per-app render downscaling via AOSP PlatformCompat DOWNSCALED overrides. */
object DownscaleController {

    private const val TAG = "VisDisplayScale"
    private const val CHANGE_DOWNSCALED = 168419799L

    private val SCALE_CHANGE_IDS: Map<Int, Long> = mapOf(
        90 to 182811243L,
        85 to 189969734L,
        80 to 176926753L,
        75 to 189969779L,
        70 to 176926829L,
        65 to 189969744L,
        60 to 176926771L,
        55 to 189970036L,
        50 to 176926741L,
        45 to 189969782L,
        40 to 189970038L,
        35 to 189969749L,
        30 to 189970040L,
    )

    private val ALL_CHANGE_IDS: Set<Long> = setOf(CHANGE_DOWNSCALED) + SCALE_CHANGE_IDS.values

    fun applyScale(packageName: String, percent: Int): Boolean {
        val compat = IPlatformCompat.Stub.asInterface(
            ServiceManager.getService(Context.PLATFORM_COMPAT_SERVICE)
        )
        if (compat == null) {
            Log.e(TAG, "platform_compat service unavailable")
            return false
        }

        return try {
            if (percent <= 0 || percent >= 100 || percent !in SCALE_CHANGE_IDS) {
                compat.removeOverridesOnReleaseBuilds(
                    CompatibilityOverridesToRemoveConfig(ALL_CHANGE_IDS),
                    packageName,
                )
                Log.i(TAG, "Cleared downscale override for $packageName")
            } else {
                val overrides = HashMap<Long, PackageOverride>(SCALE_CHANGE_IDS.size + 1)
                overrides[CHANGE_DOWNSCALED] = PackageOverride.Builder().setEnabled(true).build()
                for ((pct, id) in SCALE_CHANGE_IDS) {
                    overrides[id] = PackageOverride.Builder().setEnabled(pct == percent).build()
                }
                compat.putOverridesOnReleaseBuilds(
                    CompatibilityOverrideConfig(overrides),
                    packageName,
                )
                Log.i(TAG, "Applied ${percent}% downscale override for $packageName")
            }
            true
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to update downscale for $packageName", e)
            false
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission denied updating downscale for $packageName", e)
            false
        }
    }

    fun clearPackages(packages: Iterable<String>) {
        for (pkg in packages) {
            applyScale(pkg, 0)
        }
    }
}
