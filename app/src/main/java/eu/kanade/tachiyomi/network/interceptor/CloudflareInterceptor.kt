package eu.kanade.tachiyomi.network.interceptor

import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhCookieStore
import com.hippo.ehviewer.client.exception.CloudflareBypassException
import com.hippo.ehviewer.ui.dialog.showManualVerification
import com.hippo.ehviewer.util.EhWebViewClientHelper
import com.hippo.ehviewer.util.SniBypassInterface
import com.hippo.ehviewer.util.setDefaultSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

private class CloudflareChallengeCoordinator(
    private val maxWaitersPerHost: Int = DEFAULT_MAX_WAITERS_PER_HOST,
    private val failureCooldownMs: Long = DEFAULT_FAILURE_COOLDOWN_MS,
    private val waitPollMs: Long = DEFAULT_WAIT_POLL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class Outcome {
        SOLVED,
        ALREADY_SOLVED,
    }

    private class InFlightChallenge {
        private val latch = CountDownLatch(1)

        @Volatile
        var failure: Throwable? = null
            private set
        val waiters = AtomicInteger(0)

        fun complete(error: Throwable?) {
            failure = error
            latch.countDown()
        }

        fun await(timeoutMs: Long): Boolean = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    private val solvedEpochs = ConcurrentHashMap<String, Long>()
    private val lastFailureTimeMs = ConcurrentHashMap<String, Long>()
    private val inFlightByHost = ConcurrentHashMap<String, InFlightChallenge>()

    fun currentEpoch(host: String): Long = solvedEpochs[host] ?: 0L

    fun awaitSolve(
        host: String,
        initialEpoch: Long,
        isCancelled: () -> Boolean,
        solve: () -> Unit,
    ): Outcome {
        if (currentEpoch(host) != initialEpoch) {
            return Outcome.ALREADY_SOLVED
        }

        val existing = inFlightByHost[host]
        if (existing != null) {
            return joinInFlight(existing, isCancelled)
        }

        val lastFailure = lastFailureTimeMs[host]
        if (lastFailure != null && clock() - lastFailure < failureCooldownMs) {
            throw CloudflareBypassException()
        }

        val candidate = InFlightChallenge()
        val raced = inFlightByHost.putIfAbsent(host, candidate)
        if (raced != null) {
            return joinInFlight(raced, isCancelled)
        }

        // Re-check epoch after winning leadership in case a previous leader just finished.
        if (currentEpoch(host) != initialEpoch) {
            candidate.complete(null)
            inFlightByHost.remove(host, candidate)
            return Outcome.ALREADY_SOLVED
        }

        return try {
            solve()
            synchronized(solvedEpochs) {
                solvedEpochs[host] = (solvedEpochs[host] ?: 0L) + 1L
            }
            lastFailureTimeMs.remove(host)
            candidate.complete(null)
            Outcome.SOLVED
        } catch (t: Throwable) {
            if (!isCancelled() && t !is CancellationException) {
                lastFailureTimeMs[host] = clock()
            }
            candidate.complete(t)
            throw t
        } finally {
            inFlightByHost.remove(host, candidate)
        }
    }

    private fun joinInFlight(
        flight: InFlightChallenge,
        isCancelled: () -> Boolean,
    ): Outcome {
        if (flight.waiters.incrementAndGet() > maxWaitersPerHost) {
            flight.waiters.decrementAndGet()
            throw CloudflareBypassException()
        }
        try {
            while (true) {
                if (isCancelled()) {
                    throw IOException("Canceled")
                }
                if (flight.await(waitPollMs)) {
                    flight.failure?.let { throw it }
                    return Outcome.SOLVED
                }
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Canceled", e)
        } finally {
            flight.waiters.decrementAndGet()
        }
    }

    companion object {
        const val DEFAULT_MAX_WAITERS_PER_HOST = 8
        const val DEFAULT_FAILURE_COOLDOWN_MS = 5_000L
        const val DEFAULT_WAIT_POLL_MS = 200L
    }
}

class CloudflareInterceptor(context: Context) : WebViewInterceptor(context) {
    private val coordinator = CloudflareChallengeCoordinator()

    companion object {
        private val manualCheck = MutableStateFlow(false)
    }

    override fun createWebView(): WebView = createWebView(context, Settings.userAgent)

    private fun createWebView(viewContext: Context, userAgent: String): WebView = WebView(viewContext).apply {
        setDefaultSettings(userAgent)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        val dm = viewContext.resources.displayMetrics
        val w = dm.widthPixels.takeIf { it > 0 } ?: 1080
        val h = dm.heightPixels.takeIf { it > 0 } ?: 1920
        layout(0, 0, w, h)
    }

    override fun shouldIntercept(response: Response): Boolean {
        if (response.header(HEADER_NAME).equals(HEADER_VALUE, ignoreCase = true)) return true
        if (response.code !in ERROR_CODES || response.header("Server")?.lowercase(Locale.US) !in SERVER_CHECK) {
            return false
        }
        return runCatching {
            val document = Jsoup.parse(
                response.peekBody(CHALLENGE_BODY_PEEK_BYTES).string(),
                response.request.url.toString(),
            )
            document.getElementById("challenge-error-title") != null ||
                document.getElementById("challenge-error-text") != null
        }.getOrDefault(false)
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val host = request.url.host.lowercase(Locale.US)
        val initialEpoch = coordinator.currentEpoch(host)
        val response = chain.proceed(request)
        if (!shouldIntercept(response)) {
            return response
        }

        return interceptWithEpoch(chain, request, response, host, initialEpoch, allowFollowUp = true)
    }

    override fun intercept(
        chain: Interceptor.Chain,
        request: Request,
        response: Response,
    ): Response {
        val host = request.url.host.lowercase(Locale.US)
        return interceptWithEpoch(
            chain,
            request,
            response,
            host,
            coordinator.currentEpoch(host),
            allowFollowUp = false,
        )
    }

    private fun interceptWithEpoch(
        chain: Interceptor.Chain,
        request: Request,
        response: Response,
        host: String,
        initialEpoch: Long,
        allowFollowUp: Boolean,
    ): Response {
        // Because OkHttp's enqueue only handles IOExceptions, wrap the exception so that
        // we don't crash the entire app
        return runCatching {
            val challengedRequest = response.request
            response.close()
            val outcome = coordinator.awaitSolve(
                host = host,
                initialEpoch = initialEpoch,
                isCancelled = { chain.call().isCanceled() },
            ) {
                ensureWebViewInitialized()
                runBlocking(Dispatchers.Main.immediate) {
                    EhCookieStore.deleteCookie(challengedRequest.url, COOKIE_NAME)
                    resolveWithWebView(challengedRequest, chain.call())
                }
            }
            val retried = chain.proceed(request)
            if (!shouldIntercept(retried)) {
                retried
            } else if (allowFollowUp && outcome == CloudflareChallengeCoordinator.Outcome.ALREADY_SOLVED) {
                interceptWithEpoch(
                    chain,
                    request,
                    retried,
                    host,
                    coordinator.currentEpoch(host),
                    allowFollowUp = false,
                )
            } else {
                retried.close()
                throw CloudflareBypassException()
            }
        }.getOrElse { throw (it as? IOException ?: IOException(it)) }
    }

    private suspend fun resolveWithWebView(originalRequest: Request, call: Call) {
        val userAgent = originalRequest.header("User-Agent") ?: Settings.userAgent
        val webView = createWebView(MutableContextWrapper(context), userAgent)
        val success = try {
            coroutineScope {
                var manual = false
                val verification = async { verifyInWebView(originalRequest, call, webView, userAgent) { manual } }
                try {
                    // Time out the silent wait, not the verification running in the parent scope.
                    val silentResult = withTimeoutOrNull(SILENT_VERIFICATION_TIMEOUT_MS) { verification.await() }
                        ?: if (verification.isCompleted) verification.await() else null
                    when (silentResult) {
                        true -> true
                        false -> null
                        null -> withManualVerification(call) {
                            val currentUrl = webView.url
                            if (currentUrl != null && !isVerificationOrigin(originalRequest.url, currentUrl)) {
                                return@withManualVerification false
                            }
                            manual = true
                            showManualVerification(originalRequest, call, webView) {
                                if (webView.url?.let { isVerificationOrigin(originalRequest.url, it) } == true) {
                                    webView.evaluateJavascript(APPLY_VERIFICATION_PAGE_STYLES, null)
                                }
                                verification.await()
                            }
                        }
                    }
                } finally {
                    verification.cancelAndJoin()
                }
            }
        } finally {
            webView.stopLoading()
            webView.destroy()
        }
        if (success == true) return

        if (success == null && retryManualVerification(originalRequest, call, userAgent)) return

        throw CloudflareBypassException()
    }

    private suspend fun retryManualVerification(
        request: Request,
        call: Call,
        userAgent: String,
    ): Boolean = withManualVerification(call) {
        val webView = createWebView(MutableContextWrapper(context), userAgent)
        try {
            showManualVerification(request, call, webView) {
                verifyInWebView(request, call, webView, userAgent) { true }
            }
        } finally {
            webView.stopLoading()
            webView.destroy()
        }
    }

    private suspend fun withManualVerification(call: Call, verify: suspend () -> Boolean): Boolean {
        // Bound only the queue wait; the holder may legitimately take
        // minutes solving the challenge, but a stuck holder must not
        // block every later request forever.
        val acquired = withTimeoutOrNull(MANUAL_VERIFICATION_QUEUE_TIMEOUT_MS) {
            while (!manualCheck.compareAndSet(expect = false, update = true)) {
                if (call.isCanceled()) return@withTimeoutOrNull false
                delay(100)
            }
            true
        }
        if (acquired != true) return false
        if (call.isCanceled()) {
            manualCheck.value = false
            return false
        }
        return try {
            verify()
        } finally {
            manualCheck.value = false
        }
    }

    private fun isVerificationOrigin(origin: HttpUrl, url: String): Boolean {
        val target = url.toHttpUrlOrNull() ?: return false
        return target.isHttps && target.host == origin.host && target.port == origin.port
    }

    private fun isCloudflareChallengeRequest(request: WebResourceRequest): Boolean {
        val url = request.url
        val host = url.host?.lowercase(Locale.US) ?: return false
        if (host == "cloudflare.com" || host.endsWith(".cloudflare.com")) return true
        return url.encodedPath?.startsWith("/cdn-cgi/challenge-platform/") == true
    }

    private suspend fun loadCookiesForWebView(url: String) {
        suspendCancellableCoroutine<Unit> { cont ->
            EhCookieStore.loadForWebView(
                url,
                filter = { it.name != EhCookieStore.KEY_CLOUDFLARE },
            ) {
                if (cont.isActive) {
                    cont.resume(Unit)
                }
            }
        }
    }

    private suspend fun verifyInWebView(
        request: Request,
        call: Call,
        webView: WebView,
        userAgent: String,
        isManual: () -> Boolean,
    ): Boolean = coroutineScope {
        val origin = request.url
        val originalUrl = origin.toString()
        val result = CompletableDeferred<Boolean>()
        var challengeFound = false

        if (Settings.dF) {
            webView.addJavascriptInterface(SniBypassInterface(webView, userAgent), "SniBridge")
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? {
                if (isCloudflareChallengeRequest(request)) return null
                return EhWebViewClientHelper.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                isManual() && request.isForMainFrame && !isVerificationOrigin(origin, request.url.toString())

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (isManual() && !isVerificationOrigin(origin, url)) {
                    view.stopLoading()
                    result.complete(false)
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (Settings.dF) {
                    EhWebViewClientHelper.injectJavascript(view)
                }
                if (result.isCompleted || (isManual() && url != view.url)) return

                val bypassed = EhCookieStore.saveFromWebView(originalUrl) {
                    it.name == EhCookieStore.KEY_CLOUDFLARE
                }
                if (bypassed) {
                    result.complete(true)
                } else if (isManual()) {
                    if (!result.isCompleted && url == view.url && isVerificationOrigin(origin, url)) {
                        view.evaluateJavascript(APPLY_VERIFICATION_PAGE_STYLES, null)
                    }
                } else if (url == originalUrl) {
                    // onReceivedHttpError may fire before or after onPageFinished
                    // depending on WebView implementation. Delay the "no challenge"
                    // check to give onReceivedHttpError time to set challengeFound.
                    view.postDelayed({
                        if (!challengeFound && !isManual()) {
                            result.complete(false)
                        }
                    }, NO_CHALLENGE_DELAY_MS)
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse,
            ) {
                if (!request.isForMainFrame) return
                val hasChallengeHeader = errorResponse.responseHeaders?.entries?.any {
                    it.key.equals(HEADER_NAME, ignoreCase = true) &&
                        it.value.equals(HEADER_VALUE, ignoreCase = true)
                } == true
                if (hasChallengeHeader || errorResponse.statusCode in ERROR_CODES) {
                    challengeFound = true
                } else {
                    result.complete(false)
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (request.isForMainFrame) {
                    result.complete(false)
                }
            }
        }

        val cancellation = launch {
            while (!call.isCanceled()) delay(CANCEL_POLL_INTERVAL_MS)
            result.complete(false)
        }
        try {
            loadCookiesForWebView(originalUrl)
            if (call.isCanceled() || result.isCompleted) return@coroutineScope false
            val headers = if (isManual()) {
                emptyMap()
            } else {
                parseHeaders(request.headers) - "User-Agent" - "Cookie"
            }
            webView.loadUrl(originalUrl, headers)
            result.await()
        } finally {
            cancellation.cancel()
        }
    }
}

private const val COOKIE_NAME = "cf_clearance"
private const val HEADER_NAME = "cf-mitigated"
private const val HEADER_VALUE = "challenge"
private val ERROR_CODES = listOf(403, 503)
private val SERVER_CHECK = setOf("cloudflare-nginx", "cloudflare")
private const val CHALLENGE_BODY_PEEK_BYTES = 128 * 1024L
private const val SILENT_VERIFICATION_TIMEOUT_MS = 15_000L
private const val MANUAL_VERIFICATION_QUEUE_TIMEOUT_MS = 180_000L
private const val NO_CHALLENGE_DELAY_MS = 500L
private const val CANCEL_POLL_INTERVAL_MS = 500L

private const val APPLY_VERIFICATION_PAGE_STYLES = """
    document.querySelectorAll('h1').forEach(function (title) {
        title.style.setProperty('display', 'none', 'important');
    });
    document.querySelectorAll('.main-content').forEach(function (content) {
        content.style.setProperty('margin', '0 auto', 'important');
    });
"""
