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

package com.hippo.util;

import android.util.Log;
import com.hippo.yorozuya.IOUtils;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public final class LogCat {
    private LogCat() {
    }

    public static boolean save(OutputStream outputStream) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec("logcat -d");
            try (InputStream is = p.getInputStream()) {
                IOUtils.copy(is, outputStream);
            }
            return true;
        } catch (IOException e) {
            Log.e("LogCat", "Error saving logcat output", e);
            return false;
        } finally {
            if (p != null) {
                IOUtils.closeQuietly(p.getErrorStream());
                IOUtils.closeQuietly(p.getOutputStream());
                p.destroy();
            }
        }
    }
}
