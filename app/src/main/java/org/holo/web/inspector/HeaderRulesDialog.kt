/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.inspector

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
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
import org.holo.web.ui.HoloButtonDrawable
import org.holo.web.ui.HoloColors
import org.holo.web.ui.HoloDialogHelper
import org.holo.web.ui.HoloEditTextDrawable
import org.holo.web.ui.setBgCompat

object HeaderRulesDialog {

    private sealed class RuleRow {
        data class HeaderRow(val entry: HoloDatabaseHelper.HeaderRuleEntry) : RuleRow()
        data class DnsRow(val entry: HoloDatabaseHelper.DnsOverrideEntry) : RuleRow()
    }

    fun show(
        context: Context,
        db: HoloDatabaseHelper,
        defaultHost: String = "*"
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val langTag = LocaleManager.getSavedLanguage(context)
        val uiFont = HoloTypefaceCache.getUiTypeface(langTag)
        val dp = context.resources.displayMetrics.density

        val rows = ArrayList<RuleRow>()

        fun reloadData() {
            rows.clear()
            for (h in db.getHeaderRules()) rows.add(RuleRow.HeaderRow(h))
            for (d in db.getDnsOverrides()) rows.add(RuleRow.DnsRow(d))
        }
        reloadData()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (10 * dp).toInt()
            setPadding(p, p, p, p)
        }

        val actionBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        val addHeaderBtn = Button(context).apply {
            text = context.getString(R.string.add_header_rule)
            textSize = 12f
            typeface = Typeface.create(uiFont, Typeface.BOLD)
            setTextColor(HoloColors.HOLO_BLUE)
            setBgCompat(HoloButtonDrawable())
        }
        val addDnsBtn = Button(context).apply {
            text = context.getString(R.string.add_dns_override)
            textSize = 12f
            typeface = Typeface.create(uiFont, Typeface.BOLD)
            setTextColor(HoloColors.HOLO_GREEN)
            setBgCompat(HoloButtonDrawable())
        }
        actionBar.addView(addHeaderBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actionBar.addView(addDnsBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val emptyTv = TextView(context).apply {
            text = context.getString(R.string.header_rules_empty)
            gravity = Gravity.CENTER
            textSize = 13.5f
            typeface = uiFont
            setTextColor(HoloColors.textSecondary(dark))
            setPadding((10 * dp).toInt(), (20 * dp).toInt(), (10 * dp).toInt(), (20 * dp).toInt())
        }

        val listView = ListView(context).apply {
            divider = android.graphics.drawable.ColorDrawable(HoloColors.divider(dark))
            dividerHeight = maxOf(1, dp.toInt())
        }

        lateinit var adapter: BaseAdapter
        fun syncVisibility() {
            emptyTv.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
            listView.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        }

        adapter = object : BaseAdapter() {
            override fun getCount(): Int = rows.size
            override fun getItem(position: Int): Any = rows[position]
            override fun getItemId(position: Int): Long = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val rowView = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    val padH = (8 * dp).toInt()
                    val padV = (6 * dp).toInt()
                    setPadding(padH, padV, padH, padV)
                    minimumHeight = (48 * dp).toInt()

                    addView(CheckBox(context).apply { tag = "chk" })
                    val col = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding((6 * dp).toInt(), 0, 0, 0)
                        addView(TextView(context).apply {
                            tag = "title"
                            textSize = 13.5f
                        })
                        addView(TextView(context).apply {
                            tag = "sub"
                            textSize = 11.5f
                            typeface = Typeface.MONOSPACE
                        })
                    }
                    addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                }
                val chk = rowView.findViewWithTag<CheckBox>("chk")
                val titleTv = rowView.findViewWithTag<TextView>("title")
                val subTv = rowView.findViewWithTag<TextView>("sub")
                val row = rows[position]

                chk.setOnCheckedChangeListener(null)
                when (row) {
                    is RuleRow.HeaderRow -> {
                        chk.isChecked = row.entry.enabled
                        titleTv.text = "[HTTP] ${row.entry.headerName}: ${row.entry.headerValue}"
                        titleTv.setTextColor(HoloColors.textPrimary(dark))
                        titleTv.typeface = Typeface.create(uiFont, Typeface.BOLD)
                        subTv.text = "Host: ${row.entry.hostPattern}"
                        subTv.setTextColor(HoloColors.HOLO_BLUE)
                        chk.setOnCheckedChangeListener { _, isChecked ->
                            db.setHeaderRuleEnabled(row.entry.id, isChecked)
                            reloadData()
                        }
                    }
                    is RuleRow.DnsRow -> {
                        chk.isChecked = row.entry.enabled
                        titleTv.text = "[DNS] ${row.entry.host} → ${row.entry.ipAddress}"
                        titleTv.setTextColor(HoloColors.textPrimary(dark))
                        titleTv.typeface = Typeface.create(uiFont, Typeface.BOLD)
                        subTv.text = "Local IP Override"
                        subTv.setTextColor(HoloColors.HOLO_GREEN)
                        chk.setOnCheckedChangeListener { _, isChecked ->
                            db.upsertDnsOverride(row.entry.host, row.entry.ipAddress, isChecked)
                            reloadData()
                        }
                    }
                }
                return rowView
            }
        }
        listView.adapter = adapter
        syncVisibility()

        addHeaderBtn.setOnClickListener {
            showAddHeaderPrompt(context, dark, uiFont, dp, defaultHost) { hostPat, name, value ->
                db.addHeaderRule(hostPat, name, value, true)
                reloadData()
                adapter.notifyDataSetChanged()
                syncVisibility()
            }
        }
        addDnsBtn.setOnClickListener {
            showAddDnsPrompt(context, dark, uiFont, dp, defaultHost) { host, ip ->
                db.upsertDnsOverride(host, ip, true)
                reloadData()
                adapter.notifyDataSetChanged()
                syncVisibility()
            }
        }
        listView.setOnItemLongClickListener { _, _, position, _ ->
            if (position in rows.indices) {
                val r = rows[position]
                val label = when (r) {
                    is RuleRow.HeaderRow -> "${r.entry.headerName} (${r.entry.hostPattern})"
                    is RuleRow.DnsRow -> "${r.entry.host} -> ${r.entry.ipAddress}"
                }
                HoloDialogHelper.builder(context, dark)
                    .setTitle(label)
                    .setPositiveButton(R.string.delete_item) { _, _ ->
                        when (r) {
                            is RuleRow.HeaderRow -> db.deleteHeaderRule(r.entry.id)
                            is RuleRow.DnsRow -> db.deleteDnsOverride(r.entry.host)
                        }
                        reloadData()
                        adapter.notifyDataSetChanged()
                        syncVisibility()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
            true
        }

        val maxListH = minOf((250 * dp).toInt(), (context.resources.displayMetrics.heightPixels * 0.45f).toInt().coerceAtLeast((120 * dp).toInt()))
        root.addView(actionBar)
        root.addView(emptyTv)
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxListH))

        HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.header_dns_rules)
            .setView(root)
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showAddHeaderPrompt(
        context: Context,
        dark: Boolean,
        uiFont: Typeface,
        dp: Float,
        defaultHost: String,
        onSave: (String, String, String) -> Unit
    ) {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * dp).toInt()
            setPadding(p, p, p, p)
        }
        fun mkEdit(hintText: String, initial: String = ""): EditText = EditText(context).apply {
            hint = hintText
            setText(initial)
            textSize = 13.5f
            typeface = uiFont
            setSingleLine(true)
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }
        val hostEt = mkEdit(context.getString(R.string.header_host_hint), defaultHost.ifBlank { "*" })
        val nameEt = mkEdit(context.getString(R.string.header_name_hint), "Accept-Language")
        val valEt = mkEdit(context.getString(R.string.header_value_hint))
        box.addView(hostEt)
        box.addView(nameEt)
        box.addView(valEt)

        HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.add_header_rule)
            .setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                val n = nameEt.text?.toString()?.trim() ?: ""
                val v = valEt.text?.toString()?.trim() ?: ""
                if (n.isEmpty()) {
                    Toast.makeText(context, R.string.header_name_hint, Toast.LENGTH_SHORT).show()
                } else {
                    onSave(hostEt.text?.toString()?.trim().orEmpty().ifEmpty { "*" }, n, v)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showAddDnsPrompt(
        context: Context,
        dark: Boolean,
        uiFont: Typeface,
        dp: Float,
        defaultHost: String,
        onSave: (String, String) -> Unit
    ) {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * dp).toInt()
            setPadding(p, p, p, p)
        }
        fun mkEdit(hintText: String, initial: String = ""): EditText = EditText(context).apply {
            hint = hintText
            setText(initial)
            textSize = 13.5f
            typeface = uiFont
            setSingleLine(true)
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }
        val hostEt = mkEdit(context.getString(R.string.dns_host_hint), if (defaultHost == "*") "" else defaultHost)
        val ipEt = mkEdit(context.getString(R.string.dns_ip_hint))
        box.addView(hostEt)
        box.addView(ipEt)

        HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.add_dns_override)
            .setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                val h = hostEt.text?.toString()?.trim() ?: ""
                val ip = ipEt.text?.toString()?.trim() ?: ""
                if (h.isNotEmpty() && ip.isNotEmpty()) {
                    onSave(h, ip)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
