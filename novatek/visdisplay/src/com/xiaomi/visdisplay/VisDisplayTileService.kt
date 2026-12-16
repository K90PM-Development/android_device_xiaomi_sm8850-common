/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.visdisplay

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class VisDisplayTileService : TileService() {

    private lateinit var store: VisDisplayStore
    private val hal = VisDisplayHalClient()

    override fun onCreate() {
        super.onCreate()
        store = VisDisplayStore(this)
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (!VisDisplayFeature.isSupported()) {
            renderTile(VisDisplayPreset.OFF, false)
            return
        }
        VisDisplayService.sendAction(this, VisDisplayService.ACTION_TOGGLE_TILE)
        val currentlyActive = store.activePreset != VisDisplayPreset.OFF
        val expected = if (currentlyActive) VisDisplayPreset.OFF else store.quickPreset
        renderTile(expected, hal.isAvailable())
    }

    private fun updateTile() {
        renderTile(store.activePreset, VisDisplayFeature.isSupported() && hal.isAvailable())
    }

    private fun renderTile(preset: VisDisplayPreset, available: Boolean) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.visdisplay_tile_label)
        if (!available) {
            tile.state = Tile.STATE_UNAVAILABLE
            tile.subtitle = getString(R.string.visdisplay_status_unavailable)
        } else if (preset != VisDisplayPreset.OFF) {
            tile.state = Tile.STATE_ACTIVE
            tile.subtitle = getString(preset.labelRes)
        } else {
            tile.state = Tile.STATE_INACTIVE
            tile.subtitle = getString(store.quickPreset.labelRes)
        }
        tile.updateTile()
    }
}
