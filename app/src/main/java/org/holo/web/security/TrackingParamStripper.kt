/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.security

import java.net.URI
import java.util.Locale

/**
 * Strips known tracking/analytics query parameters (utm_*, fbclid, gclid, si, etc.)
 * from URLs before issuing outbound network requests.
 */
object TrackingParamStripper {

    data class StripResult(
        val cleanUrl: String,
        val strippedCount: Int,
        val strippedNames: List<String>
    )

    private val EXACT_TRACKING_PARAMS = hashSetOf(
        "fbclid", "gclid", "gclsrc", "dclid", "wbraid", "gbraid",
        "msclkid", "yclid", "ymclid", "twclid", "ttclid", "li_fat_id",
        "mc_cid", "mc_eid", "igshid", "igsh", "si", "s_cid",
        "_hsenc", "_hsmi", "hsctatracking", "mkt_tok", "vero_id",
        "oly_anon_id", "oly_enc_id", "rb_clickid", "wickedid",
        "spm", "scm", "ref_src", "ref_url", "pk_campaign", "pk_kwd",
        "pk_source", "pk_medium", "pk_content", "piwik_campaign", "piwik_kwd",
        "mtm_campaign", "mtm_source", "mtm_medium", "mtm_kwd", "mtm_content",
        "icid", "ncid", "sr_share", "__s", "trk", "trkinfo"
    )

    fun isTrackingParam(name: String): Boolean {
        val lower = name.trim().lowercase(Locale.US)
        if (lower.isEmpty()) return false
        if (lower.startsWith("utm_")) return true
        if (lower.startsWith("ga_")) return true
        if (lower.startsWith("hmb_")) return true
        return EXACT_TRACKING_PARAMS.contains(lower)
    }

    fun strip(rawUrl: String): StripResult {
        val trimmed = rawUrl.trim()
        val lower = trimmed.lowercase(Locale.US)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return StripResult(trimmed, 0, emptyList())
        }
        val qIdx = trimmed.indexOf('?')
        if (qIdx < 0) {
            return StripResult(trimmed, 0, emptyList())
        }
        val hashIdx = trimmed.indexOf('#', qIdx)
        val base = trimmed.substring(0, qIdx)
        val query = if (hashIdx >= 0) trimmed.substring(qIdx + 1, hashIdx) else trimmed.substring(qIdx + 1)
        val fragment = if (hashIdx >= 0) trimmed.substring(hashIdx) else ""
        if (query.isEmpty()) {
            return StripResult(trimmed, 0, emptyList())
        }

        val kept = ArrayList<String>()
        val stripped = ArrayList<String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val key = if (eq >= 0) pair.substring(0, eq) else pair
            if (isTrackingParam(key)) {
                stripped.add(key)
            } else {
                kept.add(pair)
            }
        }
        if (stripped.isEmpty()) {
            return StripResult(trimmed, 0, emptyList())
        }
        val rebuilt = buildString {
            append(base)
            if (kept.isNotEmpty()) {
                append('?').append(kept.joinToString("&"))
            }
            append(fragment)
        }
        // Validate rebuilt URI safely
        return try {
            URI(rebuilt)
            StripResult(rebuilt, stripped.size, stripped)
        } catch (_: Throwable) {
            StripResult(rebuilt, stripped.size, stripped)
        }
    }
}
