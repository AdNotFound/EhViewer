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
package com.hippo.okhttp

import androidx.webkit.WebViewCompat
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.Settings
import okhttp3.Request

object UAPresets {
    const val PRESET_CHROME_PC = "preset:chrome_pc"
    const val PRESET_CHROME_ANDROID = "preset:chrome_android"
    const val PRESET_FIREFOX_PC = "preset:firefox_pc"
    const val PRESET_SAFARI_PC = "preset:safari_pc"
    const val PRESET_WEBVIEW_ANDROID = "preset:webview_android"

    private val version by lazy {
        runCatching {
            WebViewCompat.getCurrentWebViewPackage(EhApplication.application)
                ?.versionName?.substringBefore('.')?.toInt()
        }.getOrNull() ?: 156
    }

    private fun android(v: String = "") = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) ${v}Chrome/$version.0.0.0 Mobile Safari/537.36"

    val CHROME_PC: String
        get() = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$version.0.0.0 Safari/537.36"

    const val FIREFOX_PC = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:162.0) Gecko/20100101 Firefox/162.0"
    const val SAFARI_PC = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/27.0 Safari/605.1.15"
    val CHROME_ANDROID get() = android()
    val WEBVIEW_ANDROID get() = android("Version/4.0 ")

    val presetKeys: List<String> = listOf(
        PRESET_CHROME_PC,
        PRESET_CHROME_ANDROID,
        PRESET_FIREFOX_PC,
        PRESET_SAFARI_PC,
        PRESET_WEBVIEW_ANDROID,
    )

    private val LEGACY_CHROME_PC_REGEX = Regex(
        """^Mozilla/5\.0 \(Windows NT 10\.0; Win64; x64\) AppleWebKit/537\.36 \(KHTML, like Gecko\) Chrome/\d+\.0\.0\.0 Safari/537\.36$""",
    )
    private val LEGACY_CHROME_ANDROID_REGEX = Regex(
        """^Mozilla/5\.0 \(Linux; Android 10; K\) AppleWebKit/537\.36 \(KHTML, like Gecko\) Chrome/\d+\.0\.0\.0 Mobile Safari/537\.36$""",
    )
    private val LEGACY_WEBVIEW_ANDROID_REGEX = Regex(
        """^Mozilla/5\.0 \(Linux; Android 10; K\) AppleWebKit/537\.36 \(KHTML, like Gecko\) Version/4\.0 Chrome/\d+\.0\.0\.0 Mobile Safari/537\.36$""",
    )
    private val LEGACY_FIREFOX_PC_REGEX = Regex(
        """^Mozilla/5\.0 \(Windows NT 10\.0; Win64; x64; rv:\d+\.0\) Gecko/20100101 Firefox/\d+\.0$""",
    )
    private val LEGACY_SAFARI_PC_REGEX = Regex(
        """^Mozilla/5\.0 \(Macintosh; Intel Mac OS X 10_15_7\) AppleWebKit/605\.1\.15 \(KHTML, like Gecko\) Version/\d+(?:\.\d+)* Safari/605\.1\.15$""",
    )

    fun presetKeyOf(storedValue: String?): String? {
        if (storedValue.isNullOrBlank()) return PRESET_CHROME_PC
        if (storedValue in presetKeys) return storedValue
        return when {
            LEGACY_CHROME_PC_REGEX.matches(storedValue) -> PRESET_CHROME_PC
            LEGACY_CHROME_ANDROID_REGEX.matches(storedValue) -> PRESET_CHROME_ANDROID
            LEGACY_FIREFOX_PC_REGEX.matches(storedValue) -> PRESET_FIREFOX_PC
            LEGACY_SAFARI_PC_REGEX.matches(storedValue) -> PRESET_SAFARI_PC
            LEGACY_WEBVIEW_ANDROID_REGEX.matches(storedValue) -> PRESET_WEBVIEW_ANDROID
            else -> null
        }
    }

    fun resolve(storedValue: String?): String = when (presetKeyOf(storedValue)) {
        PRESET_CHROME_PC -> CHROME_PC
        PRESET_CHROME_ANDROID -> CHROME_ANDROID
        PRESET_FIREFOX_PC -> FIREFOX_PC
        PRESET_SAFARI_PC -> SAFARI_PC
        PRESET_WEBVIEW_ANDROID -> WEBVIEW_ANDROID
        else -> storedValue?.takeIf { it.isNotBlank() } ?: CHROME_PC
    }
}

private const val CHROME_ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.9"
private const val CHROME_ACCEPT_LANGUAGE = "en-US,en;q=0.9"

open class ChromeRequestBuilder(url: String, ua: String = Settings.userAgent) : Request.Builder() {
    init {
        this.url(url)
        this.addHeader("User-Agent", ua)
        this.addHeader("Accept", CHROME_ACCEPT)
        this.addHeader("Accept-Language", CHROME_ACCEPT_LANGUAGE)
    }
}
