/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

import java.util.Locale

/**
 * RFC 3492 Punycode encoder for Internationalized Domain Names (IDNA).
 */
object Punycode {

    private const val BASE = 36
    private const val TMIN = 1
    private const val TMAX = 26
    private const val SKEW = 38
    private const val DAMP = 700
    private const val INITIAL_BIAS = 72
    private const val INITIAL_N = 128

    fun domainToAscii(domain: String): String {
        val labels = domain.trim().lowercase(Locale.ROOT).split('.')
        val out = StringBuilder()
        for (i in labels.indices) {
            if (i > 0) out.append('.')
            val label = labels[i]
            if (isAscii(label)) {
                out.append(label)
            } else {
                out.append("xn--").append(encodeLabel(label))
            }
        }
        return out.toString()
    }

    private fun isAscii(s: String): Boolean {
        for (i in s.indices) {
            if (s[i].code >= 0x80) return false
        }
        return true
    }

    private fun encodeLabel(input: String): String {
        val output = StringBuilder()
        val codePoints = IntArray(input.codePointCount(0, input.length))
        var idx = 0
        var offset = 0
        while (offset < input.length) {
            val cp = input.codePointAt(offset)
            codePoints[idx++] = cp
            if (cp < INITIAL_N) {
                output.append(cp.toChar())
            }
            offset += Character.charCount(cp)
        }

        var n = INITIAL_N
        var delta = 0
        var bias = INITIAL_BIAS
        val basicCount = output.length
        var handled = basicCount
        if (basicCount > 0) {
            output.append('-')
        }

        while (handled < codePoints.size) {
            var minCp = Int.MAX_VALUE
            for (cp in codePoints) {
                if (cp in n until minCp) {
                    minCp = cp
                }
            }
            delta += (minCp - n) * (handled + 1)
            n = minCp

            for (cp in codePoints) {
                if (cp < n) {
                    delta++
                } else if (cp == n) {
                    var q = delta
                    var k = BASE
                    while (true) {
                        val t = when {
                            k <= bias -> TMIN
                            k >= bias + TMAX -> TMAX
                            else -> k - bias
                        }
                        if (q < t) break
                        output.append(encodeDigit(t + (q - t) % (BASE - t)))
                        q = (q - t) / (BASE - t)
                        k += BASE
                    }
                    output.append(encodeDigit(q))
                    bias = adapt(delta, handled + 1, handled == basicCount)
                    delta = 0
                    handled++
                }
            }
            delta++
            n++
        }
        return output.toString()
    }

    private fun adapt(deltaIn: Int, numPoints: Int, firstTime: Boolean): Int {
        var delta = if (firstTime) deltaIn / DAMP else deltaIn / 2
        delta += delta / numPoints
        var k = 0
        while (delta > ((BASE - TMIN) * TMAX) / 2) {
            delta /= (BASE - TMIN)
            k += BASE
        }
        return k + (((BASE - TMIN + 1) * delta) / (delta + SKEW))
    }

    private fun encodeDigit(d: Int): Char {
        return if (d < 26) ('a'.code + d).toChar() else ('0'.code + (d - 26)).toChar()
    }
}
