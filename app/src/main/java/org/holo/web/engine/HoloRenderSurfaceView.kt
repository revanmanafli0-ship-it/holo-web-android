/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Base64
import java.io.ByteArrayOutputStream
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.Scroller
import org.holo.web.i18n.HoloTypefaceCache
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Viewport-culled Canvas render surface (Mode A Native Engine).
 * Never allocates an offscreen full-page bitmap; stores flattened draw commands
 * and renders only items intersecting [scrollY, scrollY + viewportHeight].
 */
class HoloRenderSurfaceView(
    context: Context,
    bitmapCacheBudgetBytes: Int
) : View(context) {

    interface InteractionListener {
        fun onLinkClicked(url: String)
        fun onLinkLongClicked(url: String)
        fun onFormInputClicked(actionUrl: String, fieldName: String, placeholder: String)
        fun onImageNeeded(imageUrl: String)
        fun onScrollChanged(scrollX: Int, scrollY: Int)
        fun onTextSelected(word: String, lineText: String) {}
        fun onImageLongClicked(imageUrl: String, altText: String) {}
    }

    sealed class DrawItem {
        abstract val top: Int
        abstract val bottom: Int

        data class RectItem(
            override val top: Int,
            override val bottom: Int,
            val left: Int,
            val right: Int,
            val color: Int
        ) : DrawItem()

        data class TextRunItem(
            override val top: Int,
            override val bottom: Int,
            val x: Float,
            val baselineY: Float,
            val text: String,
            val color: Int,
            val textSizePx: Float,
            val typeface: Typeface,
            val underline: Boolean,
            val linkUrl: String?
        ) : DrawItem()

        data class InputBoxItem(
            override val top: Int,
            override val bottom: Int,
            val left: Int,
            val right: Int,
            val placeholder: String,
            val actionUrl: String,
            val fieldName: String
        ) : DrawItem()

        data class ButtonBoxItem(
            override val top: Int,
            override val bottom: Int,
            val left: Int,
            val right: Int,
            val label: String,
            val targetUrl: String
        ) : DrawItem()

        data class ImageBoxItem(
            override val top: Int,
            override val bottom: Int,
            val left: Int,
            val right: Int,
            val imageUrl: String,
            val altText: String,
            val widthHint: String = "",
            val heightHint: String = ""
        ) : DrawItem()
    }

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val scroller = Scroller(context)
    private var velocityTracker: VelocityTracker? = null

    private val bgPaint = Paint().apply { style = Paint.Style.FILL }
    private val borderPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, density)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private val items = ArrayList<DrawItem>()
    private val hitLinks = ArrayList<Pair<Rect, String>>()
    private val hitInputs = ArrayList<Pair<Rect, DrawItem.InputBoxItem>>()
    private val hitImages = ArrayList<Pair<Rect, DrawItem.ImageBoxItem>>()

    private var contentHeightPx = 0
    private var darkTheme = true
    private var ecoHighContrastMode = false
    private var baseUrl = "holoweb://home"
    private var currentDoc: HtmlParser.ParsedDocument? = null
    private var readerMode = false
    private var textZoomFactor = 1.0f
    private var onDemandImages = false
    private var dataSaverCompression = false

    private var tapHighlightRect: Rect? = null
    private val tapHighlightPaint = Paint().apply {
        style = Paint.Style.FILL
        color = 0x4433B5E5.toInt()
    }
    private var selectionHighlightRect: Rect? = null
    private var selectedWord: String = ""
    private var selectedLineText: String = ""
    private val selectionHighlightPaint = Paint().apply {
        style = Paint.Style.FILL
        color = 0x5533B5E5
    }

    private var downX = 0f
    private var downY = 0f
    private var lastTouchY = 0f
    private var isDragging = false
    private var hasLongPressed = false

    private val longPressRunnable = Runnable {
        if (!isDragging) {
            val docX = downX.toInt()
            val docY = downY.toInt() + scrollY
            for ((rect, url) in hitLinks) {
                if (rect.contains(docX, docY)) {
                    hasLongPressed = true
                    tapHighlightRect = rect
                    invalidate()
                    if (!ecoHighContrastMode) {
                        postDelayed({
                            tapHighlightRect = null
                            invalidate()
                        }, 350L)
                    } else {
                        tapHighlightRect = null
                    }
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    listener?.onLinkLongClicked(url)
                    return@Runnable
                }
            }
            for ((rect, img) in hitImages) {
                if (rect.contains(docX, docY)) {
                    hasLongPressed = true
                    tapHighlightRect = rect
                    invalidate()
                    if (!ecoHighContrastMode) {
                        postDelayed({
                            tapHighlightRect = null
                            invalidate()
                        }, 350L)
                    } else {
                        tapHighlightRect = null
                    }
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    listener?.onImageLongClicked(img.imageUrl, img.altText)
                    return@Runnable
                }
            }
            // Non-link text run word/line selection for Copy / Dictionary / ClipDiff
            val hitText = findTextRunAt(docX.toFloat(), docY)
            if (hitText != null) {
                val (word, wordRect) = extractWordAt(hitText, docX.toFloat())
                hasLongPressed = true
                selectedWord = word
                selectedLineText = hitText.text
                selectionHighlightRect = wordRect
                invalidate()
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                listener?.onTextSelected(word, hitText.text)
            }
        }
    }

    private var findQuery: String = ""
    private var findRegexMode: Boolean = false
    private var compiledFindRegex: Regex? = null
    private val findMatchIndices = ArrayList<Int>()
    private var currentFindMatchPos: Int = -1

    private var paginatedMode: Boolean = false
    private var readingFontFamily: String = "sans"
    private var lineSpacingMultiplier: Float = 1.25f
    private var maxLineChars: Int = 0

    data class HintTarget(
        val label: String,
        val rect: Rect,
        val linkUrl: String?,
        val inputBox: DrawItem.InputBoxItem?
    )

    sealed class HintKeyResult {
        data class Prefix(val remaining: Int) : HintKeyResult()
        data class TriggeredLink(val url: String) : HintKeyResult()
        data class TriggeredInput(val input: DrawItem.InputBoxItem) : HintKeyResult()
        object Dismissed : HintKeyResult()
    }

    private val hintTargets = ArrayList<HintTarget>()
    private var typedHintPrefix: String = ""
    private val hintBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFFBB33.toInt()
    }
    private val hintBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, density)
        color = 0xFF221A00.toInt()
    }
    private val hintTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF111111.toInt()
        typeface = Typeface.DEFAULT_BOLD
        textSize = 11f * density
    }

    var listener: InteractionListener? = null

    fun setTextZoom(factor: Float) {
        val clamped = factor.coerceIn(0.5f, 3.0f)
        if (abs(textZoomFactor - clamped) > 0.01f) {
            textZoomFactor = clamped
            relayoutCurrent()
        }
    }

    fun getTextZoom(): Float = textZoomFactor

    private class BitmapLru(private val maxBytes: Int) {
        private val map = LinkedHashMap<String, Bitmap>(16, 0.75f, true)
        private var currentBytes = 0

        @Synchronized
        fun get(key: String): Bitmap? = map[key]

        @Synchronized
        fun put(key: String, value: Bitmap) {
            val bytes = max(1, value.rowBytes * value.height)
            val prev = map.put(key, value)
            if (prev != null) {
                currentBytes -= max(1, prev.rowBytes * prev.height)
            }
            currentBytes += bytes
            val it = map.entries.iterator()
            while (currentBytes > maxBytes && it.hasNext()) {
                val eldest = it.next()
                currentBytes -= max(1, eldest.value.rowBytes * eldest.value.height)
                it.remove()
            }
        }

        @Synchronized
        fun evictAll(recycle: Boolean = false) {
            if (recycle) {
                for (bmp in map.values) {
                    try {
                        if (!bmp.isRecycled) bmp.recycle()
                    } catch (_: Throwable) {}
                }
            }
            map.clear()
            currentBytes = 0
        }

        @Synchronized
        fun currentBytesEstimate(): Int = currentBytes
    }

    private val bitmapCache = BitmapLru(max(1024 * 1024, bitmapCacheBudgetBytes))
    private val requestedImages = HashSet<String>()

    fun estimateMemoryBytes(): Long = bitmapCache.currentBytesEstimate().toLong() + items.size * 96L

    companion object {
        private const val MAX_RENDER_DEPTH = 96

        fun encodeImageAssets(bitmaps: Map<String, Bitmap>): Map<String, Pair<String, ByteArray>> {
            val out = LinkedHashMap<String, Pair<String, ByteArray>>()
            var totalBytes = 0
            val baos = ByteArrayOutputStream()
            for ((url, bmp) in bitmaps) {
                if (bmp.isRecycled) continue
                try {
                    baos.reset()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 75, baos)
                    val compressed = baos.toByteArray()
                    if (totalBytes + compressed.size > 1536 * 1024) break
                    totalBytes += compressed.size
                    out[url] = "image/jpeg" to compressed
                } catch (_: Throwable) {
                }
            }
            return out
        }
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun getDrawItemCount(): Int = items.size

    fun getDrawItems(): List<DrawItem> = items.toList()

    fun setFindRegexMode(enabled: Boolean) {
        if (findRegexMode != enabled) {
            findRegexMode = enabled
            if (findQuery.isNotEmpty()) {
                findInPage(findQuery, enabled)
            } else {
                invalidate()
            }
        }
    }

    fun isFindRegexMode(): Boolean = findRegexMode

    private fun matchesFind(text: String): Boolean {
        if (findQuery.isEmpty()) return false
        return if (findRegexMode) {
            compiledFindRegex?.containsMatchIn(text) ?: false
        } else {
            text.contains(findQuery, ignoreCase = true)
        }
    }

    fun findInPage(query: String, isRegex: Boolean = findRegexMode): Pair<Int, Int> {
        findQuery = query.trim()
        findRegexMode = isRegex
        compiledFindRegex = if (isRegex && findQuery.isNotEmpty()) {
            try {
                Regex(findQuery, RegexOption.IGNORE_CASE)
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }
        findMatchIndices.clear()
        currentFindMatchPos = -1
        if (findQuery.isNotEmpty() && (!isRegex || compiledFindRegex != null)) {
            for (i in 0 until items.size) {
                val item = items[i]
                if (item is DrawItem.TextRunItem && matchesFind(item.text)) {
                    findMatchIndices.add(i)
                }
            }
            if (findMatchIndices.isNotEmpty()) {
                currentFindMatchPos = 0
                scrollToDrawItem(findMatchIndices[0])
            }
        }
        invalidate()
        val cur = if (currentFindMatchPos >= 0) currentFindMatchPos + 1 else 0
        return cur to findMatchIndices.size
    }

    fun jumpToText(query: String): Boolean {
        val clean = query.trim()
        if (clean.isEmpty()) return false
        for (i in 0 until items.size) {
            val item = items[i]
            if (item is DrawItem.TextRunItem && item.text.contains(clean, ignoreCase = true)) {
                scrollToDrawItem(i)
                invalidate()
                return true
            }
        }
        return false
    }

    fun findNext(forward: Boolean): Pair<Int, Int> {
        if (findMatchIndices.isEmpty()) return 0 to 0
        currentFindMatchPos = if (forward) {
            (currentFindMatchPos + 1) % findMatchIndices.size
        } else {
            (currentFindMatchPos - 1 + findMatchIndices.size) % findMatchIndices.size
        }
        scrollToDrawItem(findMatchIndices[currentFindMatchPos])
        invalidate()
        return (currentFindMatchPos + 1) to findMatchIndices.size
    }

    fun clearFindInPage() {
        findQuery = ""
        compiledFindRegex = null
        findMatchIndices.clear()
        currentFindMatchPos = -1
        invalidate()
    }

    private fun scrollToDrawItem(itemIdx: Int) {
        if (itemIdx !in 0 until items.size) return
        val item = items[itemIdx]
        val maxScroll = max(0, contentHeightPx - height)
        val targetY = max(0, min(maxScroll, item.top - (height / 3)))
        scrollTo(0, targetY)
        listener?.onScrollChanged(0, targetY)
    }

    fun setThemeDark(dark: Boolean) {
        if (darkTheme != dark) {
            darkTheme = dark
            relayoutCurrent()
        }
    }

    fun setEcoHighContrastMode(enabled: Boolean) {
        if (ecoHighContrastMode != enabled) {
            ecoHighContrastMode = enabled
            if (enabled && !scroller.isFinished) {
                scroller.abortAnimation()
            }
            relayoutCurrent()
        }
    }

    fun isEcoHighContrastMode(): Boolean = ecoHighContrastMode

    fun clearTextSelection() {
        if (selectionHighlightRect != null || selectedWord.isNotEmpty()) {
            selectionHighlightRect = null
            selectedWord = ""
            selectedLineText = ""
            invalidate()
        }
    }

    fun getSelectedText(): String = selectedWord

    fun getSelectedLineText(): String = selectedLineText

    fun getPlainPageText(): String {
        if (items.isEmpty()) return currentDoc?.plainText ?: ""
        val sb = StringBuilder()
        var lastTop = Int.MIN_VALUE
        for (item in items) {
            if (item is DrawItem.TextRunItem) {
                if (lastTop != Int.MIN_VALUE && abs(item.top - lastTop) > 4) {
                    sb.append('\n')
                } else if (sb.isNotEmpty() && !sb.endsWith('\n') && !sb.endsWith(' ')) {
                    sb.append(' ')
                }
                sb.append(item.text)
                lastTop = item.top
            }
        }
        return sb.toString().trim()
    }

    private fun findTextRunAt(docX: Float, docY: Int): DrawItem.TextRunItem? {
        for (item in items) {
            if (item is DrawItem.TextRunItem) {
                if (docY in (item.top - 6)..(item.bottom + 6)) {
                    textPaint.textSize = item.textSizePx
                    textPaint.typeface = item.typeface
                    val w = textPaint.measureText(item.text)
                    if (docX >= item.x - 8f && docX <= item.x + w + 8f) {
                        return item
                    }
                }
            }
        }
        return null
    }

    private fun extractWordAt(item: DrawItem.TextRunItem, docX: Float): Pair<String, Rect> {
        textPaint.textSize = item.textSizePx
        textPaint.typeface = item.typeface
        val txt = item.text
        if (txt.isBlank()) {
            return "" to Rect(item.x.toInt(), item.top, (item.x + 20).toInt(), item.bottom)
        }
        val relX = max(0f, docX - item.x)
        var offset = textPaint.breakText(txt, true, relX, null).coerceIn(0, txt.length - 1)
        if (txt[offset].isWhitespace() && offset > 0) offset--

        var start = offset
        while (start > 0 && !txt[start - 1].isWhitespace()) start--
        var end = offset + 1
        while (end < txt.length && !txt[end].isWhitespace()) end++

        val rawWord = txt.substring(start, end)
        val cleanWord = rawWord.trim { !it.isLetterOrDigit() && it != '-' && it != '_' && it != '\'' }
            .ifEmpty { rawWord.trim() }
            .ifEmpty { txt.trim() }

        val prefixW = textPaint.measureText(txt, 0, start)
        val wordW = max(12f, textPaint.measureText(txt, start, end))
        val rect = Rect(
            (item.x + prefixW - 2f).toInt(),
            item.top,
            (item.x + prefixW + wordW + 2f).toInt(),
            item.bottom
        )
        return cleanWord to rect
    }

    fun setReaderMode(enabled: Boolean) {
        if (readerMode != enabled) {
            readerMode = enabled
            relayoutCurrent()
        }
    }

    fun setPaginatedMode(enabled: Boolean) {
        if (paginatedMode != enabled) {
            paginatedMode = enabled
            if (enabled) {
                turnPage(0)
            } else {
                invalidate()
            }
        }
    }

    fun isPaginatedMode(): Boolean = paginatedMode

    private fun effectivePageStep(): Int = max(120, height - (24 * density).toInt())

    fun getTotalPages(): Int {
        if (height <= 0 || contentHeightPx <= height) return 1
        val step = effectivePageStep()
        return ((contentHeightPx - 1) / step) + 1
    }

    fun getCurrentPageIndex(): Int {
        if (height <= 0) return 0
        val total = getTotalPages()
        if (total <= 1) return 0
        val maxScroll = max(0, contentHeightPx - height)
        if (scrollY >= maxScroll - 2) return total - 1
        val step = effectivePageStep()
        return min(total - 1, max(0, (scrollY + step / 2) / step))
    }

    fun getPageIndicator(): String = "${getCurrentPageIndex() + 1}/${getTotalPages()}"

    fun turnPage(deltaPages: Int): Boolean {
        val total = getTotalPages()
        val cur = getCurrentPageIndex()
        val targetPage = (cur + deltaPages).coerceIn(0, total - 1)
        val maxScroll = max(0, contentHeightPx - height)
        val targetY = min(maxScroll, targetPage * effectivePageStep())
        if (!scroller.isFinished) scroller.abortAnimation()
        val changed = targetY != scrollY
        scrollTo(0, targetY)
        listener?.onScrollChanged(0, targetY)
        invalidate()
        return changed
    }

    fun setReadingTypography(fontFamily: String, lineSpacingMult: Float, maxChars: Int) {
        val normFont = when (fontFamily.lowercase()) {
            "serif", "mono" -> fontFamily.lowercase()
            else -> "sans"
        }
        val normSpacing = lineSpacingMult.coerceIn(1.0f, 2.2f)
        val normChars = maxChars.coerceIn(0, 120)
        if (readingFontFamily != normFont ||
            abs(lineSpacingMultiplier - normSpacing) > 0.01f ||
            maxLineChars != normChars) {
            readingFontFamily = normFont
            lineSpacingMultiplier = normSpacing
            maxLineChars = normChars
            relayoutCurrent()
        }
    }

    private fun resolveReadingTypeface(text: String, bold: Boolean): Typeface {
        for (ch in text) {
            val code = ch.code
            if (code in 0x0600..0x06FF || code in 0x0750..0x077F || code in 0xFB50..0xFDFF) {
                return HoloTypefaceCache.resolveForText(text, bold)
            }
        }
        val base = when (readingFontFamily) {
            "serif" -> Typeface.SERIF
            "mono" -> Typeface.MONOSPACE
            else -> return HoloTypefaceCache.resolveForText(text, bold)
        }
        return if (bold) Typeface.create(base, Typeface.BOLD) else base
    }

    private fun lineHeightFactor(): Float = max(1.1f, lineSpacingMultiplier * 1.136f)

    fun setOnDemandImages(enabled: Boolean) {
        if (onDemandImages != enabled) {
            onDemandImages = enabled
            relayoutCurrent()
        }
    }

    fun setDataSaverCompression(enabled: Boolean) {
        if (dataSaverCompression != enabled) {
            dataSaverCompression = enabled
            bitmapCache.evictAll()
            requestedImages.clear()
            relayoutCurrent()
        }
    }

    fun clearBitmapCache() {
        bitmapCache.evictAll(recycle = false)
        requestedImages.clear()
        invalidate()
    }

    fun releaseForDestroy() {
        removeCallbacks(longPressRunnable)
        velocityTracker?.recycle()
        velocityTracker = null
        listener = null
        currentDoc = null
        items.clear()
        hitLinks.clear()
        hitInputs.clear()
        hitImages.clear()
        hintTargets.clear()
        findMatchIndices.clear()
        bitmapCache.evictAll(recycle = true)
        requestedImages.clear()
    }

    fun isLinkHintsActive(): Boolean = hintTargets.isNotEmpty()

    fun clearLinkHints() {
        if (hintTargets.isNotEmpty() || typedHintPrefix.isNotEmpty()) {
            hintTargets.clear()
            typedHintPrefix = ""
            invalidate()
        }
    }

    fun activateLinkHints(): Int {
        hintTargets.clear()
        typedHintPrefix = ""
        val viewTop = scrollY
        val viewBottom = scrollY + max(height, resources.displayMetrics.heightPixels)

        val candidates = ArrayList<Triple<Rect, String?, DrawItem.InputBoxItem?>>()
        val seenUrls = HashSet<String>()
        for ((r, url) in hitLinks) {
            if (r.bottom >= viewTop && r.top <= viewBottom && seenUrls.add("${r.top}:$url")) {
                candidates.add(Triple(r, url, null))
            }
        }
        for ((r, inp) in hitInputs) {
            if (r.bottom >= viewTop && r.top <= viewBottom) {
                candidates.add(Triple(r, null, inp))
            }
        }
        if (candidates.isEmpty()) {
            invalidate()
            return 0
        }

        val alphabet = "ASDFJKLGHQWERTYUIOPZXCVBNM"
        val useTwoChars = candidates.size > alphabet.length
        for (i in candidates.indices) {
            val label = if (!useTwoChars) {
                alphabet[i].toString()
            } else {
                val first = alphabet[i / alphabet.length]
                val second = alphabet[i % alphabet.length]
                "$first$second"
            }
            val (r, url, inp) = candidates[i]
            hintTargets.add(HintTarget(label, r, url, inp))
        }
        invalidate()
        return hintTargets.size
    }

    fun handleHintChar(rawChar: Char): HintKeyResult {
        if (hintTargets.isEmpty()) return HintKeyResult.Dismissed
        val ch = rawChar.uppercaseChar()
        if (ch !in 'A'..'Z') {
            clearLinkHints()
            return HintKeyResult.Dismissed
        }
        typedHintPrefix += ch
        val matching = hintTargets.filter { it.label.startsWith(typedHintPrefix) }
        if (matching.isEmpty()) {
            clearLinkHints()
            return HintKeyResult.Dismissed
        }
        if (matching.size == 1 && matching[0].label == typedHintPrefix) {
            val target = matching[0]
            clearLinkHints()
            return if (target.inputBox != null) {
                HintKeyResult.TriggeredInput(target.inputBox)
            } else {
                HintKeyResult.TriggeredLink(target.linkUrl ?: "")
            }
        }
        val exact = matching.firstOrNull { it.label == typedHintPrefix }
        if (exact != null && matching.size == 1) {
            clearLinkHints()
            return if (exact.inputBox != null) {
                HintKeyResult.TriggeredInput(exact.inputBox)
            } else {
                HintKeyResult.TriggeredLink(exact.linkUrl ?: "")
            }
        }
        invalidate()
        return HintKeyResult.Prefix(matching.size)
    }

    fun popHintChar(): Boolean {
        if (hintTargets.isEmpty()) return false
        if (typedHintPrefix.isEmpty()) {
            clearLinkHints()
            return true
        }
        typedHintPrefix = typedHintPrefix.dropLast(1)
        invalidate()
        return true
    }

    fun smoothScrollBy(dy: Int) {
        if (!scroller.isFinished) scroller.abortAnimation()
        val maxY = max(0, contentHeightPx - height)
        val clampedTarget = max(0, min(maxY, scrollY + dy))
        val delta = clampedTarget - scrollY
        if (delta != 0) {
            if (ecoHighContrastMode) {
                scrollTo(0, clampedTarget)
                listener?.onScrollChanged(0, clampedTarget)
                invalidate()
            } else {
                scroller.startScroll(0, scrollY, 0, delta, 180)
                invalidate()
            }
        }
    }

    fun scrollToTop() {
        if (!scroller.isFinished) scroller.abortAnimation()
        if (ecoHighContrastMode) {
            scrollTo(0, 0)
            listener?.onScrollChanged(0, 0)
            invalidate()
        } else {
            scroller.startScroll(0, scrollY, 0, -scrollY, 200)
            invalidate()
        }
    }

    fun scrollToBottom() {
        if (!scroller.isFinished) scroller.abortAnimation()
        val maxY = max(0, contentHeightPx - height)
        val delta = maxY - scrollY
        if (delta != 0) {
            if (ecoHighContrastMode) {
                scrollTo(0, maxY)
                listener?.onScrollChanged(0, maxY)
                invalidate()
            } else {
                scroller.startScroll(0, scrollY, 0, delta, 200)
                invalidate()
            }
        }
    }

    fun snapshotImageBitmaps(): Map<String, Bitmap> {
        val out = LinkedHashMap<String, Bitmap>()
        for (item in items) {
            if (item is DrawItem.ImageBoxItem) {
                if (item.imageUrl.startsWith("data:", ignoreCase = true)) continue
                if (out.containsKey(item.imageUrl)) continue
                val bmp = bitmapCache.get(item.imageUrl) ?: continue
                if (!bmp.isRecycled) {
                    out[item.imageUrl] = bmp
                }
            }
        }
        return out
    }

    fun putDecodedImage(url: String, bytes: ByteArray, preferRgb565: Boolean) {
        try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return
            val baseMaxW = max(240, width - (24 * density).toInt())
            val maxW = if (dataSaverCompression) max(140, baseMaxW / 2) else baseMaxW
            val maxH = max(720, resources.displayMetrics.heightPixels * 2)
            var sample = if (dataSaverCompression) 2 else 1
            while (boundsOpts.outWidth / sample > maxW || boundsOpts.outHeight / sample > maxH) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = if (preferRgb565 || dataSaverCompression) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
            }
            val bmp = try {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
            } catch (_: OutOfMemoryError) {
                bitmapCache.evictAll(recycle = false)
                decodeOpts.inSampleSize = sample * 2
                decodeOpts.inPreferredConfig = Bitmap.Config.RGB_565
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
            }
            if (bmp != null) {
                bitmapCache.put(url, bmp)
                postInvalidate()
            }
        } catch (_: Throwable) {
            // Ignore malformed image streams or low-memory conditions safely
        }
    }

    fun renderDocument(doc: HtmlParser.ParsedDocument, pageUrl: String, restoreScrollY: Int = 0) {
        currentDoc = doc
        baseUrl = pageUrl
        requestedImages.clear()
        relayout(doc, width)
        val maxScroll = max(0, contentHeightPx - height)
        scrollTo(0, min(maxScroll, max(0, restoreScrollY)))
        invalidate()
    }

    private fun relayoutCurrent() {
        currentDoc?.let {
            relayout(it, width)
            val maxScroll = max(0, contentHeightPx - height)
            if (scrollY > maxScroll) scrollTo(0, maxScroll)
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw && w > 0) {
            currentDoc?.let {
                relayout(it, w)
                val maxScroll = max(0, contentHeightPx - h)
                if (scrollY > maxScroll) scrollTo(0, maxScroll)
                invalidate()
            }
        }
    }

    private fun relayout(doc: HtmlParser.ParsedDocument, viewWidth: Int) {
        items.clear()
        hitLinks.clear()
        hitInputs.clear()
        hitImages.clear()
        findMatchIndices.clear()
        currentFindMatchPos = -1
        selectionHighlightRect = null
        selectedWord = ""
        selectedLineText = ""
        val w = if (viewWidth > 0) viewWidth else resources.displayMetrics.widthPixels
        val basePad = (14f * density).toInt()
        val pad = if (maxLineChars > 0) {
            val avail = max(120f, (w - basePad * 2).toFloat())
            val idealW = max(160f, min(avail, maxLineChars * 14.5f * scaledDensity * textZoomFactor * 0.56f))
            max(basePad, ((w - idealW) / 2f).toInt())
        } else {
            basePad
        }
        val maxTextWidth = max(120f, (w - pad * 2).toFloat())
        var cursorY = basePad

        if (readerMode) {
            val titleColor = when {
                ecoHighContrastMode -> 0xFF33B5E5.toInt()
                darkTheme -> 0xFF33B5E5.toInt()
                else -> 0xFF0099CC.toInt()
            }
            val bodyColor = when {
                ecoHighContrastMode -> 0xFFFFFFFF.toInt()
                darkTheme -> 0xFFEAEAEA.toInt()
                else -> 0xFF1F1F1F.toInt()
            }
            val title = doc.title.ifEmpty { baseUrl }
            cursorY = layoutBlockParagraph(
                text = title,
                xStart = pad.toFloat(),
                startY = cursorY,
                maxWidth = maxTextWidth,
                sizeSp = 21f,
                bold = true,
                color = titleColor,
                underline = false,
                linkUrl = null
            )
            cursorY += (4 * density).toInt()
            items.add(
                DrawItem.RectItem(
                    top = cursorY,
                    bottom = cursorY + max(2, (2 * density).toInt()),
                    left = pad,
                    right = w - pad,
                    color = 0xFF33B5E5.toInt()
                )
            )
            cursorY += (12f * density).toInt()
            val readable = HtmlParser().extractReadableText(doc.root)
            if (readable.isBlank()) {
                appendJsFallbackCard(doc, pad, w, maxTextWidth, cursorY).also { cursorY = it }
            } else {
                for (para in readable.split('\n')) {
                    val p = para.trim()
                    if (p.isEmpty()) continue
                    cursorY = layoutBlockParagraph(
                        text = p,
                        xStart = pad.toFloat(),
                        startY = cursorY,
                        maxWidth = maxTextWidth,
                        sizeSp = 15.5f,
                        bold = false,
                        color = bodyColor,
                        underline = false,
                        linkUrl = null
                    )
                    cursorY += (8f * density).toInt()
                }
            }
            contentHeightPx = cursorY + pad * 2
            return
        }

        val css = CssEngine(doc.stylesCss)
        var inlineX = pad.toFloat()
        var activeLineLeft = pad.toFloat()
        var currentLineHeight = 0

        fun endLine() {
            if (currentLineHeight > 0) {
                cursorY += currentLineHeight
                currentLineHeight = 0
            }
            inlineX = activeLineLeft
        }

        fun layoutInlineText(
            text: String,
            leftBound: Float,
            rightBound: Float,
            sizeSp: Float,
            bold: Boolean,
            color: Int,
            underline: Boolean,
            linkUrl: String?
        ) {
            activeLineLeft = leftBound
            if (inlineX < leftBound) inlineX = leftBound
            val textSizePx = sizeSp * scaledDensity * textZoomFactor
            val typeface = resolveReadingTypeface(text, bold)
            textPaint.textSize = textSizePx
            textPaint.typeface = typeface

            val lineHeight = (textSizePx * lineHeightFactor()).toInt().coerceAtLeast(18)
            val spaceW = max(textPaint.measureText(" "), textSizePx * 0.28f)
            var idx = 0
            while (idx < text.length) {
                while (idx < text.length && text[idx].isWhitespace()) idx++
                if (idx >= text.length) break

                var avail = rightBound - inlineX
                if (avail < textSizePx * 2f && inlineX > leftBound) {
                    endLine()
                    avail = rightBound - leftBound
                }
                val maxLineW = max(60f, rightBound - leftBound)
                var count = textPaint.breakText(text, idx, text.length, true, max(40f, avail), null)
                if (count <= 0) {
                    if (inlineX > leftBound) {
                        endLine()
                        continue
                    }
                    count = if (idx + 1 < text.length && Character.isHighSurrogate(text[idx]) && Character.isLowSurrogate(text[idx + 1])) 2 else 1
                }
                if (idx + count < text.length && !text[idx + count].isWhitespace()) {
                    val lastSpace = text.lastIndexOf(' ', idx + count - 1)
                    if (lastSpace > idx) {
                        count = lastSpace - idx + 1
                    } else if (inlineX > leftBound) {
                        // Move whole word onto next line so it doesn't break mid-word
                        endLine()
                        avail = maxLineW
                        count = textPaint.breakText(text, idx, text.length, true, avail, null)
                        if (count <= 0) {
                            count = if (idx + 1 < text.length && Character.isHighSurrogate(text[idx]) && Character.isLowSurrogate(text[idx + 1])) 2 else 1
                        }
                        if (idx + count < text.length && !text[idx + count].isWhitespace()) {
                            val sp = text.lastIndexOf(' ', idx + count - 1)
                            if (sp > idx) count = sp - idx + 1
                        }
                    }
                }
                val chunk = text.substring(idx, idx + count).trim()
                if (chunk.isNotEmpty()) {
                    val lineW = textPaint.measureText(chunk)
                    val baseline = cursorY + (textSizePx * 0.85f).toInt()
                    val item = DrawItem.TextRunItem(
                        top = cursorY,
                        bottom = cursorY + lineHeight,
                        x = inlineX,
                        baselineY = baseline.toFloat(),
                        text = chunk,
                        color = color,
                        textSizePx = textSizePx,
                        typeface = typeface,
                        underline = underline,
                        linkUrl = linkUrl
                    )
                    items.add(item)
                    if (linkUrl != null) {
                        hitLinks.add(
                            Rect(
                                inlineX.toInt() - 4,
                                cursorY - 2,
                                (inlineX + lineW).toInt() + 12,
                                cursorY + lineHeight + 6
                            ) to linkUrl
                        )
                    }
                    currentLineHeight = max(currentLineHeight, lineHeight + (4f * density).toInt())
                    idx += count
                    if (idx < text.length) {
                        endLine()
                    } else {
                        inlineX += lineW + spaceW
                    }
                } else {
                    idx += count
                }
            }
        }

        val ancestorStack = ArrayList<HtmlParser.ElementNode>(32)

        fun walkElement(
            el: HtmlParser.ElementNode,
            inheritedColor: Int,
            inheritedSizeSp: Float,
            inheritedBold: Boolean,
            activeLink: String?,
            activeFormAction: String?,
            indentPx: Int,
            depth: Int
        ) {
            if (depth >= MAX_RENDER_DEPTH || items.size >= 120_000) return
            val style = css.compute(el, darkTheme, ancestorStack)
            if (style.displayNone) return

            val effColor = style.textColor ?: inheritedColor
            val effSize = style.fontSizeSp ?: inheritedSizeSp
            val effBold = style.bold || inheritedBold
            val nextLink = if (el.tag == "a" && !el.attrs["href"].isNullOrEmpty()) {
                resolveUrl(baseUrl, el.attrs["href"]!!)
            } else {
                activeLink
            }
            val nextFormAction = if (el.tag == "form") {
                resolveUrl(baseUrl, el.attrs["action"] ?: baseUrl)
            } else {
                activeFormAction
            }

            if (el.tag == "hr") {
                endLine()
                cursorY += (8 * density).toInt()
                items.add(
                    DrawItem.RectItem(
                        top = cursorY,
                        bottom = cursorY + max(1, density.toInt()),
                        left = pad,
                        right = w - pad,
                        color = if (darkTheme) 0xFF333333.toInt() else 0xFFCCCCCC.toInt()
                    )
                )
                cursorY += (10 * density).toInt()
                return
            }

            if (el.tag == "br") {
                if (currentLineHeight > 0) {
                    endLine()
                } else {
                    cursorY += (14 * density).toInt()
                }
                return
            }

            if (el.tag == "img") {
                val src = el.attrs["src"]
                if (!src.isNullOrEmpty()) {
                    endLine()
                    val resolved = resolveUrl(baseUrl, src)
                    val wHint = el.attrs["width"]?.trim() ?: ""
                    val hHint = el.attrs["height"]?.trim() ?: ""
                    val imgH = if (onDemandImages && bitmapCache.get(resolved) == null) (64 * density).toInt() else (160 * density).toInt()
                    val imgTop = cursorY + (4 * density).toInt()
                    val imgBottom = imgTop + imgH
                    val imgBox = DrawItem.ImageBoxItem(
                        top = imgTop,
                        bottom = imgBottom,
                        left = pad + indentPx,
                        right = w - pad,
                        imageUrl = resolved,
                        altText = el.attrs["alt"] ?: "",
                        widthHint = wHint,
                        heightHint = hHint
                    )
                    items.add(imgBox)
                    hitImages.add(Rect(imgBox.left, imgBox.top, imgBox.right, imgBox.bottom) to imgBox)
                    if (!onDemandImages && bitmapCache.get(resolved) == null && requestedImages.add(resolved)) {
                        if (resolved.startsWith("data:image/", ignoreCase = true)) {
                            decodeInlineDataImage(resolved)
                        } else {
                            listener?.onImageNeeded(resolved)
                        }
                    }
                    cursorY = imgBottom + (8 * density).toInt()
                }
                return
            }

            if (el.tag == "input") {
                val type = (el.attrs["type"] ?: "text").lowercase()
                if (type == "hidden") return
                endLine()
                if (type == "submit" || type == "button") {
                    val label = el.attrs["value"]?.ifBlank { "Submit" } ?: "Submit"
                    val btnTop = cursorY + (4 * density).toInt()
                    val btnH = (40 * density).toInt()
                    val btnRight = min(w - pad, pad + indentPx + (180 * density).toInt())
                    val btn = DrawItem.ButtonBoxItem(
                        top = btnTop,
                        bottom = btnTop + btnH,
                        left = pad + indentPx,
                        right = btnRight,
                        label = label,
                        targetUrl = nextFormAction ?: baseUrl
                    )
                    items.add(btn)
                    hitLinks.add(Rect(btn.left, btn.top, btn.right, btn.bottom) to btn.targetUrl)
                    cursorY = btn.bottom + (8 * density).toInt()
                } else {
                    val boxTop = cursorY + (6 * density).toInt()
                    val boxH = (44 * density).toInt()
                    val box = DrawItem.InputBoxItem(
                        top = boxTop,
                        bottom = boxTop + boxH,
                        left = pad + indentPx,
                        right = w - pad,
                        placeholder = el.attrs["placeholder"] ?: el.attrs["value"] ?: el.attrs["name"] ?: "Search / Input…",
                        actionUrl = nextFormAction ?: baseUrl,
                        fieldName = el.attrs["name"] ?: "q"
                    )
                    items.add(box)
                    hitInputs.add(Rect(box.left, box.top, box.right, box.bottom) to box)
                    cursorY = box.bottom + (8 * density).toInt()
                }
                return
            }

            if (el.tag == "button") {
                endLine()
                val label = collectInnerText(el).ifBlank { "Action" }
                val btnTop = cursorY + (4 * density).toInt()
                val btnH = (40 * density).toInt()
                val target = nextLink ?: nextFormAction ?: baseUrl
                val btn = DrawItem.ButtonBoxItem(
                    top = btnTop,
                    bottom = btnTop + btnH,
                    left = pad + indentPx,
                    right = min(w - pad, pad + indentPx + (200 * density).toInt()),
                    label = label,
                    targetUrl = target
                )
                items.add(btn)
                hitLinks.add(Rect(btn.left, btn.top, btn.right, btn.bottom) to btn.targetUrl)
                cursorY = btn.bottom + (8 * density).toInt()
                return
            }

            val isBlock = style.displayBlock
            if (isBlock) {
                endLine()
                cursorY += (style.marginTopDp * density).toInt()
            }

            val blockStartY = cursorY
            val padPx = if (isBlock) (style.paddingDp * density).toInt() else 0
            val maxIndent = (w * 0.40f).toInt()
            val rawIndent = indentPx + if ((el.tag == "li" && isBlock) || el.tag == "blockquote") (14 * density).toInt() else 0
            val childIndent = min(maxIndent, rawIndent)
            val leftBound = (pad + childIndent + padPx).toFloat()
            val rightBound = max(leftBound + 80f, (w - pad - padPx).toFloat())

            val bgInsertIdx = items.size
            val hasBlockBgPlaceholder = style.backgroundColor != null && isBlock && el.tag != "html" && el.tag != "body"
            if (hasBlockBgPlaceholder) {
                // Insert placeholder behind children
                items.add(
                    DrawItem.RectItem(
                        top = blockStartY,
                        bottom = blockStartY,
                        left = pad + indentPx,
                        right = w - pad,
                        color = (style.backgroundColor!! and 0x00FFFFFF) or 0x26000000
                    )
                )
            }

            if (el.tag == "li") {
                if (isBlock) {
                    activeLineLeft = leftBound
                    inlineX = (pad + indentPx).toFloat()
                    layoutInlineText(
                        text = "▪",
                        leftBound = (pad + indentPx).toFloat(),
                        rightBound = rightBound,
                        sizeSp = effSize,
                        bold = true,
                        color = 0xFF33B5E5.toInt(),
                        underline = false,
                        linkUrl = null
                    )
                    if (inlineX < leftBound) inlineX = leftBound
                    activeLineLeft = leftBound
                } else if (inlineX > leftBound + (4f * density)) {
                    layoutInlineText(
                        text = "·",
                        leftBound = leftBound,
                        rightBound = rightBound,
                        sizeSp = effSize,
                        bold = false,
                        color = effColor,
                        underline = false,
                        linkUrl = null
                    )
                }
            }

            ancestorStack.add(el)
            try {
                for (child in el.children) {
                    when (child) {
                        is HtmlParser.TextNode -> {
                            val txt = child.text.trim()
                            if (txt.isNotEmpty()) {
                                val titleAccent = when {
                                    ecoHighContrastMode && el.tag == "h1" -> 0xFF33B5E5.toInt()
                                    ecoHighContrastMode -> 0xFFFFFFFF.toInt()
                                    el.tag == "h1" && baseUrl.startsWith("holoweb://") -> 0xFF33B5E5.toInt()
                                    else -> effColor
                                }
                                val linkClr = when {
                                    ecoHighContrastMode -> 0xFF33B5E5.toInt()
                                    darkTheme -> 0xFF33B5E5.toInt()
                                    else -> 0xFF0077AA.toInt()
                                }
                                layoutInlineText(
                                    text = txt,
                                    leftBound = leftBound,
                                    rightBound = rightBound,
                                    sizeSp = effSize,
                                    bold = effBold,
                                    color = if (nextLink != null) linkClr else titleAccent,
                                    underline = nextLink != null,
                                    linkUrl = nextLink
                                )
                            }
                        }
                        is HtmlParser.ElementNode -> {
                            walkElement(child, effColor, effSize, effBold, nextLink, nextFormAction, childIndent, depth + 1)
                        }
                    }
                }
            } finally {
                ancestorStack.removeAt(ancestorStack.size - 1)
            }

            if (isBlock) {
                endLine()
                if (hasBlockBgPlaceholder && bgInsertIdx in 0 until items.size) {
                    if (cursorY > blockStartY) {
                        items[bgInsertIdx] = DrawItem.RectItem(
                            top = blockStartY,
                            bottom = cursorY + padPx,
                            left = pad + indentPx,
                            right = w - pad,
                            color = (style.backgroundColor!! and 0x00FFFFFF) or 0x26000000
                        )
                    } else {
                        items.removeAt(bgInsertIdx)
                    }
                }
                if (el.tag == "h1" && baseUrl.startsWith("holoweb://") && cursorY > blockStartY) {
                    cursorY += (3 * density).toInt()
                    items.add(
                        DrawItem.RectItem(
                            top = cursorY,
                            bottom = cursorY + max(2, (2 * density).toInt()),
                            left = pad,
                            right = w - pad,
                            color = 0xFF33B5E5.toInt()
                        )
                    )
                    cursorY += (4 * density).toInt()
                } else if (el.tag == "blockquote" && cursorY > blockStartY) {
                    items.add(
                        DrawItem.RectItem(
                            top = blockStartY,
                            bottom = cursorY,
                            left = pad + indentPx,
                            right = pad + indentPx + max(3, (3 * density).toInt()),
                            color = 0xFF33B5E5.toInt()
                        )
                    )
                }
                cursorY += (style.marginBottomDp * density).toInt()
            }
        }

        val defaultTextColor = when {
            ecoHighContrastMode -> 0xFFFFFFFF.toInt()
            darkTheme -> 0xFFF3F3F3.toInt()
            else -> 0xFF222222.toInt()
        }
        walkElement(doc.root, defaultTextColor, 14.5f, false, null, null, 0, 0)
        endLine()

        val renderedChars = items.filterIsInstance<DrawItem.TextRunItem>().sumOf { it.text.length }
        val hasInteractive = items.any { it is DrawItem.InputBoxItem || it is DrawItem.ImageBoxItem }
        val isEnableJsChallenge = baseUrl.contains("/httpservice/retry/enablejs", ignoreCase = true) ||
            (doc.metaRefreshUrl?.contains("enablejs", ignoreCase = true) == true)

        if ((renderedChars == 0 && !hasInteractive) || isEnableJsChallenge || (renderedChars < 90 && doc.scripts.size >= 3 && !baseUrl.startsWith("holoweb://"))) {
            if (renderedChars == 0 && doc.plainText.isNotBlank() && !isEnableJsChallenge) {
                for (line in doc.plainText.split('\n')) {
                    val t = line.trim()
                    if (t.isNotEmpty()) {
                        cursorY = layoutBlockParagraph(
                            text = t,
                            xStart = pad.toFloat(),
                            startY = cursorY,
                            maxWidth = maxTextWidth,
                            sizeSp = 14.5f,
                            bold = false,
                            color = defaultTextColor,
                            underline = false,
                            linkUrl = null
                        )
                        cursorY += (6 * density).toInt()
                    }
                }
            }
            if (isEnableJsChallenge || items.count { it is DrawItem.TextRunItem } < 4) {
                cursorY = appendJsFallbackCard(doc, pad, w, maxTextWidth, cursorY + (8 * density).toInt())
            }
        }

        contentHeightPx = cursorY + pad * 2
    }

    private fun appendJsFallbackCard(
        doc: HtmlParser.ParsedDocument,
        pad: Int,
        w: Int,
        maxTextWidth: Float,
        startY: Int
    ): Int {
        var y = startY
        val cardTop = y
        val cardColor = when {
            ecoHighContrastMode -> 0xFF000000.toInt()
            darkTheme -> 0xFF1A1A1A.toInt()
            else -> 0xFFE6E6E6.toInt()
        }
        val textColor = when {
            ecoHighContrastMode -> 0xFFFFFFFF.toInt()
            darkTheme -> 0xFFF3F3F3.toInt()
            else -> 0xFF222222.toInt()
        }
        val subColor = when {
            ecoHighContrastMode -> 0xFFFFFFFF.toInt()
            darkTheme -> 0xFFAAAAAA.toInt()
            else -> 0xFF555555.toInt()
        }
        val linkColor = if (ecoHighContrastMode || darkTheme) 0xFF33B5E5.toInt() else 0xFF0077AA.toInt()
        val innerPad = (12 * density).toInt()
        val xStart = (pad + innerPad).toFloat()
        val innerW = max(100f, maxTextWidth - innerPad * 2)

        val bgIdx = items.size
        items.add(DrawItem.RectItem(cardTop, cardTop + 10, pad, w - pad, cardColor))
        y += innerPad

        val title = doc.title.ifBlank { baseUrl }
        y = layoutBlockParagraph(title, xStart, y, innerW, 17f, true, linkColor, false, null)
        y += (4 * density).toInt()
        y = layoutBlockParagraph(
            "This page returned little or no static HTML content (usually requires full browser JavaScript).",
            xStart, y, innerW, 13.5f, false, subColor, false, null
        )
        y += (10 * density).toInt()

        val q = extractQueryParam(baseUrl, "q")
        if (baseUrl.contains("google.", ignoreCase = true) && !q.isNullOrBlank()) {
            val ddgUrl = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(q, "UTF-8")
            y = layoutBlockParagraph(
                "→ Search \"$q\" on DuckDuckGo HTML",
                xStart, y, innerW, 15f, true, linkColor, true, ddgUrl
            )
            y += (8 * density).toInt()
        } else if (baseUrl.contains("google.", ignoreCase = true)) {
            y = layoutBlockParagraph(
                "→ Open DuckDuckGo HTML Search",
                xStart, y, innerW, 15f, true, linkColor, true, "https://html.duckduckgo.com/html/"
            )
            y += (8 * density).toInt()
        }

        if (!doc.metaRefreshUrl.isNullOrBlank()) {
            y = layoutBlockParagraph(
                "→ Follow redirect link",
                xStart, y, innerW, 14f, false, linkColor, true, doc.metaRefreshUrl
            )
            y += (6 * density).toInt()
        }

        y = layoutBlockParagraph(
            "→ Back to HoloWeb Home",
            xStart, y, innerW, 14f, false, textColor, true, "holoweb://home"
        )
        y += innerPad

        items[bgIdx] = DrawItem.RectItem(cardTop, y, pad, w - pad, cardColor)
        items.add(
            DrawItem.RectItem(
                top = y - max(2, (2 * density).toInt()),
                bottom = y,
                left = pad,
                right = w - pad,
                color = 0xFF33B5E5.toInt()
            )
        )
        return y + (10 * density).toInt()
    }

    private fun extractQueryParam(url: String, key: String): String? {
        return try {
            val query = URI(url).rawQuery ?: return null
            for (pair in query.split('&')) {
                val kv = pair.split('=', limit = 2)
                if (kv.size == 2 && kv[0] == key) {
                    return URLDecoder.decode(kv[1], "UTF-8")
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun collectInnerText(el: HtmlParser.ElementNode): String {
        val sb = StringBuilder()
        val stack = ArrayList<HtmlParser.DomNode>(16)
        for (i in el.children.size - 1 downTo 0) stack.add(el.children[i])
        while (stack.isNotEmpty()) {
            when (val n = stack.removeAt(stack.size - 1)) {
                is HtmlParser.TextNode -> sb.append(n.text).append(' ')
                is HtmlParser.ElementNode -> {
                    for (i in n.children.size - 1 downTo 0) stack.add(n.children[i])
                }
            }
        }
        return sb.toString().trim()
    }

    private fun layoutBlockParagraph(
        text: String,
        xStart: Float,
        startY: Int,
        maxWidth: Float,
        sizeSp: Float,
        bold: Boolean,
        color: Int,
        underline: Boolean,
        linkUrl: String?
    ): Int {
        val textSizePx = sizeSp * scaledDensity * textZoomFactor
        val typeface = resolveReadingTypeface(text, bold)
        textPaint.textSize = textSizePx
        textPaint.typeface = typeface

        val safeMaxWidth = max(40f, maxWidth)
        val lineHeight = (textSizePx * lineHeightFactor()).toInt().coerceAtLeast(18) + (4f * density).toInt()
        var y = startY
        var idx = 0
        while (idx < text.length) {
            var count = textPaint.breakText(text, idx, text.length, true, safeMaxWidth, null)
            if (count <= 0) {
                count = if (idx + 1 < text.length && Character.isHighSurrogate(text[idx]) && Character.isLowSurrogate(text[idx + 1])) 2 else 1
            }
            if (idx + count < text.length && !text[idx + count].isWhitespace()) {
                val lastSpace = text.lastIndexOf(' ', idx + count - 1)
                if (lastSpace > idx) {
                    count = lastSpace - idx + 1
                }
            }
            val line = text.substring(idx, idx + count).trimEnd()
            if (line.isNotEmpty()) {
                val baseline = (y + (textSizePx * 0.85f).toInt()).toFloat()
                val lineW = textPaint.measureText(line)
                val item = DrawItem.TextRunItem(
                    top = y,
                    bottom = y + lineHeight,
                    x = xStart,
                    baselineY = baseline,
                    text = line,
                    color = color,
                    textSizePx = textSizePx,
                    typeface = typeface,
                    underline = underline,
                    linkUrl = linkUrl
                )
                items.add(item)
                if (linkUrl != null) {
                    hitLinks.add(
                        Rect(xStart.toInt() - 4, y - 2, (xStart + lineW).toInt() + 14, y + lineHeight + 6) to linkUrl
                    )
                }
                y += lineHeight
            }
            idx += count
            while (idx < text.length && text[idx].isWhitespace()) idx++
        }
        return y
    }

    fun exportFullPageBitmap(
        maxHeightPx: Int = 12288,
        maxBytesBudget: Int = 16 * 1024 * 1024
    ): Bitmap? {
        val rt = Runtime.getRuntime()
        val approxAvailBytes = max(4L * 1024L * 1024L, rt.maxMemory() - (rt.totalMemory() - rt.freeMemory()))
        val effectiveBudget = min(maxBytesBudget.toLong(), max(2L * 1024L * 1024L, approxAvailBytes / 3L)).toInt()

        val pageW = max(240, if (width > 0) width else resources.displayMetrics.widthPixels)
        val pageH = max(if (height > 0) height else 400, contentHeightPx)
        var scale = 1f
        if (pageH > maxHeightPx) {
            scale = min(scale, maxHeightPx.toFloat() / pageH.toFloat())
        }
        val bytesPerPixel = if (approxAvailBytes < 64L * 1024L * 1024L) 2L else 4L
        val estimatedBytes = pageW.toLong() * pageH.toLong() * bytesPerPixel
        if (estimatedBytes > effectiveBudget) {
            val ratio = kotlin.math.sqrt(effectiveBudget.toDouble() / estimatedBytes.toDouble()).toFloat()
            scale = min(scale, ratio)
        }
        scale = scale.coerceIn(0.25f, 1f)
        val outW = max(1, (pageW * scale).toInt())
        val outH = max(1, (pageH * scale).toInt())
        val cfg = if (bytesPerPixel == 2L) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888

        val bmp = try {
            Bitmap.createBitmap(outW, outH, cfg)
        } catch (_: OutOfMemoryError) {
            bitmapCache.evictAll(recycle = false)
            try {
                Bitmap.createBitmap(max(1, outW / 2), max(1, outH / 2), Bitmap.Config.RGB_565)
            } catch (_: Throwable) {
                return null
            }
        }
        return try {
            val canvas = Canvas(bmp)
            val effScale = bmp.width.toFloat() / pageW.toFloat()
            canvas.save()
            if (abs(effScale - 1f) > 0.001f) {
                canvas.scale(effScale, effScale)
            }
            drawDocumentRange(canvas, 0, pageH, pageW, includeOverlays = false)
            canvas.restore()
            bmp
        } catch (_: Throwable) {
            try { bmp.recycle() } catch (_: Throwable) {}
            null
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val sy = scrollY
        drawDocumentRange(canvas, sy, sy + height, width, includeOverlays = true)
    }

    private fun drawDocumentRange(
        canvas: Canvas,
        viewTop: Int,
        viewBottom: Int,
        viewW: Int,
        includeOverlays: Boolean
    ) {
        bgPaint.color = when {
            ecoHighContrastMode -> 0xFF000000.toInt()
            darkTheme -> 0xFF111111.toInt()
            else -> 0xFFF3F3F3.toInt()
        }
        canvas.drawRect(0f, viewTop.toFloat(), viewW.toFloat(), viewBottom.toFloat(), bgPaint)

        for (i in 0 until items.size) {
            val item = items[i]
            if (item.bottom < viewTop || item.top > viewBottom) {
                continue
            }
            when (item) {
                is DrawItem.RectItem -> {
                    bgPaint.color = if (ecoHighContrastMode) 0xFF000000.toInt() else item.color
                    canvas.drawRect(
                        item.left.toFloat(),
                        item.top.toFloat(),
                        item.right.toFloat(),
                        item.bottom.toFloat(),
                        bgPaint
                    )
                    if (ecoHighContrastMode && (item.bottom - item.top) <= max(4, (4 * density).toInt())) {
                        bgPaint.color = 0xFF33B5E5.toInt()
                        canvas.drawRect(
                            item.left.toFloat(),
                            item.top.toFloat(),
                            item.right.toFloat(),
                            item.bottom.toFloat(),
                            bgPaint
                        )
                    }
                }
                is DrawItem.TextRunItem -> {
                    if (includeOverlays && matchesFind(item.text)) {
                        val isActive = currentFindMatchPos in 0 until findMatchIndices.size &&
                            findMatchIndices[currentFindMatchPos] == i
                        bgPaint.color = if (isActive) 0xAAFFBB33.toInt() else 0x5533B5E5
                        textPaint.textSize = item.textSizePx
                        textPaint.typeface = item.typeface
                        val runW = textPaint.measureText(item.text)
                        canvas.drawRect(item.x - 2f, item.top.toFloat(), item.x + runW + 2f, item.bottom.toFloat(), bgPaint)
                    }
                    textPaint.color = if (ecoHighContrastMode) {
                        if (item.linkUrl != null) 0xFF33B5E5.toInt() else 0xFFFFFFFF.toInt()
                    } else {
                        item.color
                    }
                    textPaint.textSize = item.textSizePx
                    textPaint.typeface = item.typeface
                    textPaint.isUnderlineText = item.underline
                    canvas.drawText(item.text, item.x, item.baselineY, textPaint)
                }
                is DrawItem.InputBoxItem -> {
                    bgPaint.color = when {
                        ecoHighContrastMode -> 0xFF000000.toInt()
                        darkTheme -> 0xFF1C1C1C.toInt()
                        else -> 0xFFFFFFFF.toInt()
                    }
                    canvas.drawRect(
                        item.left.toFloat(), item.top.toFloat(),
                        item.right.toFloat(), item.bottom.toFloat(), bgPaint
                    )
                    borderPaint.color = when {
                        ecoHighContrastMode -> 0xFF33B5E5.toInt()
                        darkTheme -> 0xFF3A3A3A.toInt()
                        else -> 0xFFCCCCCC.toInt()
                    }
                    canvas.drawRect(
                        item.left.toFloat(), item.top.toFloat(),
                        item.right.toFloat(), item.bottom.toFloat(), borderPaint
                    )
                    bgPaint.color = 0xFF33B5E5.toInt()
                    canvas.drawRect(
                        item.left.toFloat(), item.bottom - 2f * density,
                        item.right.toFloat(), item.bottom.toFloat(), bgPaint
                    )
                    textPaint.color = when {
                        ecoHighContrastMode -> 0xFFFFFFFF.toInt()
                        darkTheme -> 0xFF999999.toInt()
                        else -> 0xFF777777.toInt()
                    }
                    textPaint.textSize = 14f * scaledDensity
                    textPaint.typeface = HoloTypefaceCache.getUiTypeface("en")
                    textPaint.isUnderlineText = false
                    canvas.drawText(item.placeholder, item.left + 12f * density, item.bottom - 14f * density, textPaint)
                }
                is DrawItem.ButtonBoxItem -> {
                    bgPaint.color = if (ecoHighContrastMode) 0xFF000000.toInt() else 0xFF0099CC.toInt()
                    canvas.drawRect(
                        item.left.toFloat(), item.top.toFloat(),
                        item.right.toFloat(), item.bottom.toFloat(), bgPaint
                    )
                    if (ecoHighContrastMode) {
                        borderPaint.color = 0xFF33B5E5.toInt()
                        canvas.drawRect(
                            item.left.toFloat(), item.top.toFloat(),
                            item.right.toFloat(), item.bottom.toFloat(), borderPaint
                        )
                    } else {
                        bgPaint.color = 0xFF33B5E5.toInt()
                        canvas.drawRect(
                            item.left.toFloat(), item.top.toFloat(),
                            item.right.toFloat(), item.top + 2f * density, bgPaint
                        )
                    }
                    textPaint.color = 0xFFFFFFFF.toInt()
                    textPaint.textSize = 14f * scaledDensity
                    textPaint.typeface = HoloTypefaceCache.resolveForText(item.label, true)
                    textPaint.isUnderlineText = false
                    canvas.drawText(item.label, item.left + 12f * density, item.bottom - 13f * density, textPaint)
                }
                is DrawItem.ImageBoxItem -> {
                    val bmp = bitmapCache.get(item.imageUrl)
                    if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                        val boxW = max(1f, (item.right - item.left).toFloat())
                        val boxH = max(1f, (item.bottom - item.top).toFloat())
                        val scale = min(boxW / bmp.width.toFloat(), boxH / bmp.height.toFloat())
                        val drawW = bmp.width * scale
                        val drawH = bmp.height * scale
                        val dstLeft = item.left + (boxW - drawW) / 2f
                        val dstTop = item.top + (boxH - drawH) / 2f
                        val dst = RectF(dstLeft, dstTop, dstLeft + drawW, dstTop + drawH)
                        canvas.drawBitmap(bmp, null, dst, bitmapPaint)
                    } else {
                        bgPaint.color = when {
                            ecoHighContrastMode -> 0xFF000000.toInt()
                            darkTheme -> 0xFF1B1B1B.toInt()
                            else -> 0xFFE2E2E2.toInt()
                        }
                        canvas.drawRect(
                            item.left.toFloat(), item.top.toFloat(),
                            item.right.toFloat(), item.bottom.toFloat(), bgPaint
                        )
                        borderPaint.color = when {
                            ecoHighContrastMode -> 0xFF33B5E5.toInt()
                            darkTheme -> 0xFF333333.toInt()
                            else -> 0xFFCCCCCC.toInt()
                        }
                        canvas.drawRect(
                            item.left.toFloat(), item.top.toFloat(),
                            item.right.toFloat(), item.bottom.toFloat(), borderPaint
                        )
                        textPaint.color = when {
                            ecoHighContrastMode -> 0xFF33B5E5.toInt()
                            onDemandImages -> 0xFF33B5E5.toInt()
                            else -> 0xFF888888.toInt()
                        }
                        textPaint.textSize = 12f * scaledDensity
                        textPaint.isUnderlineText = false
                        val dimLabel = if (item.widthHint.isNotEmpty() || item.heightHint.isNotEmpty()) {
                            " (${item.widthHint.ifEmpty { "?" }}x${item.heightHint.ifEmpty { "?" }})"
                        } else ""
                        val prefix = if (onDemandImages) "[Tap to load" else "[Image"
                        val altPart = if (item.altText.isNotEmpty()) ": ${item.altText.take(36)}" else ""
                        val label = "$prefix$dimLabel$altPart]"
                        canvas.drawText(label, item.left + 8f * density, (item.top + item.bottom) / 2f + 4f * density, textPaint)
                    }
                }
            }
        }

        if (!includeOverlays) return

        selectionHighlightRect?.let { r ->
            canvas.drawRect(r, selectionHighlightPaint)
            borderPaint.color = 0xFF33B5E5.toInt()
            canvas.drawRect(r, borderPaint)
        }

        tapHighlightRect?.let { r ->
            canvas.drawRect(r, tapHighlightPaint)
        }

        if (hintTargets.isNotEmpty()) {
            hintTextPaint.textSize = max(11f, 11f * density)
            val padH = 4f * density
            val padV = 2f * density
            for (h in hintTargets) {
                if (typedHintPrefix.isNotEmpty() && !h.label.startsWith(typedHintPrefix)) continue
                val tw = hintTextPaint.measureText(h.label)
                val boxLeft = max(2f, h.rect.left.toFloat())
                val boxTop = max(viewTop.toFloat() + 2f, h.rect.top.toFloat())
                val boxRight = boxLeft + tw + padH * 2f
                val boxBottom = boxTop + hintTextPaint.textSize + padV * 2f
                val badge = RectF(boxLeft, boxTop, boxRight, boxBottom)
                canvas.drawRect(badge, hintBgPaint)
                canvas.drawRect(badge, hintBorderPaint)
                canvas.drawText(h.label, boxLeft + padH, boxBottom - padV - 1f * density, hintTextPaint)
            }
        }

        if (contentHeightPx > height && height > 0) {
            val viewH = height.toFloat()
            val maxScroll = (contentHeightPx - height).toFloat()
            val thumbH = max(24f * density, viewH * (viewH / contentHeightPx.toFloat()))
            val trackRange = max(0f, viewH - thumbH)
            val thumbTop = viewTop + (scrollY / max(1f, maxScroll)) * trackRange
            bgPaint.color = 0x8833B5E5.toInt()
            canvas.drawRect(
                viewW - 3.5f * density,
                thumbTop,
                viewW - 0.5f * density,
                thumbTop + thumbH,
                bgPaint
            )
        }

        if (paginatedMode && height > 0) {
            val label = getPageIndicator()
            textPaint.textSize = 11f * scaledDensity
            textPaint.typeface = Typeface.DEFAULT_BOLD
            textPaint.isUnderlineText = false
            val tw = textPaint.measureText(label)
            val padH = 8f * density
            val padV = 4f * density
            val pillW = tw + padH * 2f
            val pillH = textPaint.textSize + padV * 2f
            val left = viewW - pillW - 10f * density
            val top = viewBottom - pillH - 10f * density
            bgPaint.color = when {
                ecoHighContrastMode -> 0xFF000000.toInt()
                darkTheme -> 0xCC1E1E1E.toInt()
                else -> 0xCCE8E8E8.toInt()
            }
            canvas.drawRect(left, top, left + pillW, top + pillH, bgPaint)
            borderPaint.color = 0xFF33B5E5.toInt()
            canvas.drawRect(left, top, left + pillW, top + pillH, borderPaint)
            textPaint.color = if (ecoHighContrastMode || darkTheme) 0xFF33B5E5.toInt() else 0xFF0077AA.toInt()
            canvas.drawText(label, left + padH, top + pillH - padV - 1.5f * density, textPaint)
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
        velocityTracker?.addMovement(ev)

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!scroller.isFinished) scroller.abortAnimation()
                downX = ev.x
                downY = ev.y
                lastTouchY = ev.y
                isDragging = false
                hasLongPressed = false
                removeCallbacks(longPressRunnable)
                postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = lastTouchY - ev.y
                if (!isDragging && (abs(ev.y - downY) > touchSlop || abs(ev.x - downX) > touchSlop)) {
                    isDragging = true
                    removeCallbacks(longPressRunnable)
                }
                if (isDragging) {
                    val maxScroll = max(0, contentHeightPx - height)
                    val nextY = max(0, min(maxScroll, scrollY + dy.toInt()))
                    scrollTo(0, nextY)
                    listener?.onScrollChanged(0, nextY)
                }
                lastTouchY = ev.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                if (!isDragging && !hasLongPressed) {
                    handleTap(ev.x.toInt(), ev.y.toInt() + scrollY)
                } else if (isDragging && !ecoHighContrastMode) {
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vy = -(velocityTracker?.yVelocity ?: 0f).toInt()
                    val maxY = max(0, contentHeightPx - height)
                    scroller.fling(0, scrollY, 0, vy, 0, 0, 0, maxY)
                    invalidate()
                }
                velocityTracker?.recycle()
                velocityTracker = null
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                velocityTracker?.recycle()
                velocityTracker = null
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    private fun handleTap(docX: Int, docY: Int) {
        clearTextSelection()
        for ((rect, input) in hitInputs) {
            if (rect.contains(docX, docY)) {
                listener?.onFormInputClicked(input.actionUrl, input.fieldName, input.placeholder)
                return
            }
        }
        for ((rect, url) in hitLinks) {
            if (rect.contains(docX, docY)) {
                if (ecoHighContrastMode) {
                    listener?.onLinkClicked(url)
                } else {
                    tapHighlightRect = rect
                    invalidate()
                    postDelayed({
                        tapHighlightRect = null
                        invalidate()
                        listener?.onLinkClicked(url)
                    }, 90L)
                }
                return
            }
        }
        for ((rect, img) in hitImages) {
            if (rect.contains(docX, docY) && bitmapCache.get(img.imageUrl) == null) {
                if (!ecoHighContrastMode) {
                    tapHighlightRect = rect
                    invalidate()
                    postDelayed({
                        tapHighlightRect = null
                        invalidate()
                    }, 150L)
                }
                if (img.imageUrl.startsWith("data:image/", ignoreCase = true)) {
                    decodeInlineDataImage(img.imageUrl)
                } else if (requestedImages.add(img.imageUrl)) {
                    listener?.onImageNeeded(img.imageUrl)
                }
                return
            }
        }
        if (paginatedMode && width > 0) {
            if (docX < width * 0.22f) {
                turnPage(-1)
            } else if (docX > width * 0.78f) {
                turnPage(1)
            }
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, scroller.currY)
            listener?.onScrollChanged(scroller.currX, scroller.currY)
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }

    private fun decodeInlineDataImage(dataUri: String) {
        try {
            val comma = dataUri.indexOf(',')
            if (comma <= 0) return
            val meta = dataUri.substring(0, comma).lowercase()
            if (!meta.contains(";base64")) return
            val payload = dataUri.substring(comma + 1).trim()
            if (payload.isEmpty() || payload.length > 2 * 1024 * 1024) return
            val bytes = Base64.decode(payload, Base64.DEFAULT)
            if (bytes.isNotEmpty()) {
                putDecodedImage(dataUri, bytes, preferRgb565 = false)
            }
        } catch (_: Throwable) {
        }
    }

    private fun resolveUrl(base: String, ref: String): String {
        val trimmed = ref.trim()
        if (trimmed.startsWith("data:", ignoreCase = true)) return trimmed
        return try {
            URI(base).resolve(trimmed).toString()
        } catch (_: Throwable) {
            trimmed
        }
    }
}
