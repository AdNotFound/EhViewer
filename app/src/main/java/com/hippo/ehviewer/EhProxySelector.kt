/*
 * Copyright 2019 Hippo Seven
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

import com.hippo.ehviewer.Settings.proxyIp
import com.hippo.ehviewer.Settings.proxyPort
import com.hippo.ehviewer.Settings.proxyType
import com.hippo.ehviewer.client.EhDns
import com.hippo.network.InetValidator
import com.hippo.network.InetValidator.isValidInetPort
import com.hippo.util.ExceptionUtils
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

class EhProxySelector internal constructor() : ProxySelector() {
    private var delegation: ProxySelector? = null
    private var alternative: ProxySelector?

    init {
        alternative = getDefault() ?: NullProxySelector()
        updateProxy()
    }

    fun updateProxy() {
        delegation = when (proxyType) {
            TYPE_DIRECT -> NullProxySelector()
            TYPE_SYSTEM -> alternative
            TYPE_HTTP, TYPE_SOCKS -> null
            else -> alternative
        }
    }

    override fun select(uri: URI): List<Proxy> {
        if (Settings.dF) return listOf(Proxy.NO_PROXY)
        selectConfiguredProxy(proxyType, proxyIp, proxyPort, ::resolveSocksHost)?.let {
            return listOf(it)
        }
        return delegation?.select(uri) ?: alternative!!.select(uri)
    }

    override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) {
        delegation?.connectFailed(uri, sa, ioe)
    }

    private class NullProxySelector : ProxySelector() {
        override fun select(uri: URI): List<Proxy> = listOf(Proxy.NO_PROXY)

        override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) {}
    }

    companion object {
        const val TYPE_DIRECT = 0
        const val TYPE_SYSTEM = 1
        const val TYPE_HTTP = 2
        const val TYPE_SOCKS = 3

        internal fun selectConfiguredProxy(
            type: Int,
            rawIp: String?,
            port: Int,
            socksHostResolver: (String) -> InetAddress = ::resolveSocksHost,
        ): Proxy? {
            if (type != TYPE_HTTP && type != TYPE_SOCKS) return null
            val ip = rawIp?.trim()
            if (ip.isNullOrEmpty() || !isValidInetPort(port)) return null
            if (type == TYPE_HTTP) {
                return Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(ip, port))
            }
            val socketAddress = runCatching {
                val address = if (InetValidator.isValidInet4Address(ip) || ip.contains(':')) {
                    InetAddress.getByName(ip)
                } else {
                    socksHostResolver(ip)
                }
                InetSocketAddress(address, port)
            }.getOrElse {
                ExceptionUtils.throwIfFatal(it)
                InetSocketAddress.createUnresolved(ip, port)
            }
            return Proxy(Proxy.Type.SOCKS, socketAddress)
        }

        private fun resolveSocksHost(host: String): InetAddress = runCatching {
            EhDns.lookupBootstrap(host).firstOrNull()
        }.getOrElse {
            ExceptionUtils.throwIfFatal(it)
            null
        } ?: InetAddress.getByName(host)
    }
}
