/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View

@Suppress("DEPRECATION")
fun View.setBgCompat(d: Drawable?) {
    if (Build.VERSION.SDK_INT >= 16) {
        background = d
    } else {
        setBackgroundDrawable(d)
    }
}

object HoloColors {
    const val HOLO_BLUE = 0xFF33B5E5.toInt()
    const val HOLO_BLUE_DARK = 0xFF0099CC.toInt()
    const val HOLO_BLUE_PRESSED = 0x6633B5E5
    const val HOLO_BLUE_FOCUSED = 0x3333B5E5
    const val HOLO_GREEN = 0xFF99CC00.toInt()
    const val HOLO_ORANGE = 0xFFFFBB33.toInt()
    const val HOLO_RED = 0xFFFF4444.toInt()
    const val HOLO_PURPLE = 0xFFAA66CC.toInt()

    @Volatile
    var isEcoHighContrast: Boolean = false

    fun bg(dark: Boolean): Int = when {
        isEcoHighContrast -> 0xFF000000.toInt()
        dark -> 0xFF111111.toInt()
        else -> 0xFFF3F3F3.toInt()
    }
    fun surface(dark: Boolean): Int = when {
        isEcoHighContrast -> 0xFF000000.toInt()
        dark -> 0xFF1A1A1A.toInt()
        else -> 0xFFE6E6E6.toInt()
    }
    fun cardSurface(dark: Boolean): Int = when {
        isEcoHighContrast -> 0xFF000000.toInt()
        dark -> 0xFF181818.toInt()
        else -> 0xFFFFFFFF.toInt()
    }
    fun cardBg(dark: Boolean): Int = cardSurface(dark)
    fun tabActive(dark: Boolean): Int = when {
        isEcoHighContrast -> 0xFF000000.toInt()
        dark -> 0xFF242424.toInt()
        else -> 0xFFFFFFFF.toInt()
    }
    fun tabInactive(dark: Boolean): Int = when {
        isEcoHighContrast -> 0xFF000000.toInt()
        dark -> 0xFF131313.toInt()
        else -> 0xFFD8D8D8.toInt()
    }
    fun divider(dark: Boolean): Int = when {
        isEcoHighContrast -> 0xFF33B5E5.toInt()
        dark -> 0xFF333333.toInt()
        else -> 0xFFCCCCCC.toInt()
    }
    fun textPrimary(dark: Boolean): Int = when {
        isEcoHighContrast -> 0xFFFFFFFF.toInt()
        dark -> 0xFFF3F3F3.toInt()
        else -> 0xFF222222.toInt()
    }
    fun textSecondary(dark: Boolean): Int = when {
        isEcoHighContrast -> 0xFF33B5E5.toInt()
        dark -> 0xFF999999.toInt()
        else -> 0xFF666666.toInt()
    }
    fun textDisabled(dark: Boolean): Int = when {
        isEcoHighContrast -> 0xFF777777.toInt()
        dark -> 0xFF4D4D4D.toInt()
        else -> 0xFFBBBBBB.toInt()
    }
}

/**
 * Classic Android 4.x Holo ActionBar / Toolbar subtle vertical bevel gradient
 * with 1dp specular top line and 1dp bottom border.
 */
class HoloToolbarBgDrawable(
    private val density: Float,
    private var darkTheme: Boolean
) : Drawable() {

    private val paint = Paint().apply { isAntiAlias = false }
    private var lastHeight = -1
    private var cachedShader: Shader? = null

    fun setDarkTheme(dark: Boolean) {
        if (darkTheme != dark) {
            darkTheme = dark
            lastHeight = -1
            invalidateSelf()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return

        val stroke = maxOf(1f, density)
        if (HoloColors.isEcoHighContrast) {
            paint.shader = null
            paint.color = 0xFF000000.toInt()
            canvas.drawRect(b, paint)
            paint.color = HoloColors.HOLO_BLUE
            canvas.drawRect(b.left.toFloat(), b.bottom - stroke, b.right.toFloat(), b.bottom.toFloat(), paint)
            return
        }

        if (lastHeight != b.height() || cachedShader == null) {
            lastHeight = b.height()
            val topColor = if (darkTheme) 0xFF222222.toInt() else 0xFFF6F6F6.toInt()
            val botColor = if (darkTheme) 0xFF151515.toInt() else 0xFFE2E2E2.toInt()
            cachedShader = LinearGradient(
                0f, b.top.toFloat(), 0f, b.bottom.toFloat(),
                topColor, botColor, Shader.TileMode.CLAMP
            )
        }
        paint.shader = cachedShader
        canvas.drawRect(b, paint)
        paint.shader = null

        // Specular top bevel
        paint.color = if (darkTheme) 0xFF2E2E2E.toInt() else 0xFFFFFFFF.toInt()
        canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.top + stroke, paint)
        // Crisp bottom border
        paint.color = HoloColors.divider(darkTheme)
        canvas.drawRect(b.left.toFloat(), b.bottom - stroke, b.right.toFloat(), b.bottom.toFloat(), paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

/**
 * Classic Android 4.x Holo PreferenceCategory underline (2dp #33B5E5).
 */
class HoloSectionHeaderDrawable(private val density: Float) : Drawable() {
    private val paint = Paint().apply {
        color = HoloColors.HOLO_BLUE
        style = Paint.Style.FILL
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val h = maxOf(2f, 2f * density)
        canvas.drawRect(b.left.toFloat(), b.bottom - h, b.right.toFloat(), b.bottom.toFloat(), paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Classic Holo sharp-cornered container card with 1dp border and optional Holo Blue bottom accent.
 */
class HoloCardDrawable(
    private val density: Float,
    private val darkTheme: Boolean,
    private val accentBottom: Boolean = false
) : Drawable() {

    private val fillPaint = Paint().apply { style = Paint.Style.FILL }
    private val borderPaint = Paint().apply { style = Paint.Style.FILL }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        fillPaint.color = HoloColors.cardSurface(darkTheme)
        canvas.drawRect(b, fillPaint)

        val s = maxOf(1f, density)
        borderPaint.color = HoloColors.divider(darkTheme)
        canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.top + s, borderPaint)
        canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.left + s, b.bottom.toFloat(), borderPaint)
        canvas.drawRect(b.right - s, b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), borderPaint)

        if (accentBottom) {
            borderPaint.color = HoloColors.HOLO_BLUE
            canvas.drawRect(b.left.toFloat(), b.bottom - 2f * s, b.right.toFloat(), b.bottom.toFloat(), borderPaint)
        } else {
            canvas.drawRect(b.left.toFloat(), b.bottom - s, b.right.toFloat(), b.bottom.toFloat(), borderPaint)
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

class HoloEditTextDrawable(
    private val density: Float,
    private var darkTheme: Boolean
) : Drawable() {

    private val paint = Paint().apply {
        isAntiAlias = false
        style = Paint.Style.FILL
    }
    private var focused = false

    fun setDarkTheme(dark: Boolean) {
        darkTheme = dark
        invalidateSelf()
    }

    override fun isStateful(): Boolean = true

    override fun onStateChange(stateSet: IntArray): Boolean {
        var nowFocused = false
        for (s in stateSet) {
            if (s == android.R.attr.state_focused || s == android.R.attr.state_pressed) {
                nowFocused = true
                break
            }
        }
        if (nowFocused != focused) {
            focused = nowFocused
            invalidateSelf()
            return true
        }
        return false
    }

    override fun draw(canvas: Canvas) {
        val b: Rect = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val stroke = (if (focused) 2.0f else 1.0f) * density
        val wingH = 5.0f * density
        val pad = 2.0f * density
        val bottom = b.bottom - 2.0f * density

        paint.color = if (focused) {
            HoloColors.HOLO_BLUE
        } else if (darkTheme) {
            0xFF555555.toInt()
        } else {
            0xFFAAAAAA.toInt()
        }

        canvas.drawRect(b.left + pad, bottom - stroke, b.right - pad, bottom, paint)
        canvas.drawRect(b.left + pad, bottom - wingH, b.left + pad + stroke, bottom, paint)
        canvas.drawRect(b.right - pad - stroke, bottom - wingH, b.right - pad, bottom, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

class HoloButtonDrawable(
    private var normalColor: Int = 0x00000000
) : Drawable() {

    private val paint = Paint().apply { style = Paint.Style.FILL }
    private var pressed = false
    private var focused = false

    fun setNormalColor(color: Int) {
        normalColor = color
        invalidateSelf()
    }

    override fun isStateful(): Boolean = true

    override fun onStateChange(stateSet: IntArray): Boolean {
        var p = false
        var f = false
        for (s in stateSet) {
            if (s == android.R.attr.state_pressed) p = true
            if (s == android.R.attr.state_focused) f = true
        }
        if (p != pressed || f != focused) {
            pressed = p
            focused = f
            invalidateSelf()
            return true
        }
        return false
    }

    override fun draw(canvas: Canvas) {
        paint.color = when {
            pressed -> HoloColors.HOLO_BLUE_PRESSED
            focused -> HoloColors.HOLO_BLUE_FOCUSED
            else -> normalColor
        }
        canvas.drawRect(bounds, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

enum class ChevronDirection { LEFT, RIGHT, UP, DOWN }

/**
 * Authentic Android 4.x Holo chevron navigation arrow.
 * Eliminates Unicode missing-glyph tofu issues on legacy devices.
 */
class HoloChevronDrawable(
    private val direction: ChevronDirection,
    private val density: Float,
    private var normalColor: Int,
    private var disabledColor: Int
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = maxOf(2f, 2.2f * density)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private var isEnabled = true

    fun setEnabled(enabled: Boolean) {
        if (isEnabled != enabled) {
            isEnabled = enabled
            invalidateSelf()
        }
    }

    fun setColors(normal: Int, disabled: Int) {
        normalColor = normal
        disabledColor = disabled
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        paint.color = if (isEnabled) normalColor else disabledColor

        val cx = b.centerX().toFloat()
        val cy = b.centerY().toFloat()
        val spanX = 4.5f * density
        val spanY = 6.5f * density

        val path = android.graphics.Path()
        when (direction) {
            ChevronDirection.LEFT -> {
                path.moveTo(cx + spanX * 0.5f, cy - spanY)
                path.lineTo(cx - spanX * 0.5f, cy)
                path.lineTo(cx + spanX * 0.5f, cy + spanY)
            }
            ChevronDirection.RIGHT -> {
                path.moveTo(cx - spanX * 0.5f, cy - spanY)
                path.lineTo(cx + spanX * 0.5f, cy)
                path.lineTo(cx - spanX * 0.5f, cy + spanY)
            }
            ChevronDirection.UP -> {
                path.moveTo(cx - spanY, cy + spanX * 0.5f)
                path.lineTo(cx, cy - spanX * 0.5f)
                path.lineTo(cx + spanY, cy + spanX * 0.5f)
            }
            ChevronDirection.DOWN -> {
                path.moveTo(cx - spanY, cy - spanX * 0.5f)
                path.lineTo(cx, cy + spanX * 0.5f)
                path.lineTo(cx + spanY, cy - spanX * 0.5f)
            }
        }
        canvas.drawPath(path, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Authentic Holo lock / security badge icon drawn directly with Canvas paths.
 */
class HoloLockBadgeDrawable(
    private val density: Float
) : Drawable() {

    enum class SecurityLevel { SECURE, WARNING, DANGER, NEUTRAL }

    private var level = SecurityLevel.NEUTRAL

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = maxOf(1.5f, 1.8f * density)
        strokeCap = Paint.Cap.ROUND
    }

    fun setLevel(newLevel: SecurityLevel) {
        if (level != newLevel) {
            level = newLevel
            invalidateSelf()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val cx = b.centerX().toFloat()
        val cy = b.centerY().toFloat()

        when (level) {
            SecurityLevel.SECURE -> {
                // Padlock
                val color = HoloColors.HOLO_GREEN
                fillPaint.color = color
                strokePaint.color = color

                // Shackle
                val shackleRadius = 3.8f * density
                val shackleTop = cy - 6.5f * density
                val shackleRect = android.graphics.RectF(
                    cx - shackleRadius,
                    shackleTop,
                    cx + shackleRadius,
                    shackleTop + shackleRadius * 2f
                )
                canvas.drawArc(shackleRect, 180f, 180f, false, strokePaint)

                // Lock Body
                val bodyW = 10f * density
                val bodyH = 8f * density
                val bodyTop = cy - 1.5f * density
                val bodyRect = android.graphics.RectF(
                    cx - bodyW / 2f,
                    bodyTop,
                    cx + bodyW / 2f,
                    bodyTop + bodyH
                )
                canvas.drawRect(bodyRect, fillPaint)

                // Keyhole dot
                fillPaint.color = 0xFF111111.toInt()
                canvas.drawCircle(cx, bodyTop + bodyH * 0.42f, 1.2f * density, fillPaint)
            }
            SecurityLevel.WARNING -> {
                // Warning triangle
                val color = HoloColors.HOLO_ORANGE
                strokePaint.color = color
                fillPaint.color = color

                val triH = 13f * density
                val triHalfW = 7.5f * density
                val topY = cy - triH / 2f
                val botY = cy + triH / 2f

                val path = android.graphics.Path().apply {
                    moveTo(cx, topY)
                    lineTo(cx + triHalfW, botY)
                    lineTo(cx - triHalfW, botY)
                    close()
                }
                strokePaint.strokeWidth = maxOf(1.8f, 2f * density)
                canvas.drawPath(path, strokePaint)

                // Exclamation
                canvas.drawLine(cx, topY + 4f * density, cx, botY - 4f * density, strokePaint)
                canvas.drawCircle(cx, botY - 2f * density, 1f * density, fillPaint)
            }
            SecurityLevel.DANGER -> {
                // Red alert triangle / spoof warning
                val color = HoloColors.HOLO_RED
                strokePaint.color = color
                fillPaint.color = color

                val triH = 14f * density
                val triHalfW = 8f * density
                val topY = cy - triH / 2f
                val botY = cy + triH / 2f

                val path = android.graphics.Path().apply {
                    moveTo(cx, topY)
                    lineTo(cx + triHalfW, botY)
                    lineTo(cx - triHalfW, botY)
                    close()
                }
                canvas.drawPath(path, fillPaint)
                strokePaint.color = 0xFFFFFFFF.toInt()
                fillPaint.color = 0xFFFFFFFF.toInt()
                strokePaint.strokeWidth = maxOf(1.8f, 2f * density)
                canvas.drawLine(cx, topY + 4.5f * density, cx, botY - 4.2f * density, strokePaint)
                canvas.drawCircle(cx, botY - 2.1f * density, 1.1f * density, fillPaint)
            }
            SecurityLevel.NEUTRAL -> {
                // Diamond badge
                val color = HoloColors.HOLO_BLUE
                strokePaint.color = color
                fillPaint.color = color

                val r = 5.5f * density
                val path = android.graphics.Path().apply {
                    moveTo(cx, cy - r)
                    lineTo(cx + r, cy)
                    lineTo(cx, cy + r)
                    lineTo(cx - r, cy)
                    close()
                }
                strokePaint.strokeWidth = maxOf(1.5f, 1.8f * density)
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(cx, cy, 1.8f * density, fillPaint)
            }
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        strokePaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        strokePaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Authentic Holo reload arc with arrowhead or stop 'X' cross.
 */
class HoloReloadStopDrawable(
    private val density: Float,
    private var color: Int
) : Drawable() {

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = maxOf(1.8f, 2f * density)
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private var isLoading = false

    fun setLoading(loading: Boolean) {
        if (isLoading != loading) {
            isLoading = loading
            invalidateSelf()
        }
    }

    fun setColor(newColor: Int) {
        if (color != newColor) {
            color = newColor
            invalidateSelf()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val cx = b.centerX().toFloat()
        val cy = b.centerY().toFloat()

        strokePaint.color = color
        fillPaint.color = color

        if (isLoading) {
            // Crisp 'X' stop cross
            val size = 5.5f * density
            strokePaint.strokeWidth = maxOf(2f, 2.2f * density)
            canvas.drawLine(cx - size, cy - size, cx + size, cy + size, strokePaint)
            canvas.drawLine(cx + size, cy - size, cx - size, cy + size, strokePaint)
        } else {
            // Circular reload arc
            val radius = 5.5f * density
            val arcRect = android.graphics.RectF(cx - radius, cy - radius, cx + radius, cy + radius)
            strokePaint.strokeWidth = maxOf(1.8f, 2f * density)
            canvas.drawArc(arcRect, 50f, 275f, false, strokePaint)

            // Arrowhead at the end of the arc (near top right)
            val arrowPath = android.graphics.Path().apply {
                val ax = cx + radius * 0.95f
                val ay = cy - radius * 0.55f
                moveTo(ax - 2.5f * density, ay - 3.5f * density)
                lineTo(ax + 3f * density, ay)
                lineTo(ax - 2.5f * density, ay + 3.5f * density)
                close()
            }
            canvas.drawPath(arrowPath, fillPaint)
        }
    }

    override fun setAlpha(alpha: Int) {
        strokePaint.alpha = alpha
        fillPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        strokePaint.colorFilter = colorFilter
        fillPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Authentic Holo ActionBar 3-dot overflow menu drawable.
 * Android 4.x famously used vertical square Holo dots.
 */
class HoloOverflowMenuDrawable(
    private val density: Float,
    private var color: Int
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun setColor(newColor: Int) {
        if (color != newColor) {
            color = newColor
            invalidateSelf()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        paint.color = color

        val cx = b.centerX().toFloat()
        val cy = b.centerY().toFloat()
        val dotRadius = maxOf(1.4f, 1.6f * density)
        val spacing = 5.5f * density

        canvas.drawCircle(cx, cy - spacing, dotRadius, paint)
        canvas.drawCircle(cx, cy, dotRadius, paint)
        canvas.drawCircle(cx, cy + spacing, dotRadius, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Clean Holo progress bar drawable for list rows.
 */
class HoloProgressBarDrawable(
    private val density: Float,
    private var progress: Int = 0,
    private var color: Int = HoloColors.HOLO_BLUE,
    private var trackColor: Int = 0x33888888
) : Drawable() {

    private val trackPaint = Paint().apply { style = Paint.Style.FILL }
    private val progressPaint = Paint().apply { style = Paint.Style.FILL }

    fun setProgress(pct: Int) {
        val clamped = pct.coerceIn(0, 100)
        if (progress != clamped) {
            progress = clamped
            invalidateSelf()
        }
    }

    fun setColor(newColor: Int) {
        color = newColor
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        trackPaint.color = trackColor
        progressPaint.color = color

        canvas.drawRect(b, trackPaint)
        if (progress > 0) {
            val fillW = (b.width() * (progress / 100f)).toInt()
            val fillRect = Rect(b.left, b.top, b.left + fillW, b.bottom)
            canvas.drawRect(fillRect, progressPaint)
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * File type badge drawable (e.g. [APK], [PDF], [ZIP]).
 */
class HoloBadgeDrawable(
    private val text: String,
    private val bgColor: Int,
    private val textColor: Int,
    private val density: Float
) : Drawable() {

    private val bgPaint = Paint().apply {
        style = Paint.Style.FILL
        color = bgColor
    }
    private val borderPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = maxOf(1f, density)
        color = textColor
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        textSize = 10f * density
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        canvas.drawRect(b, bgPaint)
        canvas.drawRect(b, borderPaint)

        val fontMetrics = textPaint.fontMetrics
        val baseline = b.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f
        canvas.drawText(text, b.centerX().toFloat(), baseline, textPaint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Crisp Canvas-drawn Holo bookmark star icon (outline when unbookmarked, filled when bookmarked).
 */
class HoloStarDrawable(
    private val density: Float,
    private var outlineColor: Int,
    private var filledColor: Int = HoloColors.HOLO_ORANGE
) : Drawable() {

    private var starred = false
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = maxOf(1.5f, 1.7f * density)
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val path = android.graphics.Path()

    fun setStarred(value: Boolean) {
        if (starred != value) {
            starred = value
            invalidateSelf()
        }
    }

    fun isStarred(): Boolean = starred

    fun setColors(outline: Int, filled: Int = HoloColors.HOLO_ORANGE) {
        outlineColor = outline
        filledColor = filled
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val cx = b.centerX().toFloat()
        val cy = b.centerY().toFloat()
        val outerR = 7.2f * density
        val innerR = 3.1f * density

        path.reset()
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) outerR else innerR
            val angle = Math.toRadians((-90 + i * 36).toDouble())
            val x = cx + (r * Math.cos(angle)).toFloat()
            val y = cy + (r * Math.sin(angle)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()

        if (starred) {
            fillPaint.color = filledColor
            canvas.drawPath(path, fillPaint)
            strokePaint.color = filledColor
            canvas.drawPath(path, strokePaint)
        } else {
            strokePaint.color = outlineColor
            canvas.drawPath(path, strokePaint)
        }
    }

    override fun setAlpha(alpha: Int) {
        strokePaint.alpha = alpha
        fillPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        strokePaint.colorFilter = colorFilter
        fillPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

object HoloDialogHelper {
    @Suppress("DEPRECATION")
    fun builder(context: Context, darkTheme: Boolean): AlertDialog.Builder {
        return if (Build.VERSION.SDK_INT >= 11) {
            val themeId = if (darkTheme) {
                android.R.style.Theme_Holo_Dialog
            } else {
                android.R.style.Theme_Holo_Light_Dialog
            }
            AlertDialog.Builder(context, themeId)
        } else {
            AlertDialog.Builder(context)
        }
    }
}

/**
 * Onion / Tor SOCKS5 node indicator drawn on Canvas.
 */
class HoloOnionDrawable(
    private val density: Float,
    private val offColor: Int,
    private val onColor: Int = 0xFFAA66CC.toInt()
) : Drawable() {

    private var active = false
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = maxOf(1.5f, 1.7f * density)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun setActive(enabled: Boolean) {
        if (active != enabled) {
            active = enabled
            invalidateSelf()
        }
    }

    fun isActive(): Boolean = active

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val cx = b.centerX().toFloat()
        val cy = b.centerY().toFloat() + 1f * density
        val color = if (active) onColor else offColor
        ringPaint.color = color
        dotPaint.color = color

        val outerR = 7.2f * density
        val midR = 4.4f * density
        canvas.drawCircle(cx, cy, outerR, ringPaint)
        canvas.drawCircle(cx, cy, midR, ringPaint)
        canvas.drawCircle(cx, cy, 1.8f * density, dotPaint)
        canvas.drawLine(cx, cy - outerR - 2.6f * density, cx, cy - outerR, ringPaint)
    }

    override fun setAlpha(alpha: Int) {
        ringPaint.alpha = alpha
        dotPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        ringPaint.colorFilter = colorFilter
        dotPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Clean document-lines Reader / Text Mode icon drawn on Canvas.
 */
class HoloReaderDrawable(
    private val density: Float,
    private val offColor: Int,
    private val onColor: Int = HoloColors.HOLO_BLUE
) : Drawable() {

    private var active = false
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = maxOf(1.6f, 1.8f * density)
        strokeCap = Paint.Cap.ROUND
    }

    fun setActive(enabled: Boolean) {
        if (active != enabled) {
            active = enabled
            invalidateSelf()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val cx = b.centerX().toFloat()
        val cy = b.centerY().toFloat()
        linePaint.color = if (active) onColor else offColor
        val halfW = 6.5f * density
        canvas.drawLine(cx - halfW, cy - 4.5f * density, cx + halfW, cy - 4.5f * density, linePaint)
        canvas.drawLine(cx - halfW, cy, cx + halfW, cy, linePaint)
        canvas.drawLine(cx - halfW, cy + 4.5f * density, cx + halfW * 0.65f, cy + 4.5f * density, linePaint)
    }

    override fun setAlpha(alpha: Int) {
        linePaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        linePaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Classic orange RSS/Atom feed indicator drawn natively on Canvas.
 */
class HoloRssDrawable(
    private val density: Float,
    private var activeColor: Int = HoloColors.HOLO_ORANGE
) : Drawable() {

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = maxOf(1.6f, 2.0f * density)
        strokeCap = Paint.Cap.ROUND
    }

    fun setColor(color: Int) {
        if (activeColor != color) {
            activeColor = color
            invalidateSelf()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        dotPaint.color = activeColor
        arcPaint.color = activeColor

        val originX = b.centerX() - 5.5f * density
        val originY = b.centerY() + 5.5f * density

        canvas.drawCircle(originX + 1.5f * density, originY - 1.5f * density, 1.8f * density, dotPaint)

        val r1 = 6.2f * density
        val rect1 = android.graphics.RectF(originX - r1, originY - r1, originX + r1, originY + r1)
        canvas.drawArc(rect1, 270f, 90f, false, arcPaint)

        val r2 = 10.6f * density
        val rect2 = android.graphics.RectF(originX - r2, originY - r2, originX + r2, originY + r2)
        canvas.drawArc(rect2, 270f, 90f, false, arcPaint)
    }

    override fun setAlpha(alpha: Int) {
        dotPaint.alpha = alpha
        arcPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        dotPaint.colorFilter = colorFilter
        arcPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

