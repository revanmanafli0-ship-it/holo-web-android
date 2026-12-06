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
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.R
import org.holo.web.ui.HoloButtonDrawable
import org.holo.web.ui.HoloColors
import org.holo.web.ui.HoloDialogHelper
import org.holo.web.ui.setBgCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RequestLogEntry(
    val timestampMs: Long,
    val host: String,
    val url: String,
    val resourceType: String,
    val blocked: Boolean,
    val detail: String
)

object RequestLogDialog {

    private enum class Filter { ALL, BLOCKED, ALLOWED }

    @Suppress("DEPRECATION")
    fun show(
        context: Context,
        darkTheme: Boolean,
        entries: MutableList<RequestLogEntry>,
        onClear: () -> Unit,
        onReplayEntry: ((RequestLogEntry) -> Unit)? = null,
        onBlockHost: ((String) -> Unit)? = null
    ) {
        val dp = context.resources.displayMetrics.density
        var currentFilter = Filter.ALL
        var filtered = entries.reversed()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.bg(darkTheme))
        }

        val statsTv = TextView(context).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.HOLO_BLUE)
            setPadding(0, 0, 0, (6 * dp).toInt())
        }

        val filterBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val listView = ListView(context).apply {
            dividerHeight = maxOf(1, dp.toInt())
        }

        val emptyTv = TextView(context).apply {
            text = context.getString(R.string.log_empty)
            textSize = 13.5f
            setTextColor(HoloColors.textSecondary(darkTheme))
            setPadding(0, (16 * dp).toInt(), 0, (16 * dp).toInt())
        }

        val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = filtered.size
            override fun getItem(pos: Int): RequestLogEntry = filtered[pos]
            override fun getItemId(pos: Int): Long = pos.toLong()
            override fun getView(pos: Int, convertView: View?, parent: ViewGroup?): View {
                val item = filtered[pos]
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    val p = (8 * dp).toInt()
                    setPadding(p, (6 * dp).toInt(), p, (6 * dp).toInt())
                    setBackgroundColor(HoloColors.surface(darkTheme))
                    addView(TextView(context).apply {
                        tag = "head"
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                    })
                    addView(TextView(context).apply {
                        tag = "url"
                        textSize = 11.5f
                        typeface = Typeface.MONOSPACE
                    })
                }
                val headTv = row.findViewWithTag<TextView>("head")
                val urlTv = row.findViewWithTag<TextView>("url")
                val badge = if (item.blocked) "BLOCKED" else "ALLOWED"
                headTv.text = "[${timeFmt.format(Date(item.timestampMs))}] [$badge] ${item.resourceType} · ${item.host}"
                headTv.setTextColor(if (item.blocked) HoloColors.HOLO_RED else HoloColors.HOLO_GREEN)
                urlTv.text = if (item.detail.isNotBlank()) "${item.url}\n${item.detail}" else item.url
                urlTv.setTextColor(HoloColors.textSecondary(darkTheme))
                return row
            }
        }
        listView.adapter = adapter

        fun refresh() {
            val total = entries.size
            val blocked = entries.count { it.blocked }
            val allowed = total - blocked
            statsTv.text = "Total: $total · Blocked: $blocked · Allowed: $allowed"
            filtered = when (currentFilter) {
                Filter.ALL -> entries.reversed()
                Filter.BLOCKED -> entries.filter { it.blocked }.reversed()
                Filter.ALLOWED -> entries.filter { !it.blocked }.reversed()
            }
            adapter.notifyDataSetChanged()
            emptyTv.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            listView.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
        }

        fun makeFilterBtn(label: String, target: Filter): Button {
            return Button(context).apply {
                text = label
                textSize = 11.5f
                setTextColor(HoloColors.textPrimary(darkTheme))
                setBgCompat(HoloButtonDrawable())
                setOnClickListener {
                    currentFilter = target
                    refresh()
                }
            }
        }

        filterBar.addView(makeFilterBtn(context.getString(R.string.request_filter_all), Filter.ALL), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        filterBar.addView(makeFilterBtn(context.getString(R.string.request_filter_blocked), Filter.BLOCKED), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        filterBar.addView(makeFilterBtn(context.getString(R.string.request_filter_allowed), Filter.ALLOWED), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        root.addView(statsTv)
        root.addView(filterBar)
        root.addView(emptyTv)
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (260 * dp).toInt()))
        refresh()

        val dlg = HoloDialogHelper.builder(context, darkTheme)
            .setTitle(R.string.request_log)
            .setView(root)
            .setPositiveButton(R.string.close, null)
            .setNeutralButton(R.string.copy_report) { _, _ ->
                val text = entries.joinToString("\n") { e ->
                    "${if (e.blocked) "[BLOCKED]" else "[ALLOWED]"} ${e.resourceType} ${e.host} ${e.url} (${e.detail})"
                }
                if (Build.VERSION.SDK_INT >= 11) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb Request Log", text))
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                    cm?.text = text
                }
                Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.clear_log) { _, _ ->
                onClear()
            }
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position !in filtered.indices) return@setOnItemClickListener
            val item = filtered[position]
            val opts = ArrayList<Pair<String, () -> Unit>>()
            if (onReplayEntry != null && (item.url.startsWith("http://", true) || item.url.startsWith("https://", true))) {
                opts.add(context.getString(R.string.replay_title) to {
                    dlg.dismiss()
                    onReplayEntry(item)
                })
            }
            if (onBlockHost != null && item.host.isNotBlank() && item.host != "local") {
                opts.add("${context.getString(R.string.radix_block_rule_add)} (${item.host})" to {
                    onBlockHost(item.host)
                    refresh()
                })
            }
            opts.add(context.getString(R.string.copy_url) to {
                if (Build.VERSION.SDK_INT >= 11) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("URL", item.url))
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                    cm?.text = item.url
                }
                Toast.makeText(context, R.string.url_copied, Toast.LENGTH_SHORT).show()
            })
            HoloDialogHelper.builder(context, darkTheme)
                .setTitle(item.host.ifEmpty { item.url.take(40) })
                .setItems(opts.map { it.first }.toTypedArray()) { _, which ->
                    opts[which].second.invoke()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        dlg.show()
    }
}
