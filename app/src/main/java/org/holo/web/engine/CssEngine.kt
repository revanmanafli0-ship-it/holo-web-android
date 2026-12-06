/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

import android.graphics.Color
import java.util.Locale

class CssEngine(cssSource: String) {

    data class ComputedStyle(
        var displayBlock: Boolean = false,
        var displayNone: Boolean = false,
        var isFlex: Boolean = false,
        var textColor: Int? = null,
        var backgroundColor: Int? = null,
        var fontSizeSp: Float? = null,
        var bold: Boolean = false,
        var marginTopDp: Float = 0f,
        var marginBottomDp: Float = 0f,
        var paddingDp: Float = 0f,
        var borderBottomColor: Int? = null
    )

    private data class CssRule(
        val selector: String,
        val declarations: Map<String, String>
    )

    private val rules = ArrayList<CssRule>()

    init {
        parseStylesheet(cssSource)
    }

    private fun parseStylesheet(css: String) {
        if (css.isEmpty()) return
        val cleaned = css.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
        var pos = 0
        val n = cleaned.length
        while (pos < n) {
            while (pos < n && (cleaned[pos].isWhitespace() || cleaned[pos] == '}')) pos++
            if (pos >= n) break

            val open = cleaned.indexOf('{', pos)
            val semi = cleaned.indexOf(';', pos)
            if (semi in 0 until (if (open >= 0) open else n) && cleaned.substring(pos, semi).trimStart().startsWith("@")) {
                // Skip top-level at-statement such as @import ...; or @charset ...;
                pos = semi + 1
                continue
            }
            if (open < 0) break

            val header = cleaned.substring(pos, open).trim()
            val close = findMatchingBrace(cleaned, open)
            if (close < 0) break

            if (header.startsWith("@")) {
                // Skip @media/@supports/@keyframes/@layer blocks completely so nested rules
                // (e.g. @media print { body { display:none } }) never leak to global scope.
                pos = close + 1
                continue
            }

            val decls = parseDeclarations(cleaned.substring(open + 1, close))
            if (decls.isNotEmpty()) {
                for (sel in header.split(',')) {
                    val trimmed = sel.trim()
                    if (trimmed.isNotEmpty()) {
                        rules.add(CssRule(trimmed, decls))
                    }
                }
            }
            pos = close + 1
        }
    }

    private fun findMatchingBrace(s: String, openIndex: Int): Int {
        var depth = 0
        var quote = 0.toChar()
        var i = openIndex
        while (i < s.length) {
            val c = s[i]
            if (quote.code == 0) {
                when (c) {
                    '\'', '"' -> quote = c
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            } else if (c == '\\') {
                i++
            } else if (c == quote) {
                quote = 0.toChar()
            }
            i++
        }
        return -1
    }

    fun compute(
        node: HtmlParser.ElementNode,
        darkTheme: Boolean,
        ancestors: List<HtmlParser.ElementNode> = emptyList()
    ): ComputedStyle {
        val style = ComputedStyle()
        when (node.tag) {
            "html", "body", "div", "section", "article", "main", "header", "footer",
            "nav", "aside", "p", "h1", "h2", "h3", "h4", "h5", "h6",
            "ul", "ol", "li", "blockquote", "pre", "form", "table", "tr", "noscript" -> style.displayBlock = true
            "head", "meta", "link", "title", "style", "script", "svg", "template", "datalist" -> style.displayNone = true
        }
        if (node.attrs.containsKey("hidden") && node.tag != "html" && node.tag != "body") {
            style.displayNone = true
        }
        when (node.tag) {
            "h1" -> { style.fontSizeSp = 21f; style.bold = true; style.marginTopDp = 10f; style.marginBottomDp = 6f }
            "h2" -> { style.fontSizeSp = 18.5f; style.bold = true; style.marginTopDp = 8f; style.marginBottomDp = 5f }
            "h3" -> { style.fontSizeSp = 16f; style.bold = true; style.marginTopDp = 6f; style.marginBottomDp = 4f }
            "h4", "h5", "h6", "strong", "b", "th" -> style.bold = true
            "p", "blockquote", "pre", "form" -> { style.marginTopDp = 4f; style.marginBottomDp = 6f }
            "li" -> { style.marginTopDp = 2f; style.marginBottomDp = 2f }
        }
        if (node.tag == "a") {
            style.textColor = if (darkTheme) 0xFF33B5E5.toInt() else 0xFF0077AA.toInt()
        } else if (node.tag == "pre" || node.tag == "code") {
            style.backgroundColor = if (darkTheme) 0xFF1D1D1D.toInt() else 0xFFE8E8E8.toInt()
            style.paddingDp = 6f
        }

        for (rule in rules) {
            if (matchesSelectorChain(rule.selector, node, ancestors)) {
                applyDeclarations(style, rule.declarations)
            }
        }
        node.attrs["style"]?.let { inline ->
            applyDeclarations(style, parseDeclarations(inline))
        }

        // Prevent anti-FOUC JS-dependent hiding on root containers and ensure readable contrast
        if (node.tag == "html" || node.tag == "body" || node.tag == "document" || node.tag == "noscript") {
            style.displayNone = false
        }
        style.textColor = style.textColor?.let { ensureReadableTextColor(it, darkTheme) }
        return style
    }

    private fun ensureReadableTextColor(color: Int, darkTheme: Boolean): Int {
        val r = Color.red(color) / 255f
        val g = Color.green(color) / 255f
        val b = Color.blue(color) / 255f
        val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
        return if (darkTheme && lum < 0.42f) {
            // Lift dark website colors (#000, #202124, #1f1f1f) onto Holo Dark #111111
            val nr = (210 + (r * 45)).toInt().coerceIn(0, 255)
            val ng = (214 + (g * 41)).toInt().coerceIn(0, 255)
            val nb = (220 + (b * 35)).toInt().coerceIn(0, 255)
            Color.rgb(nr, ng, nb)
        } else if (!darkTheme && lum > 0.85f) {
            Color.rgb(34, 34, 34)
        } else {
            color
        }
    }

    private fun matchesSelectorChain(
        selector: String,
        node: HtmlParser.ElementNode,
        ancestors: List<HtmlParser.ElementNode>
    ): Boolean {
        val parts = selector.trim().split(Regex("\\s+")).filter { it.isNotEmpty() && it != ">" }
        if (parts.isEmpty()) return false
        if (!matchesSinglePart(parts.last(), node)) return false
        if (parts.size == 1) return true
        var ancIdx = ancestors.size - 1
        for (pIdx in parts.size - 2 downTo 0) {
            val part = parts[pIdx]
            var matched = false
            while (ancIdx >= 0) {
                if (matchesSinglePart(part, ancestors[ancIdx])) {
                    matched = true
                    ancIdx--
                    break
                }
                ancIdx--
            }
            if (!matched) return false
        }
        return true
    }

    private fun matchesSinglePart(part: String, node: HtmlParser.ElementNode): Boolean {
        if (part.contains(':') || part.contains('[')) return false
        return when {
            part.startsWith("#") -> node.id == part.substring(1)
            part.startsWith(".") -> node.classes.contains(part.substring(1))
            else -> node.tag == part.lowercase(Locale.US)
        }
    }

    private fun parseDeclarations(raw: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (item in raw.split(';')) {
            val colon = item.indexOf(':')
            if (colon > 0) {
                val k = item.substring(0, colon).trim().lowercase(Locale.US)
                val v = item.substring(colon + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) {
                    map[k] = v
                }
            }
        }
        return map
    }

    private fun applyDeclarations(style: ComputedStyle, decls: Map<String, String>) {
        for ((k, v) in decls) {
            val valLower = v.lowercase(Locale.US).replace("!important", "").trim()
            when (k) {
                "display" -> {
                    style.displayNone = valLower == "none"
                    style.displayBlock = valLower == "block" || valLower == "flex" || valLower == "grid"
                    style.isFlex = valLower == "flex"
                }
                "color" -> parseColor(valLower)?.let { style.textColor = it }
                "background-color", "background" -> parseColor(valLower)?.let { style.backgroundColor = it }
                "font-weight" -> style.bold = valLower == "bold" || (valLower.toIntOrNull() ?: 400) >= 600
                "font-size" -> parsePxOrSp(valLower)?.let { style.fontSizeSp = it }
                "padding" -> parsePxOrSp(valLower)?.let { style.paddingDp = it }
                "margin-top" -> parsePxOrSp(valLower)?.let { style.marginTopDp = it }
                "margin-bottom" -> parsePxOrSp(valLower)?.let { style.marginBottomDp = it }
                "border-bottom" -> style.borderBottomColor = 0xFF333333.toInt()
            }
        }
    }

    private fun parsePxOrSp(v: String): Float? {
        val num = v.removeSuffix("px").removeSuffix("sp").removeSuffix("pt").removeSuffix("dp").trim()
        return num.toFloatOrNull()?.coerceIn(11f, 30f)
    }

    private fun parseColor(v: String): Int? {
        return try {
            when {
                v.startsWith("#") && v.length == 4 -> {
                    val r = v[1]; val g = v[2]; val b = v[3]
                    Color.parseColor("#$r$r$g$g$b$b")
                }
                v.startsWith("#") && (v.length == 7 || v.length == 9) -> Color.parseColor(v)
                v.startsWith("rgb(") && v.endsWith(")") -> {
                    val parts = v.substring(4, v.length - 1).split(',')
                    if (parts.size == 3) {
                        Color.rgb(
                            parts[0].trim().toInt().coerceIn(0, 255),
                            parts[1].trim().toInt().coerceIn(0, 255),
                            parts[2].trim().toInt().coerceIn(0, 255)
                        )
                    } else null
                }
                v == "white" -> Color.WHITE
                v == "black" -> Color.BLACK
                v == "red" -> 0xFFFF4444.toInt()
                v == "blue" -> 0xFF33B5E5.toInt()
                v == "green" -> 0xFF99CC00.toInt()
                v == "gray" || v == "grey" -> 0xFF888888.toInt()
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }
}
