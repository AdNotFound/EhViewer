/*
 * Copyright 2026 Hippo Seven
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

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import androidx.core.content.getSystemService
import androidx.preference.PreferenceManager

/**
 * Manages process-level VPN bypass binding using [ConnectivityManager.bindProcessToNetwork]
 * when Domain Fronting and VPN bypass are both enabled.
 */
object VpnBypassManager {
    private const val TAG = "VpnBypassManager"

    private val lock = Any()
    private var connectivityManager: ConnectivityManager? = null
    private var prefs: SharedPreferences? = null
    private var registered = false
    private var boundNetwork: Network? = null
    private val vpnNetworks = LinkedHashSet<Network>()
    private val nonVpnNetworks = LinkedHashMap<Network, NetworkCapabilities?>()

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Settings.KEY_DOMAIN_FRONTING || key == Settings.KEY_BYPASS_VPN) {
            update()
        }
    }

    private val vpnCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            synchronized(lock) {
                vpnNetworks.add(network)
                applyBindingLocked()
            }
        }

        override fun onLost(network: Network) {
            synchronized(lock) {
                vpnNetworks.remove(network)
                applyBindingLocked()
            }
        }
    }

    private val nonVpnCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val caps = connectivityManager?.getNetworkCapabilities(network)
            synchronized(lock) {
                nonVpnNetworks[network] = caps
                applyBindingLocked()
            }
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            synchronized(lock) {
                nonVpnNetworks[network] = networkCapabilities
                applyBindingLocked()
            }
        }

        override fun onLost(network: Network) {
            synchronized(lock) {
                nonVpnNetworks.remove(network)
                applyBindingLocked()
            }
        }
    }

    fun init(context: Context) {
        synchronized(lock) {
            val appContext = context.applicationContext
            if (connectivityManager == null) {
                connectivityManager = appContext.getSystemService()
            }
            if (prefs == null) {
                prefs = PreferenceManager.getDefaultSharedPreferences(appContext).apply {
                    registerOnSharedPreferenceChangeListener(prefListener)
                }
            }
        }
        update()
    }

    fun update() {
        synchronized(lock) {
            val cm = connectivityManager ?: return
            val shouldEnable = Settings.dF && Settings.bypassVpn
            if (!shouldEnable) {
                unregisterLocked(cm)
                applyBindingLocked()
                return
            }

            if (!registered) {
                seedInitialStateLocked(cm)
                val vpnRequest = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build()
                val nonVpnRequest = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build()
                runCatching {
                    cm.registerNetworkCallback(vpnRequest, vpnCallback)
                    cm.registerNetworkCallback(nonVpnRequest, nonVpnCallback)
                    registered = true
                }.onFailure { e ->
                    Log.w(TAG, "Failed to register VPN bypass callbacks", e)
                    unregisterLocked(cm)
                }
            }
            applyBindingLocked()
        }
    }

    private fun seedInitialStateLocked(cm: ConnectivityManager) {
        val active = cm.activeNetwork ?: return
        val caps = cm.getNetworkCapabilities(active) ?: return
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            vpnNetworks.add(active)
        }
    }

    private fun unregisterLocked(cm: ConnectivityManager) {
        if (registered) {
            runCatching { cm.unregisterNetworkCallback(vpnCallback) }
            runCatching { cm.unregisterNetworkCallback(nonVpnCallback) }
            registered = false
        }
        vpnNetworks.clear()
        nonVpnNetworks.clear()
    }

    private fun applyBindingLocked() {
        val cm = connectivityManager ?: return
        val target = if (Settings.dF && Settings.bypassVpn && vpnNetworks.isNotEmpty()) {
            selectBestNonVpnNetworkLocked()
        } else {
            null
        }
        if (target == boundNetwork) {
            return
        }
        val success = runCatching {
            cm.bindProcessToNetwork(target)
        }.getOrElse { e ->
            Log.w(TAG, "bindProcessToNetwork($target) failed", e)
            false
        }
        if (success || target == null) {
            boundNetwork = target
            Log.d(TAG, "Process bound network updated: $target")
        }
    }

    private fun selectBestNonVpnNetworkLocked(): Network? {
        if (nonVpnNetworks.isEmpty()) return null
        return nonVpnNetworks.entries.maxByOrNull { (_, caps) ->
            scoreCapabilities(caps)
        }?.key
    }

    private fun scoreCapabilities(caps: NetworkCapabilities?): Int {
        if (caps == null) return 0
        var score = 1
        if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            score += 4
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        ) {
            score += 2
        }
        return score
    }
}
