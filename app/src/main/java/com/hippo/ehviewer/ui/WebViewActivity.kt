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
package com.hippo.ehviewer.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.hippo.ehviewer.client.EhCookieStore
import com.hippo.ehviewer.util.EhWebViewClientHelper
import com.hippo.ehviewer.util.SniBypassInterface
import com.hippo.ehviewer.util.setDefaultSettings

class WebViewActivity : EhActivity() {
    private var webView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.extras?.getString(KEY_URL) ?: return
        webView = WebView(applicationContext).apply {
            setDefaultSettings()
            addJavascriptInterface(SniBypassInterface(this), "SniBridge")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? = EhWebViewClientHelper.shouldInterceptRequest(view, request)

                override fun onPageFinished(view: WebView, currentUrl: String) {
                    EhWebViewClientHelper.injectJavascript(view)
                    val cloudflareBypassed = EhCookieStore.saveFromWebView(url) {
                        it.name == EhCookieStore.KEY_CLOUDFLARE
                    }
                    if (cloudflareBypassed) {
                        finish()
                    }
                }
            }
        }
        setContentView(webView)
        EhCookieStore.loadForWebView(
            url,
            filter = { it.name != EhCookieStore.KEY_CLOUDFLARE },
        ) {
            if (!isFinishing && !isDestroyed) {
                webView?.loadUrl(url)
            }
        }
    }

    override fun onDestroy() {
        webView?.let { wv ->
            wv.stopLoading()
            wv.removeJavascriptInterface("SniBridge")
            wv.webViewClient = WebViewClient()
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        }
        webView = null
        super.onDestroy()
    }

    companion object {
        const val KEY_URL = "url"

        fun newIntent(context: Context, url: String): Intent = Intent(context, WebViewActivity::class.java).apply {
            putExtra(KEY_URL, url)
        }
    }
}
