/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.holo.web.BrowserPreferences
import org.holo.web.R

/**
 * Zero-permission QR Code Generator (pure Canvas rendering) + URL QR Input dialog (:qr).
 */
object QrDialog {

    private class QrCanvasView(context: Context, initialText: String) : View(context) {
        private var matrix = QrCodeEncoder.encode(initialText.ifEmpty { "holoweb://home" })
        private val darkPaint = Paint().apply {
            style = Paint.Style.FILL
            color = 0xFF000000.toInt()
        }
        private val lightPaint = Paint().apply {
            style = Paint.Style.FILL
            color = 0xFFFFFFFF.toInt()
        }

        fun updateText(text: String) {
            matrix = QrCodeEncoder.encode(text.ifEmpty { "holoweb://home" })
            invalidate()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val side = (220 * resources.displayMetrics.density).toInt()
            setMeasuredDimension(side, side)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = minOf(width, height).toFloat()
            canvas.drawRect(0f, 0f, w, w, lightPaint)
            val quiet = 2
            val totalModules = matrix.size + quiet * 2
            val modPx = w / totalModules
            for (y in 0 until matrix.size) {
                for (x in 0 until matrix.size) {
                    if (matrix.get(x, y)) {
                        val left = (x + quiet) * modPx
                        val top = (y + quiet) * modPx
                        canvas.drawRect(left, top, left + modPx + 0.5f, top + modPx + 0.5f, darkPaint)
                    }
                }
            }
        }
    }

    fun show(
        context: Context,
        currentUrl: String,
        onNavigate: (String) -> Unit
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val dp = context.resources.displayMetrics.density

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = (12 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.surface(dark))
        }

        val qrView = QrCanvasView(context, currentUrl)
        val urlLabel = TextView(context).apply {
            text = currentUrl
            textSize = 11.5f
            setTextColor(HoloColors.textSecondary(dark))
            setPadding(0, (8 * dp).toInt(), 0, (10 * dp).toInt())
        }

        val inputEdit = EditText(context).apply {
            hint = context.getString(R.string.qr_scan_prompt)
            setText(if (currentUrl.startsWith("holoweb://")) "" else currentUrl)
            setSingleLine(true)
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }

        val genBtn = Button(context).apply {
            text = "Update QR"
            setTextColor(HoloColors.HOLO_BLUE)
            setOnClickListener {
                val txt = inputEdit.text.toString().trim().ifEmpty { currentUrl }
                qrView.updateText(txt)
                urlLabel.text = txt
            }
        }

        root.addView(qrView)
        root.addView(urlLabel)
        root.addView(inputEdit, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(genBtn)

        HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.qr_scanner)
            .setView(root)
            .setPositiveButton(R.string.go) { _, _ ->
                val typed = inputEdit.text.toString().trim()
                if (typed.isNotEmpty()) {
                    onNavigate(typed)
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }
}
