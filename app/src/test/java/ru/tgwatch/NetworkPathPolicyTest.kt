package ru.tgwatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkPathPolicyTest {
    @Test fun missingInternetIsUnavailable() {
        assertEquals(
            PathUnavailable.NO_INTERNET,
            NetworkPathPolicy.unavailable(PathCapabilities(
                hasInternet = false, captivePortal = false, validated = true, wifiOrEthernet = true))
        )
    }

    @Test fun captivePortalIsUnavailable() {
        assertEquals(
            PathUnavailable.CAPTIVE_PORTAL,
            NetworkPathPolicy.unavailable(PathCapabilities(
                hasInternet = true, captivePortal = true, validated = false, wifiOrEthernet = true))
        )
    }

    @Test fun unvalidatedWifiIsUnavailable() {
        assertEquals(
            PathUnavailable.NOT_VALIDATED,
            NetworkPathPolicy.unavailable(PathCapabilities(
                hasInternet = true, captivePortal = false, validated = false, wifiOrEthernet = true))
        )
    }

    @Test fun validatedCellularWithoutWifiIsAvailable() {
        assertNull(
            NetworkPathPolicy.unavailable(PathCapabilities(
                hasInternet = true, captivePortal = false, validated = false, wifiOrEthernet = false))
        )
    }
}
