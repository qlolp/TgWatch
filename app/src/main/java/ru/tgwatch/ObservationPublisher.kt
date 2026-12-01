package ru.tgwatch

import android.content.Context
import android.util.Log

/** Fired once after the monitor accepts a durable observation; not replayed from cache. */
internal data class ObservationPublished(val observation: WebhookObservation)

internal fun interface ObservationDelivery {
    fun onObservationPublished(ctx: Context, event: ObservationPublished)
}

/**
 * In-process fan-out for optional delivery adapters. Generation fences, filters and physical
 * transport slots stay inside each subscriber ([WebhookNotifier], [MqttNotifier]).
 */
internal object ObservationPublisher {
    private val deliveries: List<ObservationDelivery> = listOf(
        ObservationDelivery { ctx, event -> WebhookNotifier.deliverPublished(ctx, event.observation) },
        ObservationDelivery { ctx, event -> MqttNotifier.deliverPublished(ctx, event.observation) },
    )

    fun publish(ctx: Context, observation: WebhookObservation) {
        val event = ObservationPublished(observation)
        val app = ctx.applicationContext
        for (delivery in subscribed()) {
            @Suppress("TooGenericExceptionCaught")
            try {
                delivery.onObservationPublished(app, event)
            } catch (e: RuntimeException) {
                Log.w("TgWatch", "observation publish: ${e.javaClass.simpleName}")
            }
        }
    }

    @Synchronized internal fun replaceDeliveriesForTest(
        replacement: List<ObservationDelivery>?,
    ): List<ObservationDelivery>? {
        val prior = testDeliveries
        testDeliveries = replacement
        return prior
    }

    private var testDeliveries: List<ObservationDelivery>? = null

    @Synchronized private fun subscribed(): List<ObservationDelivery> = testDeliveries ?: deliveries
}
