/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.inspector

import org.holo.web.engine.HtmlParser
import java.net.URI
import java.util.Locale

/**
 * Passive forensic & recon analyzer (:links / :map / :media).
 * Extracts internal/external links, subdomains, API endpoints, HTML/JS comments,
 * embedded forms, and direct audio/video/high-res image streams.
 */
object PassiveReconAnalyzer {

    data class FormSummary(
        val action: String,
        val method: String,
        val fields: List<String>
    )

    data class MediaItem(
        val kind: String, // VIDEO, AUDIO, IMAGE
        val url: String,
        val label: String
    )

    data class ReconReport(
        val internalLinks: List<String>,
        val externalLinks: List<String>,
        val subdomains: List<String>,
        val apiEndpoints: List<String>,
        val comments: List<String>,
        val forms: List<FormSummary>,
        val mediaItems: List<MediaItem>
    )

    private val API_ENDPOINT_REGEX = Regex(
        """["']((?:https?://[^"'\s<>]+)?/(?:api|v[1-9]|graphql|rest|wp-json|oauth|auth|ajax|rpc)[/a-zA-Z0-9_\-.?=&%]*)["']""",
        RegexOption.IGNORE_CASE
    )
    private val MEDIA_URL_REGEX = Regex(
        """https?://[^\s"'<>()]+\.(?:mp4|m3u8|mpd|webm|mkv|mp3|ogg|flac|wav|m4a)(?:\?[^\s"'<>()]*)?""",
        RegexOption.IGNORE_CASE
    )
    private val HTML_COMMENT_REGEX = Regex("""<!--([\s\S]*?)-->""")

    fun analyze(html: String, doc: HtmlParser.ParsedDocument?, pageUrl: String): ReconReport {
        val baseHost = try { URI(pageUrl).host?.lowercase(Locale.US) ?: "" } catch (_: Throwable) { "" }
        val rootDomain = extractRegistrableDomain(baseHost)

        val internal = LinkedHashSet<String>()
        val external = LinkedHashSet<String>()
        val subdomains = LinkedHashSet<String>()
        val apis = LinkedHashSet<String>()
        val comments = ArrayList<String>()
        val forms = ArrayList<FormSummary>()
        val media = LinkedHashMap<String, MediaItem>()

        fun classifyUrl(raw: String) {
            val resolved = resolveUrl(pageUrl, raw) ?: return
            val h = try { URI(resolved).host?.lowercase(Locale.US) ?: "" } catch (_: Throwable) { "" }
            if (h.isEmpty() || h == baseHost) {
                internal.add(resolved)
            } else {
                external.add(resolved)
                if (rootDomain.isNotEmpty() && (h == rootDomain || h.endsWith(".$rootDomain"))) {
                    subdomains.add(h)
                }
            }
            if (resolved.contains("/api/", true) || resolved.contains("/graphql", true) ||
                resolved.contains("/v1/", true) || resolved.contains("/v2/", true)
            ) {
                apis.add(resolved)
            }
        }

        if (doc != null) {
            walkDom(doc.root, pageUrl, ::classifyUrl, forms, media)
            for (s in doc.scripts) {
                for (m in API_ENDPOINT_REGEX.findAll(s)) {
                    apis.add(m.groupValues[1])
                }
                for (m in MEDIA_URL_REGEX.findAll(s)) {
                    val u = m.value
                    val kind = if (u.contains(".mp3", true) || u.contains(".ogg", true) || u.contains(".flac", true) || u.contains(".wav", true) || u.contains(".m4a", true)) "AUDIO" else "VIDEO"
                    media[u] = MediaItem(kind, u, u.substringAfterLast('/').substringBefore('?'))
                }
            }
        }

        for (m in API_ENDPOINT_REGEX.findAll(html)) {
            apis.add(m.groupValues[1])
        }
        for (m in MEDIA_URL_REGEX.findAll(html)) {
            val u = m.value
            if (!media.containsKey(u)) {
                val kind = if (u.contains(".mp3", true) || u.contains(".ogg", true) || u.contains(".flac", true) || u.contains(".wav", true) || u.contains(".m4a", true)) "AUDIO" else "VIDEO"
                media[u] = MediaItem(kind, u, u.substringAfterLast('/').substringBefore('?'))
            }
        }
        for (m in HTML_COMMENT_REGEX.findAll(html)) {
            val c = m.groupValues[1].trim().replace(Regex("\\s+"), " ")
            if (c.isNotEmpty() && comments.size < 60) {
                comments.add(c.take(180))
            }
        }

        return ReconReport(
            internalLinks = internal.take(120),
            externalLinks = external.take(120),
            subdomains = subdomains.toList(),
            apiEndpoints = apis.take(80),
            comments = comments,
            forms = forms.take(40),
            mediaItems = media.values.take(80)
        )
    }

    private fun walkDom(
        node: HtmlParser.ElementNode,
        baseUrl: String,
        onUrl: (String) -> Unit,
        forms: MutableList<FormSummary>,
        media: MutableMap<String, MediaItem>
    ) {
        when (node.tag) {
            "a" -> node.attrs["href"]?.let(onUrl)
            "script" -> node.attrs["src"]?.let(onUrl)
            "iframe" -> node.attrs["src"]?.let(onUrl)
            "link" -> node.attrs["href"]?.let(onUrl)
            "video" -> {
                val src = node.attrs["src"]
                if (!src.isNullOrBlank()) {
                    resolveUrl(baseUrl, src)?.let { media[it] = MediaItem("VIDEO", it, node.attrs["title"] ?: "Video Stream") }
                }
            }
            "audio" -> {
                val src = node.attrs["src"]
                if (!src.isNullOrBlank()) {
                    resolveUrl(baseUrl, src)?.let { media[it] = MediaItem("AUDIO", it, node.attrs["title"] ?: "Audio Stream") }
                }
            }
            "source" -> {
                val src = node.attrs["src"]
                if (!src.isNullOrBlank()) {
                    val mime = node.attrs["type"]?.lowercase(Locale.US) ?: ""
                    val kind = if (mime.startsWith("audio")) "AUDIO" else "VIDEO"
                    resolveUrl(baseUrl, src)?.let { media[it] = MediaItem(kind, it, mime.ifEmpty { "Media Source" }) }
                }
            }
            "img" -> {
                val src = node.attrs["src"] ?: node.attrs["data-src"]
                if (!src.isNullOrBlank() && !src.startsWith("data:")) {
                    resolveUrl(baseUrl, src)?.let {
                        val alt = node.attrs["alt"]?.trim().orEmpty()
                        media[it] = MediaItem("IMAGE", it, alt.ifEmpty { it.substringAfterLast('/').substringBefore('?') })
                    }
                }
            }
            "form" -> {
                val act = resolveUrl(baseUrl, node.attrs["action"] ?: baseUrl) ?: baseUrl
                val method = (node.attrs["method"] ?: "GET").uppercase(Locale.US)
                val fields = ArrayList<String>()
                collectFormFields(node, fields)
                forms.add(FormSummary(act, method, fields))
            }
        }
        for (c in node.children) {
            if (c is HtmlParser.ElementNode) walkDom(c, baseUrl, onUrl, forms, media)
        }
    }

    private fun collectFormFields(node: HtmlParser.ElementNode, out: MutableList<String>) {
        if (node.tag == "input" || node.tag == "textarea" || node.tag == "select") {
            val name = node.attrs["name"] ?: node.attrs["id"] ?: "(unnamed)"
            val type = node.attrs["type"] ?: node.tag
            out.add("$name:$type")
        }
        for (c in node.children) {
            if (c is HtmlParser.ElementNode) collectFormFields(c, out)
        }
    }

    private fun resolveUrl(baseUrl: String, ref: String): String? {
        val t = ref.trim()
        if (t.isEmpty() || t.startsWith("#") || t.startsWith("javascript:", true) || t.startsWith("mailto:", true)) {
            return null
        }
        return try {
            URI(baseUrl).resolve(t).toString()
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractRegistrableDomain(host: String): String {
        val parts = host.split('.').filter { it.isNotEmpty() }
        return if (parts.size >= 2) "${parts[parts.size - 2]}.${parts[parts.size - 1]}" else host
    }
}
