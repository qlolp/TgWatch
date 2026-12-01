package ru.tgwatch

import android.net.NetworkCapabilities

/** Classifies whether the active Android network can carry internet measurements. */
internal enum class PathUnavailable {
    NO_INTERNET,
    CAPTIVE_PORTAL,
    NOT_VALIDATED,
}

internal object NetworkPathPolicy {
    fun unavailable(caps: NetworkCapabilities): PathUnavailable? {
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return PathUnavailable.NO_INTERNET
        if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) {
            return PathUnavailable.CAPTIVE_PORTAL
        }
        val needsValidation = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (needsValidation && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            return PathUnavailable.NOT_VALIDATED
        }
        return null
    }
}