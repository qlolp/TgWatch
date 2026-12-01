package ru.tgwatch

import android.net.NetworkCapabilities
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NetworkPathPolicyInstrumentedTest {
    private fun caps(
        wifi: Boolean = false,
        internet: Boolean = true,
        validated: Boolean = true,
        captive: Boolean = false,
    ): NetworkCapabilities {
        val builder = NetworkCapabilities.Builder()
        if (internet) builder.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (validated) builder.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        if (captive) builder.addCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        if (wifi) builder.addTransport(NetworkCapabilities.TRANSPORT_WIFI)
        return builder.build()
    }

    @Test fun missingInternetIsUnavailable() {
        assertEquals(PathUnavailable.NO_INTERNET, NetworkPathPolicy.unavailable(caps(internet = false, wifi = true)))
    }

    @Test fun captivePortalIsUnavailable() {
        assertEquals(PathUnavailable.CAPTIVE_PORTAL,
            NetworkPathPolicy.unavailable(caps(wifi = true, captive = true, validated = false)))
    }

    @Test fun unvalidatedWifiIsUnavailable() {
        assertEquals(PathUnavailable.NOT_VALIDATED,
            NetworkPathPolicy.unavailable(caps(wifi = true, validated = false)))
    }

    @Test fun validatedCellularWithoutWifiIsAvailable() {
        val builder = NetworkCapabilities.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        assertNull(NetworkPathPolicy.unavailable(builder.build()))
    }
}