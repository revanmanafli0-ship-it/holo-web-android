/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.i18n

import android.annotation.TargetApi
import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import org.holo.web.R

object HoloTypefaceCache {

    @Volatile
    private var notoSans: Typeface? = null

    @Volatile
    private var notoArabic: Typeface? = null

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            notoSans = loadFontResource(context, R.font.noto_sans)
            notoArabic = loadFontResource(context, R.font.noto_naskh_arabic)
            initialized = true
        }
    }

    private fun loadFontResource(context: Context, fontResId: Int): Typeface? {
        return try {
            if (Build.VERSION.SDK_INT >= 26) {
                Api26FontHelper.getFont(context, fontResId)
            } else {
                Typeface.DEFAULT
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun getUiTypeface(langTag: String): Typeface {
        return if (langTag == "ar" || langTag == "fa") {
            notoArabic ?: notoSans ?: Typeface.SANS_SERIF
        } else {
            notoSans ?: Typeface.SANS_SERIF
        }
    }

    fun resolveForText(text: String, baseBold: Boolean): Typeface {
        val preferred = if (containsArabicOrPersian(text)) {
            notoArabic ?: notoSans ?: Typeface.SANS_SERIF
        } else {
            notoSans ?: Typeface.SANS_SERIF
        }
        return if (baseBold) {
            Typeface.create(preferred, Typeface.BOLD)
        } else {
            preferred
        }
    }

    fun hasMissingGlyph(paint: Paint, sample: String): Boolean {
        if (Build.VERSION.SDK_INT >= 23) {
            return !Api23GlyphHelper.hasGlyph(paint, sample)
        }
        return false
    }

    private fun containsArabicOrPersian(text: String): Boolean {
        for (i in text.indices) {
            val code = text[i].code
            if (code in 0x0600..0x06FF || code in 0x0750..0x077F || code in 0xFB50..0xFDFF) {
                return true
            }
        }
        return false
    }

    @TargetApi(26)
    private object Api26FontHelper {
        fun getFont(context: Context, fontResId: Int): Typeface? = context.resources.getFont(fontResId)
    }

    @TargetApi(23)
    private object Api23GlyphHelper {
        fun hasGlyph(paint: Paint, sample: String): Boolean = paint.hasGlyph(sample)
    }
}
