/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.security

import java.net.URI
import java.util.Locale

/**
 * First-Party Isolation (FPI) helper for partitioning cookies and storage
 * by the top-level registrable domain rather than solely by resource host.
 */
object FirstPartyIsolation {

    private val TWO_LEVEL_SLDS = hashSetOf(
        "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk", "net.uk",
        "com.tr", "org.tr", "net.tr", "gov.tr", "edu.tr", "bel.tr",
        "com.au", "net.au", "org.au", "edu.au",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
        "com.br", "org.br", "net.br", "gov.br",
        "com.cn", "net.cn", "org.cn", "edu.cn",
        "co.in", "org.in", "net.in", "ac.in",
        "co.nz", "org.nz", "co.za", "com.mx", "com.ar",
        "com.sg", "com.my", "com.hk", "co.kr", "com.tw",
        "com.ua", "org.ua", "co.id", "com.pk", "com.ng"
    )

    fun extractRegistrableDomain(urlOrHost: String): String {
        val raw = urlOrHost.trim()
        if (raw.isEmpty()) return ""
        val host = if (raw.contains("://")) {
            try {
                URI(raw).host?.lowercase(Locale.US) ?: ""
            } catch (_: Throwable) {
                ""
            }
        } else {
            raw.substringBefore('/').substringBefore(':').lowercase(Locale.US)
        }.trimEnd('.')

        if (host.isEmpty()) return ""
        if (host == "localhost" || isIpLiteral(host)) return host

        val labels = host.split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2) return labels.joinToString(".")

        val lastTwo = "${labels[labels.size - 2]}.${labels[labels.size - 1]}"
        return if (lastTwo in TWO_LEVEL_SLDS && labels.size >= 3) {
            "${labels[labels.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }

    fun buildCookieScope(
        profileId: String,
        topLevelUrlOrHost: String,
        targetHost: String,
        fpiEnabled: Boolean
    ): String {
        val cleanProfile = profileId.ifEmpty { "daily" }
        val cleanTarget = targetHost.trim().lowercase(Locale.US)
        if (!fpiEnabled) {
            return "$cleanProfile::$cleanTarget"
        }
        val topSite = extractRegistrableDomain(topLevelUrlOrHost)
            .ifEmpty { extractRegistrableDomain(cleanTarget) }
            .ifEmpty { cleanTarget }
        return "$cleanProfile::fpi::$topSite"
    }

    private fun isIpLiteral(host: String): Boolean {
        return host.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")) || host.contains(':')
    }
}
