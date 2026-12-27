/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.touch

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.UserHandle
import android.provider.Settings
import android.util.Log

class TouchReportRateService : Service() {

    private lateinit var handlerThread: HandlerThread
    private lateinit var handler: Handler
    private lateinit var settingObserver: ContentObserver

    private var retryCount = 0

    private val applyRunnable =
        object : Runnable {
            override fun run() {
                if (applyReportRate(this@TouchReportRateService)) {
                    retryCount = 0
                } else if (retryCount < MAX_RETRIES) {
                    retryCount++
                    handler.postDelayed(this, RETRY_DELAY_MS)
                }
            }
        }

    private val stateReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (DEBUG) Log.d(TAG, "onReceive: ${intent.action}")
                when (intent.action) {
                    Intent.ACTION_SCREEN_ON,
                    Intent.ACTION_USER_SWITCHED -> {
                        retryCount = 0
                        handler.removeCallbacks(applyRunnable)
                        applyRunnable.run()
                    }
                }
            }
        }

    override fun onCreate() {
        super.onCreate()
        if (DEBUG) Log.d(TAG, "onCreate")
        handlerThread = HandlerThread(TAG).apply { start() }
        handler = Handler(handlerThread.looper)
        settingObserver =
            object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) {
                    if (DEBUG) Log.d(TAG, "SettingObserver: onChange")
                    applyReportRate(this@TouchReportRateService)
                }
            }
        contentResolver.registerContentObserver(
            Settings.System.getUriFor(SETTING_KEY),
            false,
            settingObserver,
            UserHandle.USER_CURRENT,
        )
        registerReceiver(
            stateReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_SWITCHED)
            },
            null,
            handler,
            Context.RECEIVER_NOT_EXPORTED,
        )
        handler.post(applyRunnable)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (DEBUG) Log.d(TAG, "onStartCommand")
        return START_STICKY
    }

    override fun onDestroy() {
        if (DEBUG) Log.d(TAG, "onDestroy")
        handler.removeCallbacks(applyRunnable)
        contentResolver.unregisterContentObserver(settingObserver)
        unregisterReceiver(stateReceiver)
        handlerThread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "TouchReportRateService"
        private val DEBUG = Log.isLoggable(TAG, Log.DEBUG)

        const val SETTING_KEY = "touch_high_sampling_rate"
        private const val DEFAULT_VALUE = 0
        private const val TOUCH_ID = 0

        private const val MODE_GAME_MODE = 0
        private const val MODE_ACTIVE_MODE = 202
        private const val RETRY_DELAY_MS = 500L
        private const val MAX_RETRIES = 10

        fun isReportRateWritable(): Boolean = TouchFeatureWrapper.isServiceAvailable()

        fun applyReportRate(context: Context): Boolean {
            val value =
                Settings.System.getIntForUser(
                    context.contentResolver,
                    SETTING_KEY,
                    DEFAULT_VALUE,
                    UserHandle.USER_CURRENT,
                )
            if (DEBUG) Log.d(TAG, "applyReportRate: $value")

            return if (value == 1) {
                TouchFeatureWrapper.setModeValue(TOUCH_ID, MODE_GAME_MODE, 1) &&
                    TouchFeatureWrapper.setModeValue(TOUCH_ID, MODE_ACTIVE_MODE, 1)
            } else {
                TouchFeatureWrapper.setModeValue(TOUCH_ID, MODE_ACTIVE_MODE, 0) &&
                    TouchFeatureWrapper.setModeValue(TOUCH_ID, MODE_GAME_MODE, 0)
            }
        }

        fun startService(context: Context) {
            context.startServiceAsUser(
                Intent(context, TouchReportRateService::class.java),
                UserHandle.SYSTEM,
            )
        }
    }
}
