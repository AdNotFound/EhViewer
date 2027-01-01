/*
 * Copyright 2022 Tarsin Norbin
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
import android.opengl.GLES20
import android.opengl.GLUtils
import android.util.Log
import androidx.core.graphics.createBitmap
import coil3.BitmapImage
import coil3.DrawableImage
import coil3.asImage
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.maxBitmapSize
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import coil3.size.SizeResolver
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.adblock.AdBlockManager
import com.hippo.ehviewer.coil.BitmapImageWithExtraInfo
import com.hippo.ehviewer.coil.adDiagnosticsContext
import com.hippo.ehviewer.coil.analyzeAdFeatures
import com.hippo.ehviewer.coil.scanQrCode
import com.hippo.ehviewer.jni.isGif
import com.hippo.ehviewer.jni.mmap
import com.hippo.ehviewer.jni.munmap
import com.hippo.ehviewer.jni.nativeTexImage
import com.hippo.ehviewer.jni.rewriteGifSource
import com.hippo.unifile.UniFile
import com.hippo.util.isAtLeastU
import java.nio.ByteBuffer
import coil3.Image as CoilImage

class Image private constructor(
    val image: CoilImage,
    private val src: ImageSource? = null,
) {
    private var mBitmap: Bitmap? = null
    private var mCanvas: Canvas? = null

    val animated get() = image is DrawableImage && image.drawable is Animatable
    val delay get() = if (animated) 40 else 0
    val isOpaque get() = false
    val width get() = image.width
    val height get() = image.height
    val estimatedNativeBytes: Long = if (animated) {
        val srcLen = when (val s = src) {
            is UniFileSource -> runCatching { s.source.length().coerceAtLeast(0L) }.getOrDefault(0L)
            is ByteBufferSource -> s.source.capacity().toLong().coerceAtLeast(0L)
            null -> 0L
        }
        width.toLong() * height.toLong() * 12L + srcLen
    } else {
        width.toLong() * height.toLong() * 4L
    }
    interface FrameCallback {
        fun onFrameInvalidated()

        fun onWatchdogFrameReady()

        fun onFrameDrawFinished(scheduledUptimeMs: Long, invalidatedDuringDraw: Boolean)
    }

    var frameCallback: FrameCallback? = null
        private set
    var frameUpdateAllowed = true
    var isRecycled = false
        private set

    private val animRenderer: AnimatedFrameRenderer? =
        if (image is DrawableImage && image.drawable is Animatable) {
            AnimatedFrameRenderer(image.drawable, image.width, image.height)
        } else {
            null
        }

    @Synchronized
    fun recycle() {
        if (isRecycled) return
        when (image) {
            is DrawableImage -> {
                animRenderer?.recycle() ?: (image.drawable as? Animatable)?.stop()
                image.drawable.callback = null
            }

            is BitmapImageWithExtraInfo -> image.image.bitmap.recycle()

            is BitmapImage -> image.bitmap.recycle()
        }
        src?.close()
        mBitmap?.recycle()
        mBitmap = null
        mCanvas = null
        isRecycled = true
    }

    private fun prepareBitmap() {
        if (mBitmap != null) return
        mBitmap = createBitmap(width, height)
        mCanvas = Canvas(mBitmap!!)
    }

    private fun updateBitmap() {
        if (frameUpdateAllowed) {
            frameUpdateAllowed = false
            prepareBitmap()
            mCanvas!!.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            image.draw(mCanvas!!)
        }
    }

    @Synchronized
    fun texImage(init: Boolean, offsetX: Int, offsetY: Int, width: Int, height: Int) {
        if (isRecycled) return
        val bitmap = when (image) {
            is BitmapImage -> image.bitmap

            is BitmapImageWithExtraInfo -> image.image.bitmap

            else -> {
                updateBitmap()
                mBitmap!!
            }
        }
        nativeTexImage(
            bitmap,
            init,
            offsetX,
            offsetY,
            width,
            height,
        )
    }

    fun texImageAnimated(init: Boolean, offsetX: Int, offsetY: Int, width: Int, height: Int) {
        animRenderer?.withFrontBitmap { bitmap ->
            nativeTexImage(bitmap, init, offsetX, offsetY, width, height)
        }
    }

    fun texImageSingle(init: Boolean) {
        animRenderer?.withFrontBitmap { bitmap ->
            if (init) {
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            } else {
                GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
            }
        }
    }

    fun requestAnimatedFrame() {
        animRenderer?.requestFrameFromWatchdog()
    }

    fun setFrameCallback(callback: FrameCallback?) {
        frameCallback = callback
        animRenderer?.setFrameCallback(callback)
    }

    fun start() {
        animRenderer?.start()
    }

    fun stop() {
        animRenderer?.stop()
    }

    companion object {
        private val appCtx = EhApplication.application
        private val sizeResolver
            get() = with(appCtx.resources.displayMetrics) {
                val factor = when (Settings.readImageLimit) {
                    0 -> 0.75f
                    1 -> 1.0f
                    2 -> 1.33f
                    3 -> 1.5f
                    4 -> 2.0f
                    5 -> 3.0f
                    else -> 1.0f
                }
                val targetSize = (minOf(widthPixels, heightPixels) * factor).toInt()
                SizeResolver(Size(targetSize, targetSize))
            }

        private suspend fun decodeCoil(
            data: Any,
            analyzeFeatures: Boolean = false,
            blockOnQr: Boolean = false,
            gid: Long = -1L,
            pageIndex: Int = -1,
            diagStage: String = "full",
        ): CoilImage {
            val req = ImageRequest.Builder(appCtx).apply {
                data(data)
                size(sizeResolver)
                scale(Scale.FILL)
                precision(Precision.INEXACT)
                maxBitmapSize(Size.ORIGINAL)
                allowHardware(false)
                memoryCachePolicy(CachePolicy.DISABLED)
                if (analyzeFeatures) {
                    analyzeAdFeatures(true)
                    scanQrCode(blockOnQr)
                    if (gid > 0L || pageIndex >= 0) {
                        adDiagnosticsContext(gid, pageIndex, diagStage)
                    }
                }
            }.build()
            return when (val result = appCtx.imageLoader.execute(req)) {
                is SuccessResult -> result.image
                is ErrorResult -> throw result.throwable
            }
        }

        suspend fun decode(
            src: ImageSource,
            analyzeFeatures: Boolean = false,
            blockOnQr: Boolean = false,
            gid: Long = -1L,
            pageIndex: Int = -1,
            diagStage: String = "full",
            retainBlockedImage: Boolean = false,
        ): Image? {
            return runCatching {
                val image = when (src) {
                    is UniFileSource -> {
                        if (!isAtLeastU) {
                            src.source.openFileDescriptor("r").use {
                                val fd = it.fd
                                if (isGif(fd)) {
                                    mmap(fd)?.let { buffer ->
                                        val source = object : ByteBufferSource {
                                            override val source: ByteBuffer = buffer
                                            override fun close() {
                                                munmap(buffer)
                                                src.close()
                                            }
                                        }
                                        return decode(source, analyzeFeatures, blockOnQr, gid, pageIndex, diagStage, retainBlockedImage)
                                    }
                                }
                            }
                        }
                        decodeCoil(src.source.uri, analyzeFeatures, blockOnQr, gid, pageIndex, diagStage)
                    }

                    is ByteBufferSource -> {
                        if (!isAtLeastU) {
                            rewriteGifSource(src.source)
                        }
                        decodeCoil(src.source, analyzeFeatures, blockOnQr, gid, pageIndex, diagStage)
                    }
                }

                // Check if QR code or dHash was detected and should be filtered
                if (analyzeFeatures && image is BitmapImageWithExtraInfo) {
                    val hasQr = image.hasQrCode
                    val hash = image.dHash
                    val isBlockedByHash = image.isBlockedByHash
                    val isBlockedByQr = blockOnQr && hasQr
                    if (isBlockedByQr || isBlockedByHash) {
                        if (isBlockedByQr && hash != 0L) {
                            AdBlockManager.addHash(hash)
                        }
                        Log.d("AdBlockDebug", "Image blocked: hasQr=$hasQr (autoBlock=$blockOnQr), dHash=${hash.toULong().toString(16)}, isBlockedByHash=$isBlockedByHash")
                        if (retainBlockedImage && !image.image.bitmap.isRecycled) {
                            throw AdDetectedException(Image(image, null))
                        }
                        if (!image.image.bitmap.isRecycled) {
                            image.image.bitmap.recycle()
                        }
                        throw AdDetectedException()
                    }
                }

                if (image is DrawableImage) {
                    image.drawable.setBounds(0, 0, image.drawable.intrinsicWidth, image.drawable.intrinsicHeight)
                }
                Image(image, src)
            }.onFailure {
                src.close()
                if (it is AdDetectedException) throw it
                if (it is kotlinx.coroutines.CancellationException) throw it
                it.printStackTrace()
            }.getOrNull()
        }

        @JvmStatic
        fun create(bitmap: Bitmap): Image = Image(bitmap.asImage(), null)
    }
}

sealed interface ImageSource : AutoCloseable

interface UniFileSource : ImageSource {
    val source: UniFile
}

interface ByteBufferSource : ImageSource {
    val source: ByteBuffer
}

class AdDetectedException(val blockedImage: Image? = null) : Exception("Ad detected (QR code)")
