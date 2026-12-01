package ru.tgwatch.probe

import org.junit.Assert.assertEquals
import org.junit.Test

class WearSyncProtocolTest {
    @Test fun encodeDecodeStatusSnapshot() {
        val snapshot = WearSyncProtocol.StatusSnapshot(
            1_700_000_000_000L,
            listOf(
                WearSyncProtocol.StatusSnapshot.TargetStatus("telegram", "OK", 1_000, false),
                WearSyncProtocol.StatusSnapshot.TargetStatus("matrix", "DOWN", 2_000, true),
            ),
        )
        val roundTrip = WearSyncProtocol.decode(WearSyncProtocol.encode(snapshot))
        assertEquals(snapshot, roundTrip)
    }
}