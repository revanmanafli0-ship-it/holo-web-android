/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
@file:Suppress("DEPRECATION")

package org.holo.web.engine

import android.annotation.TargetApi
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.HashMap
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Zero-dependency AOSP TextToSpeech bridge for reading Reader Mode / web articles aloud.
 * Compatible with Android 2.3 (API 10) through Android 16 (API 36).
 */
class HoloTtsManager(private val context: Context) : TextToSpeech.OnInitListener {

    interface Listener {
        fun onStateChanged(state: State, chunkIndex: Int, totalChunks: Int, title: String)
        fun onTtsError(reason: String)
    }

    enum class State { IDLE, INITIALIZING, PLAYING, PAUSED, STOPPED }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private val destroyed = AtomicBoolean(false)

    private var chunks: List<String> = emptyList()
    private var currentIndex = 0
    private var currentTitle = ""
    private var currentLocaleTag: String? = null
    private var pendingSpeakOnReady = false
    private var state: State = State.IDLE
    private var speechRate: Float = 1.0f
    private var listener: Listener? = null

    fun setListener(l: Listener?) {
        listener = l
        l?.onStateChanged(state, currentIndex, chunks.size, currentTitle)
    }

    fun getState(): State = state
    fun getSpeechRate(): Float = speechRate
    fun getCurrentChunkIndex(): Int = currentIndex
    fun getTotalChunks(): Int = chunks.size
    fun getCurrentTitle(): String = currentTitle

    fun setSpeechRate(rate: Float) {
        speechRate = rate.coerceIn(0.6f, 2.2f)
        try {
            tts?.setSpeechRate(speechRate)
        } catch (_: Throwable) {
        }
        if (state == State.PLAYING && chunks.isNotEmpty()) {
            speakCurrentChunk()
        }
    }

    fun speakDocument(title: String, plainText: String, localeTag: String? = null) {
        val cleaned = cleanTextForSpeech(plainText)
        if (cleaned.isEmpty()) {
            listener?.onTtsError("Empty document")
            return
        }
        chunks = splitIntoChunks(cleaned, 1500)
        currentIndex = 0
        currentTitle = title.ifBlank { "Article" }
        currentLocaleTag = localeTag

        if (tts == null) {
            state = State.INITIALIZING
            pendingSpeakOnReady = true
            notifyState()
            tts = TextToSpeech(context.applicationContext, this)
        } else if (!ready) {
            state = State.INITIALIZING
            pendingSpeakOnReady = true
            notifyState()
        } else {
            applyLanguage(localeTag)
            speakCurrentChunk()
        }
    }

    fun pause() {
        if (state == State.PLAYING) {
            state = State.PAUSED
            try { tts?.stop() } catch (_: Throwable) {}
            notifyState()
        }
    }

    fun resume() {
        if (state == State.PAUSED && chunks.isNotEmpty()) {
            speakCurrentChunk()
        }
    }

    fun nextChunk() {
        if (chunks.isEmpty()) return
        if (currentIndex + 1 < chunks.size) {
            currentIndex++
            speakCurrentChunk()
        } else {
            stop()
        }
    }

    fun prevChunk() {
        if (chunks.isEmpty()) return
        currentIndex = maxOf(0, currentIndex - 1)
        speakCurrentChunk()
    }

    fun stop() {
        pendingSpeakOnReady = false
        state = State.STOPPED
        try { tts?.stop() } catch (_: Throwable) {}
        notifyState()
    }

    fun shutdown() {
        destroyed.set(true)
        pendingSpeakOnReady = false
        ready = false
        state = State.IDLE
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Throwable) {
        }
        tts = null
    }

    override fun onInit(status: Int) {
        if (destroyed.get()) return
        if (status == TextToSpeech.SUCCESS) {
            ready = true
            installCompletionCallbacks()
            try { tts?.setSpeechRate(speechRate) } catch (_: Throwable) {}
            if (pendingSpeakOnReady && chunks.isNotEmpty()) {
                pendingSpeakOnReady = false
                applyLanguage(currentLocaleTag)
                speakCurrentChunk()
            } else {
                state = State.IDLE
                notifyState()
            }
        } else {
            ready = false
            pendingSpeakOnReady = false
            state = State.STOPPED
            notifyState()
            mainHandler.post { listener?.onTtsError("TTS init failed ($status)") }
        }
    }

    private fun applyLanguage(localeTag: String?) {
        val engine = tts ?: return
        val locale = if (!localeTag.isNullOrBlank()) {
            Locale(localeTag.substringBefore('-').substringBefore('_'))
        } else {
            Locale.getDefault()
        }
        try {
            val res = engine.isLanguageAvailable(locale)
            if (res >= TextToSpeech.LANG_AVAILABLE) {
                engine.language = locale
            }
        } catch (_: Throwable) {
        }
    }

    private fun speakCurrentChunk() {
        val engine = tts ?: return
        if (!ready || currentIndex !in chunks.indices) {
            stop()
            return
        }
        state = State.PLAYING
        notifyState()
        val uttId = "holo_tts_${currentIndex}_${System.currentTimeMillis()}"
        val text = chunks[currentIndex]
        if (Build.VERSION.SDK_INT >= 21) {
            Api21TtsHelper.speak(engine, text, uttId)
        } else {
            val params = HashMap<String, String>()
            params[TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID] = uttId
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, params)
        }
    }

    private fun onChunkDone() {
        mainHandler.post {
            if (destroyed.get() || state != State.PLAYING) return@post
            if (currentIndex + 1 < chunks.size) {
                currentIndex++
                speakCurrentChunk()
            } else {
                state = State.STOPPED
                currentIndex = 0
                notifyState()
            }
        }
    }

    private fun installCompletionCallbacks() {
        val engine = tts ?: return
        if (Build.VERSION.SDK_INT >= 15) {
            Api15ProgressHelper.attach(engine) { onChunkDone() }
        } else {
            engine.setOnUtteranceCompletedListener { onChunkDone() }
        }
    }

    private fun notifyState() {
        val s = state
        val idx = currentIndex
        val tot = chunks.size
        val title = currentTitle
        mainHandler.post { listener?.onStateChanged(s, idx, tot, title) }
    }

    @TargetApi(15)
    private object Api15ProgressHelper {
        fun attach(engine: TextToSpeech, onDone: () -> Unit) {
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { onDone() }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {}
            })
        }
    }

    @TargetApi(21)
    private object Api21TtsHelper {
        fun speak(engine: TextToSpeech, text: String, uttId: String) {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, uttId)
        }
    }

    companion object {
        fun cleanTextForSpeech(raw: String): String {
            return raw.replace(Regex("\\s+"), " ").trim()
        }

        fun splitIntoChunks(text: String, maxChunkLen: Int = 1500): List<String> {
            val clean = cleanTextForSpeech(text)
            if (clean.isEmpty()) return emptyList()
            val out = ArrayList<String>()
            var pos = 0
            while (pos < clean.length) {
                if (pos + maxChunkLen >= clean.length) {
                    out.add(clean.substring(pos).trim())
                    break
                }
                val slice = clean.substring(pos, pos + maxChunkLen)
                var breakAt = maxOf(
                    slice.lastIndexOf(". "),
                    slice.lastIndexOf("! "),
                    slice.lastIndexOf("? "),
                    slice.lastIndexOf(".\n")
                )
                if (breakAt > maxChunkLen / 3) {
                    breakAt += 1
                } else {
                    breakAt = slice.lastIndexOf(' ')
                    if (breakAt <= 0) breakAt = maxChunkLen
                }
                out.add(clean.substring(pos, pos + breakAt).trim())
                pos += breakAt
                while (pos < clean.length && clean[pos] == ' ') pos++
            }
            return out.filter { it.isNotEmpty() }
        }
    }
}
