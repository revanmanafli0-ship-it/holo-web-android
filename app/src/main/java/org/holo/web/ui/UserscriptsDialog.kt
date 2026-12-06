/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.i18n.HoloTypefaceCache
import org.holo.web.i18n.LocaleManager
import org.holo.web.storage.HoloDatabaseHelper

/**
 * Tampermonkey-compatible userscript manager dialog for SandboxedJsEngine.
 */
object UserscriptsDialog {

    fun show(
        context: Context,
        db: HoloDatabaseHelper,
        onScriptsChanged: () -> Unit = {}
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val langTag = LocaleManager.getSavedLanguage(context)
        val uiFont = HoloTypefaceCache.getUiTypeface(langTag)
        val dp = context.resources.displayMetrics.density

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (10 * dp).toInt()
            setPadding(p, p, p, p)
        }
        val emptyTv = TextView(context).apply {
            text = context.getString(R.string.userscripts_empty)
            gravity = Gravity.CENTER
            textSize = 14f
            typeface = uiFont
            setTextColor(HoloColors.textSecondary(dark))
            setPadding((12 * dp).toInt(), (24 * dp).toInt(), (12 * dp).toInt(), (24 * dp).toInt())
        }
        val listView = ListView(context).apply {
            divider = android.graphics.drawable.ColorDrawable(HoloColors.divider(dark))
            dividerHeight = maxOf(1, dp.toInt())
        }

        var entries = db.getUserscripts()

        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = entries.size
            override fun getItem(position: Int): Any = entries[position]
            override fun getItemId(position: Int): Long = entries[position].id

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val item = entries[position]
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBgCompat(HoloButtonDrawable())
                    val ph = (8 * dp).toInt()
                    val pv = (6 * dp).toInt()
                    setPadding(ph, pv, ph, pv)
                    minimumHeight = (50 * dp).toInt()
                    val textCol = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(TextView(context).apply {
                            tag = "name"
                            textSize = 14f
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        })
                        addView(TextView(context).apply {
                            tag = "match"
                            textSize = 11.5f
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        })
                    }
                    addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(CheckBox(context).apply {
                        tag = "enabled"
                        isFocusable = false
                    })
                }
                val nameTv = row.findViewWithTag<TextView>("name")
                val matchTv = row.findViewWithTag<TextView>("match")
                val cb = row.findViewWithTag<CheckBox>("enabled")

                nameTv.text = item.name
                nameTv.typeface = Typeface.create(uiFont, Typeface.BOLD)
                nameTv.setTextColor(HoloColors.textPrimary(dark))
                matchTv.text = item.matchPattern
                matchTv.typeface = Typeface.MONOSPACE
                matchTv.setTextColor(HoloColors.HOLO_BLUE)

                cb.setOnCheckedChangeListener(null)
                cb.isChecked = item.enabled
                cb.setOnCheckedChangeListener { _, checked ->
                    db.setUserscriptEnabled(item.id, checked)
                    entries = db.getUserscripts()
                    onScriptsChanged()
                }
                return row
            }
        }
        listView.adapter = adapter

        fun refresh() {
            entries = db.getUserscripts()
            adapter.notifyDataSetChanged()
            emptyTv.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
            listView.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        }
        refresh()

        val maxListH = minOf((240 * dp).toInt(), (context.resources.displayMetrics.heightPixels * 0.44f).toInt().coerceAtLeast((110 * dp).toInt()))
        root.addView(emptyTv)
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxListH))

        fun showEditor(existing: HoloDatabaseHelper.UserscriptEntry?) {
            val form = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val p = (12 * dp).toInt()
                setPadding(p, p, p, p)
            }
            val nameEdit = EditText(context).apply {
                hint = context.getString(R.string.userscript_name_hint)
                setText(existing?.name ?: "")
                setSingleLine(true)
                setTextColor(HoloColors.textPrimary(dark))
                setHintTextColor(HoloColors.textSecondary(dark))
                setBgCompat(HoloEditTextDrawable(dp, dark))
            }
            val matchEdit = EditText(context).apply {
                hint = context.getString(R.string.userscript_match_hint)
                setText(existing?.matchPattern ?: "*://*/*")
                setSingleLine(true)
                setTextColor(HoloColors.textPrimary(dark))
                setHintTextColor(HoloColors.textSecondary(dark))
                setBgCompat(HoloEditTextDrawable(dp, dark))
            }
            val codeEdit = EditText(context).apply {
                hint = context.getString(R.string.userscript_code_hint)
                setText(existing?.scriptCode ?: "")
                minLines = 4
                typeface = Typeface.MONOSPACE
                textSize = 12f
                setTextColor(HoloColors.textPrimary(dark))
                setHintTextColor(HoloColors.textSecondary(dark))
                setBgCompat(HoloEditTextDrawable(dp, dark))
            }
            form.addView(nameEdit)
            form.addView(matchEdit)
            form.addView(codeEdit)

            val editDialog = HoloDialogHelper.builder(context, dark)
                .setTitle(if (existing == null) R.string.add_userscript else R.string.edit_userscript)
                .setView(form)
                .setPositiveButton(R.string.save) { _, _ ->
                    val n = nameEdit.text.toString().trim()
                    val m = matchEdit.text.toString().trim().ifEmpty { "*://*/*" }
                    val c = codeEdit.text.toString().trim()
                    if (n.isNotEmpty() && c.isNotEmpty()) {
                        if (existing == null) {
                            db.addUserscript(n, m, c, true)
                        } else {
                            db.updateUserscript(existing.id, n, m, c, existing.enabled)
                        }
                        Toast.makeText(context, R.string.userscript_saved, Toast.LENGTH_SHORT).show()
                        refresh()
                        onScriptsChanged()
                    }
                }
                .setNeutralButton(R.string.userscript_preset, null)
                .setNegativeButton(if (existing == null) R.string.cancel else R.string.delete_item) { _, _ ->
                    if (existing != null) {
                        db.deleteUserscript(existing.id)
                        refresh()
                        onScriptsChanged()
                    }
                }
                .create()
            editDialog.show()
            editDialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                nameEdit.setText("2x Speed & Clean Distractions")
                matchEdit.setText("*://*/*")
                codeEdit.setText("GM_addStyle('aside, .ads, .promo { display: none; }');\ndocument.querySelector('video').playbackRate = 2.0;")
            }
        }

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position in entries.indices) {
                showEditor(entries[position])
            }
        }

        val dialog = HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.userscripts)
            .setView(root)
            .setPositiveButton(R.string.add_userscript, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.show()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            showEditor(null)
        }
    }
}
