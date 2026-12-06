/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import org.holo.web.i18n.HoloTypefaceCache

object HoloPopupMenu {

    data class MenuItem(val id: Int, val label: String)

    fun show(
        context: Context,
        anchor: View,
        darkTheme: Boolean,
        langTag: String,
        items: List<MenuItem>,
        onSelected: (Int) -> Unit
    ): PopupWindow {
        val dm = context.resources.displayMetrics
        val dp = dm.density
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels
        val popupW = minOf((236 * dp).toInt(), maxOf((160 * dp).toInt(), screenW - (16 * dp).toInt()))

        val listView = ListView(context).apply {
            setBackgroundColor(HoloColors.surface(darkTheme))
            divider = ColorDrawable(HoloColors.divider(darkTheme))
            dividerHeight = maxOf(1, dp.toInt())
        }

        val rowHeight = (48 * dp).toInt()
        val desiredH = items.size * rowHeight + maxOf(2, (4 * dp).toInt())
        val anchorLoc = IntArray(2)
        anchor.getLocationInWindow(anchorLoc)
        val anchorTop = anchorLoc[1]
        val anchorBottom = anchorTop + anchor.height
        val spaceBelow = (screenH - anchorBottom - (8 * dp).toInt()).coerceAtLeast(0)
        val spaceAbove = (anchorTop - (8 * dp).toInt()).coerceAtLeast(0)
        val showAbove = spaceBelow < (180 * dp).toInt() && spaceAbove > spaceBelow
        val availH = if (showAbove) spaceAbove else spaceBelow
        val maxAllowedH = maxOf((112 * dp).toInt(), minOf((screenH * 0.65f).toInt(), availH))
        val popupH = if (desiredH > maxAllowedH) maxAllowedH else ViewGroup.LayoutParams.WRAP_CONTENT

        val popup = PopupWindow(
            listView,
            popupW,
            popupH,
            true
        ).apply {
            setBackgroundDrawable(ColorDrawable(HoloColors.divider(darkTheme)))
            isOutsideTouchable = true
        }

        listView.adapter = object : BaseAdapter() {
            override fun getCount(): Int = items.size
            override fun getItem(position: Int): MenuItem = items[position]
            override fun getItemId(position: Int): Long = items[position].id.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = (convertView as? TextView) ?: TextView(context).apply {
                    minHeight = rowHeight
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
                    textSize = 14.5f
                    setBgCompat(HoloButtonDrawable())
                }
                tv.text = items[position].label
                tv.typeface = HoloTypefaceCache.getUiTypeface(langTag)
                tv.setTextColor(HoloColors.textPrimary(darkTheme))
                return tv
            }
        }

        listView.setOnItemClickListener { _, _, position, _ ->
            popup.dismiss()
            onSelected(items[position].id)
        }

        if (showAbove) {
            val resolvedH = if (popupH == ViewGroup.LayoutParams.WRAP_CONTENT) desiredH else popupH
            val x = (anchorLoc[0] + anchor.width - popupW).coerceIn((8 * dp).toInt(), maxOf((8 * dp).toInt(), screenW - popupW - (8 * dp).toInt()))
            val y = (anchorTop - resolvedH).coerceAtLeast((8 * dp).toInt())
            popup.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
        } else {
            popup.showAsDropDown(anchor)
        }
        return popup
    }
}
