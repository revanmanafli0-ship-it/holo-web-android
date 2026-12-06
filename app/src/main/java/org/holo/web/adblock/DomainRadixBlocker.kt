/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.adblock

import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Memory-compact reversed-domain Radix/Prefix Trie blocker.
 * Blocks ad & tracker domains at pre-DNS / pre-connect stage (`0.0.0.0` sinkhole).
 */
class DomainRadixBlocker {

    private class TrieNode {
        var terminal: Boolean = false
        var children: HashMap<String, TrieNode>? = null
    }

    private val root = TrieNode()
    private val ruleCount = AtomicInteger(0)
    private val ruleDomains = ArrayList<String>()
    private val customDomains = LinkedHashSet<String>()

    @Volatile
    var enabled: Boolean = true

    init {
        loadBuiltInRules()
    }

    @Synchronized
    fun getRuleCount(): Int = ruleCount.get() + customDomains.size

    @Synchronized
    fun exportRulesText(): String = (ruleDomains + customDomains).distinct().joinToString("\n")

    @Synchronized
    fun setCustomDomains(domains: Collection<String>) {
        customDomains.clear()
        for (d in domains) {
            val clean = d.trim().lowercase(Locale.US).substringBefore(':').trimEnd('.')
            if (clean.isNotEmpty() && !clean.startsWith("#")) {
                customDomains.add(clean)
            }
        }
    }

    @Synchronized
    fun addCustomDomain(domain: String) {
        val clean = domain.trim().lowercase(Locale.US).substringBefore(':').trimEnd('.')
        if (clean.isNotEmpty() && !clean.startsWith("#")) {
            customDomains.add(clean)
        }
    }

    @Synchronized
    fun removeCustomDomain(domain: String) {
        val clean = domain.trim().lowercase(Locale.US).substringBefore(':').trimEnd('.')
        customDomains.remove(clean)
    }

    @Synchronized
    fun addDomain(domain: String) {
        val clean = domain.trim().lowercase(Locale.US)
        if (clean.isEmpty() || clean.startsWith("#")) return
        val labels = clean.split('.')
        var current = root
        for (i in labels.size - 1 downTo 0) {
            val label = labels[i]
            if (label.isEmpty()) continue
            var map = current.children
            if (map == null) {
                map = HashMap(2)
                current.children = map
            }
            var next = map[label]
            if (next == null) {
                next = TrieNode()
                map[label] = next
            }
            current = next
        }
        if (!current.terminal) {
            current.terminal = true
            ruleDomains.add(clean)
            ruleCount.incrementAndGet()
        }
    }

    fun isBlocked(host: String?): Boolean {
        if (!enabled || host.isNullOrEmpty()) return false
        val clean = host.trim()
            .lowercase(Locale.US)
            .substringBefore(':')
            .trimEnd('.')
        if (clean.isEmpty()) return false
        synchronized(this) {
            for (custom in customDomains) {
                if (clean == custom || clean.endsWith(".$custom")) {
                    return true
                }
            }
        }
        val labels = clean.split('.')
        var current = root
        for (i in labels.size - 1 downTo 0) {
            val label = labels[i]
            if (label.isEmpty()) continue
            val map = current.children ?: return false
            val next = map[label] ?: return false
            if (next.terminal) {
                return true
            }
            current = next
        }
        return false
    }

    private fun loadBuiltInRules() {
        val coreTrackers = arrayOf(
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "google-analytics.com",
            "googletagmanager.com",
            "adservice.google.com",
            "pagead2.googlesyndication.com",
            "analytics.tiktok.com",
            "ads.tiktok.com",
            "connect.facebook.net",
            "pixel.facebook.com",
            "an.facebook.com",
            "ads.twitter.com",
            "ads-api.twitter.com",
            "analytics.twitter.com",
            "bat.bing.com",
            "ads.linkedin.com",
            "px.ads.linkedin.com",
            "adnxs.com",
            "criteo.com",
            "criteo.net",
            "outbrain.com",
            "taboola.com",
            "scorecardresearch.com",
            "quantserve.com",
            "omtrdc.net",
            "demdex.net",
            "pubmatic.com",
            "rubiconproject.com",
            "openx.net",
            "casalemedia.com",
            "hotjar.com",
            "mixpanel.com",
            "segment.io",
            "segment.com",
            "amplitude.com",
            "mc.yandex.ru",
            "an.yandex.ru",
            "ads.yahoo.com",
            "gemini.yahoo.com",
            "amazon-adsystem.com",
            "branch.io",
            "app.link",
            "adjust.com",
            "appsflyer.com",
            "sentry.io",
            "bugsnag.com",
            "newrelic.com",
            "nr-data.net",
            "chartbeat.com",
            "moatads.com",
            "chartboost.com",
            "unityads.unity3d.com",
            "applovin.com"
        )
        for (domain in coreTrackers) {
            addDomain(domain)
        }
    }
}
