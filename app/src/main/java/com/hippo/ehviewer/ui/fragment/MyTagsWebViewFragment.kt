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
package com.hippo.ehviewer.ui.fragment

import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.hippo.ehviewer.R
import com.hippo.ehviewer.client.EhCookieStore
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.util.EhWebViewClientHelper
import com.hippo.ehviewer.util.SniBypassInterface
import com.hippo.ehviewer.util.setDefaultSettings
import com.hippo.ehviewer.widget.DialogWebChromeClient
import rikka.core.res.resolveColor

class MyTagsWebViewFragment : BaseFragment() {
    private val baseUrl = EhUrl.myTagsUrl
    private var webView: WebView? = null
    private var progress: CircularProgressIndicator? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val view = inflater.inflate(R.layout.activity_webview, container, false)
        webView = view.findViewById(R.id.webview)
        webView!!.run {
            setBackgroundColor(requireActivity().theme.resolveColor(android.R.attr.colorBackground))
            setDefaultSettings()
            webViewClient = MyTagsWebViewClient()
            webChromeClient = DialogWebChromeClient(requireContext())
            addJavascriptInterface(SniBypassInterface(this), "SniBridge")
        }
        progress = view.findViewById(R.id.progress)
        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val tagSet = arguments?.getInt(ARG_TAG_SET, 1) ?: 1
        val targetUrl = EhUrl.getMyTagsUrl(tagSet)
        progress!!.visibility = View.VISIBLE
        requireActivity().setResult(Activity.RESULT_OK)
        EhCookieStore.loadForWebView(targetUrl, filter = { true }) {
            if (isAdded) {
                webView?.loadUrl(targetUrl)
            }
        }
    }

    override fun onDestroyView() {
        webView?.let { wv ->
            wv.stopLoading()
            wv.removeJavascriptInterface("SniBridge")
            wv.webViewClient = WebViewClient()
            wv.webChromeClient = null
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        }
        webView = null
        progress = null
        super.onDestroyView()
    }

    override fun getFragmentTitle(): Int = R.string.my_tags

    private inner class MyTagsWebViewClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = !request.url.toString().startsWith(baseUrl)

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? = EhWebViewClientHelper.shouldInterceptRequest(view, request)

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            progress?.visibility = View.VISIBLE
        }

        override fun onPageFinished(view: WebView, url: String) {
            EhWebViewClientHelper.injectJavascript(view)
            progress?.visibility = View.GONE
        }
    }

    companion object {
        private const val ARG_TAG_SET = "tag_set"

        fun newInstance(tagSet: Int = 1): MyTagsWebViewFragment = MyTagsWebViewFragment().apply {
            arguments = Bundle().apply {
                putInt(ARG_TAG_SET, tagSet)
            }
        }
    }
}
