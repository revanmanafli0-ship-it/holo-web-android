/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.security

import java.security.SecureRandom
import kotlin.math.abs

/**
 * Generates and enforces session-scoped or uniform browser fingerprint noise profiles
 * (screen geometry, hardwareConcurrency, timezone offset, and deterministic Canvas LSB jitter)
 * without touching Android framework WebView globals.
 */
object FingerprintShield {

    const val MODE_OFF = "off"
    const val MODE_STANDARD = "standard"
    const val MODE_RANDOM = "random"

    data class Profile(
        val mode: String,
        val screenWidth: Int,
        val screenHeight: Int,
        val availWidth: Int,
        val availHeight: Int,
        val colorDepth: Int,
        val hardwareConcurrency: Int,
        val deviceMemoryGb: Int,
        val timezoneOffsetMinutes: Int,
        val canvasNoiseSeed: Long
    ) {
        val isActive: Boolean get() = mode != MODE_OFF
    }

    private val COMMON_SCREENS = arrayOf(
        1920 to 1080,
        1366 to 768,
        1440 to 900,
        1280 to 720,
        1600 to 900,
        1536 to 864
    )
    private val COMMON_CORES = intArrayOf(2, 4, 4, 8)
    private val COMMON_MEM = intArrayOf(4, 8)
    private val COMMON_TZ = intArrayOf(0, -60, -300, -480, 60, 120, 180)
    private val rng = SecureRandom()

    @Volatile
    private var cachedSessionProfile: Profile? = null

    @Synchronized
    fun getOrCreateSessionProfile(mode: String): Profile {
        val normalized = normalizeMode(mode)
        val existing = cachedSessionProfile
        if (existing != null && existing.mode == normalized) {
            return existing
        }
        val created = buildProfile(normalized)
        cachedSessionProfile = created
        return created
    }

    @Synchronized
    fun regenerate(mode: String): Profile {
        val normalized = normalizeMode(mode)
        val created = buildProfile(normalized)
        cachedSessionProfile = created
        return created
    }

    fun normalizeMode(raw: String?): String = when (raw?.trim()?.lowercase()) {
        MODE_OFF -> MODE_OFF
        MODE_RANDOM -> MODE_RANDOM
        else -> MODE_STANDARD
    }

    private fun buildProfile(mode: String): Profile {
        return when (mode) {
            MODE_OFF -> Profile(
                mode = MODE_OFF,
                screenWidth = 0,
                screenHeight = 0,
                availWidth = 0,
                availHeight = 0,
                colorDepth = 24,
                hardwareConcurrency = 0,
                deviceMemoryGb = 0,
                timezoneOffsetMinutes = 0,
                canvasNoiseSeed = 0L
            )
            MODE_RANDOM -> {
                val scr = COMMON_SCREENS[rng.nextInt(COMMON_SCREENS.size)]
                val cores = COMMON_CORES[rng.nextInt(COMMON_CORES.size)]
                val mem = COMMON_MEM[rng.nextInt(COMMON_MEM.size)]
                val tz = COMMON_TZ[rng.nextInt(COMMON_TZ.size)]
                val seed = rng.nextLong() or 1L
                Profile(
                    mode = MODE_RANDOM,
                    screenWidth = scr.first,
                    screenHeight = scr.second,
                    availWidth = scr.first,
                    availHeight = scr.second - 40,
                    colorDepth = 24,
                    hardwareConcurrency = cores,
                    deviceMemoryGb = mem,
                    timezoneOffsetMinutes = tz,
                    canvasNoiseSeed = seed
                )
            }
            else -> Profile(
                mode = MODE_STANDARD,
                screenWidth = 1920,
                screenHeight = 1080,
                availWidth = 1920,
                availHeight = 1040,
                colorDepth = 24,
                hardwareConcurrency = 4,
                deviceMemoryGb = 8,
                timezoneOffsetMinutes = 0,
                canvasNoiseSeed = 0x5A17CAFE1234L
            )
        }
    }

    /**
     * Applies imperceptible deterministic +/-1 LSB noise to sparse pixels of an ARGB buffer
     * using xorshift64 seeded per browser session, defeating Canvas readback fingerprinting.
     */
    fun applyDeterministicCanvasNoise(pixels: IntArray, width: Int, height: Int, seed: Long) {
        if (seed == 0L || pixels.isEmpty() || width <= 0 || height <= 0) return
        val stride = maxOf(17, pixels.size / 64)
        var state = seed
        var idx = abs((seed % stride).toInt())
        while (idx < pixels.size) {
            state = state xor (state shl 13)
            state = state xor (state ushr 7)
            state = state xor (state shl 17)
            val argb = pixels[idx]
            val delta = if ((state and 1L) == 0L) 1 else -1
            val channel = ((state ushr 2) % 3L).toInt()
            val a = (argb ushr 24) and 0xFF
            var r = (argb ushr 16) and 0xFF
            var g = (argb ushr 8) and 0xFF
            var b = argb and 0xFF
            when (channel) {
                0 -> r = (r + delta).coerceIn(0, 255)
                1 -> g = (g + delta).coerceIn(0, 255)
                else -> b = (b + delta).coerceIn(0, 255)
            }
            pixels[idx] = (a shl 24) or (r shl 16) or (g shl 8) or b
            idx += stride
        }
    }

    /**
     * Inspects script content for browser fingerprinting API probes and returns human-readable
     * summaries of which signals are masked under the active profile.
     */
    fun inspectAndMaskScriptProbes(script: String, profile: Profile): List<String> {
        if (!profile.isActive || script.isBlank()) return emptyList()
        val hits = ArrayList<String>(4)
        if (script.contains("toDataURL") || script.contains("getImageData") || script.contains("measureText")) {
            hits.add("Canvas readback -> noise seed 0x${java.lang.Long.toHexString(profile.canvasNoiseSeed)}")
        }
        if (script.contains("hardwareConcurrency") || script.contains("deviceMemory")) {
            hits.add("navigator.hardwareConcurrency=${profile.hardwareConcurrency}, deviceMemory=${profile.deviceMemoryGb}")
        }
        if (script.contains("screen.width") || script.contains("screen.height") || script.contains("availWidth")) {
            hits.add("screen=${profile.screenWidth}x${profile.screenHeight} (${profile.colorDepth}-bit)")
        }
        if (script.contains("getTimezoneOffset") || script.contains("DateTimeFormat")) {
            hits.add("timezoneOffset=${profile.timezoneOffsetMinutes}m")
        }
        return hits
    }
}
