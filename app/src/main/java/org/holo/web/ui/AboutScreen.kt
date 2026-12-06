/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package org.holo.web.ui

import android.annotation.TargetApi
import android.content.ClipData
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.BuildConfig
import org.holo.web.HoloApplication
import org.holo.web.R
import org.holo.web.i18n.HoloTypefaceCache
import org.holo.web.i18n.LocaleManager
import org.holo.web.legal.LicenseRegistry

class AboutScreen(private val context: Context) {

    data class AppMetadata(
        val appName: String,
        val versionName: String,
        val versionCode: Long,
        val versionCodename: String,
        val packageName: String,
        val licenseName: String,
        val relayLicenseName: String,
        val copyrightHolder: String
    )

    fun readAppMetadata(): AppMetadata {
        val pm = context.packageManager
        val pkgName = context.packageName
        var resolvedName = context.getString(R.string.app_name)
        var resolvedVerName = BuildConfig.VERSION_NAME
        var resolvedVerCode = BuildConfig.VERSION_CODE.toLong()
        try {
            val appInfo = pm.getApplicationInfo(pkgName, 0)
            val label = pm.getApplicationLabel(appInfo)?.toString()?.trim()
            if (!label.isNullOrEmpty()) resolvedName = label
            @Suppress("DEPRECATION")
            val pkgInfo = pm.getPackageInfo(pkgName, 0)
            if (!pkgInfo.versionName.isNullOrBlank()) resolvedVerName = pkgInfo.versionName!!
            resolvedVerCode = if (Build.VERSION.SDK_INT >= 28) {
                Api28PackageHelper.getLongVersionCode(pkgInfo)
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
        } catch (_: PackageManager.NameNotFoundException) {
        } catch (_: Throwable) {
        }

        val cs = LicenseRegistry.correspondingSource
        return AppMetadata(
            appName = resolvedName,
            versionName = resolvedVerName,
            versionCode = resolvedVerCode,
            versionCodename = BuildConfig.VERSION_CODENAME.ifEmpty { cs.versionCodename },
            packageName = pkgName,
            licenseName = cs.license,
            relayLicenseName = cs.relayLicense,
            copyrightHolder = cs.copyright
        )
    }

    fun buildBuildInfoSummary(meta: AppMetadata): String {
        val app = context.applicationContext as? HoloApplication
        val ramMb = app?.deviceProfile?.memoryClassMb ?: 0
        val ruleCount = app?.adBlocker?.getRuleCount() ?: 0
        val dnsMode = BrowserPreferences.getDnsMode(context).name
        val dwActive = BrowserPreferences.isDarkWebModeEnabled(context)
        val secActive = BrowserPreferences.isSecurityEnhancementEnabled(context)
        val torActive = BrowserPreferences.isTorProxyEnabled(context)
        return buildString {
            append(meta.appName).append(' ').append(meta.versionName)
            append(" \"").append(meta.versionCodename).append("\"\n")
            append("Package: ").append(meta.packageName).append(" (v").append(meta.versionCode).append(")\n")
            append("Android API: ").append(Build.VERSION.SDK_INT).append(" · ABIs: armeabi-v7a/arm64/x86\n")
            append("Engine: Native Holo Canvas · RAM Class: ").append(ramMb).append(" MB\n")
            append("Radix Rules: ").append(ruleCount).append(" · DNS: ").append(dnsMode).append('\n')
            append("Hardening: DarkWeb=").append(if (dwActive) "ON" else "OFF")
                .append(" · SecMode=").append(if (secActive) "ON" else "OFF")
                .append(" · Tor=").append(if (torActive) "ON" else "OFF").append('\n')
            append(meta.copyrightHolder).append('\n')
            append(meta.licenseName)
        }
    }

    fun buildView(onBack: () -> Unit): View {
        val darkTheme = BrowserPreferences.isDarkTheme(context)
        val langTag = LocaleManager.getSavedLanguage(context)
        val dp = context.resources.displayMetrics.density
        val uiFont = HoloTypefaceCache.getUiTypeface(langTag)
        val meta = readAppMetadata()
        val cs = LicenseRegistry.correspondingSource

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(HoloColors.bg(darkTheme))
            if (Build.VERSION.SDK_INT >= 21) fitsSystemWindows = true
        }

        // Classic Holo ActionBar header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBgCompat(HoloToolbarBgDrawable(dp, darkTheme))
            minimumHeight = (48 * dp).toInt()
        }
        val backBtn = ImageView(context).apply {
            setImageDrawable(
                HoloChevronDrawable(
                    ChevronDirection.LEFT,
                    dp,
                    HoloColors.HOLO_BLUE,
                    HoloColors.textDisabled(darkTheme)
                )
            )
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            minimumWidth = (48 * dp).toInt()
            minimumHeight = (48 * dp).toInt()
            contentDescription = context.getString(R.string.back)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener { onBack() }
        }
        val titleTv = TextView(context).apply {
            text = context.getString(R.string.about_licenses)
            textSize = 16.5f
            typeface = uiFont
            setTextColor(HoloColors.textPrimary(darkTheme))
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
        }
        val copyBtn = TextView(context).apply {
            text = context.getString(R.string.about_copy_info)
            textSize = 12f
            gravity = Gravity.CENTER
            typeface = Typeface.create(uiFont, Typeface.BOLD)
            setTextColor(HoloColors.HOLO_BLUE)
            minimumHeight = (48 * dp).toInt()
            setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener {
                copyText(buildBuildInfoSummary(meta))
            }
        }

        header.addView(backBtn, LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt()))
        header.addView(makeVerticalDivider(dp, darkTheme))
        header.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(makeVerticalDivider(dp, darkTheme))
        header.addView(copyBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (48 * dp).toInt()))
        root.addView(header)

        val scroll = ScrollView(context)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (12 * dp).toInt()
            setPadding(pad, pad, pad, (20 * dp).toInt())
        }

        // Hero identity card
        val heroCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (14 * dp).toInt()
            setPadding(p, p, p, p)
            setBgCompat(HoloCardDrawable(dp, darkTheme, accentBottom = true))
        }
        heroCard.addView(TextView(context).apply {
            text = "${meta.appName} ${meta.versionName} “${meta.versionCodename}”"
            textSize = 20f
            typeface = Typeface.create(uiFont, Typeface.BOLD)
            setTextColor(HoloColors.HOLO_BLUE)
        })
        heroCard.addView(TextView(context).apply {
            text = context.getString(R.string.empty_home_subtitle)
            textSize = 13f
            typeface = uiFont
            setTextColor(HoloColors.textSecondary(darkTheme))
            setPadding(0, (4 * dp).toInt(), 0, (8 * dp).toInt())
        })
        heroCard.addView(TextView(context).apply {
            text = context.getString(R.string.about_copyright)
            textSize = 13f
            typeface = uiFont
            setTextColor(HoloColors.textPrimary(darkTheme))
        })
        content.addView(heroCard)

        // Section 0: All Features & Capabilities
        content.addView(sectionHeader(dp, uiFont, context.getString(R.string.about_section_features)))
        val featuresCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * dp).toInt()
            setPadding(p, p, p, p)
            setBgCompat(HoloCardDrawable(dp, darkTheme))
        }
        featuresCard.addView(TextView(context).apply {
            text = context.getString(R.string.about_features_body)
            textSize = 12.5f
            typeface = uiFont
            setLineSpacing(2f * dp, 1.15f)
            setTextColor(HoloColors.textPrimary(darkTheme))
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        })
        content.addView(featuresCard)

        // Section 1: Build & Engine
        content.addView(sectionHeader(dp, uiFont, context.getString(R.string.about_section_build)))
        val buildCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * dp).toInt()
            setPadding(p, p, p, p)
            setBgCompat(HoloCardDrawable(dp, darkTheme))
        }
        buildCard.addView(TextView(context).apply {
            text = buildBuildInfoSummary(meta)
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(darkTheme))
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        })
        content.addView(buildCard)

        // Section 2: Open Source & Corresponding Source
        content.addView(sectionHeader(dp, uiFont, context.getString(R.string.about_section_source)))
        val sourceCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * dp).toInt()
            setPadding(p, p, p, p)
            setBgCompat(HoloCardDrawable(dp, darkTheme))
        }
        sourceCard.addView(TextView(context).apply {
            text = "Client License: ${meta.licenseName}\nRelay License: ${meta.relayLicenseName}\n" +
                "Source Distribution: ${cs.sourceArchiveUrl}\nRelease Reference: ${cs.sourceSha256}"
            textSize = 13f
            typeface = uiFont
            setTextColor(HoloColors.textPrimary(darkTheme))
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        })
        content.addView(sourceCard)

        // Section 3: License Notices
        content.addView(sectionHeader(dp, uiFont, context.getString(R.string.about_section_notices)))
        for (notice in LicenseRegistry.notices) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val p = (12 * dp).toInt()
                setPadding(p, p, p, p)
                setBgCompat(HoloCardDrawable(dp, darkTheme))
            }
            card.addView(TextView(context).apply {
                text = "${notice.name} (${notice.version}) · ${notice.licenseId}"
                textSize = 14f
                typeface = Typeface.create(uiFont, Typeface.BOLD)
                setTextColor(HoloColors.HOLO_BLUE)
            })
            card.addView(TextView(context).apply {
                text = notice.copyrightHolder
                textSize = 12f
                typeface = uiFont
                setTextColor(HoloColors.textSecondary(darkTheme))
                setPadding(0, (2 * dp).toInt(), 0, (4 * dp).toInt())
            })
            card.addView(TextView(context).apply {
                text = notice.summaryText
                textSize = 12.5f
                typeface = uiFont
                setTextColor(HoloColors.textPrimary(darkTheme))
            })
            if (notice.sourceUrl.isNotBlank()) {
                card.addView(TextView(context).apply {
                    text = notice.sourceUrl
                    textSize = 12f
                    typeface = Typeface.MONOSPACE
                    setTextColor(HoloColors.HOLO_BLUE)
                    setPadding(0, (4 * dp).toInt(), 0, 0)
                })
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (8 * dp).toInt()
            }
            content.addView(card, lp)
        }

        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun sectionHeader(dp: Float, uiFont: Typeface, label: String): TextView {
        return TextView(context).apply {
            text = label
            textSize = 12f
            typeface = Typeface.create(uiFont, Typeface.BOLD)
            setTextColor(HoloColors.HOLO_BLUE)
            setBgCompat(HoloSectionHeaderDrawable(dp))
            setPadding((4 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt(), (5 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (8 * dp).toInt()
            }
        }
    }

    private fun makeVerticalDivider(dp: Float, darkTheme: Boolean): View {
        return View(context).apply {
            setBackgroundColor(HoloColors.divider(darkTheme))
            layoutParams = LinearLayout.LayoutParams(maxOf(1, dp.toInt()), (26 * dp).toInt()).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun copyText(text: String) {
        if (Build.VERSION.SDK_INT >= 11) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb Info", text))
        } else {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
            cm?.text = text
        }
        Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
    }

    @TargetApi(28)
    private object Api28PackageHelper {
        fun getLongVersionCode(pkgInfo: PackageInfo): Long = pkgInfo.longVersionCode
    }
}
