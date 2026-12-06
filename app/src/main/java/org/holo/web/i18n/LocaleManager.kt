/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.i18n

import android.annotation.TargetApi
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

object LocaleManager {

    private const val PREF_NAME = "holoweb_i18n"
    private const val KEY_LANGUAGE = "selected_lang_tag"
    const val MODE_AUTO = "auto"
    const val FALLBACK_LANG = "en"

    data class LanguageOption(
        val tag: String,
        val nativeName: String,
        val isRtl: Boolean
    )

    val SUPPORTED_LANGUAGES: List<LanguageOption> = listOf(
        LanguageOption("az", "Azərbaycanca", false),
        LanguageOption("tr", "Türkçe", false),
        LanguageOption("en", "English", false),
        LanguageOption("ru", "Русский", false),
        LanguageOption("de", "Deutsch", false),
        LanguageOption("fr", "Français", false),
        LanguageOption("es", "Español", false),
        LanguageOption("pt", "Português", false),
        LanguageOption("it", "Italiano", false),
        LanguageOption("ar", "العربية", true),
        LanguageOption("fa", "فارسی", true),
        LanguageOption("uk", "Українська", false),
        LanguageOption("pl", "Polski", false),
        LanguageOption("ja", "日本語", false),
        LanguageOption("ko", "한국어", false),
        LanguageOption("zh-CN", "简体中文", false)
    )

    fun isAutoMode(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_LANGUAGE, MODE_AUTO) ?: MODE_AUTO
        return saved == MODE_AUTO
    }

    /**
     * Returns the effective active language tag.
     * If no explicit language was chosen (or "auto" is selected), inspects the
     * device's system locale and falls back to English ("en") if unsupported.
     */
    fun getSavedLanguage(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_LANGUAGE, MODE_AUTO) ?: MODE_AUTO
        if (saved != MODE_AUTO && isSupported(saved)) {
            return saved
        }
        return resolveFromSystemLocale(getSystemLocale())
    }

    fun setLanguage(context: Context, langTag: String) {
        val toStore = if (langTag == MODE_AUTO || isSupported(langTag)) langTag else FALLBACK_LANG
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, toStore)
            .apply()
        val effective = if (toStore == MODE_AUTO) resolveFromSystemLocale(getSystemLocale()) else toStore
        applyLocale(context, effective)
    }

    @Suppress("DEPRECATION")
    fun getSystemLocale(): Locale {
        val sysConfig = Resources.getSystem().configuration
        return if (Build.VERSION.SDK_INT >= 24) {
            Api24LocaleHelper.firstLocale(sysConfig)
        } else {
            sysConfig.locale ?: Locale.getDefault()
        }
    }

    fun resolveFromSystemLocale(locale: Locale?): String {
        if (locale == null) return FALLBACK_LANG
        val lang = locale.language.lowercase(Locale.US)
        if (lang == "zh") {
            val country = locale.country.uppercase(Locale.US)
            val script = if (Build.VERSION.SDK_INT >= 21) Api21LocaleHelper.getScript(locale) else ""
            return if (country == "CN" || country == "SG" || script == "Hans" || country.isEmpty()) {
                "zh-CN"
            } else {
                FALLBACK_LANG
            }
        }
        return if (isSupported(lang)) lang else FALLBACK_LANG
    }

    @Suppress("DEPRECATION")
    fun applyLocale(context: Context, langTag: String): Context {
        val effectiveTag = if (isSupported(langTag)) langTag else FALLBACK_LANG
        val locale = toLocale(effectiveTag)
        Locale.setDefault(locale)

        val res = context.resources
        val config = Configuration(res.configuration)
        return if (Build.VERSION.SDK_INT >= 24) {
            Api24LocaleHelper.applyConfig(context, config, res, locale)
        } else {
            config.locale = locale
            if (Build.VERSION.SDK_INT >= 17) {
                Api17LocaleHelper.setLayoutDirection(config, locale)
            }
            res.updateConfiguration(config, res.displayMetrics)
            context
        }
    }

    fun isRtl(langTag: String): Boolean = langTag == "ar" || langTag == "fa"

    fun getNativeName(langTag: String): String {
        return SUPPORTED_LANGUAGES.firstOrNull { it.tag == langTag }?.nativeName ?: "English"
    }

    fun applyRtlMirrorIfNeeded(root: View, langTag: String) {
        val rtl = isRtl(langTag)
        if (Build.VERSION.SDK_INT >= 17) {
            Api17LocaleHelper.setViewLayoutDirection(root, rtl)
            return
        }
        if (root is TextView) {
            val vertical = root.gravity and Gravity.VERTICAL_GRAVITY_MASK
            root.gravity = (if (rtl) Gravity.RIGHT else Gravity.LEFT) or vertical
        } else if (root is LinearLayout && root.orientation == LinearLayout.HORIZONTAL && rtl) {
            val count = root.childCount
            if (count > 1 && root.tag != "rtl_mirrored") {
                val children = Array(count) { i -> root.getChildAt(i) }
                root.removeAllViews()
                for (i in count - 1 downTo 0) {
                    root.addView(children[i])
                }
                root.tag = "rtl_mirrored"
            }
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                applyRtlMirrorIfNeeded(root.getChildAt(i), langTag)
            }
        }
    }

    fun buildAcceptLanguageHeader(langTag: String): String = when (langTag) {
        "az" -> "az-AZ,az;q=0.9,tr;q=0.8,en;q=0.7"
        "tr" -> "tr-TR,tr;q=0.9,en;q=0.8"
        "zh-CN" -> "zh-CN,zh;q=0.9,en;q=0.8"
        "ar" -> "ar,en;q=0.8"
        "fa" -> "fa-IR,fa;q=0.9,en;q=0.8"
        "en" -> "en-US,en;q=0.9"
        else -> "$langTag;q=0.9,en;q=0.8"
    }

    fun toLocale(langTag: String): Locale {
        return if (langTag == "zh-CN") Locale.SIMPLIFIED_CHINESE else Locale(langTag)
    }

    private fun isSupported(tag: String?): Boolean {
        return SUPPORTED_LANGUAGES.any { it.tag == tag }
    }

    @TargetApi(24)
    private object Api24LocaleHelper {
        fun firstLocale(config: Configuration): Locale {
            return if (!config.locales.isEmpty) config.locales.get(0) else Locale.getDefault()
        }

        @Suppress("DEPRECATION")
        fun applyConfig(context: Context, config: Configuration, res: Resources, locale: Locale): Context {
            config.setLocale(locale)
            config.setLocales(android.os.LocaleList(locale))
            config.setLayoutDirection(locale)
            res.updateConfiguration(config, res.displayMetrics)
            return context.createConfigurationContext(config)
        }
    }

    @TargetApi(21)
    private object Api21LocaleHelper {
        fun getScript(locale: Locale): String = locale.script ?: ""
    }

    @TargetApi(17)
    private object Api17LocaleHelper {
        fun setLayoutDirection(config: Configuration, locale: Locale) {
            config.setLayoutDirection(locale)
        }

        fun setViewLayoutDirection(root: View, rtl: Boolean) {
            root.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
    }
}
