package ru.tgwatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInPinStoreTest {
    @Test fun parsesPinsAndIgnoresComments() {
        val pins = BuiltInPinStore.parse(
            """
            # Telegram
            api.telegram.org=pinA,pinB
            web.telegram.org=pinC
            """.trimIndent().byteInputStream(),
        )
        assertEquals(setOf("pinA", "pinB"), pins["api.telegram.org"])
        assertEquals(setOf("pinC"), pins["web.telegram.org"])
    }

    @Test fun customHostsAreNotPinned() {
        assertFalse(BuiltInPinStore.isBuiltInHttpsHost("status.example.org"))
        assertNull(BuiltInPinStore.pinsFor("status.example.org"))
    }

    @Test fun builtInHostsAreRecognized() {
        assertTrue(BuiltInPinStore.isBuiltInHttpsHost("api.telegram.org"))
    }
}