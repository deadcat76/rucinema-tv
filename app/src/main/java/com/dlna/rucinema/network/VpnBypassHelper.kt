package com.dlna.rucinema.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Socket

sealed class DirectInterfaceStatus {
    data object NoVpnActive : DirectInterfaceStatus()
    data class DirectBypassReady(val interfaceName: String) : DirectInterfaceStatus()
    data object StrictVpnBlocksDirectBind : DirectInterfaceStatus()
}

object VpnBypassHelper {

    /**
     * Checks if a system VPN is active on the Android TV box and whether Android's netd
     * permits binding sockets directly to the underlying physical Wi-Fi / Ethernet interface
     * (supported when the VPN client sets VpnService.Builder.allowBypass()).
     */
    suspend fun resolveDirectPhysicalInterface(context: Context): DirectInterfaceStatus {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val active = cm.activeNetwork ?: return DirectInterfaceStatus.NoVpnActive
        if (cm.getNetworkCapabilities(active)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) {
            return DirectInterfaceStatus.NoVpnActive
        }

        // Observe an existing physical link only while resolving the current VPN route.
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val available = CompletableDeferred<Network>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                available.complete(network)
            }
        }
        try {
            cm.registerNetworkCallback(request, callback)
        } catch (_: RuntimeException) {
            return DirectInterfaceStatus.StrictVpnBlocksDirectBind
        }
        val physicalNetwork = try {
            withTimeoutOrNull(1000L) { available.await() }
        } finally {
            cm.unregisterNetworkCallback(callback)
        } ?: return DirectInterfaceStatus.StrictVpnBlocksDirectBind

        return runCatching {
            val ifaceName = cm.getLinkProperties(physicalNetwork)?.interfaceName
                ?.takeIf { it.isNotBlank() }
                ?: return DirectInterfaceStatus.StrictVpnBlocksDirectBind

            // Probe netd permission: strict VPNs throw IOException (EPERM) on bindSocket()
            val canBindDirectly = runCatching {
                Socket().use { probeSocket ->
                    physicalNetwork.bindSocket(probeSocket)
                }
                true
            }.getOrDefault(false)

            if (canBindDirectly) {
                DirectInterfaceStatus.DirectBypassReady(ifaceName)
            } else {
                DirectInterfaceStatus.StrictVpnBlocksDirectBind
            }
        }.getOrDefault(DirectInterfaceStatus.StrictVpnBlocksDirectBind)
    }
}
