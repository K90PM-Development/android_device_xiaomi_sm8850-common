/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.visdisplay

import androidx.annotation.StringRes

enum class VisDisplayPreset(
    val key: String,
    @StringRes val labelRes: Int,
    val requiresDualDpu: Boolean,
    val lockedRefreshRateHz: Float?,
    val usesGameTuning: Boolean,
) {
    OFF("off", R.string.visdisplay_preset_off, false, null, false),
    VIDEO_HDR("video_hdr", R.string.visdisplay_preset_video_hdr, true, 120.0f, false),
    GAME_SR_HDR("game_sr_hdr", R.string.visdisplay_preset_game_sr_hdr, true, 120.0f, true),
    GAME_MEMC_60("game_memc_60", R.string.visdisplay_preset_game_memc_60, true, 120.0f, false),
    GAME_FULL_60("game_full_60", R.string.visdisplay_preset_game_full_60, true, 120.0f, true);

    fun buildCommand(gexMode: Int, lutMode: Int): String {
        val clampedGex = gexMode.coerceIn(0, 9)
        val clampedLut = lutMode.coerceIn(0, 6)
        val gexEn = if (clampedGex > 0) 1 else 0
        val lutEn = if (clampedLut > 0) 1 else 0

        return when (this) {
            OFF ->
                "Category:0,InputFPS:0,TargetFPS:0,MEMC:0,MEMCMode:0,LDSR:0,LDSRMode:0," +
                    "SDR2HDR:0,SDR2HDRMode:0,Sharpness:0,SharpnessMode:0," +
                    "3DLUT:0,3DLUTMode:0,LightPlus:0,GEX:0,GEXMode:0,InvokeID:36"
            VIDEO_HDR ->
                "Category:1,InputFPS:60,TargetFPS:60,MEMC:0,MEMCMode:0,LDSR:0,LDSRMode:0," +
                    "SDR2HDR:1,SDR2HDRMode:0x222,Sharpness:0,SharpnessMode:0," +
                    "3DLUT:0,3DLUTMode:0,LightPlus:1,GEX:0,GEXMode:0,InvokeID:36"
            GAME_SR_HDR ->
                "Category:0,InputFPS:60,TargetFPS:60,MEMC:0,MEMCMode:0," +
                    "LDSR:1,LDSRMode:0x66,SDR2HDR:1,SDR2HDRMode:0x222," +
                    "Sharpness:0,SharpnessMode:0,3DLUT:$lutEn,3DLUTMode:$clampedLut," +
                    "LDSRV2Mode:0x62,GEX:$gexEn,GEXMode:$clampedGex,InvokeID:36"
            GAME_MEMC_60 ->
                "Category:0,InputFPS:60,TargetFPS:120,MEMC:1,MEMCMode:1,LDSR:0,LDSRMode:0," +
                    "SDR2HDR:0,SDR2HDRMode:0,Sharpness:0,SharpnessMode:0," +
                    "3DLUT:0,3DLUTMode:0,GEX:0,GEXMode:0,InvokeID:36"
            GAME_FULL_60 ->
                "Category:0,InputFPS:60,TargetFPS:120,MEMC:1,MEMCMode:1," +
                    "LDSR:1,LDSRMode:0x66,SDR2HDR:1,SDR2HDRMode:0x222," +
                    "Sharpness:0,SharpnessMode:0,3DLUT:$lutEn,3DLUTMode:$clampedLut," +
                    "LDSRV2Mode:0x62,GEX:$gexEn,GEXMode:$clampedGex,InvokeID:36"
        }
    }

    companion object {
        fun fromKey(key: String?): VisDisplayPreset = when (key) {
            "game_memc_30", "game_memc_30_60" -> GAME_MEMC_60
            "game_full_30", "game_full_30_60" -> GAME_FULL_60
            else -> entries.firstOrNull { it.key == key } ?: OFF
        }
    }
}
