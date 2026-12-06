/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.engine.HtmlParser
import org.holo.web.engine.TableDataExtractor

/**
 * In-page HTML <table> and structured <ul>/<ol> CSV & JSON exporter dialog (:csv / :json).
 */
object TableExportDialog {

    @Suppress("DEPRECATION")
    fun show(
        context: Context,
        doc: HtmlParser.ParsedDocument?,
        initialJson: Boolean = false,
        onExportSaf: (filename: String, mimeType: String, content: String, isJson: Boolean) -> Unit
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val dp = context.resources.displayMetrics.density
        val tables = TableDataExtractor.extractAll(doc)

        if (tables.isEmpty()) {
            Toast.makeText(context, R.string.table_export_empty, Toast.LENGTH_SHORT).show()
            return
        }

        var selectedIdx = 0
        var asJson = initialJson

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.surface(dark))
        }

        val selectorRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val tableCycleBtn = Button(context).apply {
            textSize = 11.5f
            setTextColor(HoloColors.HOLO_BLUE)
        }
        val formatToggleBtn = Button(context).apply {
            textSize = 11.5f
            setTextColor(HoloColors.HOLO_GREEN)
        }
        selectorRow.addView(tableCycleBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.5f))
        selectorRow.addView(formatToggleBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f))
        root.addView(selectorRow)

        val previewScroll = ScrollView(context)
        val previewTv = TextView(context).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(dark))
            val p = (6 * dp).toInt()
            setPadding(p, p, p, p)
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        }
        previewScroll.addView(previewTv)
        root.addView(previewScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (260 * dp).toInt()))

        fun currentPayload(): String {
            val t = tables[selectedIdx]
            return if (asJson) TableDataExtractor.toJson(t) else TableDataExtractor.toCsv(t)
        }

        fun refreshPreview() {
            val t = tables[selectedIdx]
            tableCycleBtn.text = "[${selectedIdx + 1}/${tables.size}] ${t.label}"
            formatToggleBtn.text = if (asJson) "Format: JSON" else "Format: CSV"
            val payload = currentPayload()
            previewTv.text = if (payload.length > 16_000) payload.take(16_000) + "\n…(truncated preview)" else payload
        }
        refreshPreview()

        tableCycleBtn.setOnClickListener {
            selectedIdx = (selectedIdx + 1) % tables.size
            refreshPreview()
        }
        tableCycleBtn.setOnLongClickListener {
            val labels = tables.map { it.label }.toTypedArray()
            HoloDialogHelper.builder(context, dark)
                .setTitle(R.string.table_export_title)
                .setItems(labels) { _, which ->
                    selectedIdx = which
                    refreshPreview()
                }
                .show()
            true
        }
        formatToggleBtn.setOnClickListener {
            asJson = !asJson
            refreshPreview()
        }

        val actionRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val copyBtn = Button(context).apply {
            text = context.getString(R.string.copy_report)
            textSize = 11.5f
            setTextColor(HoloColors.HOLO_BLUE)
            setOnClickListener {
                val data = currentPayload()
                if (Build.VERSION.SDK_INT >= 11) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb Table Data", data))
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                    cm?.text = data
                }
                Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
            }
        }
        val shareBtn = Button(context).apply {
            text = context.getString(R.string.share_url)
            textSize = 11.5f
            setTextColor(HoloColors.HOLO_ORANGE)
            setOnClickListener {
                val data = currentPayload()
                try {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, data)
                    }
                    context.startActivity(Intent.createChooser(share, tables[selectedIdx].label))
                } catch (_: Throwable) {
                }
            }
        }
        val saveBtn = Button(context).apply {
            text = context.getString(R.string.export_file_btn)
            textSize = 11.5f
            setTextColor(HoloColors.HOLO_GREEN)
            setOnClickListener {
                val data = currentPayload()
                val ext = if (asJson) "json" else "csv"
                val mime = if (asJson) "application/json" else "text/csv"
                val name = "holoweb_table_${System.currentTimeMillis()}.$ext"
                onExportSaf(name, mime, data, asJson)
            }
        }
        actionRow.addView(copyBtn, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actionRow.addView(shareBtn, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actionRow.addView(saveBtn, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(actionRow)

        HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.table_export_title)
            .setView(root)
            .setPositiveButton(R.string.close, null)
            .show()
    }
}
