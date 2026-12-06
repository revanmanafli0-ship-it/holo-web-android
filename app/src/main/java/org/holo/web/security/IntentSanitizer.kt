/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.security

import android.content.Intent
import android.net.Uri
import java.util.Locale

object IntentSanitizer {

    fun extractSafeViewUrl(intent: Intent?): String? {
        if (intent == null) return null
        if (Intent.ACTION_VIEW != intent.action) return null
        val data: Uri = intent.data ?: return null
        val scheme = data.scheme?.lowercase(Locale.US) ?: return null
        if (scheme != "http" && scheme != "https") {
            return null
        }
        val raw = data.toString()
        val cleaned = buildString(raw.length) {
            for (ch in raw) {
                if (ch.code >= 0x20 && ch.code != 0x7F) {
                    append(ch)
                }
            }
        }
        return if (cleaned.startsWith("http://", true) || cleaned.startsWith("https://", true)) {
            cleaned
        } else {
            null
        }
    }
}
