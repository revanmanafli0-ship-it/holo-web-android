/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.holo.web.R
import org.holo.web.i18n.HoloTypefaceCache

class HoloTabStripView(context: Context) : HorizontalScrollView(context) {

    data class TabSummary(
        val tabId: String,
        val title: String,
        val isIncognito: Boolean,
        val isBurner: Boolean = false,
        val isHibernated: Boolean = false
    )

    interface Listener {
        fun onTabSelected(tabId: String)
        fun onTabClosed(tabId: String)
        fun onNewTabRequested()
        fun onTabLongPressed(tabId: String) {}
    }

    private val density = resources.displayMetrics.density
    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private var darkTheme = true
    var listener: Listener? = null

    init {
        isHorizontalScrollBarEnabled = false
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    fun setTabs(tabs: List<TabSummary>, activeTabId: String, dark: Boolean, langTag: String) {
        darkTheme = dark
        setBackgroundColor(HoloColors.bg(dark))
        row.removeAllViews()

        val minTabW = (132 * density).toInt()
        val maxTabW = (208 * density).toInt()
        val tabH = (40 * density).toInt()
        var activeTabView: View? = null

        for (tab in tabs) {
            val active = tab.tabId == activeTabId
            val container = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumWidth = minTabW
                setBgCompat(HoloTabBgDrawable(active, tab.isIncognito, tab.isBurner, dark, density))
                setPadding((6 * density).toInt(), 0, (4 * density).toInt(), 0)
                setOnClickListener { listener?.onTabSelected(tab.tabId) }
                setOnLongClickListener {
                    listener?.onTabLongPressed(tab.tabId)
                    true
                }
            }
            if (active) activeTabView = container

            val titleTv = TextView(context).apply {
                val prefix = when {
                    tab.isBurner -> "[B] "
                    tab.isIncognito -> "◈ "
                    tab.isHibernated -> "[Z] "
                    else -> ""
                }
                text = prefix + tab.title.ifEmpty { "HoloWeb" }
                textSize = 12.5f
                typeface = HoloTypefaceCache.getUiTypeface(langTag)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = maxTabW - (48 * density).toInt()
                setPadding((8 * density).toInt(), 0, (4 * density).toInt(), 0)
                setTextColor(
                    when {
                        tab.isBurner && active -> HoloColors.HOLO_ORANGE
                        active -> HoloColors.textPrimary(dark)
                        tab.isHibernated -> HoloColors.textDisabled(dark)
                        else -> HoloColors.textSecondary(dark)
                    }
                )
            }

            val closeBtn = TextView(context).apply {
                text = "×"
                textSize = 15.5f
                gravity = Gravity.CENTER
                minWidth = (36 * density).toInt()
                minHeight = tabH
                contentDescription = context.getString(R.string.close_tab)
                setTextColor(if (active) HoloColors.textPrimary(dark) else HoloColors.textSecondary(dark))
                setBgCompat(HoloButtonDrawable())
                setOnClickListener { listener?.onTabClosed(tab.tabId) }
            }

            container.addView(titleTv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            container.addView(closeBtn, LinearLayout.LayoutParams((36 * density).toInt(), tabH))
            row.addView(container, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, tabH))
        }

        val addBtn = TextView(context).apply {
            text = "+"
            textSize = 19f
            gravity = Gravity.CENTER
            minWidth = (48 * density).toInt()
            minHeight = tabH
            contentDescription = context.getString(R.string.new_tab)
            setTextColor(HoloColors.HOLO_BLUE)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener { listener?.onNewTabRequested() }
        }
        row.addView(addBtn, LinearLayout.LayoutParams((48 * density).toInt(), tabH))

        activeTabView?.let { target ->
            post {
                if (HoloColors.isEcoHighContrast) {
                    scrollTo(target.left, 0)
                } else {
                    smoothScrollTo(target.left, 0)
                }
            }
        }
    }

    /**
     * Classic Android 4.x Browser angled/trapezoidal Holo tab silhouette with crisp
     * bevel edges and active #33B5E5 bottom accent line.
     */
    private class HoloTabBgDrawable(
        private val active: Boolean,
        private val incognito: Boolean,
        private val burner: Boolean,
        private val dark: Boolean,
        private val density: Float
    ) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = maxOf(1f, density)
        }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return

            val slope = 6f * density
            val topInset = 3f * density
            val left = b.left.toFloat()
            val right = b.right.toFloat()
            val top = b.top + topInset
            val bottom = b.bottom.toFloat()

            path.reset()
            path.moveTo(left, bottom)
            path.lineTo(left + slope, top)
            path.lineTo(right - slope, top)
            path.lineTo(right, bottom)
            path.close()

            fillPaint.color = if (active) HoloColors.tabActive(dark) else HoloColors.tabInactive(dark)
            canvas.drawPath(path, fillPaint)

            // Crisp angled outline
            strokePaint.color = if (active) {
                if (dark) 0xFF444444.toInt() else 0xFFBBBBBB.toInt()
            } else {
                HoloColors.divider(dark)
            }
            canvas.drawPath(path, strokePaint)

            // Active Holo Blue / Incognito Purple / Burner Orange bottom indicator strip
            if (active) {
                fillPaint.color = when {
                    burner -> HoloColors.HOLO_ORANGE
                    incognito -> HoloColors.HOLO_PURPLE
                    else -> HoloColors.HOLO_BLUE
                }
                canvas.drawRect(left, bottom - 2.5f * density, right, bottom, fillPaint)
            }
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }
}
