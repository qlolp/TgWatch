package ru.tgwatch

import android.net.Network
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PrimaryAndroidProbePathTest {
    @Test fun missingActiveNetworkNeverStartsProbes() {
        var probed = false
        ExtraProbeCoordinator().use { coordinator ->
            val result = PrimaryAndroidProbe(object : PrimaryNetworkAccess {
                override val activeNetwork: Network? = null
                override fun capabilities(network: Network) = error("unused")
                override fun probe(network: Network): NetworkProbe {
                    probed = true
                    return NetworkProbe(NetworkProbe.executor(), NetworkProbe.extraExecutor())
                }
            }, coordinator, { emptyList() }).check(0)
            assertEquals(MonitorService.Status.NO_NETWORK, result.status)
            assertFalse(probed)
        }
    }
}