package com.dlna.rucinema.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
    fun resolveDirectPhysicalInterface(context: Context): DirectInterfaceStatus {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val allNetworks = cm.allNetworks

            val hasActiveVpn = allNetworks.any { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
            if (!hasActiveVpn) {
                return DirectInterfaceStatus.NoVpnActive
            }

            // Locate physical Wi-Fi or Ethernet network without VPN transport
            val physicalNetwork = allNetworks.firstOrNull { net ->
                val caps = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
                val isPhysical = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                val notVpn = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                isPhysical && notVpn
            } ?: return DirectInterfaceStatus.StrictVpnBlocksDirectBind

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
        }.getOrDefault(DirectInterfaceStatus.NoVpnActive)
    }
}
