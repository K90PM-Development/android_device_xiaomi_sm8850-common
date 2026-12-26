/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.touch

import android.os.IBinder
import android.os.ServiceManager
import android.util.Log
import vendor.xiaomi.hw.touchfeature.ITouchFeature

object TouchFeatureWrapper {

    private const val TAG = "TouchFeatureWrapper"
    private val DEBUG = Log.isLoggable(TAG, Log.DEBUG)

    @Volatile private var touchFeature: ITouchFeature? = null

    private val deathRecipient =
        IBinder.DeathRecipient {
            if (DEBUG) Log.d(TAG, "serviceDied")
            touchFeature = null
        }

    private fun getTouchFeature(): ITouchFeature? {
        touchFeature?.let { return it }
        val fqName = "${ITouchFeature.DESCRIPTOR}/default"
        val candidate =
            runCatching {
                val binder = ServiceManager.checkService(fqName) ?: return null
                ITouchFeature.Stub.asInterface(android.os.Binder.allowBlocking(binder)).apply {
                    asBinder().linkToDeath(deathRecipient, 0)
                }
            }
            .onFailure { e -> Log.e(TAG, "getTouchFeature failed!", e) }
            .getOrNull() ?: return null
        synchronized(this) {
            touchFeature?.let { return it }
            touchFeature = candidate
            return candidate
        }
    }

    fun isServiceAvailable(): Boolean =
        ServiceManager.isDeclared("${ITouchFeature.DESCRIPTOR}/default")

    fun setModeValue(type: Int, mode: Int, value: Int) {
        val tf =
            getTouchFeature()
                ?: run {
                    Log.e(TAG, "touchFeature is null!")
                    return
                }
        if (DEBUG) Log.d(TAG, "setModeValue: type=$type, mode=$mode, value=$value")
        runCatching { tf.setModeValue(type, mode, value) }
            .onFailure { e -> Log.e(TAG, "setModeValue failed!", e) }
    }
}
