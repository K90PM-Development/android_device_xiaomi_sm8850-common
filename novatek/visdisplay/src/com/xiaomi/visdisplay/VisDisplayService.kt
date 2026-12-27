/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.visdisplay

import android.app.ActivityTaskManager
import android.app.KeyguardManager
import android.app.Service
import android.app.TaskStackListener
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.RemoteException
import android.os.UserHandle
import android.service.quicksettings.TileService
import android.util.Log

/** Coordinates SDM DualDPU state, 120 Hz refresh-rate locking, and IVisdisplaysrv presets. */
class VisDisplayService : Service() {

    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private lateinit var power: PowerManager
    private lateinit var keyguard: KeyguardManager
    private lateinit var store: VisDisplayStore
    private lateinit var hal: VisDisplayHalClient
    private lateinit var refreshRate: RefreshRateController

    private var registered = false
    private var screenOffForced = false
    private var topPackage: String? = null

    private var manualOverridePreset: VisDisplayPreset? = null
    private var manualOverridePackage: String? = null

    private var appliedPreset: VisDisplayPreset = VisDisplayPreset.OFF
    private var appliedGex: Int = -1
    private var appliedLut: Int = -1
    private var dualDpuActive = false

    private val reconcileRunnable = Runnable { reconcile() }

    private val taskListener = object : TaskStackListener() {
        override fun onTaskStackChanged() {
            handler.post {
                val newTop = queryTopPackage()
                if (newTop != topPackage) {
                    topPackage = newTop
                    if (manualOverridePreset != null && store.autoSwitchEnabled &&
                        manualOverridePackage != null &&
                        newTop != null && newTop != manualOverridePackage &&
                        newTop != packageName) {
                        Log.i(TAG, "Clearing manual override after leaving $manualOverridePackage -> $newTop")
                        manualOverridePreset = null
                        manualOverridePackage = null
                    }
                    scheduleReconcile(APP_DEBOUNCE_MS)
                }
            }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> screenOffForced = true
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> screenOffForced = false
            }
            scheduleReconcile(0L)
        }
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (VisDisplayStore.isConfigKey(key)) {
            handler.post { scheduleReconcile(0L) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!VisDisplayFeature.isSupported()) {
            stopSelf()
            return
        }
        thread = HandlerThread(TAG).apply { start() }
        handler = Handler(thread.looper)
        power = getSystemService(PowerManager::class.java)
        keyguard = getSystemService(KeyguardManager::class.java)
        store = VisDisplayStore(this)
        hal = VisDisplayHalClient()
        refreshRate = RefreshRateController(this, store)
        handler.post { initController() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!VisDisplayFeature.isSupported() || !::handler.isInitialized) return START_NOT_STICKY
        val action = intent?.action
        val extraPreset = intent?.getStringExtra(EXTRA_PRESET)
        handler.post {
            when (action) {
                ACTION_TOGGLE_TILE -> handleTileToggle()
                ACTION_APPLY_MANUAL -> handleApplyManual(VisDisplayPreset.fromKey(extraPreset))
                else -> scheduleReconcile(0L)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (::handler.isInitialized) {
            handler.post { cleanupController() }
            thread.quitSafely()
        }
        super.onDestroy()
    }

    private fun initController() {
        if (registered) return
        screenOffForced = false
        topPackage = queryTopPackage()

        // Recover cleanly if a previous run died while locking refresh rate or leaving D2 active.
        refreshRate.restoreIfLocked()
        val initialUc = hal.queryUsecaseId()
        if (initialUc != null && initialUc != 0) {
            Log.i(TAG, "Resetting active D2 usecase=$initialUc on startup")
            hal.invokeStr(VisDisplayPreset.OFF.buildCommand(0, 0))
            hal.setDualDpu(false)
        }
        appliedPreset = VisDisplayPreset.OFF
        dualDpuActive = false
        store.updateRuntime(VisDisplayPreset.OFF, hal.queryUsecaseId() ?: -1, false, null)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        registerReceiver(screenReceiver, filter, null, handler, RECEIVER_NOT_EXPORTED)
        store.registerListener(prefListener)
        try {
            ActivityTaskManager.getService().registerTaskStackListener(taskListener)
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to register task stack listener", e)
        }
        registered = true
        Log.i(
            TAG,
            "Initialized: top=$topPackage interactive=${power.isInteractive} keyguard=${keyguard.isKeyguardLocked}",
        )
        scheduleReconcile(0L)
    }

    private fun cleanupController() {
        if (!registered) return
        registered = false
        handler.removeCallbacks(reconcileRunnable)
        unregisterReceiver(screenReceiver)
        store.unregisterListener(prefListener)
        try {
            ActivityTaskManager.getService().unregisterTaskStackListener(taskListener)
        } catch (e: RemoteException) {
            Log.e(TAG, "Failed to unregister task stack listener", e)
        }
        if (appliedPreset != VisDisplayPreset.OFF || dualDpuActive) {
            disableD2()
        }
        refreshRate.restoreIfLocked()
    }

    private fun handleTileToggle() {
        screenOffForced = false
        topPackage = queryTopPackage()
        if (appliedPreset != VisDisplayPreset.OFF) {
            manualOverridePreset = if (store.autoSwitchEnabled && resolveAutoPreset() != VisDisplayPreset.OFF) {
                VisDisplayPreset.OFF
            } else {
                null
            }
        } else {
            manualOverridePreset = store.quickPreset
        }
        manualOverridePackage = topPackage?.takeIf { it != packageName }
        Log.i(TAG, "Tile toggle: applied=$appliedPreset -> next=$manualOverridePreset top=$topPackage")
        reconcile()
    }

    private fun handleApplyManual(preset: VisDisplayPreset) {
        screenOffForced = false
        topPackage = queryTopPackage()
        manualOverridePreset = if (preset == VisDisplayPreset.OFF &&
            (!store.autoSwitchEnabled || resolveAutoPreset() == VisDisplayPreset.OFF)) {
            null
        } else {
            preset
        }
        manualOverridePackage = topPackage?.takeIf { it != packageName }
        Log.i(TAG, "Manual apply: preset=$preset override=$manualOverridePreset top=$topPackage")
        reconcile()
    }

    private fun scheduleReconcile(delayMs: Long) {
        handler.removeCallbacks(reconcileRunnable)
        handler.postDelayed(reconcileRunnable, delayMs)
    }

    private fun isUnlockedAndInteractive(): Boolean =
        !screenOffForced && power.isInteractive && !keyguard.isKeyguardLocked

    private fun resolveTargetPreset(): VisDisplayPreset {
        if (!isUnlockedAndInteractive()) return VisDisplayPreset.OFF
        manualOverridePreset?.let { return it }
        return if (store.autoSwitchEnabled) resolveAutoPreset() else VisDisplayPreset.OFF
    }

    private fun resolveAutoPreset(): VisDisplayPreset {
        val pkg = topPackage ?: return VisDisplayPreset.OFF
        store.getAppPresetKey(pkg)?.let { rule ->
            return VisDisplayPreset.fromKey(rule)
        }
        val info = try {
            packageManager.getApplicationInfo(pkg, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return VisDisplayPreset.OFF
        }
        @Suppress("DEPRECATION")
        if (info.flags and ApplicationInfo.FLAG_IS_GAME != 0 ||
            info.category == ApplicationInfo.CATEGORY_GAME) {
            return store.defaultGamePreset
        }
        if (info.category == ApplicationInfo.CATEGORY_VIDEO) {
            return store.defaultVideoPreset
        }
        return VisDisplayPreset.OFF
    }

    private fun reconcile() {
        val unlocked = isUnlockedAndInteractive()
        if (!unlocked && manualOverridePreset != null) {
            Log.d(TAG, "Suppressed manual override while locked/non-interactive")
        }
        val target = resolveTargetPreset()
        val gex = topPackage?.let { store.getAppGexMode(it) } ?: store.gexMode
        val lut = store.lutMode
        val isManual = manualOverridePreset != null && unlocked

        val alreadyApplied = target == appliedPreset &&
            (!target.usesGameTuning || (gex == appliedGex && lut == appliedLut))
        if (alreadyApplied) {
            store.updateRuntime(appliedPreset, store.activeUsecaseId, isManual, store.lastError)
            requestTileUpdate()
            return
        }

        if (target == VisDisplayPreset.OFF) {
            disableD2()
        } else {
            enableOrSwitchD2(target, gex, lut, isManual)
        }
        requestTileUpdate()
    }

    private fun enableOrSwitchD2(
        target: VisDisplayPreset,
        gex: Int,
        lut: Int,
        isManual: Boolean,
    ) {
        if (!hal.isAvailable()) {
            Log.w(TAG, "IVisdisplaysrv unavailable, cannot apply $target")
            dualDpuActive = false
            appliedPreset = VisDisplayPreset.OFF
            appliedGex = -1
            appliedLut = -1
            refreshRate.restoreIfLocked()
            store.updateRuntime(VisDisplayPreset.OFF, -1, isManual, "HAL unavailable")
            return
        }

        val lockedHz = target.lockedRefreshRateHz
        if (lockedHz != null) {
            refreshRate.lockRefreshRate(lockedHz)
        } else {
            refreshRate.restoreIfLocked()
        }

        if (target.requiresDualDpu && !dualDpuActive) {
            if (!hal.setDualDpu(true)) {
                Log.e(TAG, "DualDPU handshake failed; aborting D2 activation to prevent snow")
                refreshRate.restoreIfLocked()
                store.updateRuntime(VisDisplayPreset.OFF, hal.queryUsecaseId() ?: -1, false, "DualDPU bridge failed")
                return
            }
            dualDpuActive = true
            try {
                Thread.sleep(DUALDPU_SETTLE_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        } else if (!target.requiresDualDpu && dualDpuActive) {
            if (!hal.setDualDpu(false)) {
                Log.w(TAG, "Failed to restore Partial Update while switching to $target")
            }
            dualDpuActive = false
        }

        val cmd = target.buildCommand(gex, lut)
        val ret = hal.invokeStr(cmd)
        val uc = if (hal.isAvailable()) hal.queryUsecaseId() ?: -1 else -1
        if (ret == null) {
            Log.e(TAG, "Failed to invoke $target ($cmd)")
            disableD2()
            val postUc = if (hal.isAvailable()) hal.queryUsecaseId() ?: -1 else -1
            store.updateRuntime(VisDisplayPreset.OFF, postUc, false, "invoke_str failed")
            return
        }

        appliedPreset = target
        appliedGex = gex
        appliedLut = lut
        Log.i(TAG, "Applied $target (gex=$gex, lut=$lut, ret=$ret, uc=$uc, top=$topPackage)")
        store.updateRuntime(target, uc, isManual, null)
    }

    private fun disableD2() {
        if (hal.isAvailable()) {
            hal.invokeStr(VisDisplayPreset.OFF.buildCommand(0, 0))
            // Wait briefly for D2 to return to AnalogBypass before re-enabling Partial Update.
            for (i in 0 until BYPASS_WAIT_RETRIES) {
                if (hal.queryUsecaseId() == 0) break
                try {
                    Thread.sleep(BYPASS_WAIT_STEP_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
        if (dualDpuActive) {
            if (!hal.setDualDpu(false)) {
                Log.w(TAG, "Failed to restore Partial Update after D2 off")
            }
            dualDpuActive = false
        }
        refreshRate.restoreIfLocked()
        appliedPreset = VisDisplayPreset.OFF
        appliedGex = -1
        appliedLut = -1
        val uc = if (hal.isAvailable()) hal.queryUsecaseId() ?: -1 else -1
        Log.i(TAG, "Disabled D2 (uc=$uc)")
        store.updateRuntime(VisDisplayPreset.OFF, uc, false, null)
    }

    private fun requestTileUpdate() {
        try {
            TileService.requestListeningState(
                this,
                ComponentName(this, VisDisplayTileService::class.java),
            )
        } catch (e: Exception) {
            Log.d(TAG, "Skipped tile refresh: ${e.message}")
        }
    }

    private fun queryTopPackage(): String? = try {
        ActivityTaskManager.getService().focusedRootTaskInfo?.topActivity?.packageName
    } catch (e: RemoteException) {
        Log.e(TAG, "Failed to query focused task", e)
        null
    }

    companion object {
        private const val TAG = "VisDisplayService"
        private const val APP_DEBOUNCE_MS = 250L
        private const val DUALDPU_SETTLE_MS = 30L
        private const val BYPASS_WAIT_RETRIES = 6
        private const val BYPASS_WAIT_STEP_MS = 25L

        const val ACTION_RECONCILE = "com.xiaomi.visdisplay.ACTION_RECONCILE"
        const val ACTION_TOGGLE_TILE = "com.xiaomi.visdisplay.ACTION_TOGGLE_TILE"
        const val ACTION_APPLY_MANUAL = "com.xiaomi.visdisplay.ACTION_APPLY_MANUAL"
        const val EXTRA_PRESET = "preset"

        fun start(context: Context) {
            sendAction(context, ACTION_RECONCILE)
        }

        fun sendAction(context: Context, action: String, presetKey: String? = null) {
            if (!VisDisplayFeature.isSupported()) return
            val intent = Intent(context, VisDisplayService::class.java).setAction(action)
            if (presetKey != null) intent.putExtra(EXTRA_PRESET, presetKey)
            context.startServiceAsUser(intent, UserHandle.SYSTEM)
        }
    }
}
