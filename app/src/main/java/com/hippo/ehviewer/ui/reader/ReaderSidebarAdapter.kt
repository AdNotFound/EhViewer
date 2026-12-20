/*
 * Copyright 2026 AdNotFound *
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

package com.hippo.ehviewer.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import androidx.core.content.ContextCompat
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.data.GalleryPreview
import com.hippo.ehviewer.widget.ReaderSidebarThumb
import com.hippo.glgallery.GalleryView
import com.hippo.yorozuya.SimpleHandler

class ReaderSidebarAdapter(
    context: Context,
    private val callbacks: Callbacks,
) : RecyclerView.Adapter<ReaderSidebarHolder>() {
    private val inflater = LayoutInflater.from(context)
    private val res = context.resources
    private val density = res.displayMetrics.density
    private val colorPrimary = resolveThemeColor(context, androidx.appcompat.R.attr.colorPrimary, Color.WHITE)
    private val textColorSecondary = resolveThemeColor(context, android.R.attr.textColorSecondary, Color.LTGRAY)
    private val selectedContainerColor = ColorUtils.setAlphaComponent(colorPrimary, 36)
    private val activePagePillColor = ColorUtils.setAlphaComponent(colorPrimary, 46)
    private val containerCornerRadiusPx = 8f * density
    private val pagePillCornerRadiusPx = 999f * density

    private var pageCount = 0
    private var currentIndex = -1
    private var previews: Map<Int, GalleryPreview> = emptyMap()
    private var pageStarts: List<Int> = emptyList()
    private var pageStartToPosition: Map<Int, Int> = emptyMap()
    private var pendingPreviewUpdate = false

    init {
        setHasStableIds(true)
    }

    var isHorizontalStrip: Boolean = false

    interface Callbacks {
        val galleryView: GalleryView?
        val isDoublePageMode: Boolean
        val isRTL: Boolean
        fun isAdBlocked(index: Int): Boolean = false
        fun onPageLongClick(pageIndex: Int) {}
    }

    override fun getItemId(position: Int): Long = pageStarts[position].toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ReaderSidebarHolder = ReaderSidebarHolder(
        inflater.inflate(R.layout.item_gallery_sidebar_preview, parent, false),
    )

    @SuppressLint("SetTextI18n")
    override fun onBindViewHolder(holder: ReaderSidebarHolder, position: Int) {
        bindSidebarFull(holder, position)
    }

    override fun onViewRecycled(holder: ReaderSidebarHolder) {
        holder.image.setImageDrawable(null)
        holder.image.tag = null
        holder.image.isActivePage = false
        holder.imageSecondary.setImageDrawable(null)
        holder.imageSecondary.tag = null
        holder.imageSecondary.isActivePage = false
    }

    @SuppressLint("SetTextI18n")
    override fun onBindViewHolder(holder: ReaderSidebarHolder, position: Int, payloads: List<Any>) {
        if (payloads.isNotEmpty()) {
            val hasPreview = payloads.contains(PREVIEW_PAYLOAD)
            val hasIndex = payloads.contains(INDEX_PAYLOAD)
            if (hasPreview) {
                holder.imageRow.isDoublePageMode = callbacks.isDoublePageMode
                holder.imageRow.isHorizontalStrip = isHorizontalStrip
                val pageStart = pageStarts[position]
                val pairSize = (callbacks.galleryView?.getPagePairSize(pageStart) ?: 1).coerceAtLeast(1)
                val pageEnd = minOf(pageCount, pageStart + pairSize)
                if (pageEnd - pageStart > 1 && callbacks.isRTL) {
                    bindSidebarPreview(holder.image, pageStart + 1, previews[pageStart + 1], holder.imageLoading)
                    bindSidebarPreview(holder.imageSecondary, pageStart, previews[pageStart], holder.imageSecondaryLoading)
                } else {
                    bindSidebarPreview(holder.image, pageStart, previews[pageStart], holder.imageLoading)
                    if (pageEnd - pageStart > 1) {
                        bindSidebarPreview(holder.imageSecondary, pageStart + 1, previews[pageStart + 1], holder.imageSecondaryLoading)
                    }
                }
            }
            if (hasIndex) {
                applyActiveState(holder, position == currentIndex)
            }
        } else {
            bindSidebarFull(holder, position)
        }
    }

    @SuppressLint("SetTextI18n")
    private fun bindSidebarFull(holder: ReaderSidebarHolder, position: Int) {
        applyOrientationLayout(holder, isHorizontalStrip)
        holder.imageRow.isDoublePageMode = callbacks.isDoublePageMode
        holder.imageRow.isHorizontalStrip = isHorizontalStrip
        val pageStart = pageStarts[position]
        val pairSize = (callbacks.galleryView?.getPagePairSize(pageStart) ?: 1).coerceAtLeast(1)
        val pageEnd = minOf(pageCount, pageStart + pairSize)
        if (pageEnd - pageStart > 1 && callbacks.isRTL) {
            bindSidebarPreview(holder.image, pageStart + 1, previews[pageStart + 1], holder.imageLoading)
            holder.image.contentDescription = res.getString(R.string.reader_sidebar_page, pageStart + 2)
        } else {
            bindSidebarPreview(holder.image, pageStart, previews[pageStart], holder.imageLoading)
            holder.image.contentDescription = res.getString(R.string.reader_sidebar_page, pageStart + 1)
        }
        if (pageEnd - pageStart > 1) {
            holder.imageLeadingSpace.visibility = View.GONE
            holder.imageTrailingSpace.visibility = View.GONE
            holder.imageSecondarySlot.visibility = View.VISIBLE
            holder.imageGap.visibility = View.VISIBLE
            if (callbacks.isRTL) {
                bindSidebarPreview(holder.imageSecondary, pageStart, previews[pageStart], holder.imageSecondaryLoading)
                holder.imageSecondary.contentDescription = res.getString(R.string.reader_sidebar_page, pageStart + 1)
            } else {
                bindSidebarPreview(holder.imageSecondary, pageStart + 1, previews[pageStart + 1], holder.imageSecondaryLoading)
                holder.imageSecondary.contentDescription = res.getString(R.string.reader_sidebar_page, pageStart + 2)
            }
        } else {
            holder.imageSecondary.resetClip()
            holder.imageSecondary.setImageDrawable(null)
            holder.imageSecondary.setBackgroundResource(0)
            holder.imageSecondaryLoading.visibility = View.GONE
            holder.imageLeadingSpace.visibility = View.VISIBLE
            holder.imageTrailingSpace.visibility = View.VISIBLE
            holder.imageSecondarySlot.visibility = View.GONE
            holder.imageGap.visibility = View.GONE
        }
        holder.text.text = if (pageEnd - pageStart > 1) {
            "${pageStart + 1}-$pageEnd"
        } else {
            (pageStart + 1).toString()
        }
        holder.itemView.alpha = 1f
        applyActiveState(holder, position == currentIndex)
        val isDouble = pageEnd - pageStart > 1
        val primaryPage = if (isDouble && callbacks.isRTL) pageStart + 1 else pageStart
        val secondaryPage = if (callbacks.isRTL) pageStart else pageStart + 1
        val jumpToPage = View.OnClickListener { view ->
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            callbacks.galleryView?.setCurrentPage(pageStart)
        }
        holder.itemView.setOnClickListener(jumpToPage)
        holder.itemView.setOnLongClickListener {
            callbacks.onPageLongClick(primaryPage)
            true
        }
        holder.imageSlot.setOnClickListener(jumpToPage)
        holder.imageSlot.setOnLongClickListener {
            callbacks.onPageLongClick(primaryPage)
            true
        }
        if (isDouble) {
            holder.imageSecondarySlot.setOnClickListener(jumpToPage)
            holder.imageSecondarySlot.setOnLongClickListener {
                callbacks.onPageLongClick(secondaryPage)
                true
            }
        } else {
            holder.imageSecondarySlot.setOnClickListener(null)
            holder.imageSecondarySlot.setOnLongClickListener(null)
        }
    }

    private fun applyOrientationLayout(holder: ReaderSidebarHolder, horizontal: Boolean) {
        val marginPx = (4f * density).toInt()
        (holder.itemView.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            val desiredW = if (horizontal) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT
            val desiredH = if (horizontal) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
            val desiredBottom = if (horizontal) 0 else marginPx
            val desiredEnd = if (horizontal) marginPx else 0
            if (lp.width != desiredW || lp.height != desiredH || lp.bottomMargin != desiredBottom || lp.marginEnd != desiredEnd) {
                lp.width = desiredW
                lp.height = desiredH
                lp.bottomMargin = desiredBottom
                lp.marginEnd = desiredEnd
                holder.itemView.layoutParams = lp
            }
        }
        (holder.itemContainer.layoutParams as? ViewGroup.LayoutParams)?.let { lp ->
            val desiredW = if (horizontal) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT
            val desiredH = if (horizontal) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
            if (lp.width != desiredW || lp.height != desiredH) {
                lp.width = desiredW
                lp.height = desiredH
                holder.itemContainer.layoutParams = lp
            }
        }
        (holder.imageRow.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val desiredW = if (horizontal) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT
            val desiredH = if (horizontal) 0 else ViewGroup.LayoutParams.WRAP_CONTENT
            val desiredWeight = if (horizontal) 1f else 0f
            if (lp.width != desiredW || lp.height != desiredH || lp.weight != desiredWeight) {
                lp.width = desiredW
                lp.height = desiredH
                lp.weight = desiredWeight
                holder.imageRow.layoutParams = lp
            }
        }
    }

    private fun applyActiveState(holder: ReaderSidebarHolder, activated: Boolean) {
        holder.itemContainer.background = if (activated) {
            createRoundedDrawable(selectedContainerColor, containerCornerRadiusPx)
        } else {
            null
        }
        holder.image.isActivePage = activated
        holder.imageSecondary.isActivePage = activated
        val slotAlpha = if (activated) 1f else INACTIVE_THUMB_ALPHA
        holder.imageSlot.alpha = slotAlpha
        holder.imageSecondarySlot.alpha = slotAlpha
        holder.text.setTypeface(null, if (activated) Typeface.BOLD else Typeface.NORMAL)
        holder.text.setTextColor(if (activated) colorPrimary else textColorSecondary)
        holder.text.background = if (activated) {
            createRoundedDrawable(activePagePillColor, pagePillCornerRadiusPx)
        } else {
            null
        }
    }

    fun getPageLabelForPosition(position: Int): String? {
        if (position !in pageStarts.indices || pageCount <= 0) return null
        val pageStart = pageStarts[position]
        val pairSize = (callbacks.galleryView?.getPagePairSize(pageStart) ?: 1).coerceAtLeast(1)
        val pageEnd = minOf(pageCount, pageStart + pairSize)
        val range = if (pageEnd - pageStart > 1) "${pageStart + 1}-$pageEnd" else "${pageStart + 1}"
        return "$range / $pageCount"
    }

    override fun getItemCount(): Int = pageStarts.size

    fun updateData(
        pageCount: Int,
        previews: Map<Int, GalleryPreview>,
        pageStarts: List<Int>,
        isUserScrolling: Boolean,
        currentPageIndex: Int,
    ): Boolean {
        val oldPageStarts = this.pageStarts
        this.pageCount = pageCount
        this.previews = previews
        if (oldPageStarts == pageStarts) {
            if (isUserScrolling) {
                pendingPreviewUpdate = true
            } else {
                pendingPreviewUpdate = false
                notifyItemRangeChanged(0, pageStarts.size, PREVIEW_PAYLOAD)
            }
            return false
        } else if (isUserScrolling) {
            return true
        } else {
            applyDiff(pageStarts, currentPageIndex)
            notifyItemRangeChanged(0, pageStarts.size, PREVIEW_PAYLOAD)
            return false
        }
    }

    fun flushPendingData(newPageStarts: List<Int>?, currentPageIndex: Int) {
        if (newPageStarts != null) {
            applyDiff(newPageStarts, currentPageIndex)
            notifyItemRangeChanged(0, pageStarts.size, PREVIEW_PAYLOAD)
        } else if (pendingPreviewUpdate) {
            pendingPreviewUpdate = false
            notifyItemRangeChanged(0, pageStarts.size, PREVIEW_PAYLOAD)
        }
    }

    fun hasPendingPreviewUpdate(): Boolean = pendingPreviewUpdate

    private fun applyDiff(newPageStarts: List<Int>, currentPageIndex: Int) {
        val oldPageStarts = this.pageStarts
        val oldCurrentIndex = this.currentIndex
        val oldPageCount = this.pageCount
        val currentAlignedIndex = callbacks.galleryView?.getPagePairStart(currentPageIndex) ?: currentPageIndex
        this.pageStarts = newPageStarts
        this.pageStartToPosition = newPageStarts.withIndex().associate { (position, pageStart) -> pageStart to position }
        this.currentIndex = pageStartToPosition[currentAlignedIndex] ?: pageStarts.indexOfLast { it <= currentAlignedIndex }.takeIf { it >= 0 } ?: -1
        val newCurrentIndex = this.currentIndex
        val diff = DiffUtil.calculateDiff(
            object : DiffUtil.Callback() {
                override fun getOldListSize() = oldPageStarts.size
                override fun getNewListSize() = newPageStarts.size
                override fun areItemsTheSame(oldPos: Int, newPos: Int) = oldPageStarts[oldPos] == newPageStarts[newPos]
                override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean {
                    val wasActive = oldPos == oldCurrentIndex
                    val isActive = newPos == newCurrentIndex
                    if (wasActive != isActive) return false
                    val oldStart = oldPageStarts[oldPos]
                    val newStart = newPageStarts[newPos]
                    val oldPairSize = if (oldPos + 1 < oldPageStarts.size) oldPageStarts[oldPos + 1] - oldStart else oldPageCount - oldStart
                    val newPairSize = if (newPos + 1 < newPageStarts.size) newPageStarts[newPos + 1] - newStart else pageCount - newStart
                    return oldPairSize == newPairSize
                }
            },
            true,
        )
        diff.dispatchUpdatesTo(this)
    }

    fun updateCurrentIndex(index: Int) {
        val newIndex = pageStartToPosition[index] ?: pageStarts.indexOfLast { it <= index }.takeIf { it >= 0 } ?: -1
        if (currentIndex == newIndex) return
        val oldIndex = currentIndex
        currentIndex = newIndex
        if (oldIndex in pageStarts.indices) {
            notifyItemChanged(oldIndex, INDEX_PAYLOAD)
        }
        if (currentIndex in pageStarts.indices) {
            notifyItemChanged(currentIndex, INDEX_PAYLOAD)
        }
    }

    fun getCurrentAdapterPosition(): Int = currentIndex

    fun notifyPageChanged(page: Int) {
        notifyPageChanged(null, page)
    }

    fun notifyPageChanged(recyclerView: RecyclerView?, page: Int) {
        val updateAction = Runnable {
            val pos = pageStarts.indexOfLast { it <= page }
            if (pos in pageStarts.indices) {
                val pageStart = pageStarts[pos]
                val pairSize = (callbacks.galleryView?.getPagePairSize(pageStart) ?: 1).coerceAtLeast(1)
                if (page < pageStart + pairSize) {
                    if (recyclerView != null && recyclerView.isComputingLayout) {
                        recyclerView.post {
                            if (pos in pageStarts.indices) {
                                notifyItemChanged(pos, PREVIEW_PAYLOAD)
                            }
                        }
                    } else {
                        notifyItemChanged(pos, PREVIEW_PAYLOAD)
                    }
                }
            }
        }

        if (recyclerView != null) {
            recyclerView.post(updateAction)
        } else {
            SimpleHandler.getInstance().post(updateAction)
        }
    }

    fun restoreVisiblePreviews(recyclerView: RecyclerView) {
        if (pageStarts.isEmpty()) {
            return
        }
        if (recyclerView.isComputingLayout) {
            recyclerView.post { restoreVisiblePreviews(recyclerView) }
            return
        }
        for (i in 0 until recyclerView.childCount) {
            val child = recyclerView.getChildAt(i) ?: continue
            val holder = recyclerView.getChildViewHolder(child) as? ReaderSidebarHolder ?: continue
            val position = holder.bindingAdapterPosition
            if (position == RecyclerView.NO_POSITION || position !in pageStarts.indices) {
                continue
            }
            val pageStart = pageStarts[position]
            val pairSize = (callbacks.galleryView?.getPagePairSize(pageStart) ?: 1).coerceAtLeast(1)
            if (pairSize > 1 && callbacks.isRTL) {
                restoreSidebarPreviewIfNeeded(holder.image, pageStart + 1, previews[pageStart + 1], holder.imageLoading)
                restoreSidebarPreviewIfNeeded(holder.imageSecondary, pageStart, previews[pageStart], holder.imageSecondaryLoading)
            } else {
                restoreSidebarPreviewIfNeeded(holder.image, pageStart, previews[pageStart], holder.imageLoading)
                if (pairSize > 1) {
                    restoreSidebarPreviewIfNeeded(holder.imageSecondary, pageStart + 1, previews[pageStart + 1], holder.imageSecondaryLoading)
                }
            }
        }
    }

    private fun restoreSidebarPreviewIfNeeded(
        view: ReaderSidebarThumb,
        pageIndex: Int,
        preview: GalleryPreview?,
        loadingView: ProgressBar? = null,
    ) {
        if (Settings.stripExtraneousAds && callbacks.isAdBlocked(pageIndex)) {
            val blockedTag = -pageIndex - 1
            if (view.tag == blockedTag && view.drawable != null) return
            bindSidebarPreview(view, pageIndex, preview, loadingView)
            return
        }
        if (preview == null || (view.drawable != null && !isErrorState(view))) {
            return
        }
        bindSidebarPreview(view, pageIndex, preview, loadingView)
    }

    private fun isErrorState(view: ReaderSidebarThumb): Boolean = view.isClickable || view.isLongClickable

    private fun bindSidebarPreview(
        view: ReaderSidebarThumb,
        pageIndex: Int,
        preview: GalleryPreview?,
        loadingView: ProgressBar? = null,
    ) {
        if (Settings.stripExtraneousAds && callbacks.isAdBlocked(pageIndex)) {
            val blockedTag = -pageIndex - 1
            if (view.tag == blockedTag && view.drawable != null) return
            view.tag = blockedTag
            view.resetForReuse()
            view.visibility = View.VISIBLE
            view.setBackgroundResource(R.drawable.bg_reader_sidebar_placeholder)
            view.resetSidebarAspect()
            loadingView?.visibility = View.GONE
            view.setOnLoadingStateChangeListener(null)
            view.loadAdBlocked()
            return
        }
        if (preview != null) {
            if (view.tag == preview.position && view.drawable != null && !isErrorState(view)) return
            view.tag = preview.position
            if (view.drawable != null) view.setImageDrawable(null)
            view.resetForReuse()
            view.visibility = View.VISIBLE
            view.setBackgroundResource(0)
            if (preview.hasClipAspect()) {
                view.applySidebarAspect(preview.clipWidth, preview.clipHeight)
            } else if (preview.hasPreviewAspect()) {
                view.applySidebarAspect(preview.previewWidth, preview.previewHeight)
            } else {
                view.resetSidebarAspect()
            }
            loadingView?.visibility = View.GONE
            view.setOnLoadingStateChangeListener { isLoading ->
                loadingView?.visibility = if (isLoading) View.VISIBLE else View.GONE
            }
            if (preview.hasClipAspect()) {
                preview.load(view)
            } else if (preview.offsetY == Int.MIN_VALUE && (preview.hasPreviewAspect() || preview.isLocalSource)) {
                view.resetClip()
                preview.load(view)
            } else {
                view.resetClip()
                view.setImageDrawable(null)
            }
        } else {
            view.tag = null
            view.visibility = View.VISIBLE
            view.resetSidebarAspect()
            view.resetClip()
            view.setImageDrawable(null)
            view.setBackgroundResource(0)
            loadingView?.visibility = View.GONE
            view.setOnLoadingStateChangeListener(null)
        }
    }

    private fun createRoundedDrawable(color: Int, cornerRadiusPx: Float): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(color)
        cornerRadius = cornerRadiusPx
    }

    companion object {
        private const val PREVIEW_PAYLOAD = "preview"
        private const val INDEX_PAYLOAD = "index"
        private const val INACTIVE_THUMB_ALPHA = 0.90f

        private fun resolveThemeColor(context: Context, attr: Int, fallback: Int): Int {
            val tv = TypedValue()
            if (context.theme.resolveAttribute(attr, tv, true)) {
                return if (tv.resourceId != 0) {
                    ContextCompat.getColor(context, tv.resourceId)
                } else {
                    tv.data
                }
            }
            return fallback
        }
    }
}
