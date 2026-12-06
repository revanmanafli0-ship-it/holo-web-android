/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
@file:Suppress("DEPRECATION")

package org.holo.web.ui

import android.content.ClipData
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.R
import org.holo.web.engine.PrettyCodeFormatter

/**
 * Interactive collapsible tree & syntax-highlighted pretty-printer viewer (:pretty / :tree)
 * for JSON, XML, and HTML responses.
 */
object StructuredTreeDialog {

    fun show(
        context: Context,
        darkTheme: Boolean,
        title: String,
        contentType: String,
        rawText: String
    ) {
        if (rawText.isBlank()) {
            Toast.makeText(context, R.string.nothing_to_save, Toast.LENGTH_SHORT).show()
            return
        }

        val dp = context.resources.displayMetrics.density
        val detectedFmt = PrettyCodeFormatter.detectFormat(title, contentType, rawText)
        val activeFmt = if (detectedFmt == PrettyCodeFormatter.Format.NONE) {
            PrettyCodeFormatter.Format.JSON
        } else {
            detectedFmt
        }

        val roots = PrettyCodeFormatter.parseTree(rawText, activeFmt)
        var visibleNodes = PrettyCodeFormatter.flattenVisible(roots)
        var treeMode = true

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (8 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.bg(darkTheme))
        }

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6 * dp).toInt())
        }

        val modeBtn = Button(context).apply {
            text = context.getString(R.string.pretty_mode_formatted)
            textSize = 11.5f
            setTextColor(HoloColors.HOLO_BLUE)
            setBgCompat(HoloButtonDrawable())
        }
        val expandBtn = Button(context).apply {
            text = context.getString(R.string.pretty_expand_all)
            textSize = 11f
            setTextColor(HoloColors.HOLO_GREEN)
            setBgCompat(HoloButtonDrawable())
        }
        val collapseBtn = Button(context).apply {
            text = context.getString(R.string.pretty_collapse_all)
            textSize = 11f
            setTextColor(HoloColors.HOLO_ORANGE)
            setBgCompat(HoloButtonDrawable())
        }

        topBar.addView(modeBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(expandBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(collapseBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(topBar)

        val listView = ListView(context).apply {
            dividerHeight = maxOf(1, dp.toInt())
        }

        val formattedScroll = ScrollView(context).apply {
            visibility = View.GONE
        }
        val formattedTv = TextView(context).apply {
            val pad = (8 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(darkTheme))
            setBackgroundColor(HoloColors.surface(darkTheme))
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        }
        formattedScroll.addView(formattedTv)

        val keyColor = if (darkTheme) HoloColors.HOLO_BLUE else 0xFF006699.toInt()
        val valColor = if (darkTheme) HoloColors.HOLO_GREEN else 0xFF2E7D32.toInt()
        val metaColor = HoloColors.textSecondary(darkTheme)

        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = visibleNodes.size
            override fun getItem(pos: Int): PrettyCodeFormatter.TreeNode = visibleNodes[pos]
            override fun getItemId(pos: Int): Long = visibleNodes[pos].id.toLong()
            override fun getView(pos: Int, convertView: View?, parent: ViewGroup?): View {
                val node = visibleNodes[pos]
                val tv = (convertView as? TextView) ?: TextView(context).apply {
                    textSize = 12f
                    typeface = Typeface.MONOSPACE
                    val vPad = (6 * dp).toInt()
                    val hPad = (6 * dp).toInt()
                    setPadding(hPad, vPad, hPad, vPad)
                    setBackgroundColor(HoloColors.surface(darkTheme))
                }
                val indentPx = ((6 + minOf(node.depth, 10) * 14) * dp).toInt()
                tv.setPadding(indentPx, (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())

                val arrow = if (node.children.isEmpty()) "  " else if (node.expanded) "▾ " else "▸ "
                val line = SpannableStringBuilder()
                val arrowEnd = arrow.length
                line.append(arrow)
                line.setSpan(ForegroundColorSpan(metaColor), 0, arrowEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                val keyStart = line.length
                line.append(node.key)
                line.setSpan(ForegroundColorSpan(keyColor), keyStart, line.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                if (node.summary.isNotEmpty()) {
                    line.append(": ")
                    val valStart = line.length
                    line.append(node.summary)
                    val color = if (node.children.isEmpty()) valColor else metaColor
                    line.setSpan(ForegroundColorSpan(color), valStart, line.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                tv.text = line
                return tv
            }
        }
        listView.adapter = adapter

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position !in visibleNodes.indices) return@setOnItemClickListener
            val node = visibleNodes[position]
            if (node.children.isNotEmpty()) {
                node.expanded = !node.expanded
                visibleNodes = PrettyCodeFormatter.flattenVisible(roots)
                adapter.notifyDataSetChanged()
            } else {
                copyText(context, "${node.key}: ${node.summary}")
            }
        }

        expandBtn.setOnClickListener {
            PrettyCodeFormatter.setAllExpanded(roots, true)
            visibleNodes = PrettyCodeFormatter.flattenVisible(roots)
            adapter.notifyDataSetChanged()
        }

        collapseBtn.setOnClickListener {
            PrettyCodeFormatter.setAllExpanded(roots, false)
            visibleNodes = PrettyCodeFormatter.flattenVisible(roots)
            adapter.notifyDataSetChanged()
        }

        var highlightedLoaded = false
        val prettyString by lazy {
            PrettyCodeFormatter.prettyPrint(rawText.take(250_000), activeFmt)
        }

        modeBtn.setOnClickListener {
            treeMode = !treeMode
            if (treeMode) {
                modeBtn.text = context.getString(R.string.pretty_mode_formatted)
                listView.visibility = View.VISIBLE
                formattedScroll.visibility = View.GONE
                expandBtn.visibility = View.VISIBLE
                collapseBtn.visibility = View.VISIBLE
            } else {
                modeBtn.text = context.getString(R.string.pretty_mode_tree)
                if (!highlightedLoaded) {
                    highlightedLoaded = true
                    formattedTv.text = PrettyCodeFormatter.highlightSyntax(prettyString, activeFmt, darkTheme)
                }
                listView.visibility = View.GONE
                formattedScroll.visibility = View.VISIBLE
                expandBtn.visibility = View.GONE
                collapseBtn.visibility = View.GONE
            }
        }

        val panelH = minOf(
            (320 * dp).toInt(),
            (context.resources.displayMetrics.heightPixels * 0.55f).toInt().coerceAtLeast((160 * dp).toInt())
        )
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, panelH))
        root.addView(formattedScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, panelH))

        HoloDialogHelper.builder(context, darkTheme)
            .setTitle("${context.getString(R.string.pretty_tree_title)} [${activeFmt.name}]")
            .setView(root)
            .setNeutralButton(R.string.copy_code_btn) { _, _ ->
                copyText(context, prettyString)
            }
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun copyText(context: Context, text: String) {
        if (Build.VERSION.SDK_INT >= 11) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb Formatted Code", text))
        } else {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
            cm?.text = text
        }
        Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
    }
}
