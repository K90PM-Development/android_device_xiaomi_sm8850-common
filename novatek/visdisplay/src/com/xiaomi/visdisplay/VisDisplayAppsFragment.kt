/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.visdisplay

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.preference.Preference
import com.android.settingslib.widget.SettingsBasePreferenceFragment
import java.text.Collator
import java.util.concurrent.Executors

class VisDisplayAppsFragment : SettingsBasePreferenceFragment() {

    private data class AppEntry(
        val packageName: String,
        val label: String,
        val icon: Drawable,
        val isGame: Boolean,
        val isVideo: Boolean,
    )

    private lateinit var store: VisDisplayStore
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val loadedEntries = mutableListOf<AppEntry>()

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        store = VisDisplayStore(requireContext())
        val screen = preferenceManager.createPreferenceScreen(requireContext())
        preferenceScreen = screen

        screen.addPreference(Preference(requireContext()).apply {
            setTitle(R.string.visdisplay_apps_loading)
            isSelectable = false
            isIconSpaceReserved = false
        })

        loadApps()
    }

    override fun onResume() {
        super.onResume()
        if (loadedEntries.isNotEmpty()) {
            refreshSummaries()
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun loadApps() {
        val context = requireContext().applicationContext
        executor.execute {
            val pm = context.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            val seen = mutableSetOf<String>()
            val apps = mutableListOf<AppEntry>()

            for (ri in resolved) {
                val ai = ri.activityInfo?.applicationInfo ?: continue
                val pkg = ai.packageName
                if (pkg == context.packageName || !seen.add(pkg)) continue
                @Suppress("DEPRECATION")
                val isGame = (ai.flags and ApplicationInfo.FLAG_IS_GAME != 0) ||
                    ai.category == ApplicationInfo.CATEGORY_GAME
                val isVideo = ai.category == ApplicationInfo.CATEGORY_VIDEO
                val label = ai.loadLabel(pm).toString()
                val icon = ai.loadIcon(pm)
                apps.add(AppEntry(pkg, label, icon, isGame, isVideo))
            }

            val collator = Collator.getInstance()
            apps.sortWith { a, b ->
                val aConfigured = store.isAppConfigured(a.packageName)
                val bConfigured = store.isAppConfigured(b.packageName)
                if (aConfigured != bConfigured) return@sortWith if (aConfigured) -1 else 1
                val aRank = categoryRank(a)
                val bRank = categoryRank(b)
                if (aRank != bRank) return@sortWith aRank.compareTo(bRank)
                collator.compare(a.label, b.label)
            }

            mainHandler.post {
                if (!isAdded) return@post
                loadedEntries.clear()
                loadedEntries.addAll(apps)
                populateApps(apps)
            }
        }
    }

    private fun categoryRank(entry: AppEntry): Int = when {
        entry.isGame -> 0
        entry.isVideo -> 1
        else -> 2
    }

    private fun populateApps(apps: List<AppEntry>) {
        val ctx = context ?: return
        val screen = preferenceScreen
        screen.removeAll()

        for (entry in apps) {
            val pref = Preference(ctx).apply {
                key = VisDisplayStore.APP_PREFIX + entry.packageName
                title = entry.label
                icon = entry.icon
                isIconSpaceReserved = true
                summary = formatAppSummary(entry)
                setOnPreferenceClickListener {
                    val intent = Intent(requireContext(), VisDisplayAppDetailActivity::class.java)
                        .putExtra(VisDisplayAppDetailActivity.EXTRA_PACKAGE_NAME, entry.packageName)
                        .putExtra(VisDisplayAppDetailActivity.EXTRA_APP_LABEL, entry.label)
                    startActivity(intent)
                    true
                }
            }
            screen.addPreference(pref)
        }
    }

    private fun refreshSummaries() {
        val screen = preferenceScreen
        for (entry in loadedEntries) {
            screen.findPreference<Preference>(VisDisplayStore.APP_PREFIX + entry.packageName)
                ?.summary = formatAppSummary(entry)
        }
    }

    private fun formatAppSummary(entry: AppEntry): String {
        val parts = mutableListOf(labelForRule(store.getAppPresetKey(entry.packageName)))
        store.getAppGexMode(entry.packageName)?.let { gex ->
            parts.add("GEX $gex")
        }
        val scale = store.getAppScalePercent(entry.packageName)
        if (scale > 0) {
            parts.add("${scale}%")
        }
        when {
            entry.isGame -> parts.add(getString(R.string.visdisplay_app_category_game))
            entry.isVideo -> parts.add(getString(R.string.visdisplay_app_category_video))
        }
        return parts.joinToString(" · ")
    }

    private fun labelForRule(rule: String?): String = when (rule) {
        null, VisDisplayStore.APP_RULE_AUTO -> getString(R.string.visdisplay_preset_auto)
        VisDisplayPreset.OFF.key -> getString(R.string.visdisplay_preset_force_off)
        else -> getString(VisDisplayPreset.fromKey(rule).labelRes)
    }
}
