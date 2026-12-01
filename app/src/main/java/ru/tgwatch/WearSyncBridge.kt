package ru.tgwatch

import ru.tgwatch.probe.WearSyncProtocol

/** Phone-side opt-in stub; does not require Google Play services. */
internal object WearSyncBridge {
    fun snapshot(ctx: android.content.Context, now: Long): WearSyncProtocol.StatusSnapshot {
        val ids = TargetId.entries.filter { TargetPreferences.definition(ctx, it).enabled }
        val rows = ids.map { id ->
            val state = TargetStateStore.current(ctx, id)
            WearSyncProtocol.StatusSnapshot.TargetStatus(
                id.wire,
                state.status.name,
                state.checkedAtMs.coerceAtLeast(0),
                TargetOverviewPolicy.state(TargetOverviewInput(state, MonitorService.running,
                    TargetPreferences.definition(ctx, id).enabled, false, now,
                    android.os.SystemClock.elapsedRealtime())) == TargetOverviewState.STALE,
            )
        }
        val targets = rows.ifEmpty {
            listOf(WearSyncProtocol.StatusSnapshot.TargetStatus("telegram", "UNKNOWN", now, true))
        }
        return WearSyncProtocol.StatusSnapshot(now.coerceAtLeast(0), targets)
    }

    fun publishIfEnabled(ctx: android.content.Context, now: Long): Boolean {
        if (!Prefs.sp(ctx).getBoolean(KEY_ENABLED, false)) return false
        return WearSyncProtocol.Transport.publish(snapshot(ctx, now))
    }

    private const val KEY_ENABLED = "wear_sync_opt_in"
}
