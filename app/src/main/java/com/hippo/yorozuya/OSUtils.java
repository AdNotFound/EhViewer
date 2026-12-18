/*
 * Copyright 2015 Hippo Seven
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

package com.hippo.yorozuya;

import android.os.Looper;

import com.hippo.ehviewer.memory.MemoryGovernor;

public final class OSUtils {
    private static volatile long sTotalMem = -1L;

    private OSUtils() {
    }

    public static void checkMainLoop() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            throw new IllegalStateException("It is in not main loop!");
        }
    }

    /**
     * Get application allocated memory size
     */
    public static long getAppAllocatedMemory() {
        Runtime runtime = Runtime.getRuntime();
        return Math.max(0L, runtime.totalMemory() - runtime.freeMemory());
    }

    /**
     * Get application max memory size
     */
    public static long getAppMaxMemory() {
        return Runtime.getRuntime().maxMemory();
    }

    /**
     * Get device RAM size
     */
    public static long getTotalMemory() {
        long cached = sTotalMem;
        if (cached > 0L) {
            return cached;
        }
        long total = MemoryGovernor.snapshot().getTotalRamBytes();
        if (total > 0L) {
            sTotalMem = total;
            return total;
        }
        return -1L;
    }
}
