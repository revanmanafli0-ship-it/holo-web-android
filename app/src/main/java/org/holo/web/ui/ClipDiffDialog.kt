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
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.engine.TextDiffUtil

/**
 * Character-by-character & line-by-line Page/Selected Text vs System Clipboard Diff (:clipdiff).
 */
object ClipDiffDialog {

    @Suppress("DEPRECATION")
    fun readClipboardText(context: Context): String {
        return try {
            if (Build.VERSION.SDK_INT >= 11) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                val clip = cm?.primaryClip
                if (clip != null && clip.itemCount > 0) {
                    clip.getItemAt(0).coerceToText(context)?.toString() ?: ""
                } else ""
            } else {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                cm?.text?.toString() ?: ""
            }
        } catch (_: Throwable) {
            ""
        }
    }

    @Suppress("DEPRECATION")
    fun show(
        context: Context,
        sourceLabel: String,
        sourceText: String,
        alternatePageText: String? = null
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val dp = context.resources.displayMetrics.density
        val initialClip = readClipboardText(context)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.surface(dark))
        }

        val labelA = TextView(context).apply {
            text = "A: $sourceLabel"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(HoloColors.HOLO_BLUE)
        }
        val editA = EditText(context).apply {
            setText(sourceText)
            hint = "Text A (Page / Selected / Code)"
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            maxLines = 4
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }

        val labelB = TextView(context).apply {
            text = "B: System Clipboard"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(HoloColors.HOLO_ORANGE)
            setPadding(0, (6 * dp).toInt(), 0, 0)
        }
        val editB = EditText(context).apply {
            setText(initialClip)
            hint = "Text B (Clipboard)"
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            maxLines = 4
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }

        val btnRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val reloadClipBtn = Button(context).apply {
            text = context.getString(R.string.clipdiff_paste_btn)
            textSize = 11f
            setTextColor(HoloColors.HOLO_ORANGE)
            setOnClickListener {
                editB.setText(readClipboardText(context))
            }
        }
        btnRow.addView(reloadClipBtn, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        if (!alternatePageText.isNullOrBlank() && alternatePageText != sourceText) {
            val usePageBtn = Button(context).apply {
                text = context.getString(R.string.clipdiff_use_page_btn)
                textSize = 11f
                setTextColor(HoloColors.HOLO_BLUE)
                setOnClickListener {
                    editA.setText(alternatePageText)
                    labelA.text = "A: Full Page Text"
                }
            }
            btnRow.addView(usePageBtn, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        val resultScroll = ScrollView(context)
        val resultTv = TextView(context).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(dark))
            setPadding(0, (6 * dp).toInt(), 0, 0)
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        }
        resultScroll.addView(resultTv)

        fun updateDiff() {
            val report = TextDiffUtil.compare("Source A", editA.text.toString(), "Clipboard B", editB.text.toString())
            resultTv.text = report.formattedComparison
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateDiff()
            }
            override fun afterTextChanged(s: Editable?) {}
        }
        editA.addTextChangedListener(watcher)
        editB.addTextChangedListener(watcher)
        updateDiff()

        root.addView(labelA)
        root.addView(editA)
        root.addView(labelB)
        root.addView(editB)
        root.addView(btnRow)
        root.addView(resultScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (190 * dp).toInt()))

        HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.clipdiff_title)
            .setView(root)
            .setNeutralButton(R.string.copy_report) { _, _ ->
                val txt = resultTv.text.toString()
                if (Build.VERSION.SDK_INT >= 11) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb ClipDiff", txt))
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                    cm?.text = txt
                }
                Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton(R.string.close, null)
            .show()
    }
}
