package eu.kanade.tachiyomi.network.interceptor

import android.content.Context
import android.webkit.CookieManager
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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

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
            lastFailureTimeMs[host] = clock()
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
    private val executor = ContextCompat.getMainExecutor(context)
    private val coordinator = CloudflareChallengeCoordinator()

    override fun createWebView(): WebView = createWebView(Settings.userAgent)

    private fun createWebView(userAgent: String): WebView = WebView(context).apply {
        setDefaultSettings(userAgent)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        val dm = context.resources.displayMetrics
        val w = dm.widthPixels.takeIf { it > 0 } ?: 1080
        val h = dm.heightPixels.takeIf { it > 0 } ?: 1920
        layout(0, 0, w, h)
    }

    override fun shouldIntercept(response: Response): Boolean = response.header(HEADER_NAME) == HEADER_VALUE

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
            response.close()
            val outcome = coordinator.awaitSolve(
                host = host,
                initialEpoch = initialEpoch,
                isCancelled = { chain.call().isCanceled() },
            ) {
                ensureWebViewInitialized()
                EhCookieStore.deleteCookie(request.url, COOKIE_NAME)
                resolveWithWebView(request)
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

    private fun resolveWithWebView(originalRequest: Request) {
        // We need to lock this thread until the WebView finds the challenge solution url, because
        // OkHttp doesn't support asynchronous interceptors.
        val latch = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)

        val webviewRef = AtomicReference<WebView?>(null)
        val challengeFound = AtomicBoolean(false)
        val cloudflareBypassed = AtomicBoolean(false)

        val origRequestUrl = originalRequest.url.toString()
        val headers = parseHeaders(originalRequest.headers) - "User-Agent"
        val userAgent = originalRequest.header("User-Agent") ?: Settings.userAgent

        executor.execute {
            if (cancelled.get()) return@execute
            val created = createWebView(userAgent)
            webviewRef.set(created)

            if (Settings.dF) {
                created.addJavascriptInterface(SniBypassInterface(created), "SniBridge")
            }
            created.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? {
                    val path = request.url.path.orEmpty()
                    val reqHost = request.url.host?.lowercase(Locale.US).orEmpty()
                    if (path.startsWith("/cdn-cgi/challenge-platform/") || reqHost.contains("cloudflare.com")) {
                        return null
                    }
                    return EhWebViewClientHelper.shouldInterceptRequest(view, request)
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (Settings.dF) {
                        EhWebViewClientHelper.injectJavascript(view)
                    }
                    val bypassed = EhCookieStore.saveFromWebView(origRequestUrl) {
                        it.name == EhCookieStore.KEY_CLOUDFLARE
                    }

                    if (bypassed) {
                        cloudflareBypassed.set(true)
                        latch.countDown()
                    } else if (url == origRequestUrl) {
                        // onReceivedHttpError may fire before or after onPageFinished
                        // depending on WebView implementation. Delay the "no challenge"
                        // check to give onReceivedHttpError time to set challengeFound.
                        view.postDelayed({
                            if (!challengeFound.get()) {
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
                            challengeFound.set(true)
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

        try {
            latch.await(BACKGROUND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } finally {
            cancelled.set(true)
            executor.execute {
                webviewRef.getAndSet(null)?.run {
                    stopLoading()
                    destroy()
                }
            }
        }

        // Throw exception if we failed to bypass Cloudflare
        if (!cloudflareBypassed.get()) {
            throw CloudflareBypassException()
        }
    }
}

private const val BACKGROUND_TIMEOUT_SECONDS = 15L
private const val COOKIE_NAME = "cf_clearance"
private const val HEADER_NAME = "cf-mitigated"
private const val HEADER_VALUE = "challenge"
