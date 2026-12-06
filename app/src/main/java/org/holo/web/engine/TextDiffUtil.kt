/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

import java.nio.charset.Charset
import java.security.MessageDigest

/**
 * Character-by-character and line-by-line text comparison utility (:clipdiff).
 */
object TextDiffUtil {

    data class CharDiffReport(
        val exactMatch: Boolean,
        val trimmedMatch: Boolean,
        val lengthA: Int,
        val lengthB: Int,
        val sha256A: String,
        val sha256B: String,
        val firstDiffIndex: Int,
        val firstDiffLine: Int,
        val firstDiffCol: Int,
        val formattedComparison: String
    )

    fun compare(labelA: String, textA: String, labelB: String, textB: String): CharDiffReport {
        val exact = textA == textB
        val trimmed = textA.trim() == textB.trim()
        val shaA = sha256Hex(textA)
        val shaB = sha256Hex(textB)

        val minLen = minOf(textA.length, textB.length)
        var firstDiff = -1
        for (i in 0 until minLen) {
            if (textA[i] != textB[i]) {
                firstDiff = i
                break
            }
        }
        if (firstDiff < 0 && textA.length != textB.length) {
            firstDiff = minLen
        }

        var line = 1
        var col = 1
        if (firstDiff >= 0) {
            val prefix = textA.substring(0, minOf(firstDiff, textA.length))
            for (ch in prefix) {
                if (ch == '\n') {
                    line++
                    col = 1
                } else {
                    col++
                }
            }
        }

        val formatted = buildString {
            append(if (exact) "✓ EXACT MATCH (100% identical)\n" else if (trimmed) "≈ TRIMMED MATCH (whitespace differs)\n" else "✗ MISMATCH DETECTED\n")
            append("----------------------------------------\n")
            append(labelA).append(": ").append(textA.length).append(" chars | SHA-256: ").append(shaA.take(16)).append("…\n")
            append(labelB).append(": ").append(textB.length).append(" chars | SHA-256: ").append(shaB.take(16)).append("…\n")

            if (firstDiff >= 0) {
                append("\nFirst difference at index ").append(firstDiff)
                    .append(" (line ").append(line).append(", col ").append(col).append(")\n")
                val ctxStart = maxOf(0, firstDiff - 20)
                val endA = minOf(textA.length, firstDiff + 24)
                val endB = minOf(textB.length, firstDiff + 24)
                append("A> ").append(escapeControl(textA.substring(ctxStart, endA))).append('\n')
                append("B> ").append(escapeControl(textB.substring(ctxStart, endB))).append('\n')

                append("\n--- Line / Token Diff ---\n")
                val linesA = textA.split('\n')
                val linesB = textB.split('\n')
                val maxLines = maxOf(linesA.size, linesB.size)
                for (l in 0 until minOf(maxLines, 120)) {
                    val la = linesA.getOrNull(l)
                    val lb = linesB.getOrNull(l)
                    when {
                        la == lb && la != null -> append("  ").append(la).append('\n')
                        la != null && lb != null -> {
                            append("- ").append(la).append('\n')
                            append("+ ").append(lb).append('\n')
                        }
                        la != null -> append("- ").append(la).append('\n')
                        lb != null -> append("+ ").append(lb).append('\n')
                    }
                }
            }
        }

        return CharDiffReport(
            exactMatch = exact,
            trimmedMatch = trimmed,
            lengthA = textA.length,
            lengthB = textB.length,
            sha256A = shaA,
            sha256B = shaB,
            firstDiffIndex = firstDiff,
            firstDiffLine = if (firstDiff >= 0) line else 0,
            firstDiffCol = if (firstDiff >= 0) col else 0,
            formattedComparison = formatted
        )
    }

    private fun escapeControl(s: String): String {
        return s.replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t")
    }

    private fun sha256Hex(text: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(text.toByteArray(Charset.forName("UTF-8")))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
