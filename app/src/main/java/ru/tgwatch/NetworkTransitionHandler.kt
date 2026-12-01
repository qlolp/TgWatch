package ru.tgwatch

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

/** Service hooks for invalidating probes and refreshing dependents after a network transition. */
internal interface NetworkTransitionHost {
    val publicationLock: Any
    fun invalidateExtras()
    fun clearDeferredExtra()
    fun onCheckScheduleNetworkChanged(delayMs: Long): Long
    fun onTargetMonitoringNetworkChanged(revision: Long)
    fun onRegionalChanged()
    fun refreshEgressCountry(force: Boolean)
}

/** ConnectivityManager callback and publicationLock-scoped [networkChanged]. */
internal class NetworkTransitionHandler(private val host: NetworkTransitionHost) {
    private val networkTransitions = NetworkTransitions()

    val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (networkTransitions.available(network.networkHandle)) networkChanged(1_500L)
        }
        override fun onLost(network: Network) {
            networkTransitions.lost()
            networkChanged(500L)
        }
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (networkTransitions.capabilities(
                    network.networkHandle,
                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
                )) {
                networkChanged(800L)
            }
        }
    }

    fun networkChanged(delayMs: Long) {
        synchronized(host.publicationLock) {
            host.invalidateExtras()
            host.clearDeferredExtra()
            val revision = host.onCheckScheduleNetworkChanged(delayMs)
            host.onTargetMonitoringNetworkChanged(revision)
            host.onRegionalChanged()
            host.refreshEgressCountry(force = true)
        }
    }
}