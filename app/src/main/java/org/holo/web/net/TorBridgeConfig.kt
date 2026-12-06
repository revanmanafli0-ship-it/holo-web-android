/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.net

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * Manages Tor Pluggable Transport and Bridge configurations:
 * - obfs4: Traffic scrambling
 * - WebTunnel: Disguises Tor traffic as standard HTTPS web traffic
 * - Snowflake: Routes through temporary WebRTC proxies
 * - meek / conjure: Domain fronting & IP tap circumvention
 */
object TorBridgeConfig {

    const val TRANSPORT_AUTO = "auto"
    const val TRANSPORT_OBFS4 = "obfs4"
    const val TRANSPORT_WEBTUNNEL = "webtunnel"
    const val TRANSPORT_SNOWFLAKE = "snowflake"
    const val TRANSPORT_MEEK = "meek"
    const val TRANSPORT_CONJURE = "conjure"

    val SUPPORTED_TRANSPORTS = listOf(
        TRANSPORT_AUTO,
        TRANSPORT_OBFS4,
        TRANSPORT_WEBTUNNEL,
        TRANSPORT_SNOWFLAKE,
        TRANSPORT_MEEK,
        TRANSPORT_CONJURE
    )

    data class ParsedBridge(
        val transport: String,
        val endpoint: String,
        val fingerprint: String = "",
        val params: Map<String, String> = emptyMap(),
        val rawLine: String = ""
    )

    // Pre-bundled circumvention presets
    val DEFAULT_WEBTUNNEL_BRIDGES = listOf(
        "webtunnel 192.0.2.1:443 0000000000000000000000000000000000000000 url=https://cdn-cloudflare.cloudflare-dns.com/path ver=0.0.1",
        "webtunnel 198.51.100.1:443 1111111111111111111111111111111111111111 url=https://webtunnel.torproject.net/tunnel ver=0.0.1"
    )

    val DEFAULT_MEEK_BRIDGES = listOf(
        "meek_lite 192.0.2.2:443 2222222222222222222222222222222222222222 url=https://meek.azureedge.net/ front=ajax.aspnetcdn.com"
    )

    val DEFAULT_OBFS4_BRIDGES = listOf(
        "obfs4 192.0.2.3:443 3333333333333333333333333333333333333333 cert=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA iat-mode=0",
        "obfs4 198.51.100.2:443 4444444444444444444444444444444444444444 cert=BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB iat-mode=0"
    )

    val DEFAULT_SNOWFLAKE_BRIDGES = listOf(
        "snowflake 192.0.2.4:1 5555555555555555555555555555555555555555 url=https://snowflake-broker.torproject.net.global.prod.fastly.net/ front=cdn.sstatic.net ice=stun:stun.l.google.com:19302"
    )

    val DEFAULT_CONJURE_BRIDGES = listOf(
        "conjure 192.0.2.5:443 6666666666666666666666666666666666666666 url=https://conjure-station.net/ front=www.google.com"
    )

    fun getDefaultBridgesForTransport(transport: String): List<String> {
        return when (transport.lowercase(Locale.US)) {
            TRANSPORT_WEBTUNNEL -> DEFAULT_WEBTUNNEL_BRIDGES
            TRANSPORT_MEEK -> DEFAULT_MEEK_BRIDGES
            TRANSPORT_SNOWFLAKE -> DEFAULT_SNOWFLAKE_BRIDGES
            TRANSPORT_CONJURE -> DEFAULT_CONJURE_BRIDGES
            TRANSPORT_OBFS4 -> DEFAULT_OBFS4_BRIDGES
            else -> DEFAULT_WEBTUNNEL_BRIDGES + DEFAULT_OBFS4_BRIDGES.take(1)
        }
    }

    /**
     * Sanitizes raw multiline bridge input against control chars, carriage returns,
     * null bytes, and torrc command injection.
     */
    fun sanitizeBridgeLines(raw: String): List<String> {
        val out = ArrayList<String>()
        val forbiddenPrefixes = listOf(
            "datadirectory", "controlport", "socksport", "httptunnelport", "runasdaemon",
            "log", "hidden", "exit", "hiddenservice", "servertransport", "orport", "dirport"
        )
        for (rawLine in raw.split('\n')) {
            val clean = rawLine.replace("\r", "").replace("\u0000", "").trim()
            if (clean.isEmpty() || clean.startsWith("#")) continue
            val lower = clean.lowercase(Locale.US)
            val firstToken = lower.substringBefore(' ')
            if (forbiddenPrefixes.any { firstToken.startsWith(it) }) continue

            val normalized = if (clean.startsWith("Bridge ", ignoreCase = true)) {
                clean.substring(7).trim()
            } else {
                clean
            }
            if (normalized.isNotBlank()) {
                out.add(normalized)
            }
        }
        return out
    }

    fun parseBridge(line: String): ParsedBridge? {
        val clean = line.trim()
        if (clean.isEmpty()) return null
        val tokens = clean.split(Regex("\\s+"))
        if (tokens.isEmpty()) return null

        var idx = 0
        val transport = if (SUPPORTED_TRANSPORTS.contains(tokens[0].lowercase(Locale.US)) || tokens[0].contains("_")) {
            tokens[idx++].lowercase(Locale.US)
        } else {
            "vanilla"
        }
        if (idx >= tokens.size) return null
        val endpoint = tokens[idx++]
        var fingerprint = ""
        val params = LinkedHashMap<String, String>()

        while (idx < tokens.size) {
            val tok = tokens[idx++]
            if (tok.contains('=')) {
                val k = tok.substringBefore('=')
                val v = tok.substringAfter('=')
                params[k] = v
            } else if (fingerprint.isEmpty() && tok.length in 40..56) {
                fingerprint = tok
            }
        }

        return ParsedBridge(transport, endpoint, fingerprint, params, clean)
    }

    fun isPlaceholderBridge(line: String): Boolean {
        val parsed = parseBridge(line) ?: return true
        val ep = parsed.endpoint.lowercase(Locale.US)
        val epHost = ep.substringBefore(':')
        if (epHost.startsWith("192.0.2.") ||
            epHost.startsWith("198.51.100.") ||
            epHost.startsWith("203.0.113.") ||
            epHost == "0.0.0.0"
        ) {
            return true
        }
        val fp = parsed.fingerprint.lowercase(Locale.US)
        if (fp.length >= 40 && fp.all { it == fp[0] }) {
            return true
        }
        return false
    }

    fun filterRunnableBridges(context: Context, lines: List<String>): List<String> {
        val ptPort = try {
            org.holo.web.BrowserPreferences.getTorPtProxyPort(context)
        } catch (_: Throwable) {
            0
        }
        val out = ArrayList<String>()
        for (line in lines) {
            if (isPlaceholderBridge(line)) continue
            val parsed = parseBridge(line) ?: continue
            val tr = parsed.transport.lowercase(Locale.US)
            val supported = tr == "vanilla" ||
                tr == TRANSPORT_WEBTUNNEL ||
                tr == TRANSPORT_MEEK ||
                tr == "meek_lite" ||
                ptPort in 1..65535 ||
                findNativePtBinary(context, tr) != null
            if (supported) {
                out.add(line)
            }
        }
        return out
    }

    fun findNativePtBinary(context: Context, transport: String): File? {
        return try {
            val nativeDir = File(context.applicationInfo.nativeLibraryDir)
            if (!nativeDir.exists() || !nativeDir.isDirectory) return null
            val candidates = when (transport.lowercase(Locale.US)) {
                TRANSPORT_OBFS4 -> listOf("liblyrebird.so", "libobfs4proxy.so", "obfs4proxy", "lyrebird")
                TRANSPORT_SNOWFLAKE -> listOf("libsnowflake-client.so", "libsnowflake.so", "snowflake-client")
                TRANSPORT_WEBTUNNEL -> listOf("libwebtunnel.so", "webtunnel-client")
                TRANSPORT_CONJURE -> listOf("libconjure-client.so", "conjure-client")
                else -> emptyList()
            }
            for (name in candidates) {
                val candidate = File(nativeDir, name)
                if (candidate.exists() && candidate.canExecute()) return candidate
            }
            null
        } catch (_: Throwable) {
            null
        }
    }
}
