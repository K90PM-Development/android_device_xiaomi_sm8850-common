/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.audio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/**
 * Vertical bipolar dB slider for graphic / parametric equalizer bands.
 * Top is [maxDb], bottom is [minDb], and 0 dB sits at the proportional center
 * with an accent fill bar growing upward (boost) or downward (cut).
 */
class VerticalEqSliderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var minDb: Float = -12f
        set(value) {
            field = value
            valueDb = snapAndClamp(valueDb)
            invalidate()
        }

    var maxDb: Float = 12f
        set(value) {
            field = value
            valueDb = snapAndClamp(valueDb)
            invalidate()
        }

    var stepDb: Float = 0.5f
        set(value) {
            field = value.coerceAtLeast(0.1f)
            valueDb = snapAndClamp(valueDb)
            invalidate()
        }

    var valueDb: Float = 0f
        set(value) {
            val clamped = snapAndClamp(value)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    var onValueChanged: ((valueDb: Float, fromUser: Boolean) -> Unit)? = null

    private var dragging = false

    private val trackWidthPx = dp(4f)
    private val zeroTickWidthPx = dp(14f)
    private val zeroTickHeightPx = dp(1.5f)
    private val thumbRadiusPx = dp(8f)
    private val haloRadiusPx = dp(14f)
    private val vertPadPx = dp(12f)

    private val trackRect = RectF()
    private val activeRect = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val zeroTickPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        val accentColor = resolveThemeColor(android.R.attr.colorAccent, 0xFF2196F3.toInt())
        val controlNormal = resolveThemeColor(android.R.attr.colorControlNormal, 0xFF888888.toInt())

        trackPaint.color = withAlpha(controlNormal, 90)
        zeroTickPaint.color = withAlpha(controlNormal, 180)
        activePaint.color = accentColor
        thumbPaint.color = accentColor
        haloPaint.color = withAlpha(accentColor, 56)

        isFocusable = true
        isClickable = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredW = dp(44f).roundToInt()
        val desiredH = dp(180f).roundToInt()
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val top = paddingTop + vertPadPx
        val bottom = (height - paddingBottom - vertPadPx).coerceAtLeast(top + 1f)
        val halfTrack = trackWidthPx / 2f

        trackRect.set(cx - halfTrack, top, cx + halfTrack, bottom)
        canvas.drawRoundRect(trackRect, halfTrack, halfTrack, trackPaint)

        val zeroY = yForValue(0f, top, bottom)
        if (0f in minDb..maxDb) {
            val halfTickW = zeroTickWidthPx / 2f
            val halfTickH = zeroTickHeightPx / 2f
            canvas.drawRoundRect(
                cx - halfTickW,
                zeroY - halfTickH,
                cx + halfTickW,
                zeroY + halfTickH,
                halfTickH,
                halfTickH,
                zeroTickPaint,
            )
        }

        val thumbY = yForValue(valueDb, top, bottom)
        val fillTop = minOf(zeroY, thumbY)
        val fillBottom = maxOf(zeroY, thumbY)
        if (fillBottom - fillTop > 0.5f) {
            activeRect.set(cx - halfTrack, fillTop, cx + halfTrack, fillBottom)
            canvas.drawRoundRect(activeRect, halfTrack, halfTrack, activePaint)
        }

        if (dragging) {
            canvas.drawCircle(cx, thumbY, haloRadiusPx, haloPaint)
        }
        canvas.drawCircle(cx, thumbY, thumbRadiusPx, thumbPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
                updateFromY(event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateFromY(event.y)
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                dragging = false
                invalidate()
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                dragging = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun updateFromY(y: Float) {
        val top = paddingTop + vertPadPx
        val bottom = (height - paddingBottom - vertPadPx).coerceAtLeast(top + 1f)
        val fraction = ((bottom - y) / (bottom - top)).coerceIn(0f, 1f)
        val raw = minDb + fraction * (maxDb - minDb)
        val snapped = snapAndClamp(raw)
        val previous = valueDb
        if (snapped != previous) {
            valueDb = snapped
            if (snapped == 0f && previous != 0f) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            onValueChanged?.invoke(snapped, true)
        }
    }

    private fun yForValue(db: Float, top: Float, bottom: Float): Float {
        val span = (maxDb - minDb).takeIf { it > 0f } ?: 1f
        val fraction = ((db - minDb) / span).coerceIn(0f, 1f)
        return bottom - fraction * (bottom - top)
    }

    private fun snapAndClamp(v: Float): Float {
        val clamped = v.coerceIn(minDb, maxDb)
        return (clamped / stepDb).roundToInt() * stepDb
    }

    private fun resolveThemeColor(attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(attr, tv, true)) tv.data else fallback
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha shl 24)

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
