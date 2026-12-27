/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.thermalscene

import android.app.ActivityTaskManager
import android.app.Service
import android.app.TaskStackListener
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.RemoteException
import android.os.UserHandle
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.IOException

class ThermalSceneService : Service() {

    private val thread = HandlerThread(TAG).apply { start() }
    private val handler = Handler(thread.looper)

    private lateinit var audio: AudioManager
    private lateinit var power: PowerManager

    private var topPackage: String? = null
    private var screenOn = true
    private var charging = false
    private var audioMode = AudioManager.MODE_NORMAL
    private var lastScene: Scene? = null
    private val sceneCache = mutableMapOf<String, Scene>()
    private var cameraPackages: Set<String>? = null
    private var registered = false

    private val taskListener = object : TaskStackListener() {
        override fun onTaskStackChanged() {
            handler.post {
                topPackage = queryTopPackage()
                scheduleApply()
            }
        }
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> screenOn = true
                Intent.ACTION_SCREEN_OFF -> screenOn = false
                Intent.ACTION_POWER_CONNECTED -> charging = true
                Intent.ACTION_POWER_DISCONNECTED -> charging = false
            }
            scheduleApply(0L)
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            sceneCache.clear()
            cameraPackages = null
            scheduleApply()
        }
    }

    private val userUnlockedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            sceneCache.clear()
            cameraPackages = null
            scheduleApply(0L)
        }
    }

    private val modeListener = AudioManager.OnModeChangedListener { mode ->
        handler.post {
            audioMode = mode
            scheduleApply(0L)
        }
    }

    private val applyRunnable = Runnable { apply() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        audio = getSystemService(AudioManager::class.java)
        power = getSystemService(PowerManager::class.java)
        handler.post { register() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        handler.post {
            lastScene = null
            scheduleApply(0L)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.post { unregister() }
        thread.quitSafely()
        super.onDestroy()
    }

    private fun register() {
        if (registered) return
        screenOn = power.isInteractive
        charging = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)?.let { it != 0 } ?: false
        audioMode = audio.mode
        topPackage = queryTopPackage()

        val stateFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        registerReceiver(stateReceiver, stateFilter, null, handler, RECEIVER_NOT_EXPORTED)

        val packageFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        registerReceiver(packageReceiver, packageFilter, null, handler, RECEIVER_NOT_EXPORTED)
        registerReceiver(
            userUnlockedReceiver,
            IntentFilter(Intent.ACTION_USER_UNLOCKED),
            null,
            handler,
            RECEIVER_NOT_EXPORTED,
        )

        audio.addOnModeChangedListener({ it.run() }, modeListener)
        try {
            ActivityTaskManager.getService().registerTaskStackListener(taskListener)
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to register task stack listener", e)
        }
        registered = true
        Log.i(TAG, "Started: top=$topPackage screenOn=$screenOn charging=$charging mode=$audioMode")
        scheduleApply(0L)
    }

    private fun unregister() {
        if (!registered) return
        registered = false
        handler.removeCallbacks(applyRunnable)
        unregisterReceiver(stateReceiver)
        unregisterReceiver(packageReceiver)
        unregisterReceiver(userUnlockedReceiver)
        audio.removeOnModeChangedListener(modeListener)
        try {
            ActivityTaskManager.getService().unregisterTaskStackListener(taskListener)
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to unregister task stack listener", e)
        }
    }

    private fun scheduleApply(delayMs: Long = APP_DEBOUNCE_MS) {
        handler.removeCallbacks(applyRunnable)
        handler.postDelayed(applyRunnable, delayMs)
    }

    private fun apply() {
        val scene = pickScene()
        if (scene == lastScene) return
        if (writeScene(scene)) {
            Log.i(TAG, "Scene ${lastScene ?: "?"} -> $scene (top=$topPackage screenOn=$screenOn " +
                "charging=$charging mode=$audioMode)")
            lastScene = scene
        }
    }

    private fun pickScene(): Scene {
        when (audioMode) {
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_CALL_SCREENING,
            AudioManager.MODE_CALL_REDIRECT -> return Scene.PHONE
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_COMMUNICATION_REDIRECT -> return Scene.VIDEOCHAT
        }
        if (!screenOn) return if (charging && !isBypassChargingActive()) Scene.CHARGE else Scene.NORMAL
        val pkg = topPackage ?: return Scene.NORMAL
        return sceneCache.getOrPut(pkg) { sceneForPackage(pkg) }
    }

    private fun sceneForPackage(pkg: String): Scene {
        if (pkg in cameras()) return Scene.CAMERA
        val info = try {
            packageManager.getApplicationInfo(pkg, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            return Scene.NORMAL
        }
        @Suppress("DEPRECATION")
        if (info.flags and ApplicationInfo.FLAG_IS_GAME != 0) return Scene.MGAME
        return when (info.category) {
            ApplicationInfo.CATEGORY_GAME -> Scene.MGAME
            ApplicationInfo.CATEGORY_VIDEO -> Scene.VIDEO
            ApplicationInfo.CATEGORY_MAPS -> Scene.NAVIGATION
            else -> Scene.NORMAL
        }
    }

    private fun cameras(): Set<String> = cameraPackages ?: buildSet {
        for (action in listOf(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA,
                MediaStore.INTENT_ACTION_VIDEO_CAMERA)) {
            packageManager.queryIntentActivities(Intent(action), PackageManager.MATCH_ALL)
                .mapTo(this) { it.activityInfo.packageName }
        }
    }.also { cameraPackages = it }

    private fun queryTopPackage(): String? = try {
        ActivityTaskManager.getService().focusedRootTaskInfo?.topActivity?.packageName
    } catch (e: RemoteException) {
        Log.e(TAG, "Failed to query focused task", e)
        null
    }

    private fun writeScene(scene: Scene): Boolean {
        val value = scene.config.toString()
        return try {
            if (SCONFIG.readText().trim() != value) SCONFIG.writeText(value)
            true
        } catch (e: IOException) {
            Log.e(TAG, "Failed to write $SCONFIG=$value", e)
            false
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission denied writing $SCONFIG=$value", e)
            false
        }
    }

    private fun isBypassChargingActive(): Boolean = try {
        val node = if (BYPASS_PRIMARY.exists()) BYPASS_PRIMARY else BYPASS_FALLBACK
        if (!node.exists() || !node.canRead()) {
            false
        } else {
            val results = EFFECTIVE_CLIENT_REGEX.findAll(node.readText())
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .toList()
            results.isNotEmpty() && results.all { it == 0 }
        }
    } catch (e: IOException) {
        false
    } catch (e: SecurityException) {
        false
    }

    companion object {
        private const val TAG = "ThermalScene"
        private const val APP_DEBOUNCE_MS = 1000L
        private val EFFECTIVE_CLIENT_REGEX = Regex("""eff_client:\S+\s+(-?\d+)""")
        private val SCONFIG = File("/sys/devices/virtual/thermal/thermal_message/sconfig")
        private val BYPASS_PRIMARY = File("/sys/class/xm_power/charger/charge_interface/charge_enable")
        private val BYPASS_FALLBACK = File("/sys/devices/platform/soc/soc:mca_charge_interface/charge_enable")

        fun start(context: Context) {
            context.startServiceAsUser(Intent(context, ThermalSceneService::class.java),
                UserHandle.SYSTEM)
        }
    }
}
