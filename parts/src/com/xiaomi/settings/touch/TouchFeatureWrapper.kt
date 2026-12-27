/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.touch

import android.os.DeadObjectException
import android.os.IBinder
import android.os.RemoteException
import android.os.ServiceManager
import android.util.Log
import vendor.xiaomi.hw.touchfeature.ITouchFeature

object TouchFeatureWrapper {

    private const val TAG = "TouchFeatureWrapper"
    private val DEBUG = Log.isLoggable(TAG, Log.DEBUG)

    @Volatile private var touchFeature: ITouchFeature? = null
    @Volatile private var deathRecipient: IBinder.DeathRecipient? = null

    private fun getTouchFeature(): ITouchFeature? {
        touchFeature?.let {
            if (it.asBinder().isBinderAlive) return it
        }
        synchronized(this) {
            touchFeature?.let {
                if (it.asBinder().isBinderAlive) return it
                unlinkQuietly(it.asBinder(), deathRecipient)
                touchFeature = null
                deathRecipient = null
            }
            val fqName = "${ITouchFeature.DESCRIPTOR}/default"
            val candidate =
                runCatching {
                    val binder = ServiceManager.checkService(fqName) ?: return null
                    if (!binder.isBinderAlive) return null
                    ITouchFeature.Stub.asInterface(android.os.Binder.allowBlocking(binder))
                }
                .onFailure { e -> Log.e(TAG, "getTouchFeature failed!", e) }
                .getOrNull() ?: return null
            val recipient =
                IBinder.DeathRecipient {
                    if (DEBUG) Log.d(TAG, "serviceDied")
                    synchronized(this@TouchFeatureWrapper) {
                        if (touchFeature === candidate) {
                            touchFeature = null
                            deathRecipient = null
                        }
                    }
                }
            val linked =
                runCatching {
                    candidate.asBinder().linkToDeath(recipient, 0)
                    true
                }
                .onFailure { e -> Log.e(TAG, "linkToDeath failed!", e) }
                .getOrDefault(false)
            if (!linked || !candidate.asBinder().isBinderAlive) {
                unlinkQuietly(candidate.asBinder(), recipient)
                return null
            }
            touchFeature = candidate
            deathRecipient = recipient
            return candidate
        }
    }

    private fun clearIfSame(expected: ITouchFeature) {
        synchronized(this) {
            if (touchFeature === expected) {
                unlinkQuietly(expected.asBinder(), deathRecipient)
                touchFeature = null
                deathRecipient = null
            }
        }
    }

    private fun unlinkQuietly(binder: IBinder, recipient: IBinder.DeathRecipient?) {
        if (recipient == null) return
        runCatching { binder.unlinkToDeath(recipient, 0) }
    }

    fun isServiceAvailable(): Boolean =
        ServiceManager.isDeclared("${ITouchFeature.DESCRIPTOR}/default")

    fun setModeValue(type: Int, mode: Int, value: Int): Boolean {
        val tf =
            getTouchFeature()
                ?: run {
                    Log.e(TAG, "touchFeature is null!")
                    return false
                }
        if (DEBUG) Log.d(TAG, "setModeValue: type=$type, mode=$mode, value=$value")
        return runCatching {
            tf.setModeValue(type, mode, value)
            true
        }
        .onFailure { e ->
            Log.e(TAG, "setModeValue failed!", e)
            if (e is DeadObjectException || e is RemoteException) {
                clearIfSame(tf)
            }
        }
        .getOrDefault(false)
    }
}
