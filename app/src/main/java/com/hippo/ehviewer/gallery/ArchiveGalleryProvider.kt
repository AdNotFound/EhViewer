/*
 * Copyright 2023 Tarsin Norbin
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
package com.hippo.ehviewer.gallery

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.hippo.ehviewer.GetText
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.jni.closeArchive
import com.hippo.ehviewer.jni.extractToByteBuffer
import com.hippo.ehviewer.jni.extractToFd
import com.hippo.ehviewer.jni.getFilename
import com.hippo.ehviewer.jni.needPassword
import com.hippo.ehviewer.jni.openArchive
import com.hippo.ehviewer.jni.providePassword
import com.hippo.ehviewer.jni.releaseByteBuffer
import com.hippo.image.AdDetectedException
import com.hippo.image.ByteBufferSource
import com.hippo.image.Image
import com.hippo.unifile.UniFile
import com.hippo.yorozuya.FileUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

class ArchiveGalleryProvider(context: Context, private val uri: Uri, passwdFlow: Flow<String>) :
    GalleryProvider2(),
    CoroutineScope {
    private val providerJob = Job()
    private val stopped = AtomicBoolean(false)
    private val archiveLock = ReentrantReadWriteLock()
    private var closed = false
    override val coroutineContext = Dispatchers.IO + providerJob
    private lateinit var pfd: ParcelFileDescriptor
    private val hostJob = launch(start = CoroutineStart.LAZY) {
        closeJob.get()?.join()
        Log.d(DEBUG_TAG, "Open archive $uri")
        val openedPfd = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")
        }.getOrElse { e ->
            Log.w(DEBUG_TAG, "Failed to open archive descriptor $uri", e)
            null
        }
        if (openedPfd == null) {
            size = 0
            return@launch
        }
        pfd = openedPfd
        size = runCatching {
            openArchive(pfd.fd, pfd.statSize, true)
        }.getOrElse { e ->
            Log.w(DEBUG_TAG, "Failed to open archive $uri", e)
            0
        }
        if (size == 0) {
            runCatching { pfd.close() }
            return@launch
        }
        if (needPassword()) {
            Settings.archivePasswds?.forEach {
                if (providePassword(it)) return@launch
            }
            passwdFlow.collect {
                if (providePassword(it)) {
                    Settings.putPasswdToArchivePasswds(it)
                    currentCoroutineContext().cancel()
                }
            }
        }
    }

    override var size = -1

    override fun start() {
        hostJob.start()
    }

    override fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        synchronized(mJobMap) {
            mJobMap.clear()
        }
        super.stop()
        providerJob.cancel()
        closeJob.updateAndGet { prevClose ->
            scheduleClose(
                prevClose = prevClose,
                providerJob = providerJob,
                uri = uri,
                archiveLock = archiveLock,
                onBeforeClose = { closed = true },
            ) {
                if (::pfd.isInitialized) {
                    runCatching { pfd.close() }
                }
            }
        }
    }

    private val mJobMap = hashMapOf<Int, Job>()
    private val mWorkerMutex = ConcurrentHashMap<Int, Mutex>()
    private val mSemaphore = Semaphore(4)

    override fun onRequest(index: Int) {
        notifyPageWait(index)
        synchronized(mJobMap) {
            val current = mJobMap[index]
            if (current?.isActive != true) {
                val job = launch {
                    mWorkerMutex.computeIfAbsent(index) { Mutex() }.withLock {
                        mSemaphore.withPermit {
                            doRealWork(index)
                        }
                    }
                }
                mJobMap[index] = job
                job.invokeOnCompletion {
                    synchronized(mJobMap) {
                        if (mJobMap[index] === job) {
                            mJobMap.remove(index)
                        }
                    }
                }
            }
        }
    }

    private suspend fun doRealWork(index: Int) {
        val rawBuffer = extractToByteBuffer(index)
        if (rawBuffer == null) {
            currentCoroutineContext().ensureActive()
            return notifyPageFailed(index, GetText.getString(R.string.error_decoding_failed))
        }
        check(rawBuffer.isDirect)
        val buffer: ByteBuffer
        val src: ByteBufferSource
        if (mightBeAnimated(rawBuffer)) {
            val dup = rawBuffer.duplicate()
            val owned = ByteBuffer.allocateDirect(dup.remaining())
            owned.put(dup)
            owned.flip()
            releaseByteBuffer(rawBuffer)
            buffer = owned
            src = object : ByteBufferSource {
                override val source: ByteBuffer = buffer
                override fun close() = Unit
            }
        } else {
            buffer = rawBuffer
            src = object : ByteBufferSource {
                override val source: ByteBuffer = buffer
                override fun close() {
                    releaseByteBuffer(buffer)
                }
            }
        }
        runCatching {
            currentCoroutineContext().ensureActive()
        }.onFailure {
            src.close()
            throw it
        }
        val image = try {
            Image.decode(src) ?: return notifyPageFailed(index, GetText.getString(R.string.error_decoding_failed))
        } catch (e: AdDetectedException) {
            return notifyPageFailed(index, GetText.getString(R.string.error_ad_detected))
        }
        runCatching {
            currentCoroutineContext().ensureActive()
        }.onFailure {
            image.recycle()
            throw it
        }
        notifyPageSucceed(index, image)
    }

    private fun mightBeAnimated(buffer: ByteBuffer): Boolean {
        val pos = buffer.position()
        val rem = buffer.remaining()
        if (rem >= 4 &&
            buffer.get(pos) == 'G'.code.toByte() &&
            buffer.get(pos + 1) == 'I'.code.toByte() &&
            buffer.get(pos + 2) == 'F'.code.toByte() &&
            buffer.get(pos + 3) == '8'.code.toByte()
        ) {
            return true
        }
        return rem >= 21 &&
            buffer.get(pos) == 'R'.code.toByte() &&
            buffer.get(pos + 1) == 'I'.code.toByte() &&
            buffer.get(pos + 2) == 'F'.code.toByte() &&
            buffer.get(pos + 3) == 'F'.code.toByte() &&
            buffer.get(pos + 8) == 'W'.code.toByte() &&
            buffer.get(pos + 9) == 'E'.code.toByte() &&
            buffer.get(pos + 10) == 'B'.code.toByte() &&
            buffer.get(pos + 11) == 'P'.code.toByte() &&
            buffer.get(pos + 12) == 'V'.code.toByte() &&
            buffer.get(pos + 13) == 'P'.code.toByte() &&
            buffer.get(pos + 14) == '8'.code.toByte() &&
            buffer.get(pos + 15) == 'X'.code.toByte() &&
            (buffer.get(pos + 20).toInt() and 0x02) != 0
    }

    override fun onForceRequest(index: Int) {
        onRequest(index)
    }

    override suspend fun awaitReady(): Boolean {
        hostJob.join()
        return size != -1
    }

    override val isReady: Boolean
        get() = size != -1

    override fun onCancelRequest(index: Int) {
        synchronized(mJobMap) {
            mJobMap.remove(index)?.cancel()
        }
    }

    private fun readFilename(index: Int): String = archiveLock.read {
        if (closed) "" else getFilename(index)
    }

    override fun getImageFilename(index: Int): String = FileUtils.getNameFromFilename(getImageFilenameWithExtension(index))

    override fun getImageFilenameWithExtension(index: Int): String = FileUtils.sanitizeFilename(readFilename(index))

    override fun save(index: Int, file: UniFile) = runCatching {
        file.openFileDescriptor("w").use {
            val extracted = archiveLock.read {
                if (closed) false else extractToFd(index, it.fd)
            }
            if (extracted) {
                try {
                    it.fileDescriptor.sync()
                } catch (_: Exception) {
                }
            }
            extracted
        }
    }.getOrElse {
        it.printStackTrace()
        false
    }

    override fun save(index: Int, dir: UniFile, filename: String): UniFile {
        val extension = FileUtils.getExtensionFromFilename(getImageFilenameWithExtension(index))
        val dst = dir.subFile(if (null != extension) "$filename.$extension" else filename)
        save(index, dst!!)
        return dst
    }

    override suspend fun downloadOriginal(index: Int, dir: UniFile, filename: String): UniFile? = null

    override fun getImageUrl(index: Int): String? = null

    companion object {
        private val closeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val closeJob = AtomicReference<Job?>(null)

        private fun scheduleClose(
            prevClose: Job?,
            providerJob: Job,
            uri: Uri,
            archiveLock: ReentrantReadWriteLock,
            onBeforeClose: () -> Unit,
            closePfd: () -> Unit,
        ): Job = closeScope.launch {
            prevClose?.join()
            providerJob.join()
            archiveLock.write {
                onBeforeClose()
                closeArchive()
                closePfd()
            }
            Log.d(DEBUG_TAG, "Close archive $uri successfully!")
        }
    }
}

private const val DEBUG_TAG = "ArchiveGalleryProvider"
