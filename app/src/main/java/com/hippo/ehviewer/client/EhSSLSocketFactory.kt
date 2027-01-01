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
package com.hippo.ehviewer.client

import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.Settings
import java.net.InetAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

object EhSSLSocketFactory : SSLSocketFactory() {
    private val sslSocketFactory: SSLSocketFactory
        get() = EhApplication.defaultSslSocketFactory

    override fun getDefaultCipherSuites(): Array<String> = sslSocketFactory.defaultCipherSuites

    override fun getSupportedCipherSuites(): Array<String> = sslSocketFactory.supportedCipherSuites

    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket {
        val address = s.inetAddress?.hostAddress?.takeIf { Settings.dF && EhDns.isInHosts(host) }
        val socket = sslSocketFactory.createSocket(s, address ?: host, port, autoClose) as SSLSocket
        // OkHttp does not override the hostname on API 24+, so deferring the
        // handshake keeps ConnectionSpec, ALPN (HTTP/2), and ECH configuration
        // intact even when domain fronting substitutes the address above.
        return socket
    }

    override fun createSocket(host: String, port: Int): Socket = sslSocketFactory.createSocket(host, port)

    override fun createSocket(
        host: String,
        port: Int,
        localHost: InetAddress,
        localPort: Int,
    ): Socket = sslSocketFactory.createSocket(host, port, localHost, localPort)

    override fun createSocket(host: InetAddress, port: Int): Socket = sslSocketFactory.createSocket(host, port)

    override fun createSocket(
        address: InetAddress,
        port: Int,
        localAddress: InetAddress,
        localPort: Int,
    ): Socket = sslSocketFactory.createSocket(address, port, localAddress, localPort)
}
