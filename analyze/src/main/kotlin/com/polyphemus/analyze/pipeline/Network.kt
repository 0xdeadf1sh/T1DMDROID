package com.polyphemus.analyze.pipeline

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** UNMETERED: Wi-Fi, Ethernet or not metered; VPN_UNKNOWN: a VPN hides the network under it. */
enum class NetState { UNMETERED, METERED, VPN_UNKNOWN }

/** What [netState] reads; a VPN's transports include those of its underlying networks. */
data class NetCaps(
    val wifi: Boolean = false,
    val ethernet: Boolean = false,
    val cellular: Boolean = false,
    val vpn: Boolean = false,
    val notMetered: Boolean = false,
)

fun netState(caps: NetCaps?): NetState = when {
    caps == null -> NetState.METERED
    caps.wifi || caps.ethernet || caps.notMetered -> NetState.UNMETERED
    caps.vpn && !caps.cellular -> NetState.VPN_UNKNOWN
    else -> NetState.METERED
}

/** An active network that claims internet access; whether the server answers is another matter. */
fun onlineNow(context: Context): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
    val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

fun netStateNow(context: Context): NetState {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return NetState.METERED
    val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return NetState.METERED
    return netState(
        NetCaps(
            wifi = c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
            ethernet = c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
            cellular = c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
            vpn = c.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
            notMetered = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
        ),
    )
}
