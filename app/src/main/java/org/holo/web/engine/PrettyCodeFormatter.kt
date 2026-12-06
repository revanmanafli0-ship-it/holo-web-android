/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import java.util.Locale

/**
 * Pure-Kotlin JSON, XML, and HTML pretty-printer, syntax highlighter, and collapsible tree parser.
 * Memory-safe with depth & node caps so huge API responses never exhaust 192 MB RAM.
 */
object PrettyCodeFormatter {

    enum class Format { JSON, XML, HTML, NONE }

    class TreeNode(
        val id: Int,
        val key: String,
        val summary: String,
        val valueType: String, // "object", "array", "element", "value", "text"
        val depth: Int,
        val children: MutableList<TreeNode> = ArrayList(),
        var expanded: Boolean = depth < 2
    )

    fun detectFormat(url: String, contentType: String, body: String): Format {
        val mime = contentType.substringBefore(';').trim().lowercase(Locale.US)
        val cleanUrl = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        if (mime.contains("json") || cleanUrl.endsWith(".json")) return Format.JSON
        if (mime == "text/xml" || mime == "application/xml" || mime.endsWith("+xml") ||
            cleanUrl.endsWith(".xml") || cleanUrl.endsWith(".rss") || cleanUrl.endsWith(".atom") ||
            cleanUrl.endsWith(".svg")
        ) return Format.XML
        if (mime.contains("html") || cleanUrl.endsWith(".html") || cleanUrl.endsWith(".htm")) {
            return Format.HTML
        }
        val trimmed = body.trimStart()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) return Format.JSON
        if (trimmed.startsWith("<?xml")) return Format.XML
        if (trimmed.startsWith("<!doctype html", ignoreCase = true) || trimmed.startsWith("<html", ignoreCase = true)) {
            return Format.HTML
        }
        if (trimmed.startsWith("<") && trimmed.contains(">")) return Format.XML
        return Format.NONE
    }

    fun isStructuredApiResponse(url: String, contentType: String, body: String): Boolean {
        val fmt = detectFormat(url, contentType, body)
        return fmt == Format.JSON || fmt == Format.XML
    }

    fun prettyPrint(raw: String, format: Format): String {
        return when (format) {
            Format.JSON -> prettyPrintJson(raw)
            Format.XML, Format.HTML -> prettyPrintMarkup(raw)
            Format.NONE -> raw
        }
    }

    fun prettyHtmlPage(title: String, raw: String, format: Format): String {
        val formatted = prettyPrint(raw, format)
        val label = when (format) {
            Format.JSON -> "JSON Pretty-Printer"
            Format.XML -> "XML Pretty-Printer"
            Format.HTML -> "HTML Formatter"
            Format.NONE -> "Source"
        }
        return buildString(minOf(formatted.length + 1024, 1_500_000)) {
            append("<!doctype html><html><head><meta charset=\"utf-8\"><title>")
            append(escapeHtml(title.ifEmpty { label }))
            append("</title></head><body>")
            append("<h2>").append(escapeHtml(label)).append("</h2>")
            append("<p>").append(escapeHtml(title)).append(" · ").append(raw.length).append(" chars</p>")
            append("<pre><code>")
            append(escapeHtml(formatted.take(400_000)))
            append("</code></pre>")
            append("</body></html>")
        }
    }

    fun prettyPrintJson(raw: String): String {
        val src = raw.trim()
        if (src.isEmpty()) return ""
        val sb = StringBuilder(minOf(src.length * 2, 1_500_000))
        var indent = 0
        var inString = false
        var escaped = false
        var i = 0
        while (i < src.length && sb.length < 1_500_000) {
            val c = src[i]
            if (inString) {
                sb.append(c)
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
                i++
                continue
            }
            when (c) {
                '"' -> {
                    inString = true
                    sb.append(c)
                }
                '{', '[' -> {
                    sb.append(c)
                    // Peek ahead skipping whitespace for empty {} or []
                    var j = i + 1
                    while (j < src.length && src[j].isWhitespace()) j++
                    val closeChar = if (c == '{') '}' else ']'
                    if (j < src.length && src[j] == closeChar) {
                        sb.append(closeChar)
                        i = j + 1
                        continue
                    }
                    indent++
                    sb.append('\n')
                    appendIndent(sb, indent)
                }
                '}', ']' -> {
                    indent = maxOf(0, indent - 1)
                    sb.append('\n')
                    appendIndent(sb, indent)
                    sb.append(c)
                }
                ',' -> {
                    sb.append(",\n")
                    appendIndent(sb, indent)
                }
                ':' -> sb.append(": ")
                else -> if (!c.isWhitespace()) sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    fun prettyPrintMarkup(raw: String): String {
        val src = raw.trim()
        if (src.isEmpty()) return ""
        val tokens = tokenizeMarkup(src)
        val sb = StringBuilder(minOf(src.length * 2, 1_500_000))
        var indent = 0
        val voidTags = hashSetOf(
            "area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr"
        )
        for (tok in tokens) {
            if (sb.length >= 1_500_000) break
            val t = tok.trim()
            if (t.isEmpty()) continue
            if (t.startsWith("</")) {
                indent = maxOf(0, indent - 1)
                appendIndent(sb, indent)
                sb.append(t).append('\n')
            } else if (t.startsWith("<?") || t.startsWith("<!") || t.endsWith("/>")) {
                appendIndent(sb, indent)
                sb.append(t).append('\n')
            } else if (t.startsWith("<")) {
                val tagName = t.substring(1).substringBefore(' ').substringBefore('>').substringBefore('/').lowercase(Locale.US)
                appendIndent(sb, indent)
                sb.append(t).append('\n')
                if (tagName.isNotEmpty() && tagName !in voidTags) {
                    indent = minOf(48, indent + 1)
                }
            } else {
                appendIndent(sb, indent)
                sb.append(t.replace(Regex("\\s+"), " ")).append('\n')
            }
        }
        return sb.toString().trimEnd()
    }

    fun parseTree(raw: String, format: Format): List<TreeNode> {
        val idGen = intArrayOf(1)
        return when (format) {
            Format.JSON -> {
                val parser = JsonTreeParser(raw.trim(), idGen)
                val root = parser.parseRoot()
                if (root != null) listOf(root) else emptyList()
            }
            Format.XML, Format.HTML -> parseMarkupTree(raw, idGen)
            Format.NONE -> listOf(
                TreeNode(1, "text", raw.take(120), "text", 0)
            )
        }
    }

    fun flattenVisible(roots: List<TreeNode>): List<TreeNode> {
        val out = ArrayList<TreeNode>()
        fun walk(node: TreeNode) {
            out.add(node)
            if (node.expanded) {
                for (child in node.children) {
                    walk(child)
                }
            }
        }
        for (r in roots) walk(r)
        return out
    }

    fun setAllExpanded(roots: List<TreeNode>, expanded: Boolean) {
        fun walk(node: TreeNode) {
            if (node.children.isNotEmpty()) node.expanded = expanded
            for (c in node.children) walk(c)
        }
        for (r in roots) walk(r)
    }

    fun highlightSyntax(text: String, format: Format, darkTheme: Boolean): SpannableStringBuilder {
        val ssb = SpannableStringBuilder(text)
        val keyColor = if (darkTheme) 0xFF33B5E5.toInt() else 0xFF006699.toInt()
        val strColor = if (darkTheme) 0xFF99CC00.toInt() else 0xFF2E7D32.toInt()
        val numColor = if (darkTheme) 0xFFFFBB33.toInt() else 0xFFE65100.toInt()
        val punctColor = if (darkTheme) 0xFFAAAAAA.toInt() else 0xFF666666.toInt()

        val limit = minOf(text.length, 60_000)
        val slice = text.substring(0, limit)
        if (format == Format.JSON) {
            for (m in Regex("\"((?:\\\\.|[^\"\\\\])*)\"\\s*:").findAll(slice)) {
                ssb.setSpan(ForegroundColorSpan(keyColor), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            for (m in Regex(":\\s*\"((?:\\\\.|[^\"\\\\])*)\"").findAll(slice)) {
                val start = slice.indexOf('"', m.range.first)
                if (start >= 0) {
                    ssb.setSpan(ForegroundColorSpan(strColor), start, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            for (m in Regex(":\\s*(-?[0-9]+(?:\\.[0-9]+)?|true|false|null)").findAll(slice)) {
                ssb.setSpan(ForegroundColorSpan(numColor), m.groups[1]!!.range.first, m.groups[1]!!.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        } else if (format == Format.XML || format == Format.HTML) {
            for (m in Regex("</?([a-zA-Z0-9:_-]+)").findAll(slice)) {
                ssb.setSpan(ForegroundColorSpan(keyColor), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            for (m in Regex("([a-zA-Z0-9:_-]+)=(\"[^\"]*\"|'[^']*')").findAll(slice)) {
                val g1 = m.groups[1]
                val g2 = m.groups[2]
                if (g1 != null) ssb.setSpan(ForegroundColorSpan(numColor), g1.range.first, g1.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (g2 != null) ssb.setSpan(ForegroundColorSpan(strColor), g2.range.first, g2.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            for (m in Regex("/?>").findAll(slice)) {
                ssb.setSpan(ForegroundColorSpan(punctColor), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return ssb
    }

    private fun tokenizeMarkup(src: String): List<String> {
        val tokens = ArrayList<String>()
        var i = 0
        while (i < src.length && tokens.size < 12000) {
            if (src[i] == '<') {
                val end = src.indexOf('>', i)
                if (end < 0) {
                    tokens.add(src.substring(i))
                    break
                }
                tokens.add(src.substring(i, end + 1))
                i = end + 1
            } else {
                val next = src.indexOf('<', i)
                if (next < 0) {
                    tokens.add(src.substring(i))
                    break
                }
                tokens.add(src.substring(i, next))
                i = next
            }
        }
        return tokens
    }

    private fun parseMarkupTree(raw: String, idGen: IntArray): List<TreeNode> {
        val tokens = tokenizeMarkup(raw.trim())
        val roots = ArrayList<TreeNode>()
        val stack = ArrayList<TreeNode>()
        val voidTags = hashSetOf(
            "area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr"
        )
        for (tok in tokens) {
            if (idGen[0] > 4000) break
            val t = tok.trim()
            if (t.isEmpty()) continue
            if (t.startsWith("</")) {
                val closeTag = t.substring(2).substringBefore('>').trim().lowercase(Locale.US)
                for (idx in stack.size - 1 downTo 0) {
                    if (stack[idx].key.equals(closeTag, ignoreCase = true)) {
                        while (stack.size > idx) stack.removeAt(stack.size - 1)
                        break
                    }
                }
            } else if (t.startsWith("<?") || t.startsWith("<!")) {
                val node = TreeNode(idGen[0]++, "directive", t.take(80), "value", stack.size)
                if (stack.isEmpty()) roots.add(node) else stack.last().children.add(node)
            } else if (t.startsWith("<")) {
                val selfClose = t.endsWith("/>")
                val inside = t.substring(1, t.length - if (selfClose) 2 else 1).trim()
                val tag = inside.substringBefore(' ').substringBefore('\n').lowercase(Locale.US)
                val attrPreview = inside.substringAfter(' ', "").trim().take(72)
                val node = TreeNode(
                    id = idGen[0]++,
                    key = "<$tag>",
                    summary = if (attrPreview.isNotEmpty()) attrPreview else "",
                    valueType = "element",
                    depth = stack.size
                )
                if (stack.isEmpty()) roots.add(node) else stack.last().children.add(node)
                if (!selfClose && tag !in voidTags && stack.size < 48) {
                    stack.add(node)
                }
            } else {
                val collapsed = t.replace(Regex("\\s+"), " ").trim()
                if (collapsed.isNotEmpty()) {
                    val node = TreeNode(idGen[0]++, "#text", "\"${collapsed.take(100)}\"", "text", stack.size)
                    if (stack.isEmpty()) roots.add(node) else stack.last().children.add(node)
                }
            }
        }
        return roots
    }

    private class JsonTreeParser(
        private val src: String,
        private val idGen: IntArray
    ) {
        private var pos = 0

        fun parseRoot(): TreeNode? {
            skipWs()
            if (pos >= src.length) return null
            return parseValue("root", 0)
        }

        private fun parseValue(key: String, depth: Int): TreeNode {
            skipWs()
            if (pos >= src.length || idGen[0] > 5000 || depth > 48) {
                return TreeNode(idGen[0]++, key, "...", "value", depth)
            }
            return when (src[pos]) {
                '{' -> parseObject(key, depth)
                '[' -> parseArray(key, depth)
                '"' -> {
                    val s = readString()
                    TreeNode(idGen[0]++, key, "\"${s.take(120)}\"", "value", depth)
                }
                else -> {
                    val start = pos
                    while (pos < src.length && src[pos] !in charArrayOf(',', '}', ']', '\n', '\r', ' ', '\t')) {
                        pos++
                    }
                    val lit = src.substring(start, pos).ifEmpty { "null" }
                    TreeNode(idGen[0]++, key, lit.take(80), "value", depth)
                }
            }
        }

        private fun parseObject(key: String, depth: Int): TreeNode {
            pos++ // '{'
            val node = TreeNode(idGen[0]++, key, "{...}", "object", depth)
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return TreeNode(node.id, key, "{}", "value", depth)
            }
            var count = 0
            while (pos < src.length && count < 1000 && idGen[0] <= 5000) {
                skipWs()
                if (pos >= src.length) break
                if (src[pos] == '}') {
                    pos++
                    break
                }
                val propKey = if (src[pos] == '"') readString() else readUnquotedKey()
                skipWs()
                if (pos < src.length && src[pos] == ':') pos++
                val child = parseValue(propKey.ifEmpty { "key" }, depth + 1)
                node.children.add(child)
                count++
                skipWs()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else if (pos < src.length && src[pos] == '}') {
                    pos++
                    break
                } else {
                    pos++
                }
            }
            return TreeNode(node.id, key, "{${node.children.size} keys}", "object", depth, node.children, depth < 2)
        }

        private fun parseArray(key: String, depth: Int): TreeNode {
            pos++ // '['
            val node = TreeNode(idGen[0]++, key, "[...]", "array", depth)
            skipWs()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return TreeNode(node.id, key, "[]", "value", depth)
            }
            var idx = 0
            while (pos < src.length && idx < 1000 && idGen[0] <= 5000) {
                skipWs()
                if (pos >= src.length) break
                if (src[pos] == ']') {
                    pos++
                    break
                }
                val child = parseValue("[$idx]", depth + 1)
                node.children.add(child)
                idx++
                skipWs()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else if (pos < src.length && src[pos] == ']') {
                    pos++
                    break
                } else {
                    pos++
                }
            }
            return TreeNode(node.id, key, "[${node.children.size} items]", "array", depth, node.children, depth < 2)
        }

        private fun readString(): String {
            if (pos >= src.length || src[pos] != '"') return ""
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                if (c == '\\' && pos < src.length) {
                    val next = src[pos++]
                    when (next) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        else -> sb.append(next)
                    }
                } else if (c == '"') {
                    break
                } else {
                    sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun readUnquotedKey(): String {
            val start = pos
            while (pos < src.length && src[pos] != ':' && src[pos] != '}' && !src[pos].isWhitespace()) pos++
            return src.substring(start, pos)
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }

    private fun appendIndent(sb: StringBuilder, indent: Int) {
        val clamped = minOf(indent, 32)
        for (i in 0 until clamped) sb.append("  ")
    }

    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
