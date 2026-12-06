/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

import org.holo.web.net.TlsNetworkClient
import org.holo.web.storage.HoloDatabaseHelper

class UrlRewriteEngine(private val db: HoloDatabaseHelper) {

    data class RewriteOutcome(
        val url: String,
        val userAgent: String,
        val appliedRuleName: String?
    )

    fun rewrite(
        inputUrl: String,
        classicWebMode: Boolean = true,
        defaultUserAgent: String = TlsNetworkClient.DEFAULT_USER_AGENT
    ): RewriteOutcome {
        var currentUrl = inputUrl
        var ua = defaultUserAgent
        var appliedName: String? = null

        val rules = db.getEnabledRewriteRules()
        for (rule in rules) {
            if (!classicWebMode && rule.id <= 4L) {
                continue
            }
            try {
                if (rule.replacementPattern.contains("udm=14") && currentUrl.contains("udm=14")) {
                    continue
                }
                val regex = Regex(rule.urlRegex)
                if (regex.matches(currentUrl)) {
                    currentUrl = regex.replace(currentUrl, rule.replacementPattern)
                    if (!rule.customUserAgent.isNullOrEmpty()) {
                        ua = rule.customUserAgent
                    }
                    appliedName = rule.ruleName
                    break
                }
            } catch (_: Throwable) {
                // Ignore malformed user-supplied regex safely
            }
        }
        return RewriteOutcome(currentUrl, ua, appliedName)
    }
}
