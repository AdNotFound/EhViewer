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

import android.os.Build
import android.util.Log
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.Settings
import com.hippo.util.isAtLeastO
import org.conscrypt.Conscrypt
import java.net.InetAddress
import java.net.Socket
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

object EhSSLSocketFactory : SSLSocketFactory() {
    private val sslSocketFactory: SSLSocketFactory by lazy {
        if (!isAtLeastO) {
            // Android 6/7's TLS provider can reject the site's P-384 leaf before checking trust.
            SSLContext.getInstance("TLS", Conscrypt.newProvider()).apply {
                init(null, arrayOf(EhApplication.handshakeCertificates.trustManager), null)
            }.socketFactory
        } else {
            EhApplication.handshakeCertificates.sslSocketFactory()
        }
    }

    override fun getDefaultCipherSuites(): Array<String> = sslSocketFactory.defaultCipherSuites

    override fun getSupportedCipherSuites(): Array<String> = sslSocketFactory.supportedCipherSuites

    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket {
        val address = s.inetAddress?.hostAddress?.takeIf { Settings.dF && EhDns.isInHosts(host) }
        val socket = sslSocketFactory.createSocket(s, address ?: host, port, autoClose) as SSLSocket
        // On API 23, OkHttp's AndroidSocketAdapter calls setHostname(host) later in
        // configureTlsExtensions; completing the handshake here prevents SNI from being re-added.
        // On API 24+, OkHttp does not override the hostname, so deferring the handshake keeps
        // ConnectionSpec, ALPN (HTTP/2), and ECH configuration intact.
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.M && address != null) {
            socket.startHandshake()
            val sslSession = socket.session
            Log.d(
                "EhSSLSocketFactory",
                "Host: $host Address: $address Protocol:${sslSession.protocol} CipherSuite:${sslSession.cipherSuite}",
            )
        }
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
