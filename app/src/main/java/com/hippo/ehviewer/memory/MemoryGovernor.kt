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
package com.hippo.ehviewer.memory

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import java.util.concurrent.atomic.AtomicBoolean

enum class PressureLevel {
    NORMAL,
    UI_HIDDEN,
    BACKGROUND,
    MODERATE,
    CRITICAL,
}

data class CacheBudget(
    val pressure: PressureLevel,
    val galleryImageBytes: Long,
    val galleryAnimatedBytes: Long,
    val evictTransientCaches: Boolean,
)

data class MemorySnapshot(
    val appAllocatedBytes: Long,
    val appMaxBytes: Long,
    val nativeAllocatedBytes: Long,
    val totalRamBytes: Long,
    val availRamBytes: Long,
    val isLowRamDevice: Boolean,
    val isLowMemory: Boolean,
    val budget: CacheBudget,
)

/**
 * Unified process memory probe and pressure/lifecycle coordinator.
 *
 * Exposes three entry points:
 * - [install] to bind Android platform probes and lifecycle/trim signals once at startup.
 * - [manage] to subscribe a cache to deduplicated, foreground-restorable [CacheBudget] updates.
 * - [snapshot] to read a consistent 64-bit [MemorySnapshot] for diagnostics and initial sizing.
 */
object MemoryGovernor {
    private val installed = AtomicBoolean(false)
    private val engine = MemoryGovernorEngine(FallbackMemoryProbe)

    @JvmStatic
    fun install(application: Application) {
        if (!installed.compareAndSet(false, true)) return
        val probe = AndroidMemoryProbe(application)
        val signals = AndroidMemorySignalSource(application)
        engine.attachPlatform(probe, signals)
    }

    fun manage(onBudget: (CacheBudget) -> Unit): AutoCloseable = engine.manage(onBudget)

    @JvmStatic
    fun setManualImageBudgetMiB(mib: Int) = engine.setManualImageBudgetMiB(mib)

    @JvmStatic
    fun defaultImageBudgetMiB(): Int = engine.defaultImageBudgetMiB()

    @JvmStatic
    fun snapshot(): MemorySnapshot = engine.snapshot()
}

internal data class RawMemoryReading(
    val appAllocatedBytes: Long,
    val appMaxBytes: Long,
    val nativeAllocatedBytes: Long,
    val totalRamBytes: Long,
    val availRamBytes: Long,
    val isLowRamDevice: Boolean,
    val isLowMemory: Boolean,
    val sdkInt: Int,
)

internal interface MemoryProbe {
    fun read(): RawMemoryReading
}

internal interface MemorySignalReceiver {
    fun onTrimMemory(level: Int)
    fun onLowMemory()
    fun onForeground()
    fun onBackground()
}

internal interface MemorySignalSource {
    fun start(receiver: MemorySignalReceiver)
}

/**
 * Pure-Kotlin memory policy and dispatch engine.
 *
 * Concurrency invariants:
 * - Lock hierarchy is strictly: [signalLock] -> [stateLock], and [ListenerEntry.deliveryLock] is
 *   never acquired while holding [signalLock] or [stateLock].
 * - Listener callbacks are NEVER invoked while holding [signalLock] or [stateLock], eliminating
 *   AB-BA deadlocks with callers that close handles or hold cache locks.
 * - Each [ListenerEntry] serializes delivery with its own [ListenerEntry.deliveryLock] and tracks
 *   [ListenerEntry.lastDeliveredVersion] so concurrent registration and signal transitions cannot
 *   overwrite a newer budget with a stale one.
 */
internal class MemoryGovernorEngine(
    initialProbe: MemoryProbe,
) : MemorySignalReceiver {
    private class ListenerEntry(
        val callback: (CacheBudget) -> Unit,
    ) {
        val closed = AtomicBoolean(false)
        val deliveryLock = Any()
        var lastDeliveredVersion = -1L
        var lastDeliveredBudget: CacheBudget? = null
    }

    private val signalLock = Any()
    private val stateLock = Any()
    private var probe: MemoryProbe = initialProbe
    private var currentPressure: PressureLevel = PressureLevel.NORMAL
    private var manualImageBudgetBytes: Long = 0L
    private var currentBudget: CacheBudget = computeBudget(PressureLevel.NORMAL, initialProbe.read(), manualImageBudgetBytes)
    private var stateVersion: Long = 0L
    private val listeners = ArrayList<ListenerEntry>()

    fun attachPlatform(newProbe: MemoryProbe, signalSource: MemorySignalSource) {
        val dispatch = synchronized(signalLock) {
            val reading = newProbe.read()
            synchronized(stateLock) {
                probe = newProbe
                currentBudget = computeBudget(currentPressure, reading, manualImageBudgetBytes)
                stateVersion++
                PendingDispatch(ArrayList(listeners), stateVersion, currentBudget, forceDispatch = false)
            }
        }
        signalSource.start(this)
        dispatchAll(dispatch)
    }

    fun manage(onBudget: (CacheBudget) -> Unit): AutoCloseable {
        val entry = ListenerEntry(onBudget)
        val version: Long
        val budget: CacheBudget
        synchronized(stateLock) {
            listeners.add(entry)
            version = stateVersion
            budget = currentBudget
        }
        deliver(entry, version, budget, forceDispatch = false)
        return AutoCloseable {
            if (entry.closed.compareAndSet(false, true)) {
                synchronized(stateLock) {
                    listeners.remove(entry)
                }
            }
        }
    }

    fun setManualImageBudgetMiB(mib: Int) {
        val bytes = if (mib <= 0) {
            0L
        } else {
            (mib.toLong() * MIB).coerceIn(MIN_LOW_RAM_IMAGE_CACHE_BYTES, MAX_MANUAL_IMAGE_CACHE_BYTES)
        }
        val dispatch = synchronized(signalLock) {
            val reading = readProbe()
            synchronized(stateLock) {
                if (manualImageBudgetBytes == bytes) return@synchronized null
                manualImageBudgetBytes = bytes
                val nextBudget = computeBudget(currentPressure, reading, manualImageBudgetBytes)
                if (nextBudget == currentBudget) return@synchronized null
                currentBudget = nextBudget
                stateVersion++
                PendingDispatch(
                    entries = ArrayList(listeners),
                    version = stateVersion,
                    budget = nextBudget,
                    forceDispatch = false,
                )
            }
        }
        if (dispatch != null) dispatchAll(dispatch)
    }

    fun defaultImageBudgetMiB(): Int = (computeNormalImageBytes(readProbe()) / MIB).toInt()

    fun snapshot(): MemorySnapshot {
        val activeProbe: MemoryProbe
        val pressure: PressureLevel
        val overrideBytes: Long
        synchronized(stateLock) {
            activeProbe = probe
            pressure = currentPressure
            overrideBytes = manualImageBudgetBytes
        }
        val reading = activeProbe.read()
        val budget = computeBudget(pressure, reading, overrideBytes)
        return MemorySnapshot(
            appAllocatedBytes = reading.appAllocatedBytes,
            appMaxBytes = reading.appMaxBytes,
            nativeAllocatedBytes = reading.nativeAllocatedBytes,
            totalRamBytes = reading.totalRamBytes,
            availRamBytes = reading.availRamBytes,
            isLowRamDevice = reading.isLowRamDevice,
            isLowMemory = reading.isLowMemory,
            budget = budget,
        )
    }

    override fun onTrimMemory(level: Int) {
        val dispatch = synchronized(signalLock) {
            val reading = readProbe()
            val target = classifyTrimLevel(level, reading) ?: return
            transitionLocked(
                target = target,
                reading = reading,
                allowDowngrade = false,
                forceRedeliverIfSame = target == PressureLevel.CRITICAL,
            )
        }
        if (dispatch != null) dispatchAll(dispatch)
    }

    override fun onLowMemory() {
        val dispatch = synchronized(signalLock) {
            val reading = readProbe()
            transitionLocked(
                target = PressureLevel.CRITICAL,
                reading = reading,
                allowDowngrade = false,
                forceRedeliverIfSame = true,
            )
        }
        if (dispatch != null) dispatchAll(dispatch)
    }

    override fun onBackground() {
        val dispatch = synchronized(signalLock) {
            val reading = readProbe()
            val target = if (reading.isLowMemory) PressureLevel.CRITICAL else PressureLevel.UI_HIDDEN
            transitionLocked(
                target = target,
                reading = reading,
                allowDowngrade = false,
                forceRedeliverIfSame = target == PressureLevel.CRITICAL,
            )
        }
        if (dispatch != null) dispatchAll(dispatch)
    }

    override fun onForeground() {
        val dispatch = synchronized(signalLock) {
            val reading = readProbe()
            val target = if (reading.isLowMemory) PressureLevel.BACKGROUND else PressureLevel.NORMAL
            transitionLocked(
                target = target,
                reading = reading,
                allowDowngrade = true,
                forceRedeliverIfSame = false,
            )
        }
        if (dispatch != null) dispatchAll(dispatch)
    }

    private fun readProbe(): RawMemoryReading {
        val activeProbe = synchronized(stateLock) { probe }
        return activeProbe.read()
    }

    private class PendingDispatch(
        val entries: List<ListenerEntry>,
        val version: Long,
        val budget: CacheBudget,
        val forceDispatch: Boolean,
    )

    private fun transitionLocked(
        target: PressureLevel,
        reading: RawMemoryReading,
        allowDowngrade: Boolean,
        forceRedeliverIfSame: Boolean,
    ): PendingDispatch? = synchronized(stateLock) {
        if (!allowDowngrade) {
            if (target.ordinal < currentPressure.ordinal) {
                return@synchronized null
            }
            if (target.ordinal == currentPressure.ordinal && !forceRedeliverIfSame) {
                return@synchronized null
            }
        }
        val nextBudget = computeBudget(target, reading, manualImageBudgetBytes)
        if (!forceRedeliverIfSame && target == currentPressure && nextBudget == currentBudget) {
            return@synchronized null
        }
        currentPressure = target
        currentBudget = nextBudget
        stateVersion++
        PendingDispatch(
            entries = ArrayList(listeners),
            version = stateVersion,
            budget = nextBudget,
            forceDispatch = forceRedeliverIfSame,
        )
    }

    private fun dispatchAll(dispatch: PendingDispatch) {
        for (entry in dispatch.entries) {
            deliver(entry, dispatch.version, dispatch.budget, dispatch.forceDispatch)
        }
    }

    private fun deliver(
        entry: ListenerEntry,
        version: Long,
        budget: CacheBudget,
        forceDispatch: Boolean,
    ) {
        synchronized(entry.deliveryLock) {
            if (entry.closed.get()) return
            if (version < entry.lastDeliveredVersion) return
            if (!forceDispatch && budget == entry.lastDeliveredBudget) {
                entry.lastDeliveredVersion = version
                return
            }
            try {
                entry.callback(budget)
                entry.lastDeliveredVersion = version
                entry.lastDeliveredBudget = budget
            } catch (_: Throwable) {
                // Isolate individual listener failures so remaining caches still respond.
            }
        }
    }

    companion object {
        private const val MIB = 1024L * 1024L
        private const val MIN_IMAGE_CACHE_BYTES = 256L * MIB
        private const val MAX_IMAGE_CACHE_BYTES = 512L * MIB
        private const val MIN_LOW_RAM_IMAGE_CACHE_BYTES = 128L * MIB
        private const val MAX_LOW_RAM_IMAGE_CACHE_BYTES = 256L * MIB
        private const val PRE_O_MIN_IMAGE_CACHE_BYTES = 16L * MIB

        private const val MIN_ANIMATED_CACHE_BYTES = 64L * MIB
        private const val MAX_ANIMATED_CACHE_BYTES = 192L * MIB
        private const val MIN_LOW_RAM_ANIMATED_CACHE_BYTES = 32L * MIB
        private const val MAX_LOW_RAM_ANIMATED_CACHE_BYTES = 96L * MIB
        private const val MAX_MANUAL_IMAGE_CACHE_BYTES = 1024L * MIB
        private const val MAX_MANUAL_ANIMATED_CACHE_BYTES = 384L * MIB

        private const val SDK_O = 26
        private const val SDK_U = 34

        // Mirror ComponentCallbacks2 integer constants to keep the engine free of android.* imports.
        private const val TRIM_UI_HIDDEN = 20
        private const val TRIM_BACKGROUND = 40
        private const val TRIM_MODERATE = 60
        private const val TRIM_COMPLETE = 80

        private fun isLowAvailRatio(reading: RawMemoryReading, divisor: Long): Boolean =
            reading.totalRamBytes > 0L && reading.availRamBytes in 0L until (reading.totalRamBytes / divisor)

        internal fun classifyTrimLevel(level: Int, reading: RawMemoryReading): PressureLevel? = when {
            level >= TRIM_COMPLETE -> PressureLevel.CRITICAL
            level >= TRIM_MODERATE -> PressureLevel.MODERATE
            level >= TRIM_BACKGROUND -> when {
                reading.isLowMemory -> PressureLevel.CRITICAL
                reading.sdkInt >= SDK_U && isLowAvailRatio(reading, 10L) -> PressureLevel.CRITICAL
                reading.sdkInt >= SDK_U && (reading.isLowRamDevice || isLowAvailRatio(reading, 5L)) ->
                    PressureLevel.MODERATE
                else -> PressureLevel.BACKGROUND
            }
            level >= TRIM_UI_HIDDEN -> if (reading.isLowMemory) PressureLevel.CRITICAL else PressureLevel.UI_HIDDEN
            else -> null
        }

        internal fun computeBudget(
            pressure: PressureLevel,
            reading: RawMemoryReading,
            manualImageBudgetBytes: Long = 0L,
        ): CacheBudget {
            val normalImageBytes = if (manualImageBudgetBytes > 0L) {
                manualImageBudgetBytes
            } else {
                computeNormalImageBytes(reading)
            }
            val normalAnimatedBytes = if (manualImageBudgetBytes > 0L) {
                (normalImageBytes * 3L / 8L).coerceIn(
                    MIN_LOW_RAM_ANIMATED_CACHE_BYTES,
                    MAX_MANUAL_ANIMATED_CACHE_BYTES,
                )
            } else {
                computeNormalAnimatedBytes(reading, normalImageBytes)
            }
            return when (pressure) {
                PressureLevel.NORMAL -> CacheBudget(
                    pressure = pressure,
                    galleryImageBytes = normalImageBytes,
                    galleryAnimatedBytes = normalAnimatedBytes,
                    evictTransientCaches = false,
                )
                PressureLevel.UI_HIDDEN, PressureLevel.BACKGROUND -> CacheBudget(
                    pressure = pressure,
                    galleryImageBytes = normalImageBytes / 2L,
                    galleryAnimatedBytes = normalAnimatedBytes / 2L,
                    evictTransientCaches = true,
                )
                PressureLevel.MODERATE -> CacheBudget(
                    pressure = pressure,
                    galleryImageBytes = normalImageBytes / 4L,
                    galleryAnimatedBytes = normalAnimatedBytes / 4L,
                    evictTransientCaches = true,
                )
                PressureLevel.CRITICAL -> CacheBudget(
                    pressure = pressure,
                    galleryImageBytes = 0L,
                    galleryAnimatedBytes = 0L,
                    evictTransientCaches = true,
                )
            }
        }

        private fun computeNormalImageBytes(reading: RawMemoryReading): Long {
            if (reading.sdkInt >= SDK_O) {
                if (reading.totalRamBytes > 0L) {
                    return if (reading.isLowRamDevice) {
                        (reading.totalRamBytes / 12L).coerceIn(
                            MIN_LOW_RAM_IMAGE_CACHE_BYTES,
                            MAX_LOW_RAM_IMAGE_CACHE_BYTES,
                        )
                    } else {
                        (reading.totalRamBytes / 8L).coerceIn(
                            MIN_IMAGE_CACHE_BYTES,
                            MAX_IMAGE_CACHE_BYTES,
                        )
                    }
                }
                return (reading.appMaxBytes * 2L / 3L).coerceIn(
                    MIN_LOW_RAM_IMAGE_CACHE_BYTES,
                    MAX_IMAGE_CACHE_BYTES,
                )
            }
            return (reading.appMaxBytes * 2L / 3L).coerceAtLeast(PRE_O_MIN_IMAGE_CACHE_BYTES)
        }

        private fun computeNormalAnimatedBytes(reading: RawMemoryReading, normalImageBytes: Long): Long {
            val raw = if (reading.sdkInt >= SDK_O && reading.totalRamBytes > 0L) {
                val base = (reading.totalRamBytes / 48L).coerceIn(
                    MIN_ANIMATED_CACHE_BYTES,
                    MAX_ANIMATED_CACHE_BYTES,
                )
                if (reading.isLowRamDevice) {
                    (base / 2L).coerceIn(
                        MIN_LOW_RAM_ANIMATED_CACHE_BYTES,
                        MAX_LOW_RAM_ANIMATED_CACHE_BYTES,
                    )
                } else {
                    base
                }
            } else {
                (normalImageBytes / 4L).coerceIn(
                    MIN_LOW_RAM_ANIMATED_CACHE_BYTES,
                    MAX_ANIMATED_CACHE_BYTES,
                )
            }
            return raw.coerceAtMost(normalImageBytes)
        }
    }
}

private object FallbackMemoryProbe : MemoryProbe {
    override fun read(): RawMemoryReading {
        val runtime = Runtime.getRuntime()
        return RawMemoryReading(
            appAllocatedBytes = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L),
            appMaxBytes = runtime.maxMemory().coerceAtLeast(0L),
            nativeAllocatedBytes = Debug.getNativeHeapAllocatedSize().coerceAtLeast(0L),
            totalRamBytes = -1L,
            availRamBytes = -1L,
            isLowRamDevice = false,
            isLowMemory = false,
            sdkInt = Build.VERSION.SDK_INT,
        )
    }
}

private class AndroidMemoryProbe(
    context: Context,
) : MemoryProbe {
    private val activityManager =
        context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

    @Volatile
    private var cachedTotalRamBytes: Long = -1L

    @Volatile
    private var cachedIsLowRam: Boolean? = null

    override fun read(): RawMemoryReading {
        val runtime = Runtime.getRuntime()
        val appAllocated = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
        val appMax = runtime.maxMemory().coerceAtLeast(0L)
        val nativeAllocated = Debug.getNativeHeapAllocatedSize().coerceAtLeast(0L)

        var totalRam = cachedTotalRamBytes
        var availRam = -1L
        var lowMemory = false
        val am = activityManager
        if (am != null) {
            runCatching {
                val info = ActivityManager.MemoryInfo()
                am.getMemoryInfo(info)
                if (info.totalMem > 0L) {
                    totalRam = info.totalMem
                    cachedTotalRamBytes = info.totalMem
                }
                if (info.availMem >= 0L) {
                    availRam = info.availMem
                }
                lowMemory = info.lowMemory
            }
        }
        val lowRam = cachedIsLowRam ?: run {
            val resolved = am?.let { runCatching { it.isLowRamDevice }.getOrDefault(false) } ?: false
            cachedIsLowRam = resolved
            resolved
        }

        return RawMemoryReading(
            appAllocatedBytes = appAllocated,
            appMaxBytes = appMax,
            nativeAllocatedBytes = nativeAllocated,
            totalRamBytes = totalRam,
            availRamBytes = availRam,
            isLowRamDevice = lowRam,
            isLowMemory = lowMemory,
            sdkInt = Build.VERSION.SDK_INT,
        )
    }
}

private class AndroidMemorySignalSource(
    private val application: Application,
) : MemorySignalSource {
    private val started = AtomicBoolean(false)

    override fun start(receiver: MemorySignalReceiver) {
        if (!started.compareAndSet(false, true)) return

        application.registerComponentCallbacks(
            object : ComponentCallbacks2 {
                override fun onTrimMemory(level: Int) {
                    receiver.onTrimMemory(level)
                }

                override fun onConfigurationChanged(newConfig: Configuration) = Unit

                @Deprecated("Deprecated in Java")
                override fun onLowMemory() {
                    receiver.onLowMemory()
                }
            },
        )

        val lifecycleObserver = object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                receiver.onForeground()
            }

            override fun onStop(owner: LifecycleOwner) {
                receiver.onBackground()
            }
        }
        val attachObserver = Runnable {
            ProcessLifecycleOwner.get().lifecycle.addObserver(lifecycleObserver)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            attachObserver.run()
        } else {
            Handler(Looper.getMainLooper()).post(attachObserver)
        }
    }
}
