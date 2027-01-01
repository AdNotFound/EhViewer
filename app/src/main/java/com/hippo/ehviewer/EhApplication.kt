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
package com.hippo.ehviewer

import android.app.Activity
import android.content.Context
import android.os.StrictMode
import android.text.method.LinkMovementMethod
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.collection.LruCache
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import coil3.network.ConnectivityChecker
import coil3.network.NetworkFetcher
import coil3.request.crossfade
import coil3.serviceLoaderEnabled
import coil3.util.DebugLogger
import com.hippo.ehviewer.client.EhCookieStore
import com.hippo.ehviewer.client.EhDns
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhFilter
import com.hippo.ehviewer.client.EhSSLSocketFactory
import com.hippo.ehviewer.client.EhTagDatabase
import com.hippo.ehviewer.client.RemoteHosts
import com.hippo.ehviewer.client.data.GalleryDetail
import com.hippo.ehviewer.coil.AdBlockInterceptor
import com.hippo.ehviewer.coil.DownloadThumbInterceptor
import com.hippo.ehviewer.coil.MapExtraInfoInterceptor
import com.hippo.ehviewer.coil.MergeInterceptor
import com.hippo.ehviewer.coil.limitConcurrency
import com.hippo.ehviewer.dao.buildMainDB
import com.hippo.ehviewer.download.DownloadManager
import com.hippo.ehviewer.memory.MemoryGovernor
import com.hippo.ehviewer.store.LocalFavoritesStore
import com.hippo.ehviewer.ui.EhActivity
import com.hippo.ehviewer.ui.keepNoMediaFileStatus
import com.hippo.ehviewer.widget.SearchDatabase
import com.hippo.glview.image.GLTexturePool
import com.hippo.glview.image.ImageTexture
import com.hippo.scene.SceneApplication
import com.hippo.util.ReadableTime
import com.hippo.util.isAtLeastP
import com.hippo.util.launchIO
import com.hippo.util.loadHtml
import com.hippo.yorozuya.FileUtils
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.delay
import okhttp3.Cache
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

private const val CONNECT_TIMEOUT_SECONDS = 10L
private const val API_READ_TIMEOUT_SECONDS = 25L
private const val WRITE_TIMEOUT_SECONDS = 10L
private const val DOWNLOAD_READ_TIMEOUT_SECONDS = 20L

private fun isConnectionFailure(e: IOException): Boolean = e is SocketException ||
    e is SocketTimeoutException ||
    e is UnknownHostException ||
    (e is SSLException && e.cause is SocketException)

private fun isIdempotentForRemoteHostsRetry(request: Request): Boolean {
    val method = request.method
    if (method != "GET" && method != "HEAD") return false
    return request.body?.isOneShot() != true
}

class EhApplication :
    SceneApplication(),
    SingletonImageLoader.Factory {
    private val mActivityList = ArrayList<Activity>()

    @Volatile
    private var mCoilImageLoader: ImageLoader? = null
    val topActivity: EhActivity?
        get() = if (mActivityList.isNotEmpty()) {
            mActivityList[mActivityList.size - 1] as EhActivity
        } else {
            null
        }

    fun recreateAllActivity() {
        mActivityList.forEach { it.recreate() }
    }

    @OptIn(DelicateCoroutinesApi::class)
    override fun onCreate() {
        application = this
        val handler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                if (Settings.saveCrashLog) {
                    Crash.saveCrashLog(e)
                }
            } catch (_: Throwable) {
            }
            handler?.uncaughtException(t, e)
        }
        super.onCreate()
        System.loadLibrary("ehviewer")
        Settings.initialize()
        VpnBypassManager.init(this)
        ReadableTime.initialize(this)
        AppConfig.initialize(this)
        AppCompatDelegate.setDefaultNightMode(Settings.theme)
        MemoryGovernor.install(this)
        MemoryGovernor.setManualImageBudgetMiB(Settings.readMemoryCacheSizeMiB)
        val isLowRamDevice = MemoryGovernor.snapshot().isLowRamDevice
        MemoryGovernor.manage { budget ->
            if (budget.evictTransientCaches) {
                galleryDetailCache.evictAll()
                mCoilImageLoader?.memoryCache?.clear()
            }
            ImageTexture.updateTilePoolBudget(
                GLTexturePool.computePoolBudgetBytes(
                    pressure = budget.pressure,
                    galleryImageBytes = budget.galleryImageBytes,
                    isLowRamDevice = isLowRamDevice,
                ),
            )
        }

        launchIO {
            nonCacheOkHttpClient
            ehDatabase
            LocalFavoritesStore.warmAsync()
            EhFilter.warmAsync()
        }
        launchIO {
            EhTagDatabase.read()
        }
        launchIO {
            delay(1500L)
            DownloadManager.isIdle
            cleanupDownload()
            theDawnOfNewDay()
        }
        if (BuildConfig.DEBUG) {
            StrictMode.enableDefaults()
        }
    }

    private suspend fun cleanupDownload() {
        runCatching {
            keepNoMediaFileStatus()
        }.onFailure {
            it.printStackTrace()
        }
        runCatching {
            clearTempDir()
        }.onFailure {
            it.printStackTrace()
        }
    }

    private suspend fun theDawnOfNewDay() {
        runCatching {
            if (Settings.requestNews && EhCookieStore.hasSignedIn()) {
                EhEngine.getNews(true)?.let { showEventPane(it) }
            }
        }.onFailure {
            it.printStackTrace()
        }
    }

    fun showEventPane(html: String) {
        if (Settings.hideHvEvents && html.contains("You have encountered a monster!")) {
            return
        }
        val activity = topActivity
        activity?.runOnUiThread {
            val dialog = AlertDialog.Builder(activity)
                .setMessage(loadHtml(html))
                .setPositiveButton(android.R.string.ok, null)
                .create()
            dialog.setOnShowListener {
                val messageView = dialog.findViewById<View>(android.R.id.message)
                if (messageView is TextView) {
                    messageView.movementMethod = LinkMovementMethod.getInstance()
                }
            }
            try {
                dialog.show()
            } catch (_: Throwable) {
                // ignore
            }
        }
    }

    private fun clearTempDir() {
        var dir = AppConfig.getTempDir()
        if (null != dir) {
            FileUtils.deleteContent(dir)
        }
        dir = AppConfig.getExternalTempDir()
        if (null != dir) {
            FileUtils.deleteContent(dir)
        }
    }

    fun registerActivity(activity: Activity) {
        mActivityList.add(activity)
    }

    fun unregisterActivity(activity: Activity) {
        mActivityList.remove(activity)
    }

    override fun newImageLoader(context: Context) = ImageLoader.Builder(context).apply {
        serviceLoaderEnabled(false)
        components {
            if (isAtLeastP) {
                add(AnimatedImageDecoder.Factory(false))
            } else {
                add(GifDecoder.Factory())
            }
            add(
                NetworkFetcher.Factory(
                    networkClient = { coilNetworkClient },
                    connectivityChecker = { ConnectivityChecker.ONLINE },
                ),
            )
            add(MergeInterceptor)
            add(DownloadThumbInterceptor)
            add(AdBlockInterceptor)
            add(MapExtraInfoInterceptor)
        }
        crossfade(300)
        diskCache(thumbCache)
        if (BuildConfig.DEBUG) logger(DebugLogger())
    }.build().also { mCoilImageLoader = it }

    companion object {
        lateinit var application: EhApplication
            private set

        val cacheDir by lazy { application.cacheDir.toOkioPath() }

        val ehProxySelector by lazy { EhProxySelector() }

        // Platform trust manager. Since API 24 it honors
        // network_security_config.xml (system anchors plus the bundled
        // GTS Root R4 / ISRG Root X1), so at minSdk 26 there is no need to
        // parse the bundled roots into okhttp-tls HandshakeCertificates.
        val defaultTrustManager: X509TrustManager by lazy {
            val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            factory.init(null as KeyStore?)
            factory.trustManagers.filterIsInstance<X509TrustManager>().first()
        }

        val defaultSslSocketFactory: SSLSocketFactory by lazy {
            SSLContext.getInstance("TLS").apply {
                init(null, arrayOf(defaultTrustManager), null)
            }.socketFactory
        }

        fun OkHttpClient.Builder.applyProxyAndTls(): OkHttpClient.Builder = apply {
            sslSocketFactory(EhSSLSocketFactory, defaultTrustManager)
            proxySelector(ehProxySelector)
        }

        private val rootOkHttpClient by lazy {
            OkHttpClient.Builder()
                .applyProxyAndTls()
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(API_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
        }

        private val bootstrapDispatcher by lazy { Dispatcher() }

        fun newBootstrapOkHttpBuilder(): OkHttpClient.Builder = rootOkHttpClient.newBuilder()
            .dispatcher(bootstrapDispatcher)

        @OptIn(DelicateCoroutinesApi::class)
        fun onNetworkConfigChanged() {
            ehProxySelector.updateProxy()
            launchIO {
                rootOkHttpClient.connectionPool.evictAll()
            }
        }

        private fun baseOkHttpBuilder(): OkHttpClient.Builder = rootOkHttpClient.newBuilder()
            .cookieJar(EhCookieStore)
            .dns(EhDns)

        private fun OkHttpClient.Builder.addRemoteHostsRetryInterceptor(): OkHttpClient.Builder = addInterceptor { chain ->
            val request = chain.request()
            try {
                chain.proceed(request)
            } catch (e: IOException) {
                val host = request.url.host
                if (Settings.builtInHosts && EhDns.isBuiltInHost(host) && isConnectionFailure(e)) {
                    val refreshed = RemoteHosts.onAllHostsFailed(host)
                    if (refreshed && isIdempotentForRemoteHostsRetry(request)) {
                        return@addInterceptor chain.proceed(request)
                    }
                }
                throw e
            }
        }

        val nonCacheOkHttpClient by lazy {
            baseOkHttpBuilder()
                .readTimeout(DOWNLOAD_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .addInterceptor(CloudflareInterceptor(application))
                .addRemoteHostsRetryInterceptor()
                .build()
        }

        val webViewOkHttpClient by lazy {
            baseOkHttpBuilder()
                .addRemoteHostsRetryInterceptor()
                .build()
        }
        val noRedirectOkHttpClient by lazy {
            nonCacheOkHttpClient.newBuilder()
                .readTimeout(API_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .followRedirects(false)
                .build()
        }

        val coilOkHttpClient by lazy {
            nonCacheOkHttpClient.newBuilder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    val newRequest = request.newBuilder()
                        .header("User-Agent", Settings.userAgent)
                        .build()
                    chain.proceed(newRequest)
                }
                .build()
        }

        val coilNetworkClient by lazy { coilOkHttpClient.limitConcurrency() }

        // Never use this okhttp client to download large blobs!!!
        val okHttpClient by lazy {
            nonCacheOkHttpClient.newBuilder()
                .readTimeout(API_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .cache(Cache(FileSystem.SYSTEM, cacheDir / "http_cache", 20 * 1024 * 1024))
                .build()
        }

        val galleryDetailCache by lazy {
            LruCache<Long, GalleryDetail>(25).also {
                favouriteStatusRouter.addListener { gid, slot ->
                    it[gid]?.favoriteSlot = slot
                }
            }
        }

        val hosts by lazy { Hosts(application, "hosts.db") }

        val favouriteStatusRouter by lazy { FavouriteStatusRouter() }

        val ehDatabase by lazy { buildMainDB(application) }

        val searchDatabase by lazy { SearchDatabase.getInstance(application)!! }

        val thumbCache by lazy {
            DiskCache.Builder()
                .directory(cacheDir / "thumb")
                .maxSizeBytes((Settings.readCacheSize / 5).coerceIn(64, 1024).toLong() * 1024 * 1024)
                .build()
        }

        val imageCache by lazy {
            DiskCache.Builder()
                .directory(cacheDir / "image")
                .maxSizeBytes((Settings.readCacheSize / 5 * 4).coerceIn(256, 4096).toLong() * 1024 * 1024)
                .build()
        }
    }
}
