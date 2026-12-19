/*
 * Copyright 2026 AdNotFound
 *
 * This file is part of EhViewer
 *
 * EhViewer is free software: you can redistribute it and/or
 * modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * EhViewer is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with EhViewer.
 * If not, see <https://www.gnu.org/licenses/>.
 */

package com.hippo.ehviewer.ui.debug

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.hippo.ehviewer.R
import com.hippo.ehviewer.debug.DevDiagnostics
import com.hippo.glgallery.GalleryPageView
import com.hippo.glgallery.GalleryView
import java.util.Locale
import kotlin.math.abs

class DevHudOverlayView(
    context: Context,
    private val gidProvider: () -> Long,
    private val totalPagesProvider: () -> Int,
    private val statsProvider: () -> GalleryView.ReaderStats?,
    private val onCopyReport: () -> Unit,
    private val onHideRequested: () -> Unit,
) : LinearLayout(context) {

    private val handler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val surfaceBaseColor: Int
    private val primaryTextColor: Int
    private val secondaryTextColor: Int
    private val accentColor: Int
    private val strokeColor: Int
    private val chipBgColor: Int

    private val bgDrawable: GradientDrawable
    private val pillText: TextView
    private val detailContainer: LinearLayout
    private val detailText: TextView

    private var expanded = false
    private var running = false
    private var lastPillStr: String? = null
    private var lastDetailStr: String? = null
    private var lastActiveFps = 0

    private var insetLeft = 0
    private var insetTop = 0
    private var insetRight = 0
    private var insetBottom = 0
    private var bottomObstructionPx = 0

    private var downRawX = 0f
    private var downRawY = 0f
    private var startTransX = 0f
    private var startTransY = 0f
    private var dragging = false

    private val refreshTick = object : Runnable {
        override fun run() {
            if (!running || visibility != VISIBLE) return
            refreshNow()
            handler.postDelayed(this, REFRESH_INTERVAL_MS)
        }
    }

    init {
        orientation = VERTICAL
        elevation = 0f

        surfaceBaseColor = resolveAttrColor(context, R.attr.gallerySliderBackgroundColor, 0xCC121418.toInt())
        primaryTextColor = resolveAttrColor(context, android.R.attr.textColorPrimary, 0xFFE8EAED.toInt())
        secondaryTextColor = resolveAttrColor(context, android.R.attr.textColorSecondary, 0xFFB0B7C3.toInt())
        accentColor = resolveAttrColor(context, androidx.appcompat.R.attr.colorPrimary, 0xFF8AB4F8.toInt())
        strokeColor = ColorUtils.setAlphaComponent(primaryTextColor, 28)
        chipBgColor = ColorUtils.setAlphaComponent(primaryTextColor, 22)

        bgDrawable = GradientDrawable().apply {
            setStroke(dp(0.75f).toInt().coerceAtLeast(1), strokeColor)
        }
        background = bgDrawable

        pillText = TextView(context).apply {
            setTextColor(ColorUtils.setAlphaComponent(primaryTextColor, 232))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        addView(pillText)

        detailContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = GONE
        }

        val divider = View(context).apply {
            setBackgroundColor(ColorUtils.setAlphaComponent(primaryTextColor, 32))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(0.75f).toInt().coerceAtLeast(1)).apply {
                topMargin = dp(6f).toInt()
                bottomMargin = dp(6f).toInt()
            }
        }
        detailContainer.addView(divider)

        detailText = TextView(context).apply {
            setTextColor(ColorUtils.setAlphaComponent(primaryTextColor, 232))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            setLineSpacing(dp(2f), 1.0f)
        }
        detailContainer.addView(detailText)

        val actionBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.END
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(7f).toInt()
            }
        }
        actionBar.addView(makeActionChip("Copy", highlight = true) { onCopyReport() })
        actionBar.addView(
            makeActionChip("Reset Peak") {
                DevDiagnostics.resetNativePeak()
                refreshNow()
            },
        )
        actionBar.addView(makeActionChip("Hide") { onHideRequested() })
        actionBar.addView(makeActionChip("−") { setExpanded(false) })
        detailContainer.addView(actionBar)

        addView(detailContainer)
        applySurfaceStyle(expanded = false)

        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            insetLeft = bars.left
            insetTop = bars.top
            insetRight = bars.right
            insetBottom = bars.bottom
            applySafeMargin()
            clampTranslation()
            insets
        }
    }

    private fun applySurfaceStyle(expanded: Boolean) {
        val alpha = if (expanded) 244 else 156
        bgDrawable.setColor(ColorUtils.setAlphaComponent(surfaceBaseColor, alpha))
        bgDrawable.cornerRadius = if (expanded) dp(12f) else dp(999f)
        val padH = dp(if (expanded) 11f else 9f).toInt()
        val padV = dp(if (expanded) 8f else 4.5f).toInt()
        setPadding(padH, padV, padH, padV)
    }

    fun start() {
        if (running) return
        running = true
        if (visibility == VISIBLE) {
            refreshNow()
            handler.removeCallbacks(refreshTick)
            handler.postDelayed(refreshTick, REFRESH_INTERVAL_MS)
        }
    }

    fun stop() {
        running = false
        handler.removeCallbacks(refreshTick)
    }

    fun setHudVisible(show: Boolean) {
        visibility = if (show) VISIBLE else GONE
        if (show) {
            refreshNow()
            if (running) {
                handler.removeCallbacks(refreshTick)
                handler.postDelayed(refreshTick, REFRESH_INTERVAL_MS)
            }
        } else {
            handler.removeCallbacks(refreshTick)
        }
    }

    fun setBottomObstruction(heightPx: Int) {
        val next = heightPx.coerceAtLeast(0)
        if (bottomObstructionPx == next) return
        bottomObstructionPx = next
        applySafeMargin()
        post { clampTranslation() }
    }

    private fun setExpanded(expand: Boolean) {
        if (expanded == expand) return
        expanded = expand
        detailContainer.visibility = if (expand) VISIBLE else GONE
        applySurfaceStyle(expand)
        refreshNow()
        post { clampTranslation() }
    }

    private fun refreshNow() {
        val stats = statsProvider()
        val mem = DevDiagnostics.memorySnapshot()
        val gid = gidProvider()
        val totalPages = totalPagesProvider()
        val now = SystemClock.uptimeMillis()

        val isActiveRender = stats != null && (now - stats.lastRenderUptimeMs) <= IDLE_FPS_WINDOW_MS
        if (stats != null && stats.activeFps > 0) {
            lastActiveFps = stats.activeFps
        }
        val fpsLabel = when {
            isActiveRender && stats!!.activeFps > 0 -> "${stats.activeFps}fps"
            isActiveRender -> "ACT"
            lastActiveFps > 0 -> "IDLE(${lastActiveFps})"
            else -> "IDLE"
        }

        val primaryPage = stats?.pages?.firstOrNull()
        val primaryIdx = primaryPage?.index ?: (stats?.currentIndex ?: GalleryPageView.INVALID_INDEX)
        val adRec = if (primaryIdx >= 0) DevDiagnostics.latestPageAdRecord(gid, primaryIdx) else null

        val pill = buildString {
            append(fpsLabel)
            append(" · N").append(mem.nativeUsedMb).append("M")
            if (primaryIdx >= 0) {
                append(" · #").append(primaryIdx + 1)
                if (totalPages > 0) {
                    append('/').append(totalPages)
                }
                if (adRec != null) {
                    append(' ').append(adRec.outcome.label)
                }
            }
            append(if (expanded) " ▾" else " ▸")
        }
        if (pill != lastPillStr) {
            val lengthChanged = lastPillStr?.length != pill.length
            lastPillStr = pill
            pillText.text = pill
            if (lengthChanged) {
                pillText.requestLayout()
                requestLayout()
            }
        }

        if (!expanded) return

        val detail = buildString {
            if (stats != null) {
                val layoutStr = formatLayoutMode(stats.layoutMode, stats.doublePage)
                val zoomStr = primaryPage?.let { String.format(Locale.US, " · %.2fx", it.scale) } ?: ""
                appendLine(
                    String.format(
                        Locale.US,
                        "Frame p50 %.1fms · p95 %.1fms · %s%s",
                        stats.p50FrameMs,
                        stats.p95FrameMs,
                        layoutStr,
                        zoomStr,
                    ),
                )
                appendLine(
                    "GL tex ${stats.textureCount} · tiles ${stats.totalTiles}",
                )
            }
            val javaPct = if (mem.javaMaxMb > 0) (mem.javaUsedMb * 100 / mem.javaMaxMb) else 0
            appendLine(
                "Mem J:${mem.javaUsedMb}/${mem.javaMaxMb}M (${javaPct}%) · N:${mem.nativeUsedMb}M (peak ${mem.nativePeakMb}M)",
            )
            DevDiagnostics.galleryAdSummary(gid)?.let { summary ->
                appendLine(summary)
            }
            if (stats != null && stats.pages.isNotEmpty()) {
                val isDouble = stats.pages.size > 1
                for (i in stats.pages.indices) {
                    val p = stats.pages[i]
                    val prefix = if (isDouble) (if (i == 0) "L " else "R ") else ""
                    val stateStr = formatPageState(p)
                    append(prefix).append('#').append(p.index + 1).append(' ').append(stateStr)
                    if (p.width > 0 && p.height > 0) {
                        append(" · ").append(p.width).append('x').append(p.height)
                        if (p.tiles > 0) append(" (").append(p.tiles).append("t)")
                    }
                    appendLine()
                    val net = DevDiagnostics.latestPageNetwork(gid, p.index) ?: p.networkInfo
                    if (!net.isNullOrBlank()) {
                        appendLine("  net: $net")
                    }
                    val pAd = DevDiagnostics.latestPageAdRecord(gid, p.index)
                    if (pAd != null) {
                        appendLine("  ad: ${pAd.shortSummary()} dHash=0x${java.lang.Long.toHexString(pAd.dHash)}")
                    }
                    if (!p.gifInfo.isNullOrBlank()) {
                        appendLine("  gif: ${p.gifInfo}")
                    }
                }
            }
            val recent = DevDiagnostics.recentEvents(6)
            if (recent.isNotEmpty()) {
                appendLine("── Recent (${recent.size}) ──")
                for (line in recent) {
                    appendLine(line)
                }
            }
        }.trimEnd()

        if (detail != lastDetailStr) {
            lastDetailStr = detail
            detailText.text = detail
        }
    }

    private fun formatLayoutMode(layoutMode: Int, doublePage: Boolean): String {
        val dir = when (layoutMode) {
            GalleryView.LAYOUT_LEFT_TO_RIGHT -> "L2R"
            GalleryView.LAYOUT_RIGHT_TO_LEFT -> "R2L"
            GalleryView.LAYOUT_TOP_TO_BOTTOM -> "T2B"
            else -> "L$layoutMode"
        }
        return if (doublePage) "$dir·2P" else dir
    }

    private fun formatPageState(p: GalleryView.PageStats): String = when (p.state) {
        GalleryPageView.PAGE_STATE_FAILED -> "FAILED"
        GalleryPageView.PAGE_STATE_WAITING -> "WAIT"
        GalleryPageView.PAGE_STATE_NONE -> "—"
        GalleryPageView.PAGE_STATE_FINISHED -> "OK"
        else -> {
            if (p.downloadPercent > 0f) {
                "DL ${Math.round(p.downloadPercent * 100)}%"
            } else {
                "DL"
            }
        }
    }

    private fun makeActionChip(label: String, highlight: Boolean = false, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            val chipLabelColor = if (highlight) {
                val opaqueSurface = ColorUtils.setAlphaComponent(surfaceBaseColor, 255)
                val contrast = ColorUtils.calculateContrast(
                    ColorUtils.setAlphaComponent(accentColor, 255),
                    opaqueSurface,
                )
                if (contrast >= 4.5) accentColor else ColorUtils.blendARGB(accentColor, primaryTextColor, 0.65f)
            } else {
                primaryTextColor
            }
            setTextColor(chipLabelColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            background = GradientDrawable().apply {
                setColor(chipBgColor)
                if (highlight) {
                    setStroke(dp(0.75f).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(chipLabelColor, 96))
                }
                cornerRadius = dp(6f)
            }
            val ph = dp(7f).toInt()
            val pv = dp(3.5f).toInt()
            setPadding(ph, pv, ph, pv)
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(5f).toInt()
            }
            setOnClickListener { onClick() }
        }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = ev.rawX
                downRawY = ev.rawY
                startTransX = translationX
                startTransY = translationY
                dragging = false
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                    dragging = true
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startTransX = translationX
                startTransY = translationY
                dragging = false
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    dragging = true
                }
                if (dragging) {
                    translationX = startTransX + dx
                    translationY = startTransY + dy
                    clampTranslation()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!dragging) {
                    setExpanded(!expanded)
                }
                dragging = false
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun applySafeMargin() {
        val lp = layoutParams as? FrameLayout.LayoutParams ?: return
        val margin = dp(10f).toInt()
        val extraBottom = if (bottomObstructionPx > 0) bottomObstructionPx + dp(6f).toInt() else 0
        lp.leftMargin = insetLeft + margin
        lp.topMargin = insetTop + margin
        lp.rightMargin = insetRight + margin
        lp.bottomMargin = insetBottom + margin + extraBottom
        layoutParams = lp
    }

    private fun clampTranslation() {
        val p = parent as? View ?: return
        val pw = p.width
        val ph = p.height
        if (pw <= 0 || ph <= 0 || width <= 0 || height <= 0) return
        val margin = dp(6f)
        val minX = (insetLeft + margin) - left
        val maxX = (pw - insetRight - margin) - right
        val minY = (insetTop + margin) - top
        val maxY = (ph - insetBottom - bottomObstructionPx - margin) - bottom
        translationX = translationX.coerceIn(minOf(minX, maxX), maxOf(minX, maxX))
        translationY = translationY.coerceIn(minOf(minY, maxY), maxOf(minY, maxY))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) {
            refreshNow()
        }
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    private fun dp(value: Float): Float = value * density

    companion object {
        private const val REFRESH_INTERVAL_MS = 500L
        private const val IDLE_FPS_WINDOW_MS = 1200L

        private fun resolveAttrColor(context: Context, attrRes: Int, fallback: Int): Int {
            val tv = TypedValue()
            return if (context.theme.resolveAttribute(attrRes, tv, true)) {
                if (tv.resourceId != 0) {
                    runCatching { context.getColor(tv.resourceId) }.getOrDefault(fallback)
                } else if (tv.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) {
                    tv.data
                } else {
                    fallback
                }
            } else {
                fallback
            }
        }
    }
}
