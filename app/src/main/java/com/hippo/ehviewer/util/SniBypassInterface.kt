/*
 * Copyright 2026 AdNotFound *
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
package com.hippo.ehviewer.util

import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhDns
import com.hippo.util.launchIO
import com.hippo.util.withUIContext
import kotlinx.coroutines.DelicateCoroutinesApi
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.lang.ref.WeakReference
import java.net.URLDecoder
import java.util.Locale

class SniBypassInterface(
    webView: WebView,
    private val userAgent: String = Settings.userAgent,
) {
    private val webViewRef = WeakReference(webView)

    companion object {
        private val ALLOWED_HOSTS = setOf(
            "e-hentai.org",
            "exhentai.org",
            "lofi.e-hentai.org",
            "forums.e-hentai.org",
        )
    }

    @OptIn(DelicateCoroutinesApi::class)
    @JavascriptInterface
    fun postForm(url: String, formData: String) {
        launchIO {
            try {
                val httpUrl = url.toHttpUrlOrNull() ?: return@launchIO
                if (!httpUrl.isHttps) return@launchIO
                val host = httpUrl.host.lowercase(Locale.US)
                if (host !in ALLOWED_HOSTS && !EhDns.isInHosts(host)) return@launchIO

                val cookieManager = CookieManager.getInstance()
                val cookieHeader = EhWebViewClientHelper.buildRequestCookieHeader(httpUrl, cookieManager)

                val formBodyBuilder = FormBody.Builder()
                formData.split("&").forEach { pair ->
                    val parts = pair.split("=", limit = 2)
                    if (parts.size == 2) {
                        val key = URLDecoder.decode(parts[0], "UTF-8")
                        val value = URLDecoder.decode(parts[1], "UTF-8")
                        formBodyBuilder.add(key, value)
                    }
                }

                val request = Request.Builder()
                    .url(httpUrl)
                    .header("User-Agent", userAgent)
                    .header("Referer", url)
                    .apply {
                        if (!cookieHeader.isNullOrEmpty()) {
                            header("Cookie", cookieHeader)
                        }
                    }
                    .post(formBodyBuilder.build())
                    .build()

                EhApplication.webViewOkHttpClient.newCall(request).execute().use { response ->
                    val finalUrl = response.request.url.toString()
                    EhWebViewClientHelper.syncResponseCookies(response, cookieManager)
                    val contentType = response.body.contentType()?.let { "${it.type}/${it.subtype}" } ?: "text/html"
                    val encoding = response.body.contentType()?.charset()?.name() ?: "UTF-8"
                    val bodyString = response.body.string()

                    withUIContext {
                        webViewRef.get()?.loadDataWithBaseURL(finalUrl, bodyString, contentType, encoding, finalUrl)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
}
