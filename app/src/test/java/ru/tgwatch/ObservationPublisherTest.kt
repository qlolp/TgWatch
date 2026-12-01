package ru.tgwatch

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test

class ObservationPublisherTest {
    private val ctx = object : Application() {
        override fun getApplicationContext() = this
    }

    @Test
    fun publishFansOutToEveryDelivery() {
        val counts = intArrayOf(0, 0)
        val prior = ObservationPublisher.replaceDeliveriesForTest(
            listOf(
                ObservationDelivery { _, _ -> counts[0]++ },
                ObservationDelivery { _, _ -> counts[1]++ },
            ),
        )
        try {
            ObservationPublisher.publish(ctx, WebhookObservation("matrix", "DOWN", 1_000, null,
                NetworkKind.WIFI, 1, true, false))
            assertEquals(1, counts[0])
            assertEquals(1, counts[1])
        } finally {
            ObservationPublisher.replaceDeliveriesForTest(prior)
        }
    }

    @Test
    fun publishSurvivesFailingDeliveryWithoutRethrow() {
        val prior = ObservationPublisher.replaceDeliveriesForTest(listOf(
            ObservationDelivery { _, _ -> throw RuntimeException("https://ntfy.sh/secret-topic") },
        ))
        try {
            ObservationPublisher.publish(ctx, WebhookObservation("telegram", "DOWN", 1, null,
                NetworkKind.WIFI, 1, true, false))
        } finally {
            ObservationPublisher.replaceDeliveriesForTest(prior)
        }
    }
}