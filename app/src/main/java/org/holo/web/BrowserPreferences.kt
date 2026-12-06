/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web

import android.content.Context
import android.content.SharedPreferences

object BrowserPreferences {

    private const val PREF_NAME = "holoweb_prefs"

    enum class DnsMode(val id: String) {
        DOH_CLOUDFLARE("doh_cf"),
        DOH_QUAD9("doh_q9"),
        DOT_CLOUDFLARE("dot_cf"),
        SYSTEM("system");

        companion object {
            fun fromId(id: String?): DnsMode = values().firstOrNull { it.id == id } ?: DOH_CLOUDFLARE
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun isDarkTheme(context: Context): Boolean = prefs(context).getBoolean("dark_theme", true)
    fun setDarkTheme(context: Context, dark: Boolean) = prefs(context).edit().putBoolean("dark_theme", dark).apply()

    fun isToolbarBottom(context: Context): Boolean = prefs(context).getBoolean("toolbar_bottom", false)
    fun setToolbarBottom(context: Context, bottom: Boolean) = prefs(context).edit().putBoolean("toolbar_bottom", bottom).apply()

    fun isAdblockEnabled(context: Context): Boolean = prefs(context).getBoolean("adblock_enabled", true)
    fun setAdblockEnabled(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean("adblock_enabled", enabled).apply()

    fun isJsSandboxEnabled(context: Context): Boolean = prefs(context).getBoolean("js_sandbox_enabled", true)
    fun setJsSandboxEnabled(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean("js_sandbox_enabled", enabled).apply()

    fun isTorProxyEnabled(context: Context): Boolean = prefs(context).getBoolean("tor_proxy_enabled", false)
    fun setTorProxyEnabled(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean("tor_proxy_enabled", enabled).apply()

    fun getTorEngineMode(context: Context): String =
        prefs(context).getString("tor_engine_mode", "built_in") ?: "built_in"

    fun setTorEngineMode(context: Context, mode: String) =
        prefs(context).edit().putString("tor_engine_mode", mode).apply()

    fun isAutoOnionTorEnabled(context: Context): Boolean =
        prefs(context).getBoolean("auto_onion_tor", true)

    fun setAutoOnionTorEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("auto_onion_tor", enabled).apply()

    fun getDnsMode(context: Context): DnsMode = DnsMode.fromId(prefs(context).getString("dns_mode", DnsMode.DOH_CLOUDFLARE.id))
    fun setDnsMode(context: Context, mode: DnsMode) = prefs(context).edit().putString("dns_mode", mode.id).apply()

    fun getHoloRelayUrl(context: Context): String = prefs(context).getString("holorelay_url", "") ?: ""
    fun setHoloRelayUrl(context: Context, url: String) = prefs(context).edit().putString("holorelay_url", url.trim()).apply()

    fun getSearchEngine(context: Context): String = prefs(context).getString("search_engine", "ddg") ?: "ddg"
    fun setSearchEngine(context: Context, engine: String) = prefs(context).edit().putString("search_engine", engine).apply()

    fun getTextZoom(context: Context): Float = prefs(context).getFloat("text_zoom", 1.0f)
    fun setTextZoom(context: Context, zoom: Float) = prefs(context).edit().putFloat("text_zoom", zoom).apply()

    fun getActiveTabId(context: Context): String = prefs(context).getString("active_tab_id", "") ?: ""
    fun setActiveTabId(context: Context, tabId: String) = prefs(context).edit().putString("active_tab_id", tabId).apply()

    fun getSocksProxyHost(context: Context): String =
        prefs(context).getString("socks_proxy_host", "127.0.0.1")?.trim()?.ifEmpty { "127.0.0.1" } ?: "127.0.0.1"

    fun setSocksProxyHost(context: Context, host: String) =
        prefs(context).edit().putString("socks_proxy_host", host.trim().ifEmpty { "127.0.0.1" }).apply()

    fun getSocksProxyPort(context: Context): Int =
        prefs(context).getInt("socks_proxy_port", 9050).coerceIn(1, 65535)

    fun setSocksProxyPort(context: Context, port: Int) =
        prefs(context).edit().putInt("socks_proxy_port", port.coerceIn(1, 65535)).apply()

    fun isClickSoundsEnabled(context: Context): Boolean = prefs(context).getBoolean("holo_click_sounds", false)
    fun setClickSoundsEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("holo_click_sounds", enabled).apply()

    fun isVolumeKeyScrollEnabled(context: Context): Boolean = prefs(context).getBoolean("volume_key_scroll", true)
    fun setVolumeKeyScrollEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("volume_key_scroll", enabled).apply()

    fun isAutoReaderHeavyEnabled(context: Context): Boolean = prefs(context).getBoolean("auto_reader_heavy", true)
    fun setAutoReaderHeavyEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("auto_reader_heavy", enabled).apply()

    fun isClassicWebModeEnabled(context: Context): Boolean = prefs(context).getBoolean("classic_web_mode", true)
    fun setClassicWebModeEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("classic_web_mode", enabled).apply()

    enum class WorkspaceProfile(val id: String) {
        DAILY("daily"),
        TOR_ISOLATED("tor"),
        RETRO("retro");

        companion object {
            fun fromId(id: String?): WorkspaceProfile = values().firstOrNull { it.id == id } ?: DAILY
        }
    }

    fun getUserAgentProfile(context: Context): String =
        prefs(context).getString("ua_profile", "holo_mobile") ?: "holo_mobile"

    fun setUserAgentProfile(context: Context, profile: String) =
        prefs(context).edit().putString("ua_profile", profile).apply()

    fun getActiveProfile(context: Context): WorkspaceProfile =
        WorkspaceProfile.fromId(prefs(context).getString("workspace_profile", WorkspaceProfile.DAILY.id))

    fun setActiveProfile(context: Context, profile: WorkspaceProfile) =
        prefs(context).edit().putString("workspace_profile", profile.id).apply()

    fun isTofuPinningEnabled(context: Context): Boolean = prefs(context).getBoolean("tofu_pinning_enabled", true)
    fun setTofuPinningEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("tofu_pinning_enabled", enabled).apply()

    fun isOnDemandImagesEnabled(context: Context): Boolean = prefs(context).getBoolean("on_demand_images", false)
    fun setOnDemandImagesEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("on_demand_images", enabled).apply()

    fun isDataSaverCompressionEnabled(context: Context): Boolean =
        prefs(context).getBoolean("data_saver_img_compression", false)

    fun setDataSaverCompressionEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("data_saver_img_compression", enabled).apply()

    fun isQueryStripperEnabled(context: Context): Boolean =
        prefs(context).getBoolean("query_param_stripper", true)

    fun setQueryStripperEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("query_param_stripper", enabled).apply()

    fun isHstsStrictEnabled(context: Context): Boolean =
        prefs(context).getBoolean("hsts_strict_enabled", true)

    fun setHstsStrictEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("hsts_strict_enabled", enabled).apply()

    fun isZeroRttAllowed(context: Context): Boolean =
        prefs(context).getBoolean("tls_zero_rtt_allowed", false)

    fun setZeroRttAllowed(context: Context, allowed: Boolean) =
        prefs(context).edit().putBoolean("tls_zero_rtt_allowed", allowed).apply()

    fun isPaginatedModeEnabled(context: Context): Boolean =
        prefs(context).getBoolean("paginated_reading_mode", false)

    fun setPaginatedModeEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("paginated_reading_mode", enabled).apply()

    fun getReadingFontFamily(context: Context): String =
        prefs(context).getString("reading_font_family", "sans") ?: "sans"

    fun setReadingFontFamily(context: Context, family: String) =
        prefs(context).edit().putString("reading_font_family", family).apply()

    fun getLineSpacingMultiplier(context: Context): Float =
        prefs(context).getFloat("line_spacing_mult", 1.25f).coerceIn(1.0f, 2.2f)

    fun setLineSpacingMultiplier(context: Context, mult: Float) =
        prefs(context).edit().putFloat("line_spacing_mult", mult.coerceIn(1.0f, 2.2f)).apply()

    fun getMaxLineChars(context: Context): Int =
        prefs(context).getInt("max_line_chars", 0).coerceIn(0, 120)

    fun setMaxLineChars(context: Context, chars: Int) =
        prefs(context).edit().putInt("max_line_chars", chars.coerceIn(0, 120)).apply()

    fun getRamBudgetMb(context: Context): Int =
        prefs(context).getInt("ram_budget_mb", 0).coerceIn(0, 512)

    fun setRamBudgetMb(context: Context, mb: Int) =
        prefs(context).edit().putInt("ram_budget_mb", mb.coerceIn(0, 512)).apply()

    fun isFirstPartyIsolationEnabled(context: Context): Boolean =
        prefs(context).getBoolean("first_party_isolation", true)

    fun setFirstPartyIsolationEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("first_party_isolation", enabled).apply()

    fun isUltraPowerSaverEnabled(context: Context): Boolean =
        prefs(context).getBoolean("ultra_power_saver_eco", false)

    fun setUltraPowerSaverEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("ultra_power_saver_eco", enabled).apply()

    fun isAutoLowBatteryEcoEnabled(context: Context): Boolean =
        prefs(context).getBoolean("auto_low_battery_eco", false)

    fun setAutoLowBatteryEcoEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("auto_low_battery_eco", enabled).apply()

    fun getTlsPolicy(context: Context): String =
        prefs(context).getString("tls_cipher_policy", "auto") ?: "auto"

    fun setTlsPolicy(context: Context, policyId: String) =
        prefs(context).edit().putString("tls_cipher_policy", policyId).apply()

    fun getFingerprintNoiseMode(context: Context): String =
        prefs(context).getString("fingerprint_noise_mode", "standard") ?: "standard"

    fun setFingerprintNoiseMode(context: Context, mode: String) =
        prefs(context).edit().putString("fingerprint_noise_mode", mode).apply()

    fun getDownloadSpeedLimitKbps(context: Context): Int =
        prefs(context).getInt("download_speed_limit_kbps", 0).coerceIn(0, 50_000)

    fun setDownloadSpeedLimitKbps(context: Context, kbps: Int) =
        prefs(context).edit().putInt("download_speed_limit_kbps", kbps.coerceIn(0, 50_000)).apply()

    // Tor Bridges & Pluggable Transports
    fun isTorBridgesEnabled(context: Context): Boolean =
        prefs(context).getBoolean("tor_bridges_enabled", false)

    fun setTorBridgesEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean("tor_bridges_enabled", enabled).apply()

    fun getTorBridgeTransport(context: Context): String =
        prefs(context).getString("tor_bridge_transport", "auto") ?: "auto"

    fun setTorBridgeTransport(context: Context, transport: String) =
        prefs(context).edit().putString("tor_bridge_transport", transport.trim().lowercase()).apply()

    fun getTorBridgeLines(context: Context): String =
        prefs(context).getString("tor_bridge_lines", "") ?: ""

    fun setTorBridgeLines(context: Context, lines: String) =
        prefs(context).edit().putString("tor_bridge_lines", lines.trim()).apply()

    fun getTorPtProxyPort(context: Context): Int =
        prefs(context).getInt("tor_pt_proxy_port", 0).coerceIn(0, 65535)

    fun setTorPtProxyPort(context: Context, port: Int) =
        prefs(context).edit().putInt("tor_pt_proxy_port", port.coerceIn(0, 65535)).apply()

    // Dark Web Mode
    fun isDarkWebModeEnabled(context: Context): Boolean =
        prefs(context).getBoolean("dark_web_mode_enabled", false)

    fun setDarkWebModeEnabled(context: Context, enabled: Boolean) {
        val p = prefs(context)
        val current = isDarkWebModeEnabled(context)
        if (current == enabled) return

        if (enabled) {
            // Snapshot prior settings
            val snapshot = org.json.JSONObject().apply {
                put("tor_proxy_enabled", isTorProxyEnabled(context))
                put("auto_onion_tor", isAutoOnionTorEnabled(context))
                put("js_sandbox_enabled", isJsSandboxEnabled(context))
                put("adblock_enabled", isAdblockEnabled(context))
                put("query_param_stripper", isQueryStripperEnabled(context))
                put("first_party_isolation", isFirstPartyIsolationEnabled(context))
                put("fingerprint_noise_mode", getFingerprintNoiseMode(context))
                put("tls_cipher_policy", getTlsPolicy(context))
                put("ua_profile", getUserAgentProfile(context))
                put("dark_theme", isDarkTheme(context))
            }
            p.edit()
                .putBoolean("dark_web_mode_enabled", true)
                .putString("dark_web_pre_snapshot", snapshot.toString())
                .putBoolean("tor_proxy_enabled", true)
                .putBoolean("auto_onion_tor", true)
                .putBoolean("js_sandbox_enabled", false)
                .putBoolean("adblock_enabled", true)
                .putBoolean("query_param_stripper", true)
                .putBoolean("first_party_isolation", true)
                .putString("fingerprint_noise_mode", "random")
                .putString("tls_cipher_policy", "strong_aead")
                .putString("ua_profile", "classic_desktop")
                .putBoolean("dark_theme", true)
                .apply()
        } else {
            // Restore from snapshot
            val rawSnap = p.getString("dark_web_pre_snapshot", null)
            val editor = p.edit().putBoolean("dark_web_mode_enabled", false)
            if (!rawSnap.isNullOrEmpty()) {
                try {
                    val obj = org.json.JSONObject(rawSnap)
                    if (obj.has("tor_proxy_enabled")) editor.putBoolean("tor_proxy_enabled", obj.getBoolean("tor_proxy_enabled"))
                    if (obj.has("auto_onion_tor")) editor.putBoolean("auto_onion_tor", obj.getBoolean("auto_onion_tor"))
                    if (obj.has("js_sandbox_enabled")) editor.putBoolean("js_sandbox_enabled", obj.getBoolean("js_sandbox_enabled"))
                    if (obj.has("adblock_enabled")) editor.putBoolean("adblock_enabled", obj.getBoolean("adblock_enabled"))
                    if (obj.has("query_param_stripper")) editor.putBoolean("query_param_stripper", obj.getBoolean("query_param_stripper"))
                    if (obj.has("first_party_isolation")) editor.putBoolean("first_party_isolation", obj.getBoolean("first_party_isolation"))
                    if (obj.has("fingerprint_noise_mode")) editor.putString("fingerprint_noise_mode", obj.getString("fingerprint_noise_mode"))
                    if (obj.has("tls_cipher_policy")) editor.putString("tls_cipher_policy", obj.getString("tls_cipher_policy"))
                    if (obj.has("ua_profile")) editor.putString("ua_profile", obj.getString("ua_profile"))
                    if (obj.has("dark_theme")) editor.putBoolean("dark_theme", obj.getBoolean("dark_theme"))
                } catch (_: Throwable) {
                }
                editor.remove("dark_web_pre_snapshot")
            }
            if (isSecurityEnhancementEnabled(context)) {
                editor.putBoolean("js_sandbox_enabled", false)
                    .putBoolean("adblock_enabled", true)
                    .putBoolean("query_param_stripper", true)
                    .putBoolean("first_party_isolation", true)
                    .putString("fingerprint_noise_mode", "random")
                    .putString("tls_cipher_policy", "strong_aead")
            }
            editor.apply()
        }
    }

    // Security Enhancement Mode (zero-leak clearnet + privacy hardening without forcing Tor)
    fun isSecurityEnhancementEnabled(context: Context): Boolean =
        prefs(context).getBoolean("security_enhancement_enabled", false)

    fun setSecurityEnhancementEnabled(context: Context, enabled: Boolean) {
        val p = prefs(context)
        val current = isSecurityEnhancementEnabled(context)
        if (current == enabled) return

        if (enabled) {
            val snapshot = org.json.JSONObject().apply {
                put("adblock_enabled", isAdblockEnabled(context))
                put("js_sandbox_enabled", isJsSandboxEnabled(context))
                put("query_param_stripper", isQueryStripperEnabled(context))
                put("first_party_isolation", isFirstPartyIsolationEnabled(context))
                put("hsts_strict_enabled", isHstsStrictEnabled(context))
                put("tofu_pinning_enabled", isTofuPinningEnabled(context))
                put("tls_zero_rtt_allowed", isZeroRttAllowed(context))
                put("tls_cipher_policy", getTlsPolicy(context))
                put("fingerprint_noise_mode", getFingerprintNoiseMode(context))
                put("dns_mode", getDnsMode(context).id)
            }
            val nextDns = if (getDnsMode(context) == DnsMode.SYSTEM) DnsMode.DOH_CLOUDFLARE.id else getDnsMode(context).id
            p.edit()
                .putBoolean("security_enhancement_enabled", true)
                .putString("security_enhancement_pre_snapshot", snapshot.toString())
                .putBoolean("adblock_enabled", true)
                .putBoolean("js_sandbox_enabled", false)
                .putBoolean("query_param_stripper", true)
                .putBoolean("first_party_isolation", true)
                .putBoolean("hsts_strict_enabled", true)
                .putBoolean("tofu_pinning_enabled", true)
                .putBoolean("tls_zero_rtt_allowed", false)
                .putString("tls_cipher_policy", "strong_aead")
                .putString("fingerprint_noise_mode", "random")
                .putString("dns_mode", nextDns)
                .apply()
        } else {
            val rawSnap = p.getString("security_enhancement_pre_snapshot", null)
            val editor = p.edit().putBoolean("security_enhancement_enabled", false)
            if (!rawSnap.isNullOrEmpty()) {
                try {
                    val obj = org.json.JSONObject(rawSnap)
                    if (obj.has("adblock_enabled")) editor.putBoolean("adblock_enabled", obj.getBoolean("adblock_enabled"))
                    if (obj.has("js_sandbox_enabled")) editor.putBoolean("js_sandbox_enabled", obj.getBoolean("js_sandbox_enabled"))
                    if (obj.has("query_param_stripper")) editor.putBoolean("query_param_stripper", obj.getBoolean("query_param_stripper"))
                    if (obj.has("first_party_isolation")) editor.putBoolean("first_party_isolation", obj.getBoolean("first_party_isolation"))
                    if (obj.has("hsts_strict_enabled")) editor.putBoolean("hsts_strict_enabled", obj.getBoolean("hsts_strict_enabled"))
                    if (obj.has("tofu_pinning_enabled")) editor.putBoolean("tofu_pinning_enabled", obj.getBoolean("tofu_pinning_enabled"))
                    if (obj.has("tls_zero_rtt_allowed")) editor.putBoolean("tls_zero_rtt_allowed", obj.getBoolean("tls_zero_rtt_allowed"))
                    if (obj.has("tls_cipher_policy")) editor.putString("tls_cipher_policy", obj.getString("tls_cipher_policy"))
                    if (obj.has("fingerprint_noise_mode")) editor.putString("fingerprint_noise_mode", obj.getString("fingerprint_noise_mode"))
                    if (obj.has("dns_mode")) editor.putString("dns_mode", obj.getString("dns_mode"))
                } catch (_: Throwable) {
                }
                editor.remove("security_enhancement_pre_snapshot")
            }
            if (isDarkWebModeEnabled(context)) {
                editor.putBoolean("adblock_enabled", true)
                    .putBoolean("js_sandbox_enabled", false)
                    .putBoolean("query_param_stripper", true)
                    .putBoolean("first_party_isolation", true)
                    .putString("fingerprint_noise_mode", "random")
                    .putString("tls_cipher_policy", "strong_aead")
            }
            editor.apply()
        }
    }
}

