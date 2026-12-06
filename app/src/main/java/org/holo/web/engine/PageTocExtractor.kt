/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

/**
 * Extracts h1-h4 table-of-contents headings and generates a concise
 * extractive text summary for long articles and documentation pages.
 */
object PageTocExtractor {

    data class HeadingEntry(
        val level: Int,
        val text: String,
        val idAttr: String
    )

    data class SummaryAndToc(
        val headings: List<HeadingEntry>,
        val summaryBullets: List<String>,
        val wordCount: Int,
        val estimatedReadMinutes: Int
    )

    fun extract(doc: HtmlParser.ParsedDocument): SummaryAndToc {
        val headings = ArrayList<HeadingEntry>()
        collectHeadings(doc.root, headings)

        val words = doc.plainText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val wordCount = words.size
        val readMin = maxOf(1, (wordCount + 199) / 200)

        val sentences = doc.plainText
            .split(Regex("(?<=[.!?])\\s+|\n+"))
            .map { it.trim() }
            .filter { it.length in 35..260 }
        val summaryBullets = ArrayList<String>()
        if (sentences.isNotEmpty()) {
            // Pick lead + informative mid/key sentences without any LLM call
            summaryBullets.add(sentences.first())
            val scored = sentences.drop(1)
                .distinct()
                .sortedByDescending { s ->
                    val headingHit = headings.any { h ->
                        h.text.split(' ').any { kw -> kw.length >= 4 && s.contains(kw, ignoreCase = true) }
                    }
                    (if (headingHit) 40 else 0) + minOf(s.length, 160)
                }
            for (s in scored) {
                if (summaryBullets.size >= 4) break
                if (!summaryBullets.contains(s)) summaryBullets.add(s)
            }
        }
        return SummaryAndToc(headings, summaryBullets, wordCount, readMin)
    }

    private fun collectHeadings(node: HtmlParser.ElementNode, out: MutableList<HeadingEntry>) {
        if (out.size >= 150) return
        val lvl = when (node.tag) {
            "h1" -> 1
            "h2" -> 2
            "h3" -> 3
            "h4" -> 4
            else -> 0
        }
        if (lvl > 0) {
            val txt = collectPlain(node).trim().replace(Regex("\\s+"), " ")
            if (txt.isNotEmpty()) {
                out.add(HeadingEntry(lvl, txt, node.id))
            }
        }
        for (c in node.children) {
            if (c is HtmlParser.ElementNode) collectHeadings(c, out)
        }
    }

    private fun collectPlain(node: HtmlParser.ElementNode): String {
        val sb = StringBuilder()
        for (c in node.children) {
            when (c) {
                is HtmlParser.TextNode -> sb.append(c.text)
                is HtmlParser.ElementNode -> sb.append(collectPlain(c))
            }
        }
        return sb.toString()
    }
}
