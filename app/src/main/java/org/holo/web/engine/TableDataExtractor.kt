/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

/**
 * Extracts HTML <table> and structured <ul>/<ol> data into RFC 4180 CSV and JSON.
 */
object TableDataExtractor {

    data class ExtractedTable(
        val index: Int,
        val label: String,
        val isList: Boolean,
        val headers: List<String>,
        val rows: List<List<String>>
    )

    fun extractAll(doc: HtmlParser.ParsedDocument?): List<ExtractedTable> {
        if (doc == null) return emptyList()
        val out = ArrayList<ExtractedTable>()
        val stack = ArrayList<HtmlParser.ElementNode>(64)
        stack.add(doc.root)
        var tableCounter = 0
        var listCounter = 0

        while (stack.isNotEmpty()) {
            val el = stack.removeAt(stack.size - 1)
            if (el.tag == "table") {
                val parsed = parseTableNode(el, ++tableCounter)
                if (parsed.rows.isNotEmpty() || parsed.headers.isNotEmpty()) {
                    out.add(parsed)
                }
                continue
            }
            if (el.tag == "ul" || el.tag == "ol") {
                val items = extractDirectListItems(el)
                if (items.size >= 2) {
                    listCounter++
                    val rows = items.mapIndexed { idx, txt -> listOf((idx + 1).toString(), txt) }
                    out.add(
                        ExtractedTable(
                            index = out.size + 1,
                            label = "List #$listCounter (<${el.tag}>, ${items.size} items)",
                            isList = true,
                            headers = listOf("#", "Item"),
                            rows = rows
                        )
                    )
                }
                continue
            }
            for (i in el.children.size - 1 downTo 0) {
                val c = el.children[i]
                if (c is HtmlParser.ElementNode) stack.add(c)
            }
        }
        return out
    }

    private fun parseTableNode(table: HtmlParser.ElementNode, tableNum: Int): ExtractedTable {
        var caption = ""
        val trNodes = ArrayList<HtmlParser.ElementNode>()
        val walk = ArrayList<HtmlParser.ElementNode>(16)
        walk.add(table)
        while (walk.isNotEmpty()) {
            val cur = walk.removeAt(walk.size - 1)
            when (cur.tag) {
                "caption" -> if (caption.isEmpty()) caption = collectText(cur)
                "tr" -> trNodes.add(cur)
                else -> {
                    for (i in cur.children.size - 1 downTo 0) {
                        val c = cur.children[i]
                        if (c is HtmlParser.ElementNode && (cur === table || c.tag != "table")) {
                            walk.add(c)
                        }
                    }
                }
            }
        }

        var headers: List<String> = emptyList()
        val rows = ArrayList<List<String>>()
        for ((idx, tr) in trNodes.withIndex()) {
            val cells = ArrayList<String>()
            var allTh = true
            var hasCell = false
            for (child in tr.children) {
                if (child is HtmlParser.ElementNode && (child.tag == "th" || child.tag == "td")) {
                    hasCell = true
                    if (child.tag != "th") allTh = false
                    cells.add(collectText(child))
                }
            }
            if (!hasCell) continue
            if (idx == 0 && allTh && headers.isEmpty()) {
                headers = cells
            } else {
                rows.add(cells)
            }
        }

        if (headers.isEmpty() && rows.isNotEmpty()) {
            headers = rows.removeAt(0)
        }

        val label = if (caption.isNotEmpty()) {
            "Table #$tableNum: ${caption.take(40)} (${rows.size} rows)"
        } else {
            "Table #$tableNum (${rows.size} rows, ${headers.size} cols)"
        }
        return ExtractedTable(
            index = tableNum,
            label = label,
            isList = false,
            headers = headers,
            rows = rows
        )
    }

    private fun extractDirectListItems(listEl: HtmlParser.ElementNode): List<String> {
        val items = ArrayList<String>()
        for (child in listEl.children) {
            if (child is HtmlParser.ElementNode && child.tag == "li") {
                val txt = collectText(child)
                if (txt.isNotEmpty()) items.add(txt)
            }
        }
        return items
    }

    private fun collectText(node: HtmlParser.ElementNode): String {
        val sb = StringBuilder()
        val stack = ArrayList<HtmlParser.DomNode>(16)
        stack.add(node)
        while (stack.isNotEmpty()) {
            when (val cur = stack.removeAt(stack.size - 1)) {
                is HtmlParser.TextNode -> sb.append(cur.text).append(' ')
                is HtmlParser.ElementNode -> {
                    for (i in cur.children.size - 1 downTo 0) {
                        stack.add(cur.children[i])
                    }
                }
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    fun toCsv(table: ExtractedTable): String {
        val sb = StringBuilder()
        if (table.headers.isNotEmpty()) {
            sb.append(table.headers.joinToString(",") { escapeCsv(it) }).append('\n')
        }
        for (row in table.rows) {
            sb.append(row.joinToString(",") { escapeCsv(it) }).append('\n')
        }
        return sb.toString()
    }

    fun toJson(table: ExtractedTable): String {
        if (table.rows.isEmpty()) return "[]"
        val sb = StringBuilder()
        sb.append("[\n")
        if (table.headers.isNotEmpty()) {
            val cleanHeaders = table.headers.mapIndexed { idx, h ->
                h.trim().ifEmpty { "col_${idx + 1}" }
            }
            table.rows.forEachIndexed { rIdx, row ->
                sb.append("  {\n")
                val colCount = maxOf(cleanHeaders.size, row.size)
                for (i in 0 until colCount) {
                    val key = if (i < cleanHeaders.size) cleanHeaders[i] else "col_${i + 1}"
                    val value = if (i < row.size) row[i] else ""
                    sb.append("    ").append(escapeJson(key)).append(": ").append(escapeJson(value))
                    if (i < colCount - 1) sb.append(',')
                    sb.append('\n')
                }
                sb.append("  }")
                if (rIdx < table.rows.size - 1) sb.append(',')
                sb.append('\n')
            }
        } else {
            table.rows.forEachIndexed { rIdx, row ->
                sb.append("  [\n")
                row.forEachIndexed { cIdx, cell ->
                    sb.append("    ").append(escapeJson(cell))
                    if (cIdx < row.size - 1) sb.append(',')
                    sb.append('\n')
                }
                sb.append("  ]")
                if (rIdx < table.rows.size - 1) sb.append(',')
                sb.append('\n')
            }
        }
        sb.append("]")
        return sb.toString()
    }

    private fun escapeJson(value: String): String {
        val sb = StringBuilder(value.length + 4)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format("\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun escapeCsv(cell: String): String {
        val needsQuotes = cell.contains(',') || cell.contains('"') || cell.contains('\n') || cell.contains('\r')
        if (!needsQuotes) return cell
        return "\"" + cell.replace("\"", "\"\"") + "\""
    }
}
