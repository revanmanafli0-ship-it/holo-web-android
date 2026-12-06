/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.security

import org.holo.web.engine.Punycode
import java.net.URI
import java.util.Locale

/**
 * Detects IDN Homograph spoofing attempts (e.g. Cyrillic 'а' inside Latin domain names
 * such as "аpple.com" -> "xn--pple-43d.com") and reports the raw Punycode representation.
 */
object HomographDetector {

    data class DetectionResult(
        val isSuspicious: Boolean,
        val originalHost: String,
        val punycodeHost: String,
        val reason: String = ""
    )

    private val CYRILLIC_CONFUSABLES = setOf(
        '\u0430', '\u0410', // а / А
        '\u0435', '\u0415', // е / Е
        '\u043E', '\u041E', // о / О
        '\u0440', '\u0420', // р / Р
        '\u0441', '\u0421', // с / С
        '\u0443', '\u0423', // у / У
        '\u0445', '\u0425', // х / Х
        '\u0456', '\u0406', // і / І
        '\u0458', '\u0408', // ј / Ј
        '\u04BB', '\u04BA', // һ / Һ
        '\u0501'            // ԁ
    )

    fun inspectUrl(url: String): DetectionResult {
        val host = extractRawHost(url)
        if (host.isEmpty()) return DetectionResult(false, "", "")
        return inspectHost(host)
    }

    fun inspectHost(host: String): DetectionResult {
        val clean = host.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) return DetectionResult(false, "", "")
        val puny = Punycode.domainToAscii(clean)
        val hasNonAscii = clean.any { it.code >= 0x80 }
        val hasPunyLabel = puny.split('.').any { it.startsWith("xn--") }

        var hasLatin = false
        var hasCyrillic = false
        var hasGreek = false
        var hasConfusable = false

        var offset = 0
        while (offset < clean.length) {
            val cp = clean.codePointAt(offset)
            offset += Character.charCount(cp)
            if (cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code) {
                hasLatin = true
            } else if (cp in 0x0400..0x04FF || cp in 0x0500..0x052F) {
                hasCyrillic = true
                if (cp <= 0xFFFF && CYRILLIC_CONFUSABLES.contains(cp.toChar())) {
                    hasConfusable = true
                }
            } else if (cp in 0x0370..0x03FF) {
                hasGreek = true
                hasConfusable = true
            }
        }

        val mixedScript = (hasLatin && (hasCyrillic || hasGreek)) || (hasCyrillic && hasGreek)
        val pureCyrillicConfusable = hasCyrillic && hasConfusable && !hasLatin
        if (mixedScript || pureCyrillicConfusable) {
            val reason = when {
                mixedScript -> "Mixed-script IDN homograph ($puny)"
                else -> "Confusable Unicode lookalike domain ($puny)"
            }
            return DetectionResult(true, clean, puny, reason)
        }
        if (hasPunyLabel && hasNonAscii) {
            // Non-ASCII domain with punycode — flag if any label mixes ASCII digits/letters with xn--
            for (label in clean.split('.')) {
                val lLatin = label.any { it in 'a'..'z' }
                val lNonAscii = label.any { it.code >= 0x80 }
                if (lLatin && lNonAscii) {
                    return DetectionResult(true, clean, puny, "Mixed ASCII + Unicode label ($puny)")
                }
            }
        }
        if (clean.split('.').any { it.startsWith("xn--") }) {
            return DetectionResult(true, clean, clean, "Raw Punycode IDN label ($clean)")
        }
        return DetectionResult(false, clean, puny)
    }

    private fun extractRawHost(url: String): String {
        val trimmed = url.trim()
        val schemeIdx = trimmed.indexOf("://")
        if (schemeIdx < 0) return ""
        val rest = trimmed.substring(schemeIdx + 3)
        val slash = rest.indexOfAny(charArrayOf('/', '?', '#'))
        val authority = if (slash >= 0) rest.substring(0, slash) else rest
        val at = authority.lastIndexOf('@')
        val hostPort = if (at >= 0) authority.substring(at + 1) else authority
        if (hostPort.startsWith("[")) {
            val close = hostPort.indexOf(']')
            return if (close > 0) hostPort.substring(0, close + 1) else hostPort
        }
        val colon = hostPort.indexOf(':')
        return if (colon >= 0) hostPort.substring(0, colon) else hostPort
    }
}
