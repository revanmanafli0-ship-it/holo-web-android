/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.inspector

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.engine.HtmlParser
import org.holo.web.engine.PageTocExtractor
import org.holo.web.ui.HoloColors
import org.holo.web.ui.HoloDialogHelper

/**
 * UI dialogs for :links / :map (passive recon), :media (streams), and :toc (headings + summary).
 */
object PassiveReconDialog {

    @Suppress("DEPRECATION")
    fun showLinksAndMap(
        context: Context,
        html: String,
        doc: HtmlParser.ParsedDocument?,
        pageUrl: String,
        onNavigate: (String) -> Unit
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val dp = context.resources.displayMetrics.density
        val report = PassiveReconAnalyzer.analyze(html, doc, pageUrl)

        val summaryText = buildString {
            append("=== SUBDOMAINS (${report.subdomains.size}) ===\n")
            if (report.subdomains.isEmpty()) append("(none)\n")
            else report.subdomains.forEach { append("• ").append(it).append('\n') }

            append("\n=== API & HIDDEN ENDPOINTS (${report.apiEndpoints.size}) ===\n")
            if (report.apiEndpoints.isEmpty()) append("(none)\n")
            else report.apiEndpoints.forEach { append("• ").append(it).append('\n') }

            append("\n=== FORMS (${report.forms.size}) ===\n")
            if (report.forms.isEmpty()) append("(none)\n")
            else report.forms.forEach { f ->
                append("• [").append(f.method).append("] ").append(f.action)
                    .append("  fields=").append(f.fields.joinToString(",")).append('\n')
            }

            append("\n=== HTML COMMENTS (${report.comments.size}) ===\n")
            if (report.comments.isEmpty()) append("(none)\n")
            else report.comments.forEach { append("<!-- ").append(it).append(" -->\n") }

            append("\n=== INTERNAL LINKS (${report.internalLinks.size}) ===\n")
            report.internalLinks.forEach { append("• ").append(it).append('\n') }

            append("\n=== EXTERNAL LINKS (${report.externalLinks.size}) ===\n")
            report.externalLinks.forEach { append("• ").append(it).append('\n') }
        }

        val scroll = ScrollView(context)
        val tv = TextView(context).apply {
            val p = (12 * dp).toInt()
            setPadding(p, p, p, p)
            text = summaryText
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(dark))
            setBackgroundColor(HoloColors.surface(dark))
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        }
        scroll.addView(tv)

        HoloDialogHelper.builder(context, dark)
            .setTitle("Page Recon & Endpoints (:links)")
            .setView(scroll)
            .setNeutralButton(R.string.copy_report) { _, _ ->
                if (Build.VERSION.SDK_INT >= 11) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb Recon", summaryText))
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                    cm?.text = summaryText
                }
                Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton(R.string.close, null)
            .show()
    }

    fun showMediaExtractor(
        context: Context,
        html: String,
        doc: HtmlParser.ParsedDocument?,
        pageUrl: String,
        onDownloadUrl: (String, String) -> Unit
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val dp = context.resources.displayMetrics.density
        val report = PassiveReconAnalyzer.analyze(html, doc, pageUrl)
        val items = report.mediaItems

        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.surface(dark))
        }
        if (items.isEmpty()) {
            val emptyTv = TextView(context).apply {
                text = "No <video>, <audio>, or media streams discovered on this page."
                setTextColor(HoloColors.textSecondary(dark))
            }
            list.addView(emptyTv)
        } else {
            for (item in items) {
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(HoloColors.cardBg(dark))
                    val p = (8 * dp).toInt()
                    setPadding(p, p, p, p)
                }
                val titleTv = TextView(context).apply {
                    text = "[${item.kind}] ${item.label}"
                    textSize = 12.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(HoloColors.HOLO_BLUE)
                }
                val urlTv = TextView(context).apply {
                    text = item.url
                    textSize = 11f
                    setTextColor(HoloColors.textSecondary(dark))
                }
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                val playBtn = Button(context).apply {
                    text = "Open / Play"
                    setTextColor(HoloColors.HOLO_GREEN)
                    setOnClickListener {
                        try {
                            val i = Intent(Intent.ACTION_VIEW, Uri.parse(item.url))
                            context.startActivity(Intent.createChooser(i, item.label))
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(context, R.string.open_file_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                val dlBtn = Button(context).apply {
                    text = "Download"
                    setTextColor(HoloColors.HOLO_BLUE)
                    setOnClickListener {
                        val name = item.url.substringAfterLast('/').substringBefore('?').ifEmpty { "media.bin" }
                        onDownloadUrl(item.url, name)
                    }
                }
                row.addView(playBtn)
                row.addView(dlBtn)
                card.addView(titleTv)
                card.addView(urlTv)
                card.addView(row)
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (6 * dp).toInt()
                }
                list.addView(card, lp)
            }
        }
        val scroll = ScrollView(context).apply { addView(list) }
        HoloDialogHelper.builder(context, dark)
            .setTitle("Media Streams Extractor (:media)")
            .setView(scroll)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    fun showTocAndSummary(
        context: Context,
        doc: HtmlParser.ParsedDocument,
        onJumpToHeading: (String) -> Unit
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val dp = context.resources.displayMetrics.density
        val toc = PageTocExtractor.extract(doc)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.surface(dark))
        }

        val statsTv = TextView(context).apply {
            text = "${toc.wordCount} words · ~${toc.estimatedReadMinutes} min read · ${toc.headings.size} headings"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(HoloColors.HOLO_BLUE)
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        root.addView(statsTv)

        if (toc.summaryBullets.isNotEmpty()) {
            val sumHdr = TextView(context).apply {
                text = "PAGE SUMMARY"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(HoloColors.HOLO_GREEN)
            }
            val sumTv = TextView(context).apply {
                text = toc.summaryBullets.joinToString("\n\n") { "• $it" }
                textSize = 12f
                setTextColor(HoloColors.textPrimary(dark))
                setBackgroundColor(HoloColors.cardBg(dark))
                val p = (8 * dp).toInt()
                setPadding(p, p, p, p)
            }
            root.addView(sumHdr)
            root.addView(sumTv)
        }

        val tocHdr = TextView(context).apply {
            text = "TABLE OF CONTENTS (Tap to jump)"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(HoloColors.HOLO_ORANGE)
            setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
        }
        root.addView(tocHdr)

        val dlgHolder = arrayOfNulls<android.app.AlertDialog>(1)
        if (toc.headings.isEmpty()) {
            root.addView(TextView(context).apply {
                text = "(No <h1>–<h4> headings detected)"
                setTextColor(HoloColors.textSecondary(dark))
            })
        } else {
            for (h in toc.headings) {
                val indent = "  ".repeat(maxOf(0, h.level - 1))
                val btn = TextView(context).apply {
                    text = "${indent}H${h.level} · ${h.text}"
                    textSize = 13f
                    setTextColor(HoloColors.textPrimary(dark))
                    setBackgroundColor(HoloColors.cardBg(dark))
                    val p = (8 * dp).toInt()
                    setPadding(p, p, p, p)
                    setOnClickListener {
                        dlgHolder[0]?.dismiss()
                        onJumpToHeading(h.text)
                    }
                }
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (3 * dp).toInt()
                }
                root.addView(btn, lp)
            }
        }

        val scroll = ScrollView(context).apply { addView(root) }
        val dlg = HoloDialogHelper.builder(context, dark)
            .setTitle("Summary & Table of Contents (:toc)")
            .setView(scroll)
            .setPositiveButton(R.string.close, null)
            .create()
        dlgHolder[0] = dlg
        dlg.show()
    }
}
