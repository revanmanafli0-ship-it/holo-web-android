/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.inspector

import android.content.ClipData
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.engine.HtmlParser
import org.holo.web.security.IntegrityAuditAnalyzer
import org.holo.web.ui.HoloColors
import org.holo.web.ui.HoloDialogHelper

/**
 * Subresource Integrity (SRI) & Mixed Content security auditor dialog (:sri / :mixed).
 */
object IntegrityAuditDialog {

    @Suppress("DEPRECATION")
    fun show(
        context: Context,
        pageUrl: String,
        doc: HtmlParser.ParsedDocument?
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val dp = context.resources.displayMetrics.density
        val report = IntegrityAuditAnalyzer.analyze(pageUrl, doc)
        val formatted = IntegrityAuditAnalyzer.formatReport(report)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(HoloColors.surface(dark))
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val badgeTv = TextView(context).apply {
            val statusColor = when {
                report.activeMixedContent.isNotEmpty() -> HoloColors.HOLO_RED
                report.passiveMixedContent.isNotEmpty() || report.missingSriResources.isNotEmpty() -> HoloColors.HOLO_ORANGE
                else -> HoloColors.HOLO_GREEN
            }
            text = context.getString(
                R.string.sri_summary_fmt,
                report.activeMixedContent.size,
                report.passiveMixedContent.size,
                report.missingSriResources.size
            )
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(statusColor)
            setPadding(0, 0, 0, (8 * dp).toInt())
        }
        root.addView(badgeTv)

        val scroll = ScrollView(context)
        val bodyTv = TextView(context).apply {
            text = formatted
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(dark))
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        }
        scroll.addView(bodyTv)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (290 * dp).toInt()))

        HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.sri_audit_title)
            .setView(root)
            .setNeutralButton(R.string.copy_report) { _, _ ->
                if (Build.VERSION.SDK_INT >= 11) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb SRI Audit", formatted))
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                    cm?.text = formatted
                }
                Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton(R.string.close, null)
            .show()
    }
}
