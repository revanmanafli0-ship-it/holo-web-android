/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

/**
 * Pure Kotlin paragraph-level LCS diff engine comparing a saved .mht/offline snapshot
 * against the live page text with zero background services.
 */
object PageDiffEngine {

    enum class DiffType { UNCHANGED, ADDED, REMOVED }

    data class DiffLine(
        val type: DiffType,
        val text: String
    )

    data class DiffResult(
        val lines: List<DiffLine>,
        val addedCount: Int,
        val removedCount: Int,
        val unchangedCount: Int
    )

    fun extractParagraphs(text: String): List<String> {
        return text.split('\n')
            .map { it.trim() }
            .filter { it.length >= 2 }
            .take(300)
    }

    fun computeDiff(oldText: String, newText: String): DiffResult {
        val a = extractParagraphs(oldText)
        val b = extractParagraphs(newText)
        val n = a.size
        val m = b.size

        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (a[i] == b[j]) {
                    1 + dp[i + 1][j + 1]
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val out = ArrayList<DiffLine>(n + m)
        var added = 0
        var removed = 0
        var unchanged = 0
        var i = 0
        var j = 0
        while (i < n && j < m) {
            if (a[i] == b[j]) {
                out.add(DiffLine(DiffType.UNCHANGED, a[i]))
                unchanged++
                i++
                j++
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                out.add(DiffLine(DiffType.REMOVED, a[i]))
                removed++
                i++
            } else {
                out.add(DiffLine(DiffType.ADDED, b[j]))
                added++
                j++
            }
        }
        while (i < n) {
            out.add(DiffLine(DiffType.REMOVED, a[i++]))
            removed++
        }
        while (j < m) {
            out.add(DiffLine(DiffType.ADDED, b[j++]))
            added++
        }
        return DiffResult(out, added, removed, unchanged)
    }

    fun renderDiffHtml(
        pageTitle: String,
        url: String,
        snapshotLabel: String,
        diff: DiffResult
    ): String {
        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<title>Diff · ").append(escapeHtml(pageTitle)).append("</title>")
        sb.append("<style>")
        sb.append("body{font-family:sans-serif;padding:12px;}")
        sb.append("h1{color:#33B5E5;font-size:18px;}")
        sb.append(".meta{color:#888888;font-size:13px;}")
        sb.append(".add{background-color:#1B4D2E;color:#99CC00;padding:8px;margin-bottom:6px;}")
        sb.append(".del{background-color:#5C1E1E;color:#FF6666;padding:8px;margin-bottom:6px;}")
        sb.append(".same{color:#AAAAAA;padding:4px;}")
        sb.append("</style></head><body>")
        sb.append("<h1>Page Diff · ").append(escapeHtml(pageTitle.ifBlank { url })).append("</h1>")
        sb.append("<p class=\"meta\">Baseline: ").append(escapeHtml(snapshotLabel)).append("<br>")
        sb.append("Changes: +").append(diff.addedCount).append(" added · -")
            .append(diff.removedCount).append(" removed · ")
            .append(diff.unchangedCount).append(" unchanged</p><hr>")

        if (diff.addedCount == 0 && diff.removedCount == 0) {
            sb.append("<p class=\"add\">No text differences detected between live page and saved archive.</p>")
        } else {
            for (line in diff.lines) {
                when (line.type) {
                    DiffType.ADDED -> sb.append("<div class=\"add\">+ ").append(escapeHtml(line.text)).append("</div>")
                    DiffType.REMOVED -> sb.append("<div class=\"del\">− ").append(escapeHtml(line.text)).append("</div>")
                    DiffType.UNCHANGED -> {
                        val preview = if (line.text.length > 140) line.text.take(140) + "…" else line.text
                        sb.append("<div class=\"same\">  ").append(escapeHtml(preview)).append("</div>")
                    }
                }
            }
        }
        sb.append("</body></html>")
        return sb.toString()
    }

    private fun escapeHtml(s: String): String {
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
