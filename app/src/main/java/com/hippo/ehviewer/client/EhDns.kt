/*
 * Copyright 2018 Hippo Seven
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
package com.hippo.ehviewer.client

import android.os.Build
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.EhApplication.Companion.applyProxyAndTls
import com.hippo.ehviewer.Settings
import okhttp3.Cache
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.android.AndroidDns
import okhttp3.dnsoverhttps.DnsOverHttps
import okio.FileSystem
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit

object EhDns : Dns {
    private val hosts by lazy { EhApplication.hosts }
    val builtInHostnames = setOf(
        "e-hentai.org",
        "forums.e-hentai.org",
        "repo.e-hentai.org",
        "api.e-hentai.org",
        "upload.e-hentai.org",
        "ehgt.org",
        "gt0.ehgt.org",
        "gt1.ehgt.org",
        "gt2.ehgt.org",
        "gt3.ehgt.org",
        "ul.ehgt.org",
        "exhentai.org",
        "s.exhentai.org",
        RemoteHosts.GITHUB_HOST,
    )
    private val appCache by lazy { Cache(FileSystem.SYSTEM, EhApplication.cacheDir / "dns_cache", 5L * 1024 * 1024) }
    private val bootstrapDns = Dns { hostname ->
        val normalized = hostname.lowercase(Locale.US)
        hosts[normalized]?.takeIf { it.isNotEmpty() } ?: systemDns.lookup(normalized)
    }
    private val bootstrapClient by lazy {
        OkHttpClient.Builder()
            .cache(appCache)
            .applyProxyAndTls()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private val systemDns: Dns by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            AndroidDns()
        } else {
            Dns.SYSTEM
        }
    }

    @Volatile
    private var cachedDoh: DnsOverHttps? = null

    @Volatile
    private var cachedServerUrl: String? = null

    private fun getDoh(): DnsOverHttps? {
        if (!Settings.dOH) return null
        val currentServer = Settings.doHServer
        val parsedUrl = currentServer?.toHttpUrlOrNull()?.takeIf { it.scheme == "https" } ?: return null
        if (cachedServerUrl == currentServer && cachedDoh != null) {
            return cachedDoh
        }
        synchronized(this) {
            if (cachedServerUrl == currentServer && cachedDoh != null) {
                return cachedDoh
            }
            return try {
                val newDoh = DnsOverHttps.Builder()
                    .client(bootstrapClient)
                    .url(parsedUrl)
                    .systemDns(bootstrapDns)
                    .build()
                cachedServerUrl = currentServer
                cachedDoh = newDoh
                newDoh
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun resolveStaticHosts(hostname: String): List<InetAddress>? {
        val normalized = hostname.lowercase(Locale.US)
        hosts[normalized]?.takeIf { it.isNotEmpty() }?.let { return it }
        val useBuiltIn = Settings.builtInHosts || (normalized == RemoteHosts.GITHUB_HOST && getDoh() == null)
        if (useBuiltIn) {
            RemoteHosts.lookup(normalized)?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return null
    }

    override fun newCall(request: Dns.Request): Dns.Call {
        if (resolveStaticHosts(request.hostname) != null) {
            return super.newCall(request)
        }
        val dns = getDoh() ?: systemDns
        return dns.newCall(request)
    }

    @Throws(UnknownHostException::class)
    override fun lookup(hostname: String): List<InetAddress> {
        resolveStaticHosts(hostname)?.let { return it }
        val dns = getDoh() ?: systemDns
        return dns.lookup(hostname)
    }

    @Throws(UnknownHostException::class)
    fun lookupBypassBuiltIn(hostname: String): List<InetAddress> {
        val normalized = hostname.lowercase(Locale.US)
        hosts[normalized]?.takeIf { it.isNotEmpty() }?.let { return it }
        val dns = getDoh() ?: systemDns
        return dns.lookup(normalized)
    }

    fun lookupBootstrap(hostname: String): List<InetAddress> = bootstrapDns.lookup(hostname)

    fun isBuiltInHost(hostname: String): Boolean {
        val normalized = hostname.lowercase(Locale.US)
        return builtInHostnames.contains(normalized) || RemoteHosts.contains(normalized)
    }

    fun isInHosts(hostname: String): Boolean {
        val normalized = hostname.lowercase(Locale.US)
        return hosts.contains(normalized) || isBuiltInHost(normalized)
    }
}
