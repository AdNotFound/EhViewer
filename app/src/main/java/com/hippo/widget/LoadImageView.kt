/*
 * Copyright 2015-2016 Hippo Seven
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.hippo.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.util.AttributeSet
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.IntDef
import androidx.core.content.ContextCompat
import coil3.imageLoader
import coil3.load
import coil3.request.Disposable
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Size
import coil3.size.SizeResolver
import coil3.transition.CrossfadeDrawable
import com.hippo.drawable.PreciselyClipDrawable
import com.hippo.ehviewer.R

open class LoadImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FixedAspectImageView(context, attrs, defStyleAttr),
    View.OnClickListener,
    View.OnLongClickListener {
    private var mOffsetX = Int.MIN_VALUE
    private var mOffsetY = Int.MIN_VALUE
    private var mClipWidth = Int.MIN_VALUE
    private var mClipHeight = Int.MIN_VALUE
    private var mKey: String? = null
    private var mUrl: String? = null
    private var mCrossfade = true
    private var mHardware = true
    private var mOnLoadingStateChangeListener: OnLoadingStateChangeListener? = null
    private var mDisposable: Disposable? = null
    private var mIsAdBlocked = false
    private var mIsLoading = false
    private var mNeedReloadOnAttach = false
    private var mLastLoadFailed = false
    val isAdBlocked: Boolean
        get() = mIsAdBlocked

    // Generation counter for guarding against stale Coil deliveries.
    // Each load() call increments this. setImageDrawable() only applies the clip
    // when the generation matches, preventing a recycled ViewHolder from displaying
    // a sprite sheet from a previous binding (clipped to the wrong position).
    private var mLoadGeneration = 0L
    private var mPendingClipGeneration = 0L
    private var mPendingClipOffsetX = Int.MIN_VALUE
    private var mPendingClipOffsetY = Int.MIN_VALUE
    private var mPendingClipWidth = Int.MIN_VALUE
    private var mPendingClipHeight = Int.MIN_VALUE
    private var mMaxTargetSizePx: Int? = null

    fun interface OnLoadingStateChangeListener {
        fun onLoadingStateChanged(isLoading: Boolean)
    }

    fun setOnLoadingStateChangeListener(listener: OnLoadingStateChangeListener?) {
        mOnLoadingStateChangeListener = listener
    }

    @RetryType
    private val mRetryType: Int =
        context.obtainStyledAttributes(attrs, R.styleable.LoadImageView, defStyleAttr, 0).run {
            getInt(R.styleable.LoadImageView_retryType, 0).also { recycle() }
        }

    private fun setRetry(canRetry: Boolean) {
        when (mRetryType) {
            RETRY_TYPE_CLICK -> {
                setOnClickListener(if (canRetry) this else null)
                isClickable = canRetry
            }

            RETRY_TYPE_LONG_CLICK -> {
                setOnLongClickListener(if (canRetry) this else null)
                isLongClickable = canRetry
            }

            RETRY_TYPE_NONE -> {}
        }
    }

    private fun canRetry(): Boolean = when (mRetryType) {
        RETRY_TYPE_CLICK -> isClickable
        RETRY_TYPE_LONG_CLICK -> isLongClickable
        else -> false
    }

    fun setClip(offsetX: Int, offsetY: Int, clipWidth: Int, clipHeight: Int) {
        mOffsetX = offsetX
        mOffsetY = offsetY
        mClipWidth = clipWidth
        mClipHeight = clipHeight
    }

    fun resetClip() {
        mIsAdBlocked = false
        mIsLoading = false
        mNeedReloadOnAttach = false
        mLastLoadFailed = false
        val oldUrl = mUrl
        mKey = null
        mUrl = null
        if (oldUrl != null) {
            urlRegistry.remove(oldUrl, this)
        }
        setRetry(false)
        mOffsetX = Int.MIN_VALUE
        mOffsetY = Int.MIN_VALUE
        mClipWidth = Int.MIN_VALUE
        mClipHeight = Int.MIN_VALUE
        mPendingClipOffsetX = Int.MIN_VALUE
        mPendingClipOffsetY = Int.MIN_VALUE
        mPendingClipWidth = Int.MIN_VALUE
        mPendingClipHeight = Int.MIN_VALUE
        // Bump only mLoadGeneration (NOT mPendingClipGeneration) so that any
        // in-flight Coil delivery from a previous load() sees a generation
        // mismatch and is rejected. Without this, a stale delivery would pass
        // the mPendingClipGeneration == mLoadGeneration check and display
        // the sprite sheet unclipped because mPendingClipOffsetX was just
        // cleared to Int.MIN_VALUE.
        mLoadGeneration++
    }

    fun load(
        key: String,
        url: String,
        crossfade: Boolean = true,
        hardware: Boolean = true,
        maxTargetSizePx: Int? = null,
    ) {
        mIsAdBlocked = false
        mIsLoading = true
        mNeedReloadOnAttach = false
        mLastLoadFailed = false
        setRetry(false)
        // Bump generation before disposing the previous request so any async onCancel
        // from the disposed request cannot clobber the new request's retry/loading state.
        val requestGeneration = ++mLoadGeneration
        mDisposable?.dispose()
        mDisposable = null
        val oldUrl = mUrl
        mKey = key
        mUrl = url
        mCrossfade = crossfade
        mHardware = hardware
        mMaxTargetSizePx = maxTargetSizePx
        if (oldUrl != null && oldUrl != url) {
            urlRegistry.remove(oldUrl, this)
        }
        urlRegistry.add(url, this)
        // Snapshot the current clip state and generation for this request.
        // setImageDrawable() will use these values to guard against stale
        // Coil deliveries (e.g. from a recycled ViewHolder's previous binding).
        mPendingClipGeneration = requestGeneration
        mPendingClipOffsetX = mOffsetX
        mPendingClipOffsetY = mOffsetY
        mPendingClipWidth = mClipWidth
        mPendingClipHeight = mClipHeight
        mDisposable = load(url) {
            // https://coil-kt.github.io/coil/recipes/#shared-element-transitions
            allowHardware(hardware)
            placeholderMemoryCacheKey(key)
            memoryCacheKey(key)
            diskCacheKey(key)
            if (maxTargetSizePx != null && maxTargetSizePx > 0) {
                size(Size(maxTargetSizePx, maxTargetSizePx))
                precision(Precision.INEXACT)
            } else {
                size(SizeResolver.ORIGINAL)
            }
            if (!crossfade) crossfade(false)
            listener(
                onStart = {
                    if (requestGeneration == mLoadGeneration) {
                        setRetry(false)
                        mOnLoadingStateChangeListener?.onLoadingStateChanged(true)
                    }
                },
                onCancel = {
                    if (requestGeneration == mLoadGeneration) {
                        mIsLoading = false
                        setRetry(true)
                        mOnLoadingStateChangeListener?.onLoadingStateChanged(false)
                    }
                },
                onError = { _, _ ->
                    if (requestGeneration == mLoadGeneration) {
                        mIsLoading = false
                        mLastLoadFailed = true
                        val errorDrawable = ContextCompat.getDrawable(context, R.drawable.image_failed)
                        onPreSetImageDrawable(errorDrawable, true)
                        super.setImageDrawable(errorDrawable)
                        setRetry(true)
                        mOnLoadingStateChangeListener?.onLoadingStateChanged(false)
                    }
                },
                onSuccess = { _, _ ->
                    if (requestGeneration == mLoadGeneration) {
                        mIsLoading = false
                        mLastLoadFailed = false
                        setRetry(false)
                        mOnLoadingStateChangeListener?.onLoadingStateChanged(false)
                    }
                },
            )
        }
    }

    fun load(@DrawableRes id: Int) {
        mIsAdBlocked = false
        mIsLoading = false
        mNeedReloadOnAttach = false
        mLastLoadFailed = false
        val requestGeneration = ++mLoadGeneration
        mPendingClipGeneration = requestGeneration
        mPendingClipOffsetX = Int.MIN_VALUE
        mPendingClipOffsetY = Int.MIN_VALUE
        mPendingClipWidth = Int.MIN_VALUE
        mPendingClipHeight = Int.MIN_VALUE
        mDisposable?.dispose()
        mDisposable = null
        val oldUrl = mUrl
        mKey = null
        mUrl = null
        if (oldUrl != null) {
            urlRegistry.remove(oldUrl, this)
        }
        setRetry(false)
        onPreSetImageResource(id, true)
        setImageResource(id)
    }

    fun loadAdBlocked() {
        mLoadGeneration++
        mPendingClipGeneration = -1L
        mDisposable?.dispose()
        mDisposable = null
        resetClip()
        mIsAdBlocked = true
        val blockedDrawable = ContextCompat.getDrawable(context, R.drawable.image_ad_blocked)
        onPreSetImageDrawable(blockedDrawable, true)
        scaleType = ScaleType.CENTER_INSIDE
        super.setImageDrawable(blockedDrawable)
        setRetry(false)
        mOnLoadingStateChangeListener?.onLoadingStateChanged(false)
    }

    private fun reload() {
        val url = mUrl ?: return
        val targets = urlRegistry.snapshot(url)
        val clearedDiskKeys = HashSet<String>(2)
        var reloadedSelf = false
        for (view in targets) {
            if (view === this) {
                reloadedSelf = true
            }
            if (view.canRetry()) {
                view.reloadSelf(clearedDiskKeys)
            }
        }
        if (!reloadedSelf && canRetry()) {
            reloadSelf(clearedDiskKeys)
        }
    }

    private fun reloadSelf(clearedDiskKeys: MutableSet<String>) {
        val key = mKey ?: return
        val url = mUrl ?: return
        if (mLastLoadFailed && clearedDiskKeys.add(key)) {
            context.imageLoader.diskCache?.remove(key)
        }
        load(key, url, mCrossfade, mHardware, mMaxTargetSizePx)
    }

    override fun setImageDrawable(drawable: Drawable?) {
        if (drawable == null) {
            mIsAdBlocked = false
            super.setImageDrawable(null)
            return
        }
        if (mIsAdBlocked) {
            return
        }
        var newDrawable = drawable
        // Guard against stale Coil deliveries from a previous load() call.
        // When a ViewHolder is recycled and reused, the old Coil request may
        // complete after the new load() has started. The old request delivers
        // a sprite sheet clipped to the NEW position (wrong content).
        // Detect this via generation mismatch and clear the drawable instead.
        if (mPendingClipGeneration != mLoadGeneration) {
            return
        }
        if (Int.MIN_VALUE != mPendingClipOffsetX) {
            newDrawable =
                PreciselyClipDrawable(newDrawable, mPendingClipOffsetX, mPendingClipOffsetY, mPendingClipWidth, mPendingClipHeight)
        }
        onPreSetImageDrawable(newDrawable, true)
        super.setImageDrawable(newDrawable)
        mOnLoadingStateChangeListener?.onLoadingStateChanged(false)
    }

    override fun getDrawable(): Drawable? {
        var newDrawable = super.getDrawable()
        if (newDrawable is PreciselyClipDrawable) {
            newDrawable = newDrawable.drawable
        }
        return newDrawable
    }

    private tailrec fun unwrapBitmapDrawable(d: Drawable?): BitmapDrawable? = when (d) {
        is BitmapDrawable -> d
        is CrossfadeDrawable -> unwrapBitmapDrawable(d.end)
        is DrawableWrapper -> unwrapBitmapDrawable(d.drawable)
        else -> null
    }

    fun extractDisplayedBitmap(): Bitmap? {
        if (mIsAdBlocked) return null
        val raw = unwrapBitmapDrawable(drawable)?.bitmap?.takeUnless { it.isRecycled } ?: return null
        val src = if (raw.config == Bitmap.Config.HARDWARE) {
            raw.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        } else {
            raw
        }
        val hasClip = mPendingClipOffsetX >= 0 && mPendingClipOffsetY >= 0 &&
            mPendingClipWidth > 0 && mPendingClipHeight > 0 &&
            mPendingClipOffsetX + mPendingClipWidth <= src.width &&
            mPendingClipOffsetY + mPendingClipHeight <= src.height
        return if (hasClip) {
            val clipped = Bitmap.createBitmap(src, mPendingClipOffsetX, mPendingClipOffsetY, mPendingClipWidth, mPendingClipHeight)
            // createBitmap may return src itself when the clip covers the whole
            // bitmap; the caller recycles the result, so never hand out src/raw.
            val result = if (clipped === src) src.copy(src.config ?: Bitmap.Config.ARGB_8888, false) else clipped
            if (src !== raw && src !== result) src.recycle()
            result
        } else if (src !== raw) {
            src
        } else {
            src.copy(src.config ?: Bitmap.Config.ARGB_8888, false)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val url = mUrl ?: return
        urlRegistry.add(url, this)
        if (mNeedReloadOnAttach) {
            mNeedReloadOnAttach = false
            val key = mKey ?: return
            load(key, url, mCrossfade, mHardware, mMaxTargetSizePx)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (mIsLoading) {
            mNeedReloadOnAttach = true
        }
        mDisposable?.dispose()
        mDisposable = null
        mUrl?.let { urlRegistry.remove(it, this) }
    }

    override fun onClick(v: View) {
        reload()
    }

    override fun onLongClick(v: View): Boolean {
        reload()
        return true
    }

    open fun onPreSetImageDrawable(drawable: Drawable?, isTarget: Boolean) {}

    open fun onPreSetImageResource(resId: Int, isTarget: Boolean) {}

    @IntDef(RETRY_TYPE_NONE, RETRY_TYPE_CLICK, RETRY_TYPE_LONG_CLICK)
    @Retention(AnnotationRetention.SOURCE)
    private annotation class RetryType

    companion object {
        const val RETRY_TYPE_NONE = 0
        const val RETRY_TYPE_CLICK = 1
        const val RETRY_TYPE_LONG_CLICK = 2

        internal val urlRegistry = SharedUrlRegistry<LoadImageView>()
    }
}

/**
 * Tracks live targets per URL using weak keys without wrapping entries in an
 * unreferenced WeakReference, and prunes empty URL buckets automatically.
 */
internal class SharedUrlRegistry<T : Any> {
    private val map = HashMap<String, MutableSet<T>>()

    @Synchronized
    fun add(url: String, target: T) {
        val set = map.getOrPut(url) {
            java.util.Collections.newSetFromMap(java.util.WeakHashMap())
        }
        set.add(target)
    }

    @Synchronized
    fun remove(url: String, target: T) {
        val set = map[url] ?: return
        set.remove(target)
        if (set.isEmpty()) {
            map.remove(url)
        }
    }

    @Synchronized
    fun snapshot(url: String): List<T> {
        val set = map[url] ?: return emptyList()
        val list = set.toList()
        if (list.isEmpty()) {
            map.remove(url)
        }
        return list
    }

    @Synchronized
    fun bucketCount(): Int = map.size
}
