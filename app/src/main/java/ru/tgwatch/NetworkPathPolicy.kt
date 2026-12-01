package ru.tgwatch

import android.net.NetworkCapabilities

/** Classifies whether the active Android network can carry internet measurements. */
internal enum class PathUnavailable {
    NO_INTERNET,
    CAPTIVE_PORTAL,
    NOT_VALIDATED,
}

internal data class PathCapabilities(
    val hasInternet: Boolean,
    val captivePortal: Boolean,
    val validated: Boolean,
    val wifiOrEthernet: Boolean,
)

internal object NetworkPathPolicy {
    fun unavailable(caps: NetworkCapabilities): PathUnavailable? = unavailable(
        PathCapabilities(
            hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            captivePortal = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
            validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            wifiOrEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
        )
    )

    fun unavailable(caps: PathCapabilities): PathUnavailable? = when {
        !caps.hasInternet -> PathUnavailable.NO_INTERNET
        caps.captivePortal -> PathUnavailable.CAPTIVE_PORTAL
        caps.wifiOrEthernet && !caps.validated -> PathUnavailable.NOT_VALIDATED
        else -> null
    }
}
