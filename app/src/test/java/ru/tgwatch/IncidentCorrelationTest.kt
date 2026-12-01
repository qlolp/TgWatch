package ru.tgwatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IncidentCorrelationTest {
    private val window = ChangeSummary.CORRELATE_MS

    @Test fun clustersRespectUpperBound() {
        val events = listOf(
            event(0, TargetId.TELEGRAM),
            event(window, TargetId.MATRIX),
            event(window + 1, TargetId.WHATSAPP),
        )
        val clusters = IncidentCorrelation.clusters(events)
        assertEquals(2, clusters.size)
        assertEquals(2, clusters[0].events.size)
        assertEquals(1, clusters[1].events.size)
    }

    @Test fun filterByTargetKeepsRegionalEvents() {
        val events = listOf(
            event(1, TargetId.TELEGRAM),
            event(2, null),
            event(3, TargetId.MATRIX),
        )
        val filtered = IncidentCorrelation.filterTarget(events, TargetId.TELEGRAM)
        assertEquals(2, filtered.size)
        assertTrue(filtered.any { it.targetId == TargetId.TELEGRAM })
        assertTrue(filtered.any { it.targetId == null })
    }

    private fun event(at: Long, target: TargetId?) = IncidentCenter.Event(
        at, at + 1, IncidentCenter.Kind.OUTAGE, targetId = target,
    )
}