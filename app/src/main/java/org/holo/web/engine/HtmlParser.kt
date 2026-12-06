/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

import java.net.URI
import java.util.Locale

class HtmlParser {

    sealed class DomNode

    data class TextNode(var text: String) : DomNode()

    data class ElementNode(
        val tag: String,
        val attrs: MutableMap<String, String> = LinkedHashMap(),
        val children: MutableList<DomNode> = ArrayList()
    ) : DomNode() {
        val id: String get() = attrs["id"] ?: ""
        val classes: List<String>
            get() = attrs["class"]?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() } ?: emptyList()
    }

    data class DiscoveredFeed(
        val title: String,
        val url: String,
        val type: String
    )

    data class ParsedDocument(
        val root: ElementNode,
        val title: String,
        val stylesCss: String,
        val scripts: List<String>,
        val externalHosts: Set<String>,
        val formActions: List<String>,
        val plainText: String,
        val metaRefreshUrl: String? = null,
        val discoveredFeeds: List<DiscoveredFeed> = emptyList()
    )

    companion object {
        private val VOID_TAGS = hashSetOf(
            "area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr"
        )
        private val SKIP_PLAIN_TAGS = hashSetOf("script", "style", "svg", "template")
        private const val MAX_DOM_DEPTH = 96
        private const val MAX_PARSE_CHARS = 2 * 1024 * 1024
    }

    fun parse(html: String, baseUrl: String): ParsedDocument {
        val root = ElementNode("document")
        val stack = ArrayList<ElementNode>()
        stack.add(root)

        val cssBuilder = StringBuilder()
        val scripts = ArrayList<String>()
        val externalHosts = LinkedHashSet<String>()
        val formActions = ArrayList<String>()
        val discoveredFeeds = ArrayList<DiscoveredFeed>()
        val seenFeedUrls = HashSet<String>()
        var metaRefreshUrl: String? = null
        val baseHost = try { URI(baseUrl).host?.lowercase(Locale.US) ?: "" } catch (_: Throwable) { "" }

        var i = 0
        val len = minOf(html.length, MAX_PARSE_CHARS)
        while (i < len) {
            val lt = html.indexOf('<', i)
            val inPre = stack.any { it.tag == "pre" || it.tag == "code" }
            if (lt < 0) {
                appendText(stack.last(), html.substring(i), inPre)
                break
            }
            if (lt > i) {
                appendText(stack.last(), html.substring(i, lt), inPre)
            }

            if (html.startsWith("<!--", lt)) {
                val endComment = html.indexOf("-->", lt + 4)
                i = if (endComment >= 0) endComment + 3 else len
                continue
            }
            if (html.startsWith("<!", lt) || html.startsWith("<?", lt)) {
                val gt = html.indexOf('>', lt + 2)
                i = if (gt >= 0) gt + 1 else len
                continue
            }

            val gt = findTagEnd(html, lt + 1)
            if (gt < 0) break
            val rawTag = html.substring(lt + 1, gt).trim()
            i = gt + 1
            if (rawTag.isEmpty()) continue

            if (rawTag.startsWith("/")) {
                val closeName = rawTag.substring(1).trim().lowercase(Locale.US)
                for (s in stack.size - 1 downTo 1) {
                    if (stack[s].tag == closeName) {
                        while (stack.size - 1 >= s) {
                            stack.removeAt(stack.size - 1)
                        }
                        break
                    }
                }
                continue
            }

            val selfClosing = rawTag.endsWith("/")
            val tagBody = if (selfClosing) rawTag.dropLast(1).trim() else rawTag
            val spaceIdx = indexOfWhitespace(tagBody)
            val tagName = (if (spaceIdx < 0) tagBody else tagBody.substring(0, spaceIdx)).lowercase(Locale.US)
            val attrs = if (spaceIdx < 0) LinkedHashMap() else parseAttributes(tagBody.substring(spaceIdx + 1))

            // Track external resources & forms for Forensics Inspector
            val refAttr = attrs["src"] ?: attrs["href"] ?: attrs["action"]
            if (!refAttr.isNullOrEmpty()) {
                try {
                    val resolved = URI(baseUrl).resolve(refAttr)
                    val h = resolved.host?.lowercase(Locale.US)
                    if (!h.isNullOrEmpty() && h != baseHost) {
                        externalHosts.add(h)
                    }
                } catch (_: Throwable) {}
            }
            if (tagName == "form") {
                formActions.add(attrs["action"] ?: baseUrl)
            }
            if (tagName == "meta" &&
                attrs["http-equiv"]?.equals("refresh", ignoreCase = true) == true &&
                metaRefreshUrl == null) {
                metaRefreshUrl = extractMetaRefreshUrl(attrs["content"], baseUrl)
            }
            if (tagName == "link") {
                val relTokens = attrs["rel"]?.lowercase(Locale.US)?.split(Regex("\\s+")) ?: emptyList()
                val linkType = attrs["type"]?.lowercase(Locale.US)?.substringBefore(';')?.trim() ?: ""
                val href = attrs["href"]?.trim() ?: ""
                val isFeedType = linkType == "application/rss+xml" ||
                    linkType == "application/atom+xml" ||
                    linkType == "application/feed+xml" ||
                    linkType == "application/rdf+xml" ||
                    (linkType == "text/xml" && (href.contains("rss", true) || href.contains("atom", true) || href.contains("feed", true)))
                if ("alternate" in relTokens && isFeedType && href.isNotEmpty()) {
                    try {
                        val resolvedFeed = URI(baseUrl).resolve(href).toString()
                        val lower = resolvedFeed.lowercase(Locale.US)
                        if ((lower.startsWith("http://") || lower.startsWith("https://")) && seenFeedUrls.add(resolvedFeed)) {
                            val feedTitle = attrs["title"]?.trim().orEmpty().ifEmpty { linkType }
                            discoveredFeeds.add(DiscoveredFeed(title = feedTitle, url = resolvedFeed, type = linkType))
                        }
                    } catch (_: Throwable) {
                    }
                }
            }

            val node = ElementNode(tagName, attrs)
            stack.last().children.add(node)

            if (tagName == "script" || tagName == "style" || (tagName == "svg" && !selfClosing)) {
                val closeRange = findClosingTag(html, tagName, i)
                val innerEnd = closeRange?.first ?: len
                val inner = html.substring(i, innerEnd)
                if (tagName == "style") {
                    cssBuilder.append(inner).append('\n')
                } else if (tagName == "script") {
                    if (inner.trim().isNotEmpty()) scripts.add(inner)
                    attrs["src"]?.let { scripts.add("// external-src: $it") }
                }
                i = closeRange?.second ?: len
                continue
            }

            if (!selfClosing && !VOID_TAGS.contains(tagName) && stack.size < MAX_DOM_DEPTH) {
                stack.add(node)
            }
        }

        val title = findTitle(root)
        val plain = buildPlainText(root)
        return ParsedDocument(
            root = root,
            title = title,
            stylesCss = cssBuilder.toString(),
            scripts = scripts,
            externalHosts = externalHosts,
            formActions = formActions,
            plainText = plain,
            metaRefreshUrl = metaRefreshUrl,
            discoveredFeeds = discoveredFeeds
        )
    }

    private fun extractMetaRefreshUrl(content: String?, baseUrl: String): String? {
        if (content.isNullOrBlank()) return null
        val m = Regex("url\\s*=\\s*['\"]?([^'\";\\s]+)['\"]?", RegexOption.IGNORE_CASE).find(content) ?: return null
        val raw = m.groupValues[1].trim()
        if (raw.isEmpty()) return null
        return try {
            URI(baseUrl).resolve(raw).toString()
        } catch (_: Throwable) {
            raw
        }
    }

    private fun findClosingTag(html: String, tagName: String, start: Int): Pair<Int, Int>? {
        val needle = "</$tagName"
        var idx = start
        while (idx <= html.length - needle.length) {
            val pos = indexOfIgnoreCase(html, needle, idx)
            if (pos < 0) return null
            val after = pos + needle.length
            if (after < html.length) {
                val ch = html[after]
                if (ch == '>' || ch.isWhitespace()) {
                    val gt = html.indexOf('>', after)
                    return if (gt >= 0) (pos to gt + 1) else null
                }
            }
            idx = after
        }
        return null
    }

    fun extractReadableText(root: ElementNode): String {
        val sb = StringBuilder()
        collectReadable(root, sb, initialInsideMain = false)
        val raw = sb.toString().replace(Regex("[ \t]+"), " ").replace(Regex("\n{3,}"), "\n\n").trim()
        return raw.ifEmpty { buildPlainText(root) }
    }

    private fun isInlineHidden(node: ElementNode): Boolean {
        if (node.attrs.containsKey("hidden")) return true
        val style = node.attrs["style"]?.lowercase(Locale.US) ?: return false
        var lastDisplay = ""
        for (decl in style.split(';')) {
            val colon = decl.indexOf(':')
            if (colon > 0 && decl.substring(0, colon).trim() == "display") {
                lastDisplay = decl.substring(colon + 1).trim()
            }
        }
        return lastDisplay == "none"
    }

    private fun collectReadable(rootNode: DomNode, sb: StringBuilder, initialInsideMain: Boolean) {
        // Explicit stack frames: (node, insideMain, isClosingBlockMarker)
        val stack = ArrayList<Triple<DomNode, Boolean, Boolean>>(64)
        stack.add(Triple(rootNode, initialInsideMain, false))
        while (stack.isNotEmpty()) {
            val (node, insideMain, closing) = stack.removeAt(stack.size - 1)
            when (node) {
                is TextNode -> {
                    if (insideMain || node.text.trim().length > 16) {
                        sb.append(node.text).append(' ')
                    }
                }
                is ElementNode -> {
                    if (SKIP_PLAIN_TAGS.contains(node.tag) || node.tag == "nav" || node.tag == "footer" || node.tag == "aside" || (!closing && isInlineHidden(node))) {
                        continue
                    }
                    val isBlock = node.tag in setOf("article", "main", "p", "h1", "h2", "h3", "h4", "li", "blockquote", "noscript", "div")
                    if (closing) {
                        if (isBlock && sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
                    } else {
                        val nowMain = insideMain || node.tag in setOf("article", "main", "p", "noscript") || node.tag.startsWith("h")
                        if (isBlock && sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
                        if (isBlock) stack.add(Triple(node, nowMain, true))
                        for (idx in node.children.size - 1 downTo 0) {
                            stack.add(Triple(node.children[idx], nowMain, false))
                        }
                    }
                }
            }
        }
    }

    private fun buildPlainText(root: ElementNode): String {
        val sb = StringBuilder()
        val blockTags = setOf("p", "div", "br", "li", "h1", "h2", "h3", "h4", "tr", "noscript")
        val stack = ArrayList<Pair<DomNode, Boolean>>(64)
        stack.add(root to false)
        while (stack.isNotEmpty()) {
            val (n, closing) = stack.removeAt(stack.size - 1)
            when (n) {
                is TextNode -> sb.append(n.text).append(' ')
                is ElementNode -> {
                    if (SKIP_PLAIN_TAGS.contains(n.tag) || (!closing && isInlineHidden(n))) continue
                    val block = n.tag in blockTags
                    if (closing) {
                        if (block) sb.append('\n')
                    } else {
                        if (block) sb.append('\n')
                        if (block) stack.add(n to true)
                        for (idx in n.children.size - 1 downTo 0) {
                            stack.add(n.children[idx] to false)
                        }
                    }
                }
            }
        }
        return sb.toString().replace(Regex("[ \t]+"), " ").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun findTitle(root: ElementNode): String {
        val stack = ArrayList<ElementNode>(32)
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeAt(stack.size - 1)
            if (node.tag == "svg" || node.tag == "template") continue
            if (node.tag == "title") {
                return node.children.filterIsInstance<TextNode>().joinToString("") { it.text }.trim()
            }
            for (idx in node.children.size - 1 downTo 0) {
                val c = node.children[idx]
                if (c is ElementNode) stack.add(c)
            }
        }
        return ""
    }

    private fun appendText(parent: ElementNode, raw: String, preserveWhitespace: Boolean = false) {
        val entityDecoded = decodeHtmlEntities(raw)
        val decoded = if (preserveWhitespace) {
            entityDecoded.replace("\r\n", "\n").replace('\r', '\n')
        } else {
            entityDecoded.replace(Regex("\\s+"), " ")
        }
        if (preserveWhitespace) {
            if (decoded.isEmpty()) return
        } else {
            if (decoded.isBlank()) return
        }
        val last = parent.children.lastOrNull()
        if (last is TextNode) {
            last.text += decoded
        } else {
            parent.children.add(TextNode(decoded))
        }
    }

    private fun findTagEnd(html: String, start: Int): Int {
        var quote: Char = 0.toChar()
        var i = start
        while (i < html.length) {
            val c = html[i]
            if (quote.code == 0) {
                if (c == '\'' || c == '"') quote = c
                else if (c == '>') return i
            } else if (c == quote) {
                quote = 0.toChar()
            }
            i++
        }
        return -1
    }

    private fun indexOfWhitespace(s: String): Int {
        for (i in s.indices) {
            if (s[i].isWhitespace()) return i
        }
        return -1
    }

    private fun indexOfIgnoreCase(haystack: String, needle: String, start: Int): Int {
        val end = haystack.length - needle.length
        for (i in start..end) {
            if (haystack.regionMatches(i, needle, 0, needle.length, ignoreCase = true)) {
                return i
            }
        }
        return -1
    }

    private fun parseAttributes(raw: String): MutableMap<String, String> {
        val map = LinkedHashMap<String, String>()
        var i = 0
        val n = raw.length
        while (i < n) {
            while (i < n && raw[i].isWhitespace()) i++
            if (i >= n) break
            val nameStart = i
            while (i < n && raw[i] != '=' && !raw[i].isWhitespace()) i++
            val name = raw.substring(nameStart, i).lowercase(Locale.US)
            while (i < n && raw[i].isWhitespace()) i++
            var value = ""
            if (i < n && raw[i] == '=') {
                i++
                while (i < n && raw[i].isWhitespace()) i++
                if (i < n && (raw[i] == '"' || raw[i] == '\'')) {
                    val q = raw[i++]
                    val valStart = i
                    while (i < n && raw[i] != q) i++
                    value = decodeHtmlEntities(raw.substring(valStart, i))
                    if (i < n) i++
                } else {
                    val valStart = i
                    while (i < n && !raw[i].isWhitespace()) i++
                    value = decodeHtmlEntities(raw.substring(valStart, i))
                }
            }
            if (name.isNotEmpty()) map[name] = value
        }
        return map
    }

    fun decodeHtmlEntities(input: String): String {
        if (!input.contains('&')) return input
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '&') {
                val semi = input.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 12)) {
                    val ent = input.substring(i + 1, semi)
                    val replacement = when {
                        ent == "amp" -> "&"
                        ent == "lt" -> "<"
                        ent == "gt" -> ">"
                        ent == "quot" -> "\""
                        ent == "apos" || ent == "#39" -> "'"
                        ent == "nbsp" -> " "
                        ent == "ndash" -> "–"
                        ent == "mdash" -> "—"
                        ent == "lsquo" -> "‘"
                        ent == "rsquo" -> "’"
                        ent == "ldquo" -> "“"
                        ent == "rdquo" -> "”"
                        ent == "hellip" -> "…"
                        ent == "bull" -> "•"
                        ent == "middot" -> "·"
                        ent == "rarr" -> "→"
                        ent == "larr" -> "←"
                        ent == "times" -> "×"
                        ent == "deg" -> "°"
                        ent == "copy" -> "©"
                        ent == "reg" -> "®"
                        ent == "trade" -> "™"
                        ent == "euro" -> "€"
                        ent == "pound" -> "£"
                        ent == "yen" -> "¥"
                        ent == "laquo" -> "«"
                        ent == "raquo" -> "»"
                        ent == "uuml" -> "ü"
                        ent == "Uuml" -> "Ü"
                        ent == "ouml" -> "ö"
                        ent == "Ouml" -> "Ö"
                        ent == "ccedil" -> "ç"
                        ent == "Ccedil" -> "Ç"
                        ent == "eacute" -> "é"
                        ent == "agrave" -> "à"
                        ent.startsWith("#x") || ent.startsWith("#X") -> {
                            ent.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                        }
                        ent.startsWith("#") -> {
                            ent.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                        }
                        else -> null
                    }
                    if (replacement != null) {
                        sb.append(replacement)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }
}
