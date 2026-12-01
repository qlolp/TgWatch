package ru.tgwatch

import org.junit.Assert.assertEquals
import org.junit.Test

class TargetFavoritesTest {
    @Test fun orderingPutsFavoritesFirstUsingPublicWiresOnly() {
        val ordered = TargetFavorites.ordered(
            listOf(TargetId.TELEGRAM, TargetId.MATRIX, TargetId.WHATSAPP),
            setOf(TargetId.MATRIX.wire),
        )
        assertEquals(listOf(TargetId.MATRIX, TargetId.TELEGRAM, TargetId.WHATSAPP), ordered)
    }
}