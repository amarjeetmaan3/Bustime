package com.bustime.app.ui.common

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.view.animation.LinearInterpolator

/** A rounded border whose rainbow colours keep travelling around the card. Used for the buses coming up next. */
class GlowBorderDrawable(
    private val radiusPx: Float,
    private val strokePx: Float
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
    }
    private val colors = intArrayOf(
        0xFFE24B4A.toInt(), 0xFFEF9F27.toInt(), 0xFFF2D43D.toInt(), 0xFF639922.toInt(),
        0xFF378ADD.toInt(), 0xFF7F77DD.toInt(), 0xFFD4537E.toInt(), 0xFFE24B4A.toInt()
    )
    private val rect = RectF()
    private val matrix = Matrix()
    private var shader: SweepGradient? = null
    private var angle = 0f

    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 2800
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            angle = it.animatedValue as Float
            invalidateSelf()
        }
    }

    fun start() {
        if (!animator.isRunning) animator.start()
    }

    fun stop() {
        animator.cancel()
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rect.set(bounds)
        rect.inset(strokePx / 2f, strokePx / 2f)
        shader = SweepGradient(bounds.exactCenterX(), bounds.exactCenterY(), colors, null)
        paint.shader = shader
    }

    override fun draw(canvas: Canvas) {
        val s = shader ?: return
        matrix.setRotate(angle, bounds.exactCenterX(), bounds.exactCenterY())
        s.setLocalMatrix(matrix)
        canvas.drawRoundRect(rect, radiusPx, radiusPx, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
