/*
 * Copyright 2019 Hippo Seven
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
package com.hippo.ehviewer

import android.os.Build
import android.os.Debug
import com.hippo.ehviewer.memory.MemoryGovernor
import com.hippo.util.ReadableTime
import com.hippo.yorozuya.FileUtils
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter

private fun joinIfStringArray(any: Any?): String = if (any is Array<*>) any.joinToString() else any.toString()

// Some fields can't be read on older versions, such as private Build fields; never abort crash logging
private fun collectClassStaticInfo(clazz: Class<*>): String = clazz.declaredFields.mapNotNull {
    runCatching { "${it.name}=${joinIfStringArray(it.get(null))}" }.getOrNull()
}.joinToString("\n")

private fun formatBytesOrUnknown(bytes: Long): String = if (bytes >= 0L) {
    FileUtils.humanReadableByteCount(bytes, false)
} else {
    "unknown"
}

object Crash {
    private fun collectInfo(fw: FileWriter) {
        fw.write("======== PackageInfo ========\n")
        fw.write("PackageName=${BuildConfig.APPLICATION_ID}\n")
        fw.write("VersionName=${BuildConfig.VERSION_NAME}\n")
        fw.write("VersionCode=${BuildConfig.VERSION_CODE}\n")
        fw.write("CommitSha=${BuildConfig.COMMIT_SHA}\n")
        fw.write("BuildTime=${BuildConfig.BUILD_TIME}\n")
        fw.write("\n")

        // Runtime
        fw.write("======== Runtime ========\n")
        fw.write("TopActivity=${EhApplication.application.topActivity?.javaClass?.name}\n")
        fw.write("\n")

        // Device info
        fw.write("======== DeviceInfo ========\n")
        fw.write("${collectClassStaticInfo(Build::class.java)}\n")
        fw.write("${collectClassStaticInfo(Build.VERSION::class.java)}\n")
        val mem = runCatching { MemoryGovernor.snapshot() }.getOrNull()
        if (mem != null) {
            fw.write("MEMORY=${formatBytesOrUnknown(mem.appAllocatedBytes)}\n")
            fw.write("MEMORY_NATIVE=${formatBytesOrUnknown(mem.nativeAllocatedBytes)}\n")
            fw.write("MEMORY_MAX=${formatBytesOrUnknown(mem.appMaxBytes)}\n")
            fw.write("MEMORY_TOTAL=${formatBytesOrUnknown(mem.totalRamBytes)}\n")
            fw.write("MEMORY_AVAIL=${formatBytesOrUnknown(mem.availRamBytes)}\n")
            val pressure = mem.budget.pressure
            fw.write("MEMORY_PRESSURE=$pressure (lowRam=${mem.isLowRamDevice}, lowMemory=${mem.isLowMemory})\n")
        } else {
            val runtime = Runtime.getRuntime()
            val appAllocated = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
            fw.write("MEMORY=${formatBytesOrUnknown(appAllocated)}\n")
            fw.write("MEMORY_NATIVE=${formatBytesOrUnknown(Debug.getNativeHeapAllocatedSize())}\n")
            fw.write("MEMORY_MAX=${formatBytesOrUnknown(runtime.maxMemory())}\n")
        }
        fw.write("\n")
    }

    private fun getThrowableInfo(t: Throwable, fw: FileWriter) {
        val printWriter = PrintWriter(fw)
        t.printStackTrace(printWriter)
        var cause = t.cause
        while (cause != null) {
            cause.printStackTrace(printWriter)
            cause = cause.cause
        }
    }

    fun saveCrashLog(t: Throwable) {
        val dir = AppConfig.getExternalCrashDir() ?: return
        val nowString = ReadableTime.getFilenamableTime()
        val fileName = "crash-$nowString.log"
        val file = File(dir, fileName)
        runCatching {
            FileWriter(file).use { fw ->
                fw.write("TIME=${nowString}\n")
                fw.write("\n")
                collectInfo(fw)
                fw.write("======== CrashInfo ========\n")
                getThrowableInfo(t, fw)
                fw.write("\n")
                fw.flush()
            }
        }.onFailure {
            it.printStackTrace()
            file.delete()
        }
    }
}
