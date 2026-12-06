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
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.i18n.HoloTypefaceCache
import org.holo.web.i18n.LocaleManager
import org.holo.web.storage.HoloDatabaseHelper
import org.holo.web.ui.HoloButtonDrawable
import org.holo.web.ui.HoloColors
import org.holo.web.ui.HoloDialogHelper
import org.holo.web.ui.setBgCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TofuPinsDialog {

    fun show(context: Context, db: HoloDatabaseHelper) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val langTag = LocaleManager.getSavedLanguage(context)
        val uiFont = HoloTypefaceCache.getUiTypeface(langTag)
        val dp = context.resources.displayMetrics.density
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

        var pins = db.getAllTofuPins()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (10 * dp).toInt()
            setPadding(p, p, p, p)
        }
        val emptyTv = TextView(context).apply {
            text = context.getString(R.string.tofu_pins_empty)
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

        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = pins.size
            override fun getItem(position: Int): Any = pins[position]
            override fun getItemId(position: Int): Long = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setBgCompat(HoloButtonDrawable())
                    val ph = (8 * dp).toInt()
                    val pv = (6 * dp).toInt()
                    setPadding(ph, pv, ph, pv)
                    addView(TextView(context).apply {
                        tag = "host"
                        textSize = 14f
                    })
                    addView(TextView(context).apply {
                        tag = "pin"
                        textSize = 11f
                        typeface = Typeface.MONOSPACE
                    })
                }
                val item = pins[position]
                val hostTv = row.findViewWithTag<TextView>("host")
                val pinTv = row.findViewWithTag<TextView>("pin")
                hostTv.text = item.host
                hostTv.typeface = Typeface.create(uiFont, Typeface.BOLD)
                hostTv.setTextColor(HoloColors.textPrimary(dark))
                pinTv.text = "SPKI: ${item.spkiSha256}\nFirst seen: ${df.format(Date(item.firstSeenAt))}"
                pinTv.setTextColor(HoloColors.HOLO_GREEN)
                return row
            }
        }
        listView.adapter = adapter

        fun refresh() {
            pins = db.getAllTofuPins()
            adapter.notifyDataSetChanged()
            emptyTv.visibility = if (pins.isEmpty()) View.VISIBLE else View.GONE
            listView.visibility = if (pins.isEmpty()) View.GONE else View.VISIBLE
        }
        refresh()

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position in pins.indices) {
                val p = pins[position]
                HoloDialogHelper.builder(context, dark)
                    .setTitle(p.host)
                    .setMessage("Subject: ${p.subject}\n\nSPKI SHA-256:\n${p.spkiSha256}\n\nCert SHA-256:\n${p.certSha256}")
                    .setPositiveButton(R.string.delete_item) { _, _ ->
                        db.deleteTofuPin(p.host)
                        refresh()
                    }
                    .setNegativeButton(R.string.close, null)
                    .show()
            }
        }

        val maxListH = minOf((250 * dp).toInt(), (context.resources.displayMetrics.heightPixels * 0.45f).toInt().coerceAtLeast((120 * dp).toInt()))
        root.addView(emptyTv)
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxListH))

        HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.tofu_pins_title)
            .setView(root)
            .setNeutralButton(R.string.tofu_clear_all) { _, _ ->
                db.clearAllTofuPins()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }
}
