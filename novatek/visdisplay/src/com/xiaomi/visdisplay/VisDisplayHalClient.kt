/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.visdisplay

import android.os.Parcel
import android.os.RemoteException
import android.os.ServiceManager
import android.os.SystemProperties
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger

/** Binder client for IVisdisplaysrv and property handshake with d2_qservice_ctl. */
class VisDisplayHalClient {
    private val seq = AtomicInteger((System.currentTimeMillis() and 0xFFFFF).toInt())

    fun isAvailable(): Boolean = ServiceManager.checkService(SERVICE_NAME) != null

    fun invokeStr(command: String): Int? {
        val binder = ServiceManager.checkService(SERVICE_NAME) ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeString(command)
            if (!binder.transact(TRANSACTION_INVOKE_STR, data, reply, 0)) {
                Log.w(TAG, "transact(invoke_str) returned false for $command")
                return null
            }
            reply.readException()
            reply.readInt()
        } catch (e: RemoteException) {
            Log.e(TAG, "IVisdisplaysrv transact failed for $command", e)
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun queryUsecaseId(): Int? = invokeStr(CMD_QUERY_USECASE)

    fun setDualDpu(enable: Boolean, timeoutMs: Long = DEFAULT_ACK_TIMEOUT_MS): Boolean {
        val token = "${if (enable) 1 else 0}:${seq.incrementAndGet()}"
        try {
            SystemProperties.set(PROP_DUALDPU_REQ, token)
        } catch (e: RuntimeException) {
            Log.e(TAG, "Failed to set $PROP_DUALDPU_REQ=$token", e)
            return false
        }

        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() <= deadline) {
            val ack = SystemProperties.get(PROP_DUALDPU_ACK, "")
            if (ack == token) {
                return true
            }
            if (ack == "err:$token") {
                Log.e(TAG, "d2_qservice_ctl reported error for $token")
                return false
            }
            try {
                Thread.sleep(POLL_INTERVAL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        Log.e(TAG, "Timed out waiting for $PROP_DUALDPU_ACK=$token")
        return false
    }

    companion object {
        private const val TAG = "VisDisplayHal"
        private const val DESCRIPTOR = "vendor.novatek.hardware.visdisplaysrv.IVisdisplaysrv"
        private const val SERVICE_NAME = "$DESCRIPTOR/default"
        private const val TRANSACTION_INVOKE_STR = 6
        private const val CMD_QUERY_USECASE = "InvokeID:30"

        private const val PROP_DUALDPU_REQ = "system_ext.novatek.dualdpu.state"
        private const val PROP_DUALDPU_ACK = "vendor.novatek.dualdpu.ack"
        private const val DEFAULT_ACK_TIMEOUT_MS = 1500L
        private const val POLL_INTERVAL_MS = 15L
    }
}
