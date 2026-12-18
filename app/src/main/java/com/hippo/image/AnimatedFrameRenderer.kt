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
package com.hippo.image

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.HandlerThread
import android.os.Message
import android.os.Process
import androidx.core.graphics.createBitmap
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Offloads animated [Drawable] scheduling and CPU rasterization onto a dedicated
 * background [HandlerThread] with double-buffered [Bitmap] swapping, keeping the
 * GL render thread free of software decode stalls and avoiding main-thread contention.
 *
 * Lock ordering (strictly enforced to prevent deadlock):
 *   [drawableLock] -> [bufferLock]
 */
class AnimatedFrameRenderer(
    private val drawable: Drawable,
    private val width: Int,
    private val height: Int,
) {
    private val drawableLock = Any()
    private val bufferLock = Any()
    private val callbackToken = Any()

    private var frontBitmap: Bitmap? = null
    private var frontCanvas: Canvas? = null
    private var backBitmap: Bitmap? = null
    private var backCanvas: Canvas? = null

    @Volatile
    private var frameCallback: Image.FrameCallback? = null

    @Volatile
    private var started = false

    @Volatile
    private var recycled = false

    private val decodePending = AtomicBoolean(false)
    private val pendingFromWatchdog = AtomicBoolean(false)
    private val unconsumedFrames = AtomicInteger(0)

    private var drawingOnDecodeThread = false
    private var scheduledUptimeDuringDraw = -1L
    private var invalidatedDuringDraw = false

    private val renderFrameRunnable = Runnable {
        val fromWatchdog = pendingFromWatchdog.getAndSet(false)
        decodePending.set(false)
        renderFrameOnDecodeThread(notifyCallback = true, fromWatchdog = fromWatchdog)
    }

    private val drawableCallback = object : Drawable.Callback {
        override fun invalidateDrawable(who: Drawable) {
            if (recycled || !started || globalPaused) return
            if (drawingOnDecodeThread) {
                invalidatedDuringDraw = true
                return
            }
            if (unconsumedFrames.get() >= MAX_UNCONSUMED_FRAMES) {
                return
            }
            enqueueDecode(fromWatchdog = false)
        }

        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
            if (recycled || !started || globalPaused) return
            if (drawingOnDecodeThread) {
                scheduledUptimeDuringDraw = `when`
            }
            postAtTimeWithToken(what, `when`)
        }

        override fun unscheduleDrawable(who: Drawable, what: Runnable) {
            decodeHandler.removeCallbacks(what, callbackToken)
        }
    }

    fun setFrameCallback(callback: Image.FrameCallback?) {
        frameCallback = callback
        if (callback == null) {
            decodeHandler.removeCallbacksAndMessages(callbackToken)
            postWithToken {
                synchronized(drawableLock) {
                    if (frameCallback == null) {
                        drawable.callback = null
                    }
                }
            }
        }
    }

    fun start() {
        if (recycled) return
        started = true
        unconsumedFrames.set(0)
        registerActive(this)
        if (globalPaused) return
        resumeDecoding()
    }

    fun stop() {
        started = false
        decodePending.set(false)
        pendingFromWatchdog.set(false)
        unconsumedFrames.set(0)
        unregisterActive(this)
        decodeHandler.removeCallbacksAndMessages(callbackToken)
        postWithToken {
            synchronized(drawableLock) {
                if (!started) {
                    (drawable as? Animatable)?.stop()
                    drawable.callback = null
                    releaseBitmapsLocked()
                }
            }
        }
    }

    fun requestFrameFromWatchdog() {
        if (recycled || !started || globalPaused) return
        if (unconsumedFrames.get() >= MAX_UNCONSUMED_FRAMES) return
        enqueueDecode(fromWatchdog = true)
    }

    /**
     * Executes [upload] with the latest decoded front [Bitmap] while holding [bufferLock]
     * so [recycle] or [stop] cannot free the bitmap mid-upload. If no frame has been decoded
     * yet (e.g. cold pre-upload in GL idle before [start]), decodes frame 0 lazily once.
     */
    fun withFrontBitmap(upload: (Bitmap) -> Unit): Boolean {
        val uploaded = uploadIfReady(upload) || (ensureInitialFrame() && uploadIfReady(upload))
        if (uploaded) {
            val prevUnconsumed = unconsumedFrames.getAndSet(0)
            if (prevUnconsumed >= MAX_UNCONSUMED_FRAMES && started && !recycled && !globalPaused) {
                enqueueDecode(fromWatchdog = false)
            }
        }
        return uploaded
    }

    fun recycle() {
        if (recycled) return
        recycled = true
        started = false
        decodePending.set(false)
        pendingFromWatchdog.set(false)
        unconsumedFrames.set(0)
        frameCallback = null
        unregisterActive(this)
        decodeHandler.removeCallbacksAndMessages(callbackToken)

        synchronized(drawableLock) {
            (drawable as? Animatable)?.stop()
            drawable.callback = null
            releaseBitmapsLocked()
        }
    }

    private fun pauseDecoding() {
        decodePending.set(false)
        pendingFromWatchdog.set(false)
        decodeHandler.removeCallbacksAndMessages(callbackToken)
        postWithToken {
            synchronized(drawableLock) {
                if (globalPaused || !started || recycled) {
                    (drawable as? Animatable)?.stop()
                    drawable.callback = null
                }
            }
        }
    }

    private fun resumeDecoding() {
        if (recycled || !started || globalPaused) return
        unconsumedFrames.set(0)
        postWithToken {
            synchronized(drawableLock) {
                if (recycled || !started || globalPaused) return@synchronized
                drawable.callback = drawableCallback
                (drawable as? Animatable)?.start()
            }
            // Coalesce initial frame render so animation timing and watchdog are primed once.
            enqueueDecode(fromWatchdog = false)
        }
    }

    private fun uploadIfReady(upload: (Bitmap) -> Unit): Boolean {
        synchronized(bufferLock) {
            if (recycled) return false
            val ready = frontBitmap
            if (ready != null && !ready.isRecycled) {
                upload(ready)
                return true
            }
            return false
        }
    }

    private fun releaseBitmapsLocked() {
        synchronized(bufferLock) {
            frontBitmap?.recycle()
            frontBitmap = null
            frontCanvas = null
            backBitmap?.recycle()
            backBitmap = null
            backCanvas = null
        }
    }

    private fun enqueueDecode(fromWatchdog: Boolean) {
        if (recycled || !started || globalPaused) return
        if (!fromWatchdog) {
            pendingFromWatchdog.set(false)
        }
        if (decodePending.compareAndSet(false, true)) {
            pendingFromWatchdog.set(fromWatchdog)
            postWithToken(renderFrameRunnable)
        }
    }

    private fun ensureInitialFrame(): Boolean {
        if (recycled || width <= 0 || height <= 0) return false
        synchronized(drawableLock) {
            if (recycled) return false
            synchronized(bufferLock) {
                if (frontBitmap != null && !frontBitmap!!.isRecycled) {
                    return true
                }
            }
            return drawIntoBackAndSwapLocked()
        }
    }

    private fun renderFrameOnDecodeThread(notifyCallback: Boolean, fromWatchdog: Boolean) {
        if (recycled || !started || globalPaused || width <= 0 || height <= 0) return

        var scheduledUptime = -1L
        var invalidated = false
        val swapped: Boolean

        synchronized(drawableLock) {
            if (recycled || !started || globalPaused) return
            scheduledUptimeDuringDraw = -1L
            invalidatedDuringDraw = false
            drawingOnDecodeThread = true
            try {
                swapped = drawIntoBackAndSwapLocked()
            } finally {
                drawingOnDecodeThread = false
                scheduledUptime = scheduledUptimeDuringDraw
                invalidated = invalidatedDuringDraw
            }
        }

        if (swapped && notifyCallback && !recycled && started && !globalPaused) {
            unconsumedFrames.incrementAndGet()
            val cb = frameCallback
            cb?.onFrameDrawFinished(scheduledUptime, invalidated)
            if (fromWatchdog) {
                cb?.onWatchdogFrameReady()
            } else {
                cb?.onFrameInvalidated()
            }
        }
    }

    private fun drawIntoBackAndSwapLocked(): Boolean {
        if (recycled || width <= 0 || height <= 0) return false

        var targetBitmap = backBitmap
        var targetCanvas = backCanvas
        if (targetBitmap == null || targetBitmap.isRecycled) {
            targetBitmap = createBitmap(width, height)
            targetCanvas = Canvas(targetBitmap)
            backBitmap = targetBitmap
            backCanvas = targetCanvas
        }

        targetCanvas!!.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        drawable.draw(targetCanvas)

        synchronized(bufferLock) {
            if (recycled) {
                targetBitmap.recycle()
                backBitmap = null
                backCanvas = null
                return false
            }
            val prevFrontBitmap = frontBitmap
            val prevFrontCanvas = frontCanvas
            frontBitmap = targetBitmap
            frontCanvas = targetCanvas
            backBitmap = prevFrontBitmap
            backCanvas = prevFrontCanvas
            return true
        }
    }

    private fun postWithToken(action: Runnable) {
        val msg = Message.obtain(decodeHandler, action)
        msg.obj = callbackToken
        decodeHandler.sendMessage(msg)
    }

    private fun postAtTimeWithToken(action: Runnable, uptimeMillis: Long) {
        val msg = Message.obtain(decodeHandler, action)
        msg.obj = callbackToken
        decodeHandler.sendMessageAtTime(msg, uptimeMillis)
    }

    companion object {
        private const val MAX_UNCONSUMED_FRAMES = 2

        @Volatile
        private var globalPaused = false

        private val activeLock = Any()
        private val activeRenderers: MutableSet<AnimatedFrameRenderer> =
            Collections.newSetFromMap(WeakHashMap())

        private val decodeHandler: Handler by lazy {
            val thread = HandlerThread("EhGifDecode", Process.THREAD_PRIORITY_DISPLAY).apply {
                isDaemon = true
                start()
            }
            Handler(thread.looper)
        }

        @JvmStatic
        fun isGlobalPaused(): Boolean = globalPaused

        @JvmStatic
        fun setGlobalPaused(paused: Boolean) {
            if (globalPaused == paused) return
            globalPaused = paused
            val snapshot = synchronized(activeLock) { activeRenderers.toList() }
            if (paused) {
                for (renderer in snapshot) {
                    renderer.pauseDecoding()
                }
            } else {
                for (renderer in snapshot) {
                    renderer.resumeDecoding()
                }
            }
        }

        private fun registerActive(renderer: AnimatedFrameRenderer) {
            synchronized(activeLock) {
                activeRenderers.add(renderer)
            }
        }

        private fun unregisterActive(renderer: AnimatedFrameRenderer) {
            synchronized(activeLock) {
                activeRenderers.remove(renderer)
            }
        }
    }
}
