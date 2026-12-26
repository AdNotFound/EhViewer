/*
 * Copyright 2016 Hippo Seven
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
package com.hippo.glgallery

import androidx.annotation.CallSuper
import androidx.annotation.IntDef
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.memory.CacheBudget
import com.hippo.ehviewer.memory.MemoryGovernor
import com.hippo.ehviewer.memory.PressureLevel
import com.hippo.glview.glrenderer.GLCanvas
import com.hippo.glview.image.ImageWrapper
import com.hippo.glview.view.GLRoot
import com.hippo.glview.view.GLRoot.OnGLIdleListener
import com.hippo.image.Image
import com.hippo.yorozuya.ConcurrentPool
import com.hippo.yorozuya.MathUtils
import com.hippo.yorozuya.collect.SieveCache

abstract class GalleryProvider {
    private val mNotifyTaskPool = ConcurrentPool<NotifyTask>(5)
    private val mPendingProgress = mutableMapOf<Int, NotifyTask>()

    @Volatile
    private var mImageCacheSizeCap = 1

    @Volatile
    private var mAnimatedCacheLimitBytes = 0L

    @Volatile
    private var mCriticalPressure = false

    @Volatile
    private var mStopped = false

    private val mAnimatedCacheLock = Any()
    private val mAnimatedCacheEntries = LinkedHashMap<Int, Long>(16, 0.75f, true)
    private var mAnimatedCacheBytes = 0L

    private val mImageCache = SieveCache<Int, ImageWrapper>(
        maxSize = mImageCacheSizeCap,
        sizeOf = { _, v ->
            val cap = mImageCacheSizeCap.coerceAtLeast(1).toLong()
            v.estimatedNativeBytes.coerceIn(1L, cap).toInt()
        },
        onEntryRemoved = { k, o, _, _ ->
            if (o.animated) {
                synchronized(mAnimatedCacheLock) {
                    val removedBytes = mAnimatedCacheEntries.remove(k)
                    if (removedBytes != null) {
                        mAnimatedCacheBytes = (mAnimatedCacheBytes - removedBytes).coerceAtLeast(0L)
                    }
                }
            }
            o.release()
        },
    )
    private val mBudgetHandle: AutoCloseable = MemoryGovernor.manage(::applyBudget)
    private val mPreloads = MathUtils.clamp(Settings.preloadImage, 0, 100)

    @Volatile
    private var mListener: Listener? = null

    @Volatile
    private var mGLRoot: GLRoot? = null

    abstract suspend fun awaitReady(): Boolean

    abstract val isReady: Boolean

    abstract fun start()

    @CallSuper
    open fun stop() {
        mStopped = true
        mBudgetHandle.close()
        mImageCache.evictAll()
    }

    fun setGLRoot(glRoot: GLRoot) {
        mGLRoot = glRoot
    }

    abstract val size: Int
    abstract fun getImageUrl(index: Int): String?

    private var lastAnchorIndex = -1
    private var lastForward = true
    private var lastVisiblePages: Set<Int> = emptySet()
    private var lastAdjacentPages: Set<Int> = emptySet()

    @JvmOverloads
    fun request(index: Int, isVisible: Boolean = true) {
        val cached = synchronized(mImageCache) {
            mImageCache[index]?.takeIf { it.obtain() }
        }
        if (cached != null) {
            if (cached.animated) {
                synchronized(mAnimatedCacheLock) {
                    mAnimatedCacheEntries[index]
                }
            }
            notifyPageSucceed(index, cached)
            return
        }
        onRequest(index, isVisible)
    }

    fun updatePageWindow(anchorIndex: Int, visiblePages: Set<Int>, adjacentPages: Set<Int>) {
        if (anchorIndex == lastAnchorIndex &&
            visiblePages == lastVisiblePages &&
            adjacentPages == lastAdjacentPages
        ) {
            return
        }
        val forward = if (lastAnchorIndex < 0) {
            true
        } else if (anchorIndex != lastAnchorIndex) {
            anchorIndex > lastAnchorIndex
        } else {
            lastForward
        }
        lastAnchorIndex = anchorIndex
        lastForward = forward
        lastVisiblePages = visiblePages.toSet()
        lastAdjacentPages = adjacentPages.toSet()

        val preloadRange = if (anchorIndex >= 0 && size > 0) {
            if (forward) {
                anchorIndex + 1..(anchorIndex + mPreloads).coerceAtMost(size - 1)
            } else {
                anchorIndex - 1 downTo (anchorIndex - mPreloads).coerceAtLeast(0)
            }
        } else {
            IntRange.EMPTY
        }
        val preloadList = preloadRange.filter { mImageCache[it] == null }
        val keepStart = (if (anchorIndex >= 0) anchorIndex - mPreloads - 12 else 0).coerceAtLeast(0)
        val keepEnd = if (anchorIndex >= 0) anchorIndex + mPreloads + 12 else Int.MAX_VALUE
        updateWindow(lastVisiblePages, lastAdjacentPages, preloadList, keepStart to keepEnd)
    }

    fun forceRequest(index: Int) {
        onForceRequest(index)
    }

    fun removeCache(index: Int) {
        mImageCache.remove(index)
    }

    protected open fun updateWindow(
        visiblePages: Set<Int>,
        adjacentPages: Set<Int>,
        preloadPages: List<Int>,
        keepBounds: Pair<Int, Int>,
    ) {}

    protected open fun onRequest(index: Int, isVisible: Boolean) {
        onRequest(index)
    }

    protected abstract fun onRequest(index: Int)

    protected abstract fun onForceRequest(index: Int)

    fun cancelRequest(index: Int) {
        onCancelRequest(index)
    }

    protected abstract fun onCancelRequest(index: Int)

    fun setListener(listener: Listener?) {
        mListener = listener
    }

    fun onTrimMemory(@Suppress("UNUSED_PARAMETER") level: Int) {
        // Memory pressure and foreground restoration are coordinated by MemoryGovernor.
    }

    private fun applyBudget(budget: CacheBudget) {
        if (mStopped) return
        if (budget.pressure == PressureLevel.CRITICAL || budget.galleryImageBytes <= 0L) {
            mCriticalPressure = true
            mAnimatedCacheLimitBytes = 0L
            mImageCache.evictAll()
            return
        }
        val targetImageSize = budget.galleryImageBytes.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        mCriticalPressure = false
        mAnimatedCacheLimitBytes = budget.galleryAnimatedBytes
        synchronized(mImageCache) {
            mImageCacheSizeCap = targetImageSize
            mImageCache.resize(targetImageSize)
        }
        trimAnimatedCache(budget.galleryAnimatedBytes, keepIndex = -1)
    }

    fun notifyDataChanged(index: Int) {
        notify(NotifyTask.TYPE_DATA_CHANGED, index, 0.0f, null, null)
    }

    fun notifyPageWait(index: Int) {
        notify(NotifyTask.TYPE_WAIT, index, 0.0f, null, null)
    }

    fun notifyPagePercent(index: Int, percent: Float) {
        notify(NotifyTask.TYPE_PERCENT, index, percent, null, null)
    }

    fun notifyPageSucceed(index: Int, image: Image) {
        if (mStopped) {
            image.recycle()
            return
        }
        val imageWrapper = ImageWrapper(image)
        var stoppedDuringPut = false
        var shouldTrimAnimated = false
        var obtainedForDispatch = false
        synchronized(mImageCache) {
            if (mStopped) {
                stoppedDuringPut = true
            } else {
                // Hold the dispatch reference before inserting into mImageCache so immediate
                // eviction inside SieveCache.put() or concurrent pressure trims cannot recycle
                // the image before it reaches the UI.
                obtainedForDispatch = imageWrapper.obtain()
                if (obtainedForDispatch && !mCriticalPressure && imageWrapper.obtain()) {
                    mImageCache.put(index, imageWrapper)
                    if (imageWrapper.animated) {
                        val bytes = imageWrapper.estimatedNativeBytes
                        synchronized(mAnimatedCacheLock) {
                            val prev = mAnimatedCacheEntries.put(index, bytes)
                            if (prev != null) {
                                mAnimatedCacheBytes = (mAnimatedCacheBytes - prev).coerceAtLeast(0L)
                            }
                            mAnimatedCacheBytes += bytes
                        }
                        shouldTrimAnimated = true
                    }
                }
            }
        }
        if (stoppedDuringPut) {
            image.recycle()
            return
        }
        if (shouldTrimAnimated) {
            trimAnimatedCache(mAnimatedCacheLimitBytes, keepIndex = index)
        }
        if (obtainedForDispatch) {
            if (mStopped) {
                imageWrapper.release()
            } else {
                notifyPageSucceed(index, imageWrapper)
            }
        }
    }

    private fun trimAnimatedCache(maxBytes: Long, keepIndex: Int) {
        val toEvict = ArrayList<Int>()
        val minCount = if (keepIndex >= 0 && maxBytes > 0L) MIN_ANIMATED_CACHE_COUNT else 0
        synchronized(mAnimatedCacheLock) {
            var projectedCount = mAnimatedCacheEntries.size
            var projectedBytes = mAnimatedCacheBytes
            val it = mAnimatedCacheEntries.entries.iterator()
            while (it.hasNext() && (
                    projectedCount > MAX_ANIMATED_CACHE_COUNT ||
                        (projectedCount > minCount && projectedBytes > maxBytes)
                    )
            ) {
                val oldest = it.next()
                if (oldest.key == keepIndex) continue
                toEvict.add(oldest.key)
                projectedCount--
                projectedBytes -= oldest.value
            }
        }
        for (evictIndex in toEvict) {
            if (mImageCache.remove(evictIndex) == null) {
                synchronized(mAnimatedCacheLock) {
                    val orphanBytes = mAnimatedCacheEntries.remove(evictIndex)
                    if (orphanBytes != null) {
                        mAnimatedCacheBytes = (mAnimatedCacheBytes - orphanBytes).coerceAtLeast(0L)
                    }
                }
            }
        }
    }

    private fun notifyPageSucceed(index: Int, image: ImageWrapper) {
        notify(NotifyTask.TYPE_SUCCEED, index, 0.0f, image, null)
    }

    fun notifyPageFailed(index: Int, error: String?) {
        notify(NotifyTask.TYPE_FAILED, index, 0.0f, null, error)
    }

    fun notifyPageNetworkInfo(index: Int, info: String) {
        notify(NotifyTask.TYPE_NETWORK_INFO, index, 0.0f, null, info)
    }

    private fun notify(
        @NotifyTask.Type type: Int,
        index: Int,
        percent: Float,
        image: ImageWrapper?,
        error: String?,
    ) {
        val listener = mListener
        val glRoot = mGLRoot
        if (listener == null || glRoot == null) {
            image?.release()
            return
        }
        synchronized(mPendingProgress) {
            if (type == NotifyTask.TYPE_PERCENT) {
                mPendingProgress[index]?.let {
                    it.updatePercent(percent)
                    return
                }
            } else {
                // Later progress must not be merged across a state change.
                mPendingProgress.remove(index)
            }
            val task = mNotifyTaskPool.pop() ?: NotifyTask(listener, mNotifyTaskPool, mPendingProgress)
            task.setData(type, index, percent, image, error)
            if (type == NotifyTask.TYPE_PERCENT) {
                mPendingProgress[index] = task
            }
            glRoot.addOnGLIdleListener(task)
        }
    }

    interface Listener {
        fun onDataChanged()
        fun onPageWait(index: Int)
        fun onPagePercent(index: Int, percent: Float)
        fun onPageSucceed(index: Int, image: ImageWrapper?)
        fun onPageFailed(index: Int, error: String?)
        fun onPageNetworkInfo(index: Int, info: String)
        fun onDataChanged(index: Int)
    }

    private class NotifyTask(
        private val mListener: Listener,
        private val mPool: ConcurrentPool<NotifyTask>,
        private val mPendingProgress: MutableMap<Int, NotifyTask>,
    ) : OnGLIdleListener {
        @Type
        private var mType = 0
        private var mIndex = 0
        private var mPercent = 0f
        private var mImage: ImageWrapper? = null
        private var mMessage: String? = null
        fun setData(
            @Type type: Int,
            index: Int,
            percent: Float,
            image: ImageWrapper?,
            message: String?,
        ) {
            mType = type
            mIndex = index
            mPercent = percent
            mImage = image
            mMessage = message
        }

        fun updatePercent(percent: Float) {
            mPercent = percent
        }

        override fun onGLIdle(canvas: GLCanvas, renderRequested: Boolean): Boolean {
            when (mType) {
                TYPE_DATA_CHANGED -> if (mIndex < 0) {
                    mListener.onDataChanged()
                } else {
                    mListener.onDataChanged(mIndex)
                }

                TYPE_WAIT -> mListener.onPageWait(mIndex)

                TYPE_PERCENT -> {
                    val percent = synchronized(mPendingProgress) {
                        if (mPendingProgress[mIndex] === this) mPendingProgress.remove(mIndex)
                        mPercent
                    }
                    mListener.onPagePercent(mIndex, percent)
                }

                TYPE_SUCCEED -> try {
                    mListener.onPageSucceed(mIndex, mImage)
                } finally {
                    mImage?.release()
                }

                TYPE_FAILED -> mListener.onPageFailed(mIndex, mMessage)

                TYPE_NETWORK_INFO -> mListener.onPageNetworkInfo(mIndex, mMessage.orEmpty())
            }

            // Clean data
            mImage = null
            mMessage = null
            // Push back
            mPool.push(this)
            return false
        }

        override fun onGLIdleCancelled() {
            mImage?.release()
            mImage = null
            mMessage = null
            mPool.push(this)
        }

        @IntDef(TYPE_DATA_CHANGED, TYPE_WAIT, TYPE_PERCENT, TYPE_SUCCEED, TYPE_FAILED, TYPE_NETWORK_INFO)
        @Retention(
            AnnotationRetention.SOURCE,
        )
        annotation class Type
        companion object {
            const val TYPE_DATA_CHANGED = 0
            const val TYPE_WAIT = 1
            const val TYPE_PERCENT = 2
            const val TYPE_SUCCEED = 3
            const val TYPE_FAILED = 4
            const val TYPE_NETWORK_INFO = 5
        }
    }

    companion object {
        private const val MAX_ANIMATED_CACHE_COUNT = 24
        private const val MIN_ANIMATED_CACHE_COUNT = 2
    }
}
