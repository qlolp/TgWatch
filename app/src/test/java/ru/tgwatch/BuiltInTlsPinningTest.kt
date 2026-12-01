package ru.tgwatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.KeyPairGenerator
import javax.net.ssl.SSLException

class BuiltInTlsPinningTest {
    @Test fun spkiPinIsStableForKey() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair().public
        assertEquals(BuiltInTlsPinning.spkiPin(key), BuiltInTlsPinning.spkiPin(key))
    }

    @Test fun mismatchingPinIsDetected() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair().public
        BuiltInPinStore.replacePins(mapOf("api.telegram.org" to setOf("expected-but-wrong")))
        assertFalse(BuiltInTlsPinning.spkiPin(key) in requireNotNull(BuiltInPinStore.pinsFor("api.telegram.org")))
    }

    @Test fun pinnedHostRequiresCertificate() {
        BuiltInPinStore.replacePins(mapOf("api.telegram.org" to setOf("pin")))
        assertThrows(SSLException::class.java) {
            BuiltInTlsPinning.validatePin("api.telegram.org", emptyArray())
        }
    }

    @Test fun unpinnedHostSkipsValidation() {
        BuiltInPinStore.replacePins(mapOf("api.telegram.org" to setOf("unused")))
        BuiltInTlsPinning.validatePin("custom.example", emptyArray())
    }
}