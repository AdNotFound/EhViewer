package eu.kanade.tachiyomi.network.interceptor

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.ContextCompat
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhCookieStore
import com.hippo.ehviewer.client.exception.CloudflareBypassException
import com.hippo.ehviewer.util.EhWebViewClientHelper
import com.hippo.ehviewer.util.SniBypassInterface
import com.hippo.ehviewer.util.setDefaultSettings
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

class CloudflareInterceptor(context: Context) : WebViewInterceptor(context) {
    private val executor = ContextCompat.getMainExecutor(context)
    private val hostLocks = ConcurrentHashMap<String, Any>()
    private val solvedEpochs = ConcurrentHashMap<String, Long>()

    override fun createWebView(): WebView = createWebView(Settings.userAgent)

    private fun createWebView(userAgent: String): WebView = WebView(context).apply {
        setDefaultSettings(userAgent)
    }

    override fun shouldIntercept(response: Response): Boolean = response.header(HEADER_NAME) == HEADER_VALUE

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val host = request.url.host.lowercase(Locale.US)
        val initialEpoch = solvedEpochs[host] ?: 0L
        val response = chain.proceed(request)
        if (!shouldIntercept(response)) {
            return response
        }

        val hostLock = hostLocks.computeIfAbsent(host) { Any() }
        synchronized(hostLock) {
            val currentEpoch = solvedEpochs[host] ?: 0L
            if (currentEpoch != initialEpoch) {
                response.close()
                val retried = chain.proceed(request)
                if (!shouldIntercept(retried)) {
                    return retried
                }
                return intercept(chain, request, retried)
            }
            return intercept(chain, request, response)
        }
    }

    override fun intercept(
        chain: Interceptor.Chain,
        request: Request,
        response: Response,
    ): Response {
        // Because OkHttp's enqueue only handles IOExceptions, wrap the exception so that
        // we don't crash the entire app
        return runCatching {
            response.close()
            ensureWebViewInitialized()
            val host = request.url.host.lowercase(Locale.US)
            EhCookieStore.deleteCookie(request.url, COOKIE_NAME)
            resolveWithWebView(request)
            solvedEpochs[host] = (solvedEpochs[host] ?: 0L) + 1L
            chain.proceed(request)
        }.getOrElse { throw IOException(it) }
    }

    private fun resolveWithWebView(originalRequest: Request) {
        // We need to lock this thread until the WebView finds the challenge solution url, because
        // OkHttp doesn't support asynchronous interceptors.
        val latch = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)

        var webview: WebView? = null

        var challengeFound = false
        var cloudflareBypassed = false

        val origRequestUrl = originalRequest.url.toString()
        val headers = parseHeaders(originalRequest.headers) - "User-Agent"
        val userAgent = originalRequest.header("User-Agent") ?: Settings.userAgent

        executor.execute {
            if (cancelled.get()) return@execute
            val created = createWebView(userAgent)
            webview = created

            created.addJavascriptInterface(SniBypassInterface(created), "SniBridge")
            created.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? = EhWebViewClientHelper.shouldInterceptRequest(view, request)

                override fun onPageFinished(view: WebView, url: String) {
                    EhWebViewClientHelper.injectJavascript(view)
                    cloudflareBypassed = EhCookieStore.saveFromWebView(origRequestUrl) {
                        it.name == EhCookieStore.KEY_CLOUDFLARE
                    }

                    if (cloudflareBypassed) {
                        latch.countDown()
                    } else if (url == origRequestUrl) {
                        // onReceivedHttpError may fire before or after onPageFinished
                        // depending on WebView implementation. Delay the "no challenge"
                        // check to give onReceivedHttpError time to set challengeFound.
                        view.postDelayed({
                            if (!challengeFound) {
                                latch.countDown()
                            }
                        }, 500)
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView,
                    request: WebResourceRequest,
                    errorResponse: WebResourceResponse,
                ) {
                    if (request.isForMainFrame) {
                        val hasChallengeHeader = errorResponse.responseHeaders?.entries?.any {
                            it.key.equals(HEADER_NAME, ignoreCase = true) &&
                                it.value.equals(HEADER_VALUE, ignoreCase = true)
                        } == true
                        val isPotentialChallengeStatus = errorResponse.statusCode == 403 || errorResponse.statusCode == 503
                        if (hasChallengeHeader || isPotentialChallengeStatus) {
                            // Found the Cloudflare challenge page.
                            challengeFound = true
                        } else {
                            // Unlock thread, the challenge wasn't found.
                            latch.countDown()
                        }
                    }
                }
            }

            EhCookieStore.loadForWebView(
                origRequestUrl,
                filter = { it.name != EhCookieStore.KEY_CLOUDFLARE },
            ) {
                executor.execute {
                    if (!cancelled.get()) {
                        created.loadUrl(origRequestUrl, headers)
                    }
                }
            }
        }

        latch.awaitFor30Seconds()
        cancelled.set(true)

        executor.execute {
            webview?.run {
                stopLoading()
                destroy()
            }
        }

        // Throw exception if we failed to bypass Cloudflare
        if (!cloudflareBypassed) {
            throw CloudflareBypassException()
        }
    }
}

private const val COOKIE_NAME = "cf_clearance"
private const val HEADER_NAME = "cf-mitigated"
private const val HEADER_VALUE = "challenge"
