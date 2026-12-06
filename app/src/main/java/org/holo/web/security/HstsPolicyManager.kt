/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.security

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * HTTP Strict Transport Security (HSTS) preload & dynamic header enforcer
 * with SSL-stripping / HTTP downgrade protection.
 */
class HstsPolicyManager {

    data class HstsEntry(
        val host: String,
        val expiresAtMs: Long,
        val includeSubDomains: Boolean,
        val preloaded: Boolean
    )

    private val entries = ConcurrentHashMap<String, HstsEntry>()

    companion object {
        private val PRELOAD_HOSTS = hashSetOf(
            "google.com", "www.google.com", "github.com", "gist.github.com",
            "wikipedia.org", "en.wikipedia.org", "archive.org", "web.archive.org",
            "duckduckgo.com", "html.duckduckgo.com", "cloudflare.com",
            "mozilla.org", "developer.mozilla.org", "eff.org", "torproject.org",
            "signal.org", "proton.me", "kernel.org", "f-droid.org", "fsf.org",
            "gnu.org", "debian.org", "archlinux.org"
        )
    }

    fun recordFromHeader(host: String, headerValues: List<String>?) {
        if (headerValues.isNullOrEmpty()) return
        val cleanHost = host.trim().lowercase(Locale.US)
        if (cleanHost.isEmpty() || SecurityPolicy.isOnionHost(cleanHost)) return
        for (raw in headerValues) {
            val lower = raw.lowercase(Locale.US)
            val maxAgeMatch = Regex("max-age\\s*=\\s*(\\d+)").find(lower) ?: continue
            val maxAgeSec = maxAgeMatch.groupValues[1].toLongOrNull() ?: continue
            val incSub = lower.contains("includesubdomains")
            if (maxAgeSec <= 0L) {
                entries.remove(cleanHost)
            } else {
                entries[cleanHost] = HstsEntry(
                    host = cleanHost,
                    expiresAtMs = System.currentTimeMillis() + minOf(maxAgeSec, 365L * 24 * 3600) * 1000L,
                    includeSubDomains = incSub,
                    preloaded = false
                )
            }
        }
    }

    fun isProtected(host: String): Boolean {
        val cleanHost = host.trim().lowercase(Locale.US)
        if (cleanHost.isEmpty() || SecurityPolicy.isOnionHost(cleanHost)) return false
        if (PRELOAD_HOSTS.contains(cleanHost)) return true
        for (preload in PRELOAD_HOSTS) {
            if (cleanHost.endsWith(".$preload")) return true
        }
        val now = System.currentTimeMillis()
        entries[cleanHost]?.let {
            if (it.expiresAtMs > now) return true
            entries.remove(cleanHost)
        }
        var dot = cleanHost.indexOf('.')
        while (dot > 0 && dot + 1 < cleanHost.length) {
            val parent = cleanHost.substring(dot + 1)
            entries[parent]?.let {
                if (it.includeSubDomains && it.expiresAtMs > now) return true
            }
            dot = cleanHost.indexOf('.', dot + 1)
        }
        return false
    }

    fun upgradeIfProtected(url: String): Pair<String, Boolean> {
        val lower = url.trim().lowercase(Locale.US)
        if (!lower.startsWith("http://")) return url to false
        val host = SecurityPolicy.extractHost(url)
        if (SecurityPolicy.isOnionHost(host)) return url to false
        if (isProtected(host)) {
            return ("https://" + url.trim().substring(7)) to true
        }
        return url to false
    }

    fun statusSummary(host: String, headerValues: List<String>?): String {
        val clean = host.trim().lowercase(Locale.US)
        val preloaded = PRELOAD_HOSTS.contains(clean) || PRELOAD_HOSTS.any { clean.endsWith(".$it") }
        val dyn = entries[clean]
        val hdr = headerValues?.firstOrNull()
        return when {
            preloaded && hdr != null -> "Preloaded + Header ($hdr)"
            preloaded -> "Preloaded (Downgrade Blocked)"
            dyn != null -> "Active (includeSubDomains=${dyn.includeSubDomains})"
            hdr != null -> "Header Seen ($hdr)"
            else -> "Not Present"
        }
    }
}
