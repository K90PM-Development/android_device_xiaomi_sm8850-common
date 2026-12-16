/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.thermalscene

enum class Scene(val config: Int) {
    NORMAL(0),
    PHONE(5),
    NAVIGATION(10),
    VIDEO(11),
    VIDEOCHAT(14),
    CAMERA(15),
    MGAME(19),
    CHARGE(27),
}
