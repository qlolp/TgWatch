package ru.tgwatch

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import android.util.Log

/** Dependencies for Telegram primary publication, extras, and outward state broadcasts. */
@Suppress("TooManyFunctions")
internal interface TelegramPublicationHost {
    val publicationLock: Any
    fun acceptsRunningCheck(): Boolean
    fun acceptsExtras(token: ExtraProbeCoordinator.Token): Boolean
    var deferredExtra: MonitorService.Probe?
    fun setLastEndpoints(outcomes: List<ProbeOutcome>)
    fun currentState(): MonitorService.State
    fun publishState(state: MonitorService.State)
    fun persistState(state: MonitorService.State)
    fun historySession(): Long
    fun probeNetwork(): NetworkKind
    fun scheduleRevision(): Long
    val worker: Handler
    fun extraCoordinator(): ExtraProbeCoordinator
    fun targetHasInFlight(): Boolean
    fun slowUnmeasured()
    fun slowOnCheck(status: String, latencyMs: Long, mono: Long)
    fun onTelegramPublished(state: MonitorService.State, outcomes: List<ProbeOutcome>)
    fun recordNetworkStats(now: Long, status: String)
    fun refreshEgressCountry()
    fun ongoingPost(state: MonitorService.State)
    fun refreshOngoingStats(now: Long)
    fun broadcastState()
    fun scheduleCheck(delayMs: Long)
    fun eventNotifications(): EventNotifications
    fun lastVibrationMono(): Long
    fun setLastVibrationMono(mono: Long)
    fun onMeasuredFollowUp(primary: MonitorService.Probe)
}

/** Measured/unmeasured publication, extras probes, alerts, and companion state updates. */
internal class TelegramPublicationController(
    private val context: Context,
    private val host: TelegramPublicationHost,
    private val offlineBackoff: OfflineBackoff,
) {
    private companion object {
        private const val TAG = "TgWatch"
        private const val UNMEASURED_RETRY_MS = 1_000L
    }

    fun publishMeasured(result: MonitorService.Probe) {
        handleResult(result)
        host.onMeasuredFollowUp(result)
        startExtras(result)
    }

    fun publishUnmeasured(result: MonitorService.Probe) {
        host.slowUnmeasured()
        host.setLastEndpoints(result.outcomes.toList())
        val generation = TargetPersistence.active?.generationId
        val at = System.currentTimeMillis()
        HistorySessions.queue(context).submit(host.historySession()) {
            DcLatencyRecorder.record(context, result.outcomes, at, generation)
        }
        host.scheduleCheck(UNMEASURED_RETRY_MS)
    }

    fun drainDeferredExtras() {
        if (host.targetHasInFlight()) return
        val pending = host.deferredExtra ?: return
        host.deferredExtra = null
        startExtras(pending)
    }

    fun startExtras(primary: MonitorService.Probe) {
        synchronized(host.publicationLock) {
            val extra = primary.extraCheck ?: return
            val blocked = extra.endpoints.isEmpty() ||
                Thread.currentThread().isInterrupted ||
                !host.acceptsExtras(extra.token)
            if (blocked) return
            if (host.targetHasInFlight()) host.deferredExtra = primary
            else host.extraCoordinator().submit(
                extra.token,
                { extra.probe.checkExtras(extra.endpoints) },
            ) { outcomes ->
                host.worker.post { publishExtras(primary, extra.token, outcomes) }
            }
        }
    }

    fun publishExtras(
        primary: MonitorService.Probe,
        token: ExtraProbeCoordinator.Token,
        outcomes: List<ProbeOutcome>,
    ) {
        synchronized(host.publicationLock) {
            if (!host.acceptsExtras(token)) return
            val header = context.renderString(R.string.copy_monitor_service_other_services_do_not)
            val lines = outcomes.joinToString("\n") {
                AndroidText.resolve(context, PrimaryAndroidProbe.outcomeLine(it))
            }
            val details = primary.diagnostics + header + lines
            host.setLastEndpoints(primary.outcomes + outcomes)
            host.publishState(host.currentState().copy(diagnostics = details))
            host.broadcastState()
        }
    }

    fun handleResult(p: MonitorService.Probe) {
        synchronized(host.publicationLock) {
            handleResultLocked(p)
        }
    }

    @Suppress("LongMethod", "CyclomaticComplexMethod")
    private fun handleResultLocked(p: MonitorService.Probe) {
        if (!host.acceptsRunningCheck()) return
        host.setLastEndpoints(p.outcomes.toList())
        val now = System.currentTimeMillis()
        val prev = host.currentState()
        val changed = prev.status != p.status
        var lastVibration = prev.lastVibrationAt

        val partialAlert = Prefs.vibratePartial(context)
        val mono = SystemClock.elapsedRealtime()
        val alertsAllowed = Prefs.alertsAllowed(context, now)
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        val vibrate = AlertRules.shouldAlarm(
            p.status.name,
            Prefs.vibrateEnabled(context),
            Prefs.vibrateOffline(context),
            partialAlert,
            alertsAllowed,
            mono,
            host.lastVibrationMono(),
        )
        val sound = AlertRules.shouldAlarm(
            p.status.name,
            Prefs.notifyFor(context, "TG_DOWN") && Prefs.soundFor(context, "TG_DOWN"), false,
            Prefs.notifyFor(context, "PARTIAL") && Prefs.soundFor(context, "PARTIAL"),
            alertsAllowed, mono, host.lastVibrationMono(),
        )
        if (vibrate || sound) {
            host.setLastVibrationMono(mono)
            lastVibration = now
            @Suppress("TooGenericExceptionCaught")
            try {
                if (vibrate) Vibe.alarm(context)
            } catch (e: Exception) {
                Log.w(TAG, "vibrate", e)
            }
        }

        val newState = MonitorService.State(
            status = p.status,
            checkedAt = now,
            checkedElapsed = SystemClock.elapsedRealtime(),
            since = if (changed) now else prev.since,
            latencyMs = p.latencyMs,
            reason = p.reason,
            lastVibrationAt = lastVibration,
            diagnostics = p.diagnostics,
            expectedIntervalSec = offlineBackoff.next(
                p.status.name,
                Prefs.effectiveIntervalSec(
                    context,
                    p.status == MonitorService.Status.TG_DOWN || p.status == MonitorService.Status.NO_NETWORK,
                    !pm.isInteractive,
                ),
            ),
        )
        host.publishState(newState)
        host.persistState(newState)

        MonitorHistory.publish(context, host.historySession(),
            HistoryPublication(newState, changed, partialAlert || Prefs.notifyFor(context, "PARTIAL"),
                p.outcomes, TargetPersistence.active?.generationId), { recovery ->
                synchronized(host.publicationLock) {
                    if (host.acceptsRunningCheck() && host.currentState() === newState &&
                        !MaintenanceWindows.isActive(context, TargetId.TELEGRAM, now)) {
                        if (Prefs.notifyFor(context, "RECOVERY")) host.eventNotifications().recovered(
                            recovery,
                            Prefs.soundFor(context, "RECOVERY"),
                            Prefs.alertsAllowed(context),
                        )
                        if (Prefs.vibrateOnRecovery(context) && Prefs.alertsAllowed(context)) Vibe.recovery(context)
                    }
                }
            }, { host.refreshOngoingStats(now) })

        @Suppress("TooGenericExceptionCaught")
        try {
            val maintenance = MaintenanceWindows.isActive(context, TargetId.TELEGRAM, now)
            val events = host.eventNotifications()
            if (p.status !in setOf(MonitorService.Status.TG_DOWN, MonitorService.Status.PARTIAL)) {
                events.clearOutage()
            }
            if (changed && p.status != MonitorService.Status.OK) events.clearRecovery()
            if (!maintenance) publishEventAlerts(p, changed, sound, alertsAllowed)
            if (p.status == MonitorService.Status.TG_DOWN && !Prefs.notifyFor(context, "TG_DOWN")) {
                events.clearOutage()
            }
            if (p.status == MonitorService.Status.PARTIAL && !Prefs.notifyFor(context, "PARTIAL")) {
                events.clearOutage()
            }
            host.slowOnCheck(p.status.name, p.latencyMs, mono)
        } catch (e: Exception) {
            Log.w(TAG, "event alert", e)
        }

        host.onTelegramPublished(newState, p.outcomes)
        host.recordNetworkStats(now, newState.status.name)
        host.refreshEgressCountry()
        host.ongoingPost(newState)
        host.broadcastState()
        ObservationPublisher.publish(
            context,
            WebhookObservation(
                "telegram",
                newState.status.name,
                newState.checkedAt,
                newState.latencyMs.takeIf { it >= 0L },
                host.probeNetwork(),
                host.scheduleRevision(),
                measured = newState.status != MonitorService.Status.UNKNOWN,
                stale = newState.isStale(now),
                expectedIntervalSec = newState.expectedIntervalSec,
            ),
        )
    }

    private fun publishEventAlerts(p: MonitorService.Probe, changed: Boolean, sound: Boolean, alertsAllowed: Boolean) {
        val fire = changed || sound
        val events = host.eventNotifications()
        if (fire && p.status == MonitorService.Status.TG_DOWN && Prefs.notifyFor(context, "TG_DOWN")) {
            events.outage(p.reason, sound, alertsAllowed)
        }
        if (fire && p.status == MonitorService.Status.PARTIAL && Prefs.notifyFor(context, "PARTIAL")) {
            events.partial(p.reason, sound, alertsAllowed)
        }
    }
}
