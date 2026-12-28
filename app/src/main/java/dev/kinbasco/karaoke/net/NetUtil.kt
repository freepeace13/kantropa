package dev.kinbasco.karaoke.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Where Guests can reach the Host (spec wifi-mode-mvp §3): the Wi-Fi client address first
 * (router mode), then a hotspot address (fallback). Read at runtime, never hard-coded.
 */
object NetUtil {
    enum class Mode { WIFI, HOTSPOT }
    data class Endpoint(val mode: Mode, val address: String, val iface: String) {
        val url get() = "http://$address:8080/"
    }

    // Mobile data, VPN and virtual interfaces Guests can never reach.
    private val NOT_LAN = listOf("rmnet", "r_rmnet", "ccmni", "tun", "ppp", "dummy", "clat", "v4-", "ip6tnl", "p2p", "lo")
    private val HOTSPOT_FIRST = listOf("ap", "swlan", "softap", "wlan")

    fun endpoints(ctx: Context): List<Endpoint> {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val wifi = mutableListOf<Endpoint>()
        val notHotspot = mutableSetOf<String>() // interfaces Android reports as Wi-Fi client, mobile data or VPN
        runCatching {
            @Suppress("DEPRECATION") // allNetworks: fine for a one-off snapshot
            for (n in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                val lp: LinkProperties = cm.getLinkProperties(n) ?: continue
                // Mobile data and VPNs can have private addresses too, under any interface name.
                // A VPN also reports the transport it runs over, so rule it out before Wi-Fi.
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    lp.interfaceName?.let { notHotspot += it }
                    continue
                }
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
                val addr = lp.linkAddresses.map { it.address }.filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress } ?: continue
                val iface = lp.interfaceName ?: "wifi"
                notHotspot += iface
                wifi += Endpoint(Mode.WIFI, addr.hostAddress ?: continue, iface)
            }
        }.onFailure { Log.w(TAG, "reading networks failed", it) }

        // The hotspot's interface isn't a "Network" Android reports, so read the interfaces directly.
        val hotspot = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && it.name !in notHotspot && NOT_LAN.none { p -> it.name.lowercase().startsWith(p) } }
                .flatMap { ni ->
                    ni.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }
                        .mapNotNull { a -> a.hostAddress?.let { Endpoint(Mode.HOTSPOT, it, ni.name) } }
                }
                .sortedBy { e -> HOTSPOT_FIRST.indexOfFirst { e.iface.lowercase().startsWith(it) }.let { if (it < 0) 99 else it } }
        }.getOrDefault(emptyList())

        return wifi + hotspot
    }

    const val TAG = "NetUtil"
}

/**
 * Keeps [endpoints] current while a room is open (wifi-mode-mvp §3 point 5): Wi-Fi changes come
 * from a network callback; hotspot on/off isn't reported that way, so it's also polled every 3 s.
 */
class NetworkMonitor(private val ctx: Context) {
    private val _endpoints = MutableStateFlow(NetUtil.endpoints(ctx))
    val endpoints: StateFlow<List<NetUtil.Endpoint>> = _endpoints
    private val cm = ctx.getSystemService(ConnectivityManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 3000) }
    }
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refresh()
        override fun onLost(network: Network) = refresh()
        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = refresh()
    }

    fun refresh() {
        val now = NetUtil.endpoints(ctx)
        if (now != _endpoints.value) Log.i(NetUtil.TAG, "endpoints: $now")
        _endpoints.value = now
    }

    fun start() {
        // Wi-Fi networks without internet count too: a router with no uplink still works for the room.
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { cm.registerNetworkCallback(req, callback) }.onFailure { Log.w(NetUtil.TAG, "network callback failed", it) }
        handler.post(poll)
    }

    fun stop() {
        handler.removeCallbacks(poll)
        runCatching { cm.unregisterNetworkCallback(callback) }
    }
}
