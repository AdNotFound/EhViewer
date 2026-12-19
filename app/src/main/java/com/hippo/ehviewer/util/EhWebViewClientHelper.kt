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
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.EhProxySelector
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhCookieStore
import com.hippo.ehviewer.client.EhDns
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response
import java.util.Locale

object EhWebViewClientHelper {
    private val SKIPPED_REQUEST_HEADERS = setOf(
        "accept-encoding",
        "connection",
        "content-length",
        "cookie",
        "host",
        "proxy-connection",
    )

    private val SKIPPED_RESPONSE_HEADERS = setOf(
        "content-encoding",
        "content-length",
        "transfer-encoding",
    )

    internal fun shouldInterceptHost(host: String): Boolean {
        val normalized = host.lowercase(Locale.US)
        if (Settings.dF && EhDns.isInHosts(normalized)) return true
        if (Settings.builtInHosts && EhDns.isBuiltInHost(normalized)) return true
        if (EhApplication.hosts.contains(normalized)) return true
        if (Settings.dOH && !Settings.doHServer.isNullOrBlank()) return true
        val proxyType = Settings.proxyType
        return proxyType == EhProxySelector.TYPE_HTTP || proxyType == EhProxySelector.TYPE_SOCKS
    }

    internal fun resolveReasonPhrase(code: Int, message: String?): String = message?.trim()?.takeIf { it.isNotEmpty() } ?: "HTTP $code"

    internal fun mergeCookieHeaders(
        storeCookies: Map<String, String>,
        webViewCookieHeader: String?,
    ): String? {
        val merged = LinkedHashMap<String, String>(storeCookies)
        webViewCookieHeader?.split(';')?.forEach { part ->
            val trimmed = part.trim()
            val eqIdx = trimmed.indexOf('=')
            if (eqIdx > 0) {
                merged[trimmed.substring(0, eqIdx).trim()] = trimmed.substring(eqIdx + 1).trim()
            }
        }
        return if (merged.isEmpty()) {
            null
        } else {
            merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }
    }

    internal fun buildRequestCookieHeader(httpUrl: HttpUrl, cookieManager: CookieManager): String? {
        val storeMap = linkedMapOf<String, String>()
        EhCookieStore.loadForRequest(httpUrl).forEach { cookie ->
            storeMap[cookie.name] = cookie.value
        }
        return mergeCookieHeaders(storeMap, cookieManager.getCookie(httpUrl.toString()))
    }

    internal fun syncResponseCookies(response: Response, cookieManager: CookieManager) {
        val setCookies = response.headers("Set-Cookie")
        if (setCookies.isEmpty()) return
        val finalUrl = response.request.url.toString()
        setCookies.forEach { cookieManager.setCookie(finalUrl, it) }
        cookieManager.flush()
    }

    fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        val scheme = url.scheme?.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") return null
        val host = url.host ?: return null
        if (!"GET".equals(request.method, ignoreCase = true) || !shouldInterceptHost(host)) {
            return null
        }

        var response: Response? = null
        return try {
            val cookieManager = CookieManager.getInstance()
            val builder = Request.Builder().url(url.toString())
            request.requestHeaders.forEach { (name, value) ->
                if (name.lowercase(Locale.US) !in SKIPPED_REQUEST_HEADERS) {
                    builder.addHeader(name, value)
                }
            }
            val initialRequest = builder.build()
            buildRequestCookieHeader(initialRequest.url, cookieManager)?.let {
                builder.header("Cookie", it)
            }

            response = EhApplication.webViewOkHttpClient.newCall(builder.build()).execute()
            val code = response.code
            if (code !in 100..599 || code in 300..399) {
                response.close()
                return null
            }

            syncResponseCookies(response, cookieManager)

            val responseHeaders = linkedMapOf<String, String>()
            for (i in 0 until response.headers.size) {
                val name = response.headers.name(i)
                if (name.lowercase(Locale.US) !in SKIPPED_RESPONSE_HEADERS &&
                    !name.equals("set-cookie", ignoreCase = true)
                ) {
                    responseHeaders[name] = response.headers.value(i)
                }
            }

            val body = response.body
            val contentType = body.contentType()
            WebResourceResponse(
                contentType?.let { "${it.type}/${it.subtype}" },
                contentType?.charset()?.name(),
                code,
                resolveReasonPhrase(code, response.message),
                responseHeaders,
                body.byteStream(),
            )
        } catch (e: Exception) {
            response?.close()
            e.printStackTrace()
            null
        }
    }

    fun injectJavascript(view: WebView) {
        if (Settings.dF) {
            val js = """
                (function() {
                    if (window.__ehSniBridgeHooked) return;
                    window.__ehSniBridgeHooked = true;

                    function shouldIntercept(form) {
                        if (!form) return false;
                        var method = (form.getAttribute('method') || 'GET').toUpperCase();
                        var enctype = (form.getAttribute('enctype') || '').toLowerCase();
                        return method === 'POST' && enctype !== 'multipart/form-data';
                    }

                    function proxySubmit(form, submitter) {
                        var formData = new FormData(form);
                        if (submitter && submitter.name) {
                            formData.append(submitter.name, submitter.value || "");
                        }
                        var data = new URLSearchParams(formData).toString();
                        var action = new URL(form.getAttribute('action') || location.href, location.href).href;
                        window.SniBridge.postForm(action, data);
                    }

                    var originalSubmit = HTMLFormElement.prototype.submit;
                    HTMLFormElement.prototype.submit = function() {
                        if (shouldIntercept(this)) {
                            proxySubmit(this);
                        } else {
                            originalSubmit.apply(this, arguments);
                        }
                    };

                    window.addEventListener('submit', function(e) {
                        if (e.target && e.target.tagName === 'FORM' && shouldIntercept(e.target)) {
                            e.preventDefault();
                            proxySubmit(e.target, e.submitter);
                        }
                    }, true);
                })();
            """.trimIndent()
            view.evaluateJavascript(js, null)
        }
    }
}
