package com.hippo.ehviewer.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.ViewOutlineProvider
import androidx.core.content.ContextCompat
import com.hippo.ehviewer.util.ReaderSidebarLayoutUtils

class ReaderSidebarThumb @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FixedThumb(context, attrs, defStyleAttr) {

    private var lastDrawableHash = 0
    private var pendingFadeIn = false

    private val density = resources.displayMetrics.density
    private val cornerRadiusPx = CORNER_RADIUS_DP * density
    private val activeStrokeWidthPx = ACTIVE_STROKE_DP * density
    private val idleStrokeWidthPx = IDLE_STROKE_DP * density
    private val borderRect = RectF()
    private val activeBorderColor = resolveColorPrimary(context)
    private val idleBorderColor = if ((resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES) {
        0x26FFFFFF
    } else {
        0x1A000000
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    var isActivePage: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    init {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusPx)
            }
        }
        clipToOutline = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val strokeWidth = if (isActivePage) activeStrokeWidthPx else idleStrokeWidthPx
        val inset = strokeWidth / 2f
        borderRect.set(inset, inset, width - inset, height - inset)
        borderPaint.strokeWidth = strokeWidth
        borderPaint.color = if (isActivePage) activeBorderColor else idleBorderColor
        val radius = (cornerRadiusPx - inset).coerceAtLeast(0f)
        canvas.drawRoundRect(borderRect, radius, radius, borderPaint)
    }

    override fun setImageDrawable(drawable: Drawable?) {
        val newHash = drawable?.hashCode() ?: 0
        if (newHash != lastDrawableHash && drawable != null && pendingFadeIn) {
            lastDrawableHash = newHash
            pendingFadeIn = false
            alpha = 0f
            super.setImageDrawable(drawable)
            animate().alpha(1f).setDuration(FADE_IN_DURATION).start()
        } else {
            lastDrawableHash = newHash
            super.setImageDrawable(drawable)
        }
    }

    fun resetForReuse() {
        animate().cancel()
        alpha = 1f
        pendingFadeIn = true
        lastDrawableHash = 0
    }

    fun resetSidebarAspect() {
        aspect = DEFAULT_ASPECT
    }

    fun applySidebarAspect(width: Int, height: Int) {
        aspect = resolveAspect(width, height)
    }

    override fun onPreSetImageDrawable(drawable: Drawable?, isTarget: Boolean) {
        if (isTarget && drawable != null) {
            applySidebarAspect(drawable.intrinsicWidth, drawable.intrinsicHeight)
        } else if (drawable == null) {
            resetSidebarAspect()
        }
        super.onPreSetImageDrawable(drawable, isTarget)
    }

    override fun onPreSetImageResource(resId: Int, isTarget: Boolean) {
        resetSidebarAspect()
        super.onPreSetImageResource(resId, isTarget)
    }

    private fun resolveAspect(width: Int, height: Int): Float {
        if (width <= 0 || height <= 0) {
            return DEFAULT_ASPECT
        }
        return (width.toFloat() / height.toFloat()).coerceIn(MIN_ASPECT, MAX_ASPECT)
    }

    companion object {
        private const val DEFAULT_ASPECT = ReaderSidebarLayoutUtils.DEFAULT_ASPECT
        private const val MIN_ASPECT = 0.5f
        private const val MAX_ASPECT = 2.0f
        private const val CORNER_RADIUS_DP = 6f
        private const val ACTIVE_STROKE_DP = 2f
        private const val IDLE_STROKE_DP = 1f
        private const val FADE_IN_DURATION = 200L

        private fun resolveColorPrimary(context: Context): Int {
            val tv = TypedValue()
            if (context.theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true)) {
                return if (tv.resourceId != 0) ContextCompat.getColor(context, tv.resourceId) else tv.data
            }
            if (context.theme.resolveAttribute(android.R.attr.colorPrimary, tv, true)) {
                return if (tv.resourceId != 0) ContextCompat.getColor(context, tv.resourceId) else tv.data
            }
            return Color.WHITE
        }
    }
}
