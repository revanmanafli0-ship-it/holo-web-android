/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web

import android.app.ActivityManager
import android.content.Context
import android.os.Build

data class DeviceProfile(
    val memoryClassMb: Int,
    val isLowRamDevice: Boolean,
    val animationsEnabled: Boolean,
    val bitmapCacheBudgetBytes: Int,
    val maxLiveTabsInMemory: Int,
    val preferRgb565: Boolean
) {
    companion object {
        fun detect(context: Context): DeviceProfile {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memClass = am?.memoryClass ?: 64
            val lowRamFlag = if (Build.VERSION.SDK_INT >= 19) am?.isLowRamDevice ?: false else false
            val lowRam = lowRamFlag || memClass <= 48
            val bitmapBudget = when {
                memClass <= 32 -> 4 * 1024 * 1024
                memClass <= 64 -> 8 * 1024 * 1024
                else -> 16 * 1024 * 1024
            }
            return DeviceProfile(
                memoryClassMb = memClass,
                isLowRamDevice = lowRam,
                animationsEnabled = !lowRam,
                bitmapCacheBudgetBytes = bitmapBudget,
                maxLiveTabsInMemory = if (lowRam) 1 else 4,
                preferRgb565 = lowRam
            )
        }
    }
}
