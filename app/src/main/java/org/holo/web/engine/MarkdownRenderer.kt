/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

import java.net.URI
import java.util.Locale

/**
 * Pure-Kotlin CommonMark/GFM subset & plain text renderer generating clean semantic HTML
 * for HoloWeb's Native Holo Canvas without any external runtime libraries.
 */
object MarkdownRenderer {

    fun isMarkdownUrlOrMime(url: String, contentType: String): Boolean {
        val mime = contentType.substringBefore(';').trim().lowercase(Locale.US)
        if (mime == "text/markdown" || mime == "text/x-markdown" || mime == "application/markdown") {
            return true
        }
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return cleanPath.endsWith(".md") || cleanPath.endsWith(".markdown")
    }

    fun isPlainTextUrlOrMime(url: String, contentType: String): Boolean {
        val mime = contentType.substringBefore(';').trim().lowercase(Locale.US)
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        if (cleanPath.endsWith(".md") || cleanPath.endsWith(".markdown") ||
            cleanPath.endsWith(".json") || cleanPath.endsWith(".xml")
        ) {
            return false
        }
        return mime == "text/plain" || cleanPath.endsWith(".txt") || cleanPath.endsWith(".log")
    }

    fun plainTextToHtml(title: String, rawText: String): String {
        return buildString(minOf(rawText.length + 512, 1_500_000)) {
            append("<!doctype html><html><head><meta charset=\"utf-8\"><title>")
            append(escapeHtml(title.ifEmpty { "Plain Text Document" }))
            append("</title></head><body>")
            append("<h2>").append(escapeHtml(title.ifEmpty { "Plain Text Document" })).append("</h2>")
            append("<pre>").append(escapeHtml(rawText.take(600_000))).append("</pre>")
            append("</body></html>")
        }
    }

    fun markdownToHtml(title: String, mdText: String, baseUrl: String = ""): String {
        val lines = mdText.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = StringBuilder(minOf(mdText.length * 2 + 512, 1_500_000))
        out.append("<!doctype html><html><head><meta charset=\"utf-8\"><title>")
        out.append(escapeHtml(title.ifEmpty { "Markdown Reader" }))
        out.append("</title></head><body>")

        var i = 0
        var inCodeBlock = false
        var codeFenceLang = ""
        val codeBuf = StringBuilder()

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            // Fenced code blocks ```lang
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                if (!inCodeBlock) {
                    inCodeBlock = true
                    codeFenceLang = trimmed.substring(3).trim()
                    codeBuf.setLength(0)
                } else {
                    inCodeBlock = false
                    out.append("<pre><code")
                    if (codeFenceLang.isNotEmpty()) {
                        out.append(" class=\"language-").append(escapeHtml(codeFenceLang)).append("\"")
                    }
                    out.append(">")
                    out.append(escapeHtml(codeBuf.toString().trimEnd('\n')))
                    out.append("</code></pre>")
                }
                i++
                continue
            }
            if (inCodeBlock) {
                codeBuf.append(line).append('\n')
                i++
                continue
            }

            if (trimmed.isEmpty()) {
                i++
                continue
            }

            // Horizontal rule
            if (trimmed.matches(Regex("^([-*_])\\1{2,}$"))) {
                out.append("<hr/>")
                i++
                continue
            }

            // Headings # .. ######
            val hMatch = Regex("^(#{1,6})\\s+(.+?)\\s*#*$").find(trimmed)
            if (hMatch != null) {
                val lvl = hMatch.groupValues[1].length.coerceIn(1, 6)
                out.append("<h").append(lvl).append(">")
                    .append(renderInline(hMatch.groupValues[2], baseUrl))
                    .append("</h").append(lvl).append(">")
                i++
                continue
            }

            // GFM pipe tables
            if (trimmed.contains('|') && i + 1 < lines.size &&
                lines[i + 1].trim().matches(Regex("^\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)+\\|?$"))
            ) {
                val headers = splitTableRow(trimmed)
                out.append("<table><thead><tr>")
                for (h in headers) {
                    out.append("<th>").append(renderInline(h, baseUrl)).append("</th>")
                }
                out.append("</tr></thead><tbody>")
                i += 2
                while (i < lines.size && lines[i].trim().contains('|') && lines[i].trim().isNotEmpty()) {
                    val cells = splitTableRow(lines[i].trim())
                    out.append("<tr>")
                    for (c in cells) {
                        out.append("<td>").append(renderInline(c, baseUrl)).append("</td>")
                    }
                    out.append("</tr>")
                    i++
                }
                out.append("</tbody></table>")
                continue
            }

            // Blockquote >
            if (trimmed.startsWith(">")) {
                val bq = StringBuilder()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    bq.append(lines[i].trim().removePrefix(">").trim()).append(' ')
                    i++
                }
                out.append("<blockquote><p>").append(renderInline(bq.toString().trim(), baseUrl)).append("</p></blockquote>")
                continue
            }

            // Unordered list - / * / +
            if (trimmed.matches(Regex("^[-*+]\\s+.+$"))) {
                out.append("<ul>")
                while (i < lines.size && lines[i].trim().matches(Regex("^[-*+]\\s+.+$"))) {
                    val itemText = lines[i].trim().substring(2).trim()
                    out.append("<li>").append(renderInline(itemText, baseUrl)).append("</li>")
                    i++
                }
                out.append("</ul>")
                continue
            }

            // Ordered list 1.
            if (trimmed.matches(Regex("^\\d+\\.\\s+.+$"))) {
                out.append("<ol>")
                while (i < lines.size && lines[i].trim().matches(Regex("^\\d+\\.\\s+.+$"))) {
                    val itemText = lines[i].trim().replaceFirst(Regex("^\\d+\\.\\s+"), "")
                    out.append("<li>").append(renderInline(itemText, baseUrl)).append("</li>")
                    i++
                }
                out.append("</ol>")
                continue
            }

            // Paragraph
            val para = StringBuilder()
            while (i < lines.size) {
                val cur = lines[i].trim()
                if (cur.isEmpty() || cur.startsWith("#") || cur.startsWith(">") ||
                    cur.startsWith("```") || cur.startsWith("~~~") ||
                    cur.matches(Regex("^[-*+]\\s+.+$")) || cur.matches(Regex("^\\d+\\.\\s+.+$"))
                ) {
                    break
                }
                if (para.isNotEmpty()) para.append(' ')
                para.append(cur)
                i++
            }
            out.append("<p>").append(renderInline(para.toString(), baseUrl)).append("</p>")
        }

        if (inCodeBlock && codeBuf.isNotEmpty()) {
            out.append("<pre><code>").append(escapeHtml(codeBuf.toString())).append("</code></pre>")
        }
        out.append("</body></html>")
        return out.toString()
    }

    private fun splitTableRow(row: String): List<String> {
        val stripped = row.trim().removePrefix("|").removeSuffix("|")
        return stripped.split('|').map { it.trim() }
    }

    private fun renderInline(raw: String, baseUrl: String): String {
        val escaped = escapeHtml(raw)
        var res = escaped
        // Images ![alt](url)
        res = Regex("!\\[([^\\]]*)\\]\\(([^)\\s]+)\\)").replace(res) { m ->
            val alt = m.groupValues[1]
            val resolved = resolveUrl(baseUrl, m.groupValues[2])
            "<img src=\"${escapeAttr(resolved)}\" alt=\"$alt\"/>"
        }
        // Links [label](url)
        res = Regex("\\[([^\\]]+)\\]\\(([^)\\s]+)\\)").replace(res) { m ->
            val label = m.groupValues[1]
            val resolved = resolveUrl(baseUrl, m.groupValues[2])
            "<a href=\"${escapeAttr(resolved)}\">$label</a>"
        }
        // Inline code `code`
        res = Regex("`([^`]+)`").replace(res) { m ->
            "<code>${m.groupValues[1]}</code>"
        }
        // Bold **text** or __text__
        res = Regex("\\*\\*([^*]+)\\*\\*").replace(res) { m ->
            "<strong>${m.groupValues[1]}</strong>"
        }
        res = Regex("__([^_]+)__").replace(res) { m ->
            "<strong>${m.groupValues[1]}</strong>"
        }
        // Italic *text*
        res = Regex("(?<!\\*)\\*([^*]+)\\*(?!\\*)").replace(res) { m ->
            "<em>${m.groupValues[1]}</em>"
        }
        return res
    }

    private fun resolveUrl(baseUrl: String, target: String): String {
        val unescaped = target.replace("&amp;", "&").trim()
        if (unescaped.startsWith("http://") || unescaped.startsWith("https://")) return unescaped
        if (baseUrl.isBlank()) return unescaped
        return try {
            val resolved = URI(baseUrl).resolve(unescaped).toString()
            if (resolved.startsWith("http://") || resolved.startsWith("https://")) resolved else "#"
        } catch (_: Throwable) {
            unescaped
        }
    }

    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun escapeAttr(raw: String): String = escapeHtml(raw).replace("\"", "&quot;")
}
