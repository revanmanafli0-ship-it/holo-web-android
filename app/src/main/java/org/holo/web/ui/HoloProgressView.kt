/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/**
 * Classic 2dp Holo Blue (#33B5E5) progress bar.
 */
class HoloProgressView(context: Context) : View(context) {

    private val barPaint = Paint().apply {
        color = HoloColors.HOLO_BLUE
        style = Paint.Style.FILL
    }
    private val trackPaint = Paint().apply {
        color = 0x2233B5E5
        style = Paint.Style.FILL
    }
    private var progress = 0

    fun setProgress(value: Int) {
        progress = value.coerceIn(0, 100)
        visibility = if (progress in 1..99) VISIBLE else GONE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (progress <= 0 || progress >= 100) return
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), trackPaint)
        val fillW = (width * (progress / 100f))
        canvas.drawRect(0f, 0f, fillW, height.toFloat(), barPaint)
    }
}
