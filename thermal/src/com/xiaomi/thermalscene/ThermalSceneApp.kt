/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.thermalscene

import android.app.Application

class ThermalSceneApp : Application() {

    override fun onCreate() {
        super.onCreate()
        ThermalSceneService.start(this)
    }
}
