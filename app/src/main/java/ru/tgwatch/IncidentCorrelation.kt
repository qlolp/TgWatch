package ru.tgwatch

import android.content.Context
import java.util.TimeZone

/**
 * Temporal clustering and privacy-safe sharing for the incident center. Proximity windows describe
 * coincidence only — never causation.
 */
internal object IncidentCorrelation {
    data class Cluster(val at: Long, val events: List<IncidentCenter.Event>) {
        init {
            require(events.isNotEmpty())
            require(events.all { it.at in at - ChangeSummary.CORRELATE_MS..at + ChangeSummary.CORRELATE_MS })
        }
    }

    fun filterTarget(events: List<IncidentCenter.Event>, target: TargetId?): List<IncidentCenter.Event> =
        if (target == null) events else events.filter { it.targetId == null || it.targetId == target }

    fun clusters(events: List<IncidentCenter.Event>,
        windowMs: Long = ChangeSummary.CORRELATE_MS): List<Cluster> {
        require(windowMs >= 0)
        if (events.isEmpty()) return emptyList()
        val sorted = events.sortedBy { it.at }
        val groups = mutableListOf<MutableList<IncidentCenter.Event>>()
        var anchor = sorted.first().at
        var bucket = mutableListOf(sorted.first())
        for (event in sorted.drop(1)) {
            if (event.at - anchor <= windowMs) bucket += event else {
                groups += bucket
                bucket = mutableListOf(event)
                anchor = event.at
            }
        }
        groups += bucket
        return groups.map { group -> Cluster(group.minOf { it.at }, group.toList()) }
    }

    fun shareText(ctx: Context, events: List<IncidentCenter.Event>, zone: TimeZone = TimeZone.getDefault()): String {
        val lines = buildList {
            add(ctx.getString(R.string.incident_share_disclaimer))
            clusters(events).forEach { cluster ->
                val stamp = absoluteTimeText(cluster.at, zone)
                add(ctx.getString(R.string.incident_share_cluster, stamp, cluster.events.size))
                cluster.events.sortedByDescending { it.at }.take(IncidentCenter.MAX_EVENTS).forEach { event ->
                    add(shareLine(ctx, event, zone))
                }
                add("")
            }
        }
        return lines.joinToString("\n").trim()
    }

    private fun shareLine(ctx: Context, event: IncidentCenter.Event, zone: TimeZone): String {
        val at = absoluteTimeText(event.at, zone)
        return when (event.kind) {
            IncidentCenter.Kind.OUTAGE -> {
                val name = event.targetId?.let { TargetNames.label(ctx, it) }
                    ?: ctx.getString(R.string.incident_share_unknown_target)
                ctx.getString(R.string.incident_share_outage, name, at)
            }
            IncidentCenter.Kind.NETWORK -> ctx.getString(R.string.incident_share_network, at)
            IncidentCenter.Kind.COUNTRY -> ctx.getString(R.string.incident_share_country, at)
            IncidentCenter.Kind.GEO_BLOCK -> ctx.getString(R.string.incident_share_geo, at)
        }
    }
}
