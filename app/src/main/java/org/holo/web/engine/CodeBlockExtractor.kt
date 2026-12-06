/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

import java.util.Locale

/**
 * Extracts <pre> / <code> blocks from parsed HTML documents (:code).
 */
object CodeBlockExtractor {

    data class CodeBlock(
        val index: Int,
        val language: String,
        val lineCount: Int,
        val code: String
    )

    fun extract(doc: HtmlParser.ParsedDocument?): List<CodeBlock> {
        if (doc == null) return emptyList()
        val blocks = ArrayList<CodeBlock>()
        val seen = HashSet<String>()
        val stack = ArrayList<HtmlParser.ElementNode>(64)
        stack.add(doc.root)

        while (stack.isNotEmpty()) {
            val el = stack.removeAt(stack.size - 1)
            if (el.tag == "pre" || el.tag == "code") {
                val raw = collectRawCodeText(el).trim('\r', '\n')
                val shouldInclude = el.tag == "pre" || raw.contains('\n') || raw.length >= 24
                if (shouldInclude && raw.isNotBlank() && seen.add(raw)) {
                    val lang = detectLanguage(el)
                    val lines = raw.count { it == '\n' } + 1
                    blocks.add(
                        CodeBlock(
                            index = blocks.size + 1,
                            language = lang,
                            lineCount = lines,
                            code = raw
                        )
                    )
                }
                if (el.tag == "pre") continue
            }
            for (i in el.children.size - 1 downTo 0) {
                val c = el.children[i]
                if (c is HtmlParser.ElementNode) stack.add(c)
            }
        }
        return blocks
    }

    private fun detectLanguage(el: HtmlParser.ElementNode): String {
        val candidates = ArrayList<String>()
        el.attrs["class"]?.let { candidates.add(it) }
        el.attrs["data-lang"]?.let { candidates.add("language-$it") }
        el.attrs["lang"]?.let { candidates.add("language-$it") }
        for (c in el.children) {
            if (c is HtmlParser.ElementNode && c.tag == "code") {
                c.attrs["class"]?.let { candidates.add(it) }
                c.attrs["data-lang"]?.let { candidates.add("language-$it") }
            }
        }
        val combined = candidates.joinToString(" ").lowercase(Locale.US)
        val m = Regex("(?:language-|lang-|brush:\\s*)([a-z0-9_+#-]+)").find(combined)
        if (m != null) return m.groupValues[1]
        val known = listOf("kotlin", "java", "python", "javascript", "typescript", "bash", "shell", "json", "xml", "html", "css", "sql", "rust", "go", "cpp")
        for (k in known) {
            if (combined.contains(k)) return k
        }
        return "text"
    }

    private fun collectRawCodeText(node: HtmlParser.ElementNode): String {
        val sb = StringBuilder()
        val stack = ArrayList<HtmlParser.DomNode>(32)
        stack.add(node)
        while (stack.isNotEmpty()) {
            when (val cur = stack.removeAt(stack.size - 1)) {
                is HtmlParser.TextNode -> sb.append(cur.text)
                is HtmlParser.ElementNode -> {
                    if (cur.tag == "br") {
                        sb.append('\n')
                    } else {
                        for (i in cur.children.size - 1 downTo 0) {
                            stack.add(cur.children[i])
                        }
                    }
                }
            }
        }
        return sb.toString()
    }
}
