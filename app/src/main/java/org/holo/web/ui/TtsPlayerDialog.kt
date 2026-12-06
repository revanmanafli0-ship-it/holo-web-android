/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.holo.web.R
import org.holo.web.engine.HoloTtsManager

/**
 * Compact AOSP TextToSpeech control dialog (:tts / :speak).
 * Playback runs continuously in the background when the dialog is dismissed;
 * audio stops only when Stop is pressed or the browser exits.
 */
object TtsPlayerDialog {

    private val RATES = floatArrayOf(0.8f, 1.0f, 1.25f, 1.5f)
    private val RATE_LABELS = arrayOf("0.8x", "1.0x", "1.25x", "1.5x")

    fun show(
        context: Context,
        darkTheme: Boolean,
        ttsManager: HoloTtsManager,
        articleTitle: String,
        readableText: String,
        langTag: String
    ) {
        if (readableText.isBlank() && ttsManager.getTotalChunks() == 0) {
            Toast.makeText(context, R.string.nothing_to_save, Toast.LENGTH_SHORT).show()
            return
        }
        val dp = context.resources.displayMetrics.density

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (12 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.bg(darkTheme))
        }

        val titleTv = TextView(context).apply {
            text = articleTitle.ifBlank { ttsManager.getCurrentTitle().ifBlank { "HoloWeb Reader" } }
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(HoloColors.textPrimary(darkTheme))
            setPadding(0, 0, 0, (4 * dp).toInt())
        }
        val statusTv = TextView(context).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.HOLO_BLUE)
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        root.addView(titleTv)
        root.addView(statusTv)

        val transportRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val prevBtn = Button(context).apply {
            text = context.getString(R.string.tts_prev)
            textSize = 11.5f
            setTextColor(HoloColors.textPrimary(darkTheme))
            setBgCompat(HoloButtonDrawable())
        }
        val playPauseBtn = Button(context).apply {
            text = context.getString(R.string.tts_play)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(HoloColors.HOLO_GREEN)
            setBgCompat(HoloButtonDrawable())
        }
        val nextBtn = Button(context).apply {
            text = context.getString(R.string.tts_next)
            textSize = 11.5f
            setTextColor(HoloColors.textPrimary(darkTheme))
            setBgCompat(HoloButtonDrawable())
        }
        val stopBtn = Button(context).apply {
            text = context.getString(R.string.tts_stop)
            textSize = 11.5f
            setTextColor(HoloColors.HOLO_RED)
            setBgCompat(HoloButtonDrawable())
        }
        transportRow.addView(prevBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        transportRow.addView(playPauseBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f))
        transportRow.addView(nextBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        transportRow.addView(stopBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(transportRow)

        var rateIdx = RATES.indexOfFirst { kotlin.math.abs(it - ttsManager.getSpeechRate()) < 0.05f }
        if (rateIdx < 0) rateIdx = 1

        val rateBtn = Button(context).apply {
            text = context.getString(R.string.tts_rate_fmt, RATE_LABELS[rateIdx])
            textSize = 11.5f
            setTextColor(HoloColors.HOLO_ORANGE)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener {
                rateIdx = (rateIdx + 1) % RATES.size
                ttsManager.setSpeechRate(RATES[rateIdx])
                text = context.getString(R.string.tts_rate_fmt, RATE_LABELS[rateIdx])
            }
        }
        root.addView(rateBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = (8 * dp).toInt()
        })

        fun updateUi(state: HoloTtsManager.State, chunkIdx: Int, totalChunks: Int, title: String) {
            if (title.isNotBlank()) titleTv.text = title
            val partStr = if (totalChunks > 0) {
                context.getString(R.string.tts_chunk_fmt, chunkIdx + 1, totalChunks)
            } else {
                ""
            }
            statusTv.text = "${state.name} ${if (partStr.isNotEmpty()) "· $partStr" else ""}".trim()
            playPauseBtn.text = when (state) {
                HoloTtsManager.State.PLAYING -> context.getString(R.string.tts_pause)
                HoloTtsManager.State.PAUSED -> context.getString(R.string.tts_resume)
                else -> context.getString(R.string.tts_play)
            }
        }

        val listener = object : HoloTtsManager.Listener {
            override fun onStateChanged(state: HoloTtsManager.State, chunkIndex: Int, totalChunks: Int, title: String) {
                updateUi(state, chunkIndex, totalChunks, title)
            }
            override fun onTtsError(reason: String) {
                statusTv.text = reason
            }
        }
        ttsManager.setListener(listener)

        if (ttsManager.getState() == HoloTtsManager.State.IDLE || ttsManager.getState() == HoloTtsManager.State.STOPPED) {
            if (readableText.isNotBlank()) {
                ttsManager.speakDocument(articleTitle, readableText, langTag)
            }
        }

        playPauseBtn.setOnClickListener {
            when (ttsManager.getState()) {
                HoloTtsManager.State.PLAYING -> ttsManager.pause()
                HoloTtsManager.State.PAUSED -> ttsManager.resume()
                else -> if (readableText.isNotBlank()) {
                    ttsManager.speakDocument(articleTitle, readableText, langTag)
                }
            }
        }
        prevBtn.setOnClickListener { ttsManager.prevChunk() }
        nextBtn.setOnClickListener { ttsManager.nextChunk() }
        stopBtn.setOnClickListener { ttsManager.stop() }

        val dlg = HoloDialogHelper.builder(context, darkTheme)
            .setTitle(R.string.tts_title)
            .setView(root)
            .setPositiveButton(R.string.close, null)
            .create()
        dlg.setOnDismissListener {
            ttsManager.setListener(null)
        }
        dlg.show()
    }
}
