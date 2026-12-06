/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.content.ClipData
import android.content.Context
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
import org.holo.web.engine.CodeBlockExtractor
import org.holo.web.engine.HtmlParser

/**
 * Automatic <pre> / <code> block extractor dialog with 1-tap copy and clipboard diff (:code).
 */
object CodeBlocksDialog {

    @Suppress("DEPRECATION")
    fun show(
        context: Context,
        doc: HtmlParser.ParsedDocument?,
        onCompareWithClipboard: ((String, String) -> Unit)? = null
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val dp = context.resources.displayMetrics.density
        val blocks = CodeBlockExtractor.extract(doc)

        if (blocks.isEmpty()) {
            Toast.makeText(context, R.string.code_blocks_empty, Toast.LENGTH_SHORT).show()
            return
        }

        fun copyText(label: String, txt: String) {
            if (Build.VERSION.SDK_INT >= 11) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText(label, txt))
            } else {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                cm?.text = txt
            }
            Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.surface(dark))
        }

        val listContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        for (block in blocks) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBgCompat(HoloCardDrawable(dp, dark, accentBottom = true))
                val p = (8 * dp).toInt()
                setPadding(p, p, p, p)
            }
            val headerRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val metaTv = TextView(context).apply {
                text = "#${block.index} [${block.language}] · ${block.lineCount} lines"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(HoloColors.HOLO_BLUE)
            }
            val copyBtn = Button(context).apply {
                text = context.getString(R.string.copy_code_btn)
                textSize = 11f
                setTextColor(HoloColors.HOLO_GREEN)
                setOnClickListener { copyText("Code #${block.index}", block.code) }
            }
            headerRow.addView(metaTv, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (onCompareWithClipboard != null) {
                val diffBtn = Button(context).apply {
                    text = "Diff"
                    textSize = 11f
                    setTextColor(HoloColors.HOLO_ORANGE)
                    setOnClickListener {
                        onCompareWithClipboard("Code #${block.index} (${block.language})", block.code)
                    }
                }
                headerRow.addView(diffBtn)
            }
            headerRow.addView(copyBtn)
            card.addView(headerRow)

            val codeTv = TextView(context).apply {
                text = if (block.code.length > 4000) block.code.take(4000) + "\n…" else block.code
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextColor(HoloColors.textPrimary(dark))
                setPadding(0, (4 * dp).toInt(), 0, 0)
                if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
            }
            card.addView(codeTv)

            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * dp).toInt()
            }
            listContainer.addView(card, lp)
        }

        val scroll = ScrollView(context).apply { addView(listContainer) }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (310 * dp).toInt()))

        HoloDialogHelper.builder(context, dark)
            .setTitle(context.getString(R.string.code_blocks_title_fmt, blocks.size))
            .setView(root)
            .setNeutralButton(R.string.copy_all_code) { _, _ ->
                val all = blocks.joinToString("\n\n// ---\n\n") { it.code }
                copyText("All Code Blocks", all)
            }
            .setPositiveButton(R.string.close, null)
            .show()
    }
}
