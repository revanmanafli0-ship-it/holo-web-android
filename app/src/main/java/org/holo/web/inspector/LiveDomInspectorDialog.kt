/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.inspector

import android.content.Context
import android.graphics.Typeface
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.engine.HtmlParser
import org.holo.web.ui.HoloColors
import org.holo.web.ui.HoloDialogHelper
import org.holo.web.ui.HoloEditTextDrawable
import org.holo.web.ui.setBgCompat

/**
 * Live CSS / DOM Element Inspector & Injector (:inspect).
 * Allows inspecting DOM tags/classes/inline styles, editing element text or style,
 * or appending live CSS overrides directly onto the rendered Holo Canvas.
 */
object LiveDomInspectorDialog {

    private data class DomItem(
        val node: HtmlParser.ElementNode,
        val summary: String,
        val textPreview: String
    )

    fun show(
        context: Context,
        doc: HtmlParser.ParsedDocument,
        onCssInjected: (String) -> Unit,
        onDomMutated: () -> Unit
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val dp = context.resources.displayMetrics.density
        val elements = ArrayList<DomItem>()
        collectElements(doc.root, 0, elements)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.surface(dark))
        }

        val cssEdit = EditText(context).apply {
            hint = "Inject CSS (e.g. body { font-size: 18px; background: #111; })"
            minLines = 2
            maxLines = 4
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }
        val applyCssBtn = Button(context).apply {
            text = "Inject CSS"
            setTextColor(HoloColors.HOLO_BLUE)
            setOnClickListener {
                val css = cssEdit.text.toString().trim()
                if (css.isNotEmpty()) {
                    onCssInjected(css)
                    Toast.makeText(context, "CSS injected", Toast.LENGTH_SHORT).show()
                }
            }
        }
        root.addView(cssEdit)
        root.addView(applyCssBtn)

        val domLabel = TextView(context).apply {
            text = "DOM ELEMENTS (${elements.size}) — Tap element to edit text/style"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(HoloColors.HOLO_GREEN)
            setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
        }
        root.addView(domLabel)

        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(context).apply { addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (260 * dp).toInt()))

        for (item in elements) {
            val tv = TextView(context).apply {
                text = "${item.summary}  ${item.textPreview}"
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setTextColor(HoloColors.textPrimary(dark))
                setBackgroundColor(HoloColors.cardBg(dark))
                val p = (6 * dp).toInt()
                setPadding(p, p, p, p)
                setOnClickListener {
                    promptEditNode(context, dark, item.node) {
                        onDomMutated()
                    }
                }
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (3 * dp).toInt()
            }
            list.addView(tv, lp)
        }

        HoloDialogHelper.builder(context, dark)
            .setTitle("Live CSS & DOM Inspector (:inspect)")
            .setView(root)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun promptEditNode(
        context: Context,
        dark: Boolean,
        node: HtmlParser.ElementNode,
        onSaved: () -> Unit
    ) {
        val dp = context.resources.displayMetrics.density
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (10 * dp).toInt()
            setPadding(p, p, p, p)
        }
        val styleEdit = EditText(context).apply {
            hint = "Inline style (e.g. color:#33B5E5; display:none;)"
            setText(node.attrs["style"] ?: "")
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }
        val curText = node.children.filterIsInstance<HtmlParser.TextNode>().joinToString(" ") { it.text }
        val textEdit = EditText(context).apply {
            hint = "Inner text"
            setText(curText)
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }
        wrap.addView(styleEdit)
        wrap.addView(textEdit)

        HoloDialogHelper.builder(context, dark)
            .setTitle("<${node.tag}> ${if (node.id.isNotEmpty()) "#${node.id}" else ""}")
            .setView(wrap)
            .setPositiveButton(R.string.save) { _, _ ->
                node.attrs["style"] = styleEdit.text.toString()
                val newTxt = textEdit.text.toString()
                if (newTxt != curText) {
                    node.children.removeAll { it is HtmlParser.TextNode }
                    if (newTxt.isNotEmpty()) {
                        node.children.add(0, HtmlParser.TextNode(newTxt))
                    }
                }
                onSaved()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun collectElements(node: HtmlParser.ElementNode, depth: Int, out: MutableList<DomItem>) {
        if (out.size >= 140) return
        if (node.tag != "document" && node.tag != "script" && node.tag != "style") {
            val indent = "  ".repeat(minOf(depth, 5))
            val idPart = if (node.id.isNotEmpty()) "#${node.id}" else ""
            val clsPart = if (node.classes.isNotEmpty()) ".${node.classes.take(2).joinToString(".")}" else ""
            val stylePart = node.attrs["style"]?.take(28)?.let { " [$it]" } ?: ""
            val txt = node.children.filterIsInstance<HtmlParser.TextNode>()
                .joinToString(" ") { it.text }.trim().replace(Regex("\\s+"), " ").take(36)
            out.add(DomItem(node, "$indent<${node.tag}$idPart$clsPart>$stylePart", txt))
        }
        for (c in node.children) {
            if (c is HtmlParser.ElementNode) collectElements(c, depth + 1, out)
        }
    }
}
