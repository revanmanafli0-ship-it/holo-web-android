/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.security

import org.holo.web.engine.HtmlParser
import java.net.URI
import java.util.Locale

/**
 * Passive Subresource Integrity (SRI) and Mixed Content security auditor.
 */
object IntegrityAuditAnalyzer {

    data class AuditItem(
        val tag: String,
        val url: String,
        val issue: String,
        val isActiveRisk: Boolean
    )

    data class AuditReport(
        val pageUrl: String,
        val isHttpsPage: Boolean,
        val activeMixedContent: List<AuditItem>,
        val passiveMixedContent: List<AuditItem>,
        val missingSriResources: List<AuditItem>,
        val weakSriResources: List<AuditItem>,
        val totalExternalSubresources: Int
    ) {
        val hasMixedContent: Boolean get() = activeMixedContent.isNotEmpty() || passiveMixedContent.isNotEmpty()
        val hasIssues: Boolean get() = hasMixedContent || missingSriResources.isNotEmpty() || weakSriResources.isNotEmpty()
    }

    private val ACTIVE_MIXED_TAGS = hashSetOf("script", "iframe", "link", "object", "embed", "form")
    private val SRI_HASH_REGEX = Regex("^(sha256|sha384|sha512)-[A-Za-z0-9+/=]{16,}$", RegexOption.IGNORE_CASE)

    fun analyze(pageUrl: String, doc: HtmlParser.ParsedDocument?): AuditReport {
        val lowerPage = pageUrl.trim().lowercase(Locale.US)
        val isHttps = lowerPage.startsWith("https://")
        val pageHost = SecurityPolicy.extractHost(pageUrl).lowercase(Locale.US)
        val activeMixed = ArrayList<AuditItem>()
        val passiveMixed = ArrayList<AuditItem>()
        val missingSri = ArrayList<AuditItem>()
        val weakSri = ArrayList<AuditItem>()
        var externalCount = 0

        if (doc == null) {
            return AuditReport(pageUrl, isHttps, activeMixed, passiveMixed, missingSri, weakSri, 0)
        }

        val stack = ArrayList<HtmlParser.ElementNode>(64)
        stack.add(doc.root)
        while (stack.isNotEmpty()) {
            val el = stack.removeAt(stack.size - 1)
            for (i in el.children.size - 1 downTo 0) {
                val c = el.children[i]
                if (c is HtmlParser.ElementNode) stack.add(c)
            }

            val rawRef = when (el.tag) {
                "script", "img", "iframe", "video", "audio", "source", "embed" -> el.attrs["src"]
                "link" -> {
                    val rel = el.attrs["rel"]?.lowercase(Locale.US) ?: ""
                    if (rel.contains("stylesheet") || rel.contains("modulepreload") || rel.contains("preload")) {
                        el.attrs["href"]
                    } else null
                }
                "object" -> el.attrs["data"]
                "form" -> el.attrs["action"]
                else -> null
            }?.trim().orEmpty()

            if (rawRef.isEmpty() || rawRef.startsWith("data:", true) || rawRef.startsWith("#")) continue

            val resolved = try {
                URI(pageUrl).resolve(rawRef).toString()
            } catch (_: Throwable) {
                rawRef
            }
            val lowerRes = resolved.lowercase(Locale.US)

            if (isHttps && lowerRes.startsWith("http://")) {
                val isActive = if (el.tag == "link") {
                    val rel = el.attrs["rel"]?.lowercase(Locale.US) ?: ""
                    rel.contains("stylesheet") || rel.contains("import")
                } else {
                    el.tag in ACTIVE_MIXED_TAGS
                }
                val item = AuditItem(
                    tag = el.tag,
                    url = resolved,
                    issue = if (isActive) "Active Mixed Content (unencrypted HTTP)" else "Passive Mixed Content (unencrypted HTTP)",
                    isActiveRisk = isActive
                )
                if (isActive) activeMixed.add(item) else passiveMixed.add(item)
            }

            val isSriTarget = el.tag == "script" || (el.tag == "link" && (el.attrs["rel"]?.contains("stylesheet", true) == true))
            if (isSriTarget && (lowerRes.startsWith("https://") || lowerRes.startsWith("http://"))) {
                val resHost = SecurityPolicy.extractHost(resolved).lowercase(Locale.US)
                val isExternal = resHost.isNotEmpty() && resHost != pageHost
                if (isExternal) {
                    externalCount++
                    val integrity = el.attrs["integrity"]?.trim().orEmpty()
                    if (integrity.isEmpty()) {
                        missingSri.add(
                            AuditItem(
                                tag = el.tag,
                                url = resolved,
                                issue = "Missing integrity=\"sha384-...\" (SRI)",
                                isActiveRisk = false
                            )
                        )
                    } else {
                        val tokens = integrity.split(Regex("\\s+")).filter { it.isNotEmpty() }
                        val hasValidToken = tokens.any { SRI_HASH_REGEX.matches(it) }
                        val onlySha256 = hasValidToken && tokens.all { it.startsWith("sha256-", true) }
                        val crossorigin = el.attrs["crossorigin"]?.trim().orEmpty()
                        if (!hasValidToken) {
                            weakSri.add(AuditItem(el.tag, resolved, "Malformed SRI integrity attribute: $integrity", true))
                        } else if (crossorigin.isEmpty()) {
                            weakSri.add(AuditItem(el.tag, resolved, "SRI present without crossorigin attribute", false))
                        } else if (onlySha256) {
                            weakSri.add(AuditItem(el.tag, resolved, "SRI uses sha256 (sha384/sha512 recommended)", false))
                        }
                    }
                }
            }
        }

        return AuditReport(
            pageUrl = pageUrl,
            isHttpsPage = isHttps,
            activeMixedContent = activeMixed,
            passiveMixedContent = passiveMixed,
            missingSriResources = missingSri,
            weakSriResources = weakSri,
            totalExternalSubresources = externalCount
        )
    }

    fun formatReport(report: AuditReport): String = buildString {
        append("=== INTEGRITY & MIXED CONTENT AUDIT ===\n")
        append("Target: ").append(report.pageUrl).append('\n')
        append("HTTPS Context: ").append(if (report.isHttpsPage) "YES" else "NO (Plaintext page)").append('\n')
        append("External Script/Style Subresources: ").append(report.totalExternalSubresources).append("\n\n")

        append("=== ACTIVE MIXED CONTENT (${report.activeMixedContent.size}) ===\n")
        if (report.activeMixedContent.isEmpty()) append("(none)\n")
        else report.activeMixedContent.forEach {
            append("[!] <").append(it.tag).append("> ").append(it.url).append('\n')
        }

        append("\n=== PASSIVE MIXED CONTENT (${report.passiveMixedContent.size}) ===\n")
        if (report.passiveMixedContent.isEmpty()) append("(none)\n")
        else report.passiveMixedContent.forEach {
            append("[*] <").append(it.tag).append("> ").append(it.url).append('\n')
        }

        append("\n=== MISSING SRI HASH (${report.missingSriResources.size}) ===\n")
        if (report.missingSriResources.isEmpty()) append("(all external scripts/styles verified with SRI)\n")
        else report.missingSriResources.forEach {
            append("• <").append(it.tag).append("> ").append(it.url).append('\n')
        }

        if (report.weakSriResources.isNotEmpty()) {
            append("\n=== SRI CONFIGURATION NOTES (${report.weakSriResources.size}) ===\n")
            report.weakSriResources.forEach {
                append("• <").append(it.tag).append("> ").append(it.issue).append(" -> ").append(it.url).append('\n')
            }
        }
    }
}
