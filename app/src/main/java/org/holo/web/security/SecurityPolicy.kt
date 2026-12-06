/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.security

import java.net.URI
import java.util.Locale

object SecurityPolicy {

    fun canNavigate(originUrl: String?, targetUrl: String): Boolean {
        val targetLower = targetUrl.trim().lowercase(Locale.US)
        if (targetLower.startsWith("file://") ||
            targetLower.startsWith("content://") ||
            targetLower.startsWith("javascript:") ||
            targetLower.startsWith("data:") ||
            targetLower.startsWith("vbscript:") ||
            targetLower.startsWith("intent:")) {
            return false
        }
        if (targetLower.startsWith("about:blank")) {
            return true
        }
        if (targetLower.startsWith("holoweb://")) {
            val originIsInternal = originUrl.isNullOrBlank() || originUrl.trim().lowercase(Locale.US).startsWith("holoweb://")
            return originIsInternal || targetLower == "holoweb://home"
        }
        return targetLower.startsWith("http://") ||
            targetLower.startsWith("https://") ||
            targetLower.startsWith("gemini://") ||
            targetLower.startsWith("gopher://") ||
            targetLower.startsWith("finger://")
    }

    fun normalizeUserInput(input: String, defaultSearchEngine: String): String {
        val trimmed = buildString(input.length) {
            for (ch in input.trim()) {
                if (ch.code >= 0x20 && ch.code != 0x7F) append(ch)
            }
        }
        if (trimmed.isEmpty()) return "holoweb://home"
        val lower = trimmed.lowercase(Locale.US)
        if (lower.startsWith("file://") ||
            lower.startsWith("content://") ||
            lower.startsWith("javascript:") ||
            lower.startsWith("data:") ||
            lower.startsWith("vbscript:") ||
            lower.startsWith("intent:")) {
            return "holoweb://blocked"
        }
        if (lower.startsWith("holoweb://") || lower.equals("about:blank")) {
            return trimmed
        }
        if (lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("gemini://") ||
            lower.startsWith("gopher://") ||
            lower.startsWith("finger://")) {
            return trimmed
        }
        if (!trimmed.contains(' ') && (lower == "localhost" || lower.startsWith("localhost:"))) {
            return "http://$trimmed"
        }
        if (!trimmed.contains(' ') && trimmed.contains('.') && !trimmed.startsWith(".")) {
            val hostPart = trimmed.substringBefore('/').substringBefore('?').substringBefore('#')
                .substringBefore(':').lowercase(Locale.US)
            return if (isOnionHost(hostPart)) "http://$trimmed" else "https://$trimmed"
        }
        val encodedQuery = java.net.URLEncoder.encode(trimmed, "UTF-8")
        return when (defaultSearchEngine) {
            "google_udm14" -> "https://www.google.com/search?udm=14&q=$encodedQuery"
            "wikipedia" -> "https://en.m.wikipedia.org/w/index.php?search=$encodedQuery"
            else -> "https://html.duckduckgo.com/html/?q=$encodedQuery"
        }
    }

    fun extractHost(url: String): String {
        return try {
            URI(url).host?.lowercase(Locale.US) ?: ""
        } catch (_: Throwable) {
            ""
        }
    }

    fun isOnionHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val clean = host.trim().trimEnd('.').lowercase(Locale.US)
        return clean == "onion" || clean.endsWith(".onion")
    }

    fun isPrivacyOverlayTld(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val clean = host.trim().trimEnd('.').lowercase(Locale.US)
        return clean == "onion" || clean.endsWith(".onion") ||
            clean == "i2p" || clean.endsWith(".i2p") ||
            clean == "loki" || clean.endsWith(".loki")
    }

    fun isLoopbackHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val clean = host.trim().trimStart('[').trimEnd(']').lowercase(Locale.US)
        return clean == "localhost" || clean == "::1" || clean == "127.0.0.1" || clean.startsWith("127.")
    }

    fun stripUrlUserInfo(rawUrl: String): String {
        return try {
            val u = URI(rawUrl)
            if (u.rawUserInfo.isNullOrEmpty()) return rawUrl
            URI(u.scheme, null, u.host, u.port, u.rawPath, u.rawQuery, u.rawFragment).toString()
        } catch (_: Throwable) {
            rawUrl.replace(Regex("(://)[^/@\\s]+@"), "$1")
        }
    }

    fun isOnionUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val host = extractHost(url)
        if (host.isNotEmpty()) return isOnionHost(host)
        val noScheme = url.trim().substringAfter("://")
        val authority = noScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostOnly = authority.substringBefore(':').lowercase(Locale.US)
        return isOnionHost(hostOnly)
    }

    fun sanitizePrefsSuffix(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '-') sb.append(ch) else sb.append('_')
        }
        return sb.toString().ifEmpty { "local" }
    }
}
