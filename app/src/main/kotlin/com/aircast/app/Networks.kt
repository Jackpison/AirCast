package com.aircast.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** How this device is connected. [megabits] is the link speed, or 0 when unknown. */
data class NetworkInfo(val address: InetAddress, val kind: String, val detail: String, val megabits: Int = 0, val network: Network? = null) {
    /** What that means for a shared screen, in plain words. */
    val advice: String? get() = when {
        detail.startsWith("2.4") -> "5 GHz would be smoother"
        megabits in 1..59 -> "Weak, move it closer"
        megabits > 0 -> "Fast enough for video"
        else -> null
    }
}

object Networks {
    fun connectivity(c: Context) = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    /** The home network: Wi-Fi, a cable, or this phone's own hotspot. */
    fun find(c: Context): NetworkInfo? {
        val manager = connectivity(c)
        for ((transport, kind) in listOf(NetworkCapabilities.TRANSPORT_ETHERNET to "Cable", NetworkCapabilities.TRANSPORT_WIFI to "Wi-Fi")) {
            @Suppress("DEPRECATION")
            for (n in manager.allNetworks) {
                val caps = manager.getNetworkCapabilities(n) ?: continue
                if (!caps.hasTransport(transport) || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                val ip = manager.getLinkProperties(n)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLinkLocalAddress } ?: continue
                return if (transport == NetworkCapabilities.TRANSPORT_WIFI) wifi(c, ip).copy(network = n) else NetworkInfo(ip, kind, "", 1000, n)
            }
        }
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
                .filterNot { n -> listOf("rmnet", "ccmni", "dummy", "tun", "pdp").any { n.name.startsWith(it) } }
                .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.let { NetworkInfo(it, "Network", "") }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    fun vpn(c: Context) = connectivity(c).let { m -> m.allNetworks.any { m.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true } }

    /**
     * Makes this phone reach the TV over the home network, also while a VPN is on or while Android prefers mobile data
     * because the Wi-Fi has no internet. Null, or a VPN that forbids it, leaves everything as it was.
     */
    fun prefer(c: Context, home: NetworkInfo?) { runCatching { connectivity(c).bindProcessToNetwork(home?.network) } }

    @Suppress("DEPRECATION")
    private fun wifi(c: Context, ip: InetAddress): NetworkInfo {
        val i = (c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo
        val speed = i?.linkSpeed?.coerceAtLeast(0) ?: 0
        val band = when (i?.frequency) { in 2400..2500 -> "2.4 GHz"; in 4900..5900 -> "5 GHz"; in 5925..7200 -> "6 GHz"; else -> "" }
        return NetworkInfo(ip, "Wi-Fi", if (band.isNotEmpty() && speed > 0) "$band, $speed Mbps" else band, speed)
    }
}
