package ru.tgwatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MaintenancePortableCodecTest {
    private val sample = MaintenanceWindow("w1", 60, 120, 0b0111110, true)

    @Test fun roundTripSideChannelDoesNotTouchBackupFormat() {
        val encoded = MaintenancePortableCodec.encode(mapOf(
            TargetId.TELEGRAM to listOf(sample),
            TargetId.MATRIX to listOf(sample.copy(id = "w2", enabled = false)),
        ))
        val decoded = MaintenancePortableCodec.decode(encoded)
        assertEquals(2, decoded?.size)
        assertEquals(sample, decoded?.get(TargetId.TELEGRAM)?.single())
        assertEquals(MaintenancePortableCodec.SIDE_CHANNEL_MARKER, "tgwatch.maintenance.v1")
    }

    @Test fun invalidPayloadReturnsNull() {
        assertNull(MaintenancePortableCodec.decode("not-a-target:bad|row"))
    }
}