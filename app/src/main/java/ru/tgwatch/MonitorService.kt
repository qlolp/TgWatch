package ru.tgwatch

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Bounded parallel MTProto/HTTPS monitoring with a persistent status and optional event alerts.
 */
class MonitorService : Service() {

    enum class Status { UNKNOWN, OK, PARTIAL, TG_DOWN, NO_NETWORK }

    data class State(
        val status: Status = Status.UNKNOWN,
        val checkedAt: Long = 0L,
        val since: Long = System.currentTimeMillis(),
        val latencyMs: Long = -1L,
        val reason: String = "",
        val lastVibrationAt: Long = 0L,
        val diagnostics: String = "",
        val expectedIntervalSec: Int = 30,
        val checkedElapsed: Long = 0L,
    ) {
        val bad get() = status == Status.TG_DOWN || status == Status.NO_NETWORK

        /**
         * Judged against the interval this result scheduled: [expectedIntervalSec] already holds the
         * profile, screen-off sleep and offline backoff, so current settings are not re-read here.
         */
        fun isStale(now: Long, elapsedNow: Long = SystemClock.elapsedRealtime()): Boolean =
            checkedAt > 0L && (now < checkedAt || if (checkedElapsed > 0L)
                ProbeRules.isStale(checkedElapsed, elapsedNow, expectedIntervalSec)
                else ProbeRules.isStale(checkedAt, now, expectedIntervalSec))
    }

    internal data class Probe(val status: Status, val latencyMs: Long, val reason: String, val diagnostics: String = "",
        val outcomes: List<ProbeOutcome> = emptyList(), val extraCheck: ExtraCheck? = null) {
        val publishable get() = if (outcomes.isEmpty()) status != Status.UNKNOWN else ProbeReport(outcomes).publishable
    }

    internal data class ExtraCheck(val token: ExtraProbeCoordinator.Token, val probe: NetworkProbe,
        val endpoints: List<ProbeEndpoint>)

    @Suppress("TooManyFunctions")
    companion object {
        private const val TAG = "TgWatch"

        const val ACTION_START = "ru.tgwatch.action.START"
        const val ACTION_STOP = "ru.tgwatch.action.STOP"
        const val ACTION_CHECK_NOW = "ru.tgwatch.action.CHECK_NOW"
        const val ACTION_HEALTH = "ru.tgwatch.action.HEALTH"
        const val ACTION_SETTINGS = "ru.tgwatch.action.SETTINGS"
        const val ACTION_STATE_CHANGED = "ru.tgwatch.action.STATE_CHANGED"

        /** Будильник системы: пора проверять, даже если телефон спит. */
        internal const val ACTION_ALARM = "ru.tgwatch.action.ALARM"

        const val CHECK_URL = "https://api.telegram.org/"

        private const val NOTIFICATION_ID = 1
        private const val VIBRATION_GAP_MS = AlertRules.GAP_MS
        private const val WAKE_LOCK_TIMEOUT_MS = 60_000L
        private const val INTERRUPTED_RETRY_MS = 10_000L

        /** Будильник ставим только на настоящие паузы, а не на мгновенные перепроверки. */
        private const val ALARM_MIN_DELAY_MS = 5_000L

        @Volatile
        var running = false
            private set

        @Volatile
        var state = State()
            private set

        @Volatile private var activeService: MonitorService? = null
        @Volatile private var lastEndpoints: List<ProbeOutcome> = emptyList()
        @Volatile private var lastScheduleDiagnostics = ScheduleDiagnostics.Snapshot()

        fun endpointOutcomes(): List<ProbeOutcome> = lastEndpoints
        internal var regionalRequest: (() -> Boolean)? = null
        fun schedulingDiagnostics(): ScheduleDiagnostics.Snapshot =
            activeService?.scheduleDiagnostics?.snapshot() ?: lastScheduleDiagnostics

        internal fun updateLastScheduleDiagnostics(snapshot: ScheduleDiagnostics.Snapshot) {
            lastScheduleDiagnostics = snapshot
        }

        /** Cached counters only: this path never opens or waits for the history journal. */
        fun healthSnapshot(): MonitorHealth {
            val busy = ProbeAdmission.process.snapshot()
            return MonitorHealth(activeService?.checkStartedMono ?: 0L,
                lastEndpoints.count { it.measurement == ProbeMeasurement.NOT_MEASURED }, busy.primary, busy.secondary,
                if (HistorySessions.backpressured) HistoryFailure.BACKPRESSURE else History.healthFailure,
                RecoveryCoordinator.state)
        }

        /** Queue against this service instance only; never create or resurrect a service. */
        fun requestRunningCheck(ctx: Context, id: TargetId = TargetId.TELEGRAM,
            admission: () -> Boolean = { true }): Boolean {
            val service = activeService ?: return false
            return if (id != TargetId.TELEGRAM) service.requestSecondaryCheck(ctx, id, admission)
            else synchronized(service) {
                if (service.acceptsRunningCheck(ctx) && TargetPreferences.definition(ctx, TargetId.TELEGRAM).enabled) {
                    var admitted = false
                    // The queued task cannot acquire this lock until durable admission completes.
                    val queued = service.worker.post {
                        synchronized(service) {
                            val enabled = TargetPreferences.definition(ctx, TargetId.TELEGRAM).enabled
                            if (admitted && service.acceptsRunningCheck(ctx) && enabled) {
                                service.offlineBackoff.reset()
                                service.scheduling.scheduleCheck(0L)
                            }
                        }
                    }
                    if (queued) admitted = admission()
                    if (admitted) service.scheduleDiagnostics.manual(service.checkStartedMono > 0L)
                    admitted
                } else false
            }
        }

        internal val targetRepository: TargetRepository? get() = activeService
            ?.takeUnless { !running || it.destroyed || it.stopping }?.targetMonitoring?.repository
        internal val secondaryIntervals: Map<TargetId, Int> get() = activeService
            ?.takeUnless { !running || it.destroyed || it.stopping }?.targetMonitoring?.expectedIntervals.orEmpty()

        fun start(ctx: Context) {
            if (BackupManager.hasPending() && RecoveryCoordinator.state != RecoveryState.INITIALIZING) return
            ctx.startForegroundService(Intent(ctx, MonitorService::class.java).setAction(ACTION_START))
        }

        fun send(ctx: Context, action: String, targetId: TargetId = TargetId.TELEGRAM) {
            if (BackupManager.hasPending() && RecoveryCoordinator.state != RecoveryState.INITIALIZING) return
            val intent = Intent(ctx, MonitorService::class.java).setAction(action)
                .putExtra(TargetAutomation.EXTRA_TARGET_ID, targetId.wire)
            if (running) {
                ctx.startService(intent)
            } else {
                ctx.startForegroundService(intent)
            }
        }

        fun stop(ctx: Context) {
            activeService?.let { synchronized(it) { it.stopping = true; it.extraCoordinator.invalidate() } }
            ctx.stopService(Intent(ctx, MonitorService::class.java))
        }

        /** Wait for history/log teardown, not merely the early running=false publication. */
        fun stopAndAwait(ctx: Context, timeoutMs: Long = 10_000L) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                error("Cannot await service/history teardown on the main thread")
            }
            val captured = AtomicReference<MonitorService?>()
            val requested = CountDownLatch(1)
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            Handler(Looper.getMainLooper()).post {
                captured.set(activeService)
                stop(ctx)
                requested.countDown()
            }
            check(requested.await(timeoutMs, TimeUnit.MILLISECONDS)) { "Service stop request timed out" }
            captured.get()?.let {
                check(it.stopped.await((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0),
                    TimeUnit.MILLISECONDS)) { "Service teardown timed out" }
            }
            HistorySessions.awaitClosed(ctx, deadline - SystemClock.elapsedRealtime())
        }

        private val resumeAfterRecovery: () -> Unit = {
            Handler(Looper.getMainLooper()).post {
                activeService?.takeUnless { it.destroyed || it.stopping }?.let {
                    it.onStartCommand(Intent(it, MonitorService::class.java).setAction(ACTION_START), 0, 0)
                }
            }
        }

        fun clearRestoredState() {
            RegionalStateStore.clear()
            activeService?.let { synchronized(it) { it.extraCoordinator.invalidate() } }
            state = State()
            lastEndpoints = emptyList()
            lastScheduleDiagnostics = ScheduleDiagnostics.Snapshot()
        }

        fun restorePersistedState(ctx: Context) {
            if (state.checkedAt > 0L) return
            Prefs.loadLastState(ctx)?.let { state = it }
        }
    }

    private var historySession = 0L
    private var targetMonitoring: TargetMonitoring? = null
    private var regionalMonitor: RegionalMonitor? = null
    @Volatile private var telegramDueElapsed: Long? = null
    private var deferredExtra: Probe? = null
    private lateinit var workerThread: HandlerThread
    private val stopped = CountDownLatch(1)
    private lateinit var worker: Handler
    private lateinit var nm: NotificationManager
    private lateinit var cm: ConnectivityManager
    private lateinit var pm: PowerManager
    private lateinit var am: AlarmManager
    private lateinit var eventNotifications: EventNotifications
    private var slowController: SlowAlertController? = null
    private var targetAlertController: TargetAlertController? = null
    private val offlineBackoff = OfflineBackoff()

    @Synchronized private fun requestSecondaryCheck(ctx: Context, id: TargetId, admission: () -> Boolean): Boolean {
        val definition = TargetPreferences.definition(ctx, id)
        val unlocked = getSystemService(android.os.UserManager::class.java).isUserUnlocked
        val available = acceptsRunningCheck(ctx) && definition.enabled && (!definition.requiresEndpoint || unlocked)
        if (!available) return false
        var admitted = false
        val queued = worker.post {
            synchronized(this) {
                if (admitted && acceptsRunningCheck(ctx)) {
                    targetMonitoring?.let { targets ->
                        targets.refresh(notify = false)
                        targets.request(id)
                        targets.startDue()
                    }
                }
            }
        }
        if (queued) admitted = admission()
        return admitted
    }
    private val scheduleDiagnostics = ScheduleDiagnostics()

    @Suppress("TooManyFunctions")
    private val schedulingHost = object : CheckSchedulingHost {
        override val destroyed get() = this@MonitorService.destroyed
        override val stopping get() = this@MonitorService.stopping
        override val worker get() = this@MonitorService.worker
        override fun targetMonitoring() = this@MonitorService.targetMonitoring
        override fun regionalMonitor() = this@MonitorService.regionalMonitor
        override var telegramDueElapsed
            get() = this@MonitorService.telegramDueElapsed
            set(value) { this@MonitorService.telegramDueElapsed = value }
        override val scheduleDiagnostics get() = this@MonitorService.scheduleDiagnostics
        override fun isDeviceIdleMode() = pm.isDeviceIdleMode
        override fun runCheck() = this@MonitorService.runCheck()
        override fun releaseWakeLock() = this@MonitorService.releaseWakeLock()
        override fun acceptsRunningCheck() = this@MonitorService.acceptsRunningCheck(this@MonitorService)
        override val checkStartedMono get() = this@MonitorService.checkStartedMono
        override fun acquireWakeLockForCheck(force: Boolean) = this@MonitorService.acquireWakeLockForCheck(force)
        override fun keepAwake() = Prefs.keepAwake(this@MonitorService)
        override fun armAlarmManager(at: Long) = this@MonitorService.armAlarmManager(at)
        override fun disarmAlarmManager() = this@MonitorService.disarmAlarmManager()
        override fun isInteractive() = pm.isInteractive
        override fun currentState() = state
    }

    internal val scheduling = CheckSchedulingCoordinator(offlineBackoff::reset, schedulingHost, ALARM_MIN_DELAY_MS)
    internal val checkRunnable = scheduling.checkRunnable

    @Volatile private var stopping = false
    private val ongoing by lazy(LazyThreadSafetyMode.NONE) {
        OngoingNotificationController(this, { nm }, NOTIFICATION_ID, object : OngoingNotificationHost {
            override val isDestroyed get() = destroyed
            override val historySession get() = this@MonitorService.historySession
            override fun currentState() = state
            override fun acceptsRunningCheck() = this@MonitorService.acceptsRunningCheck(this@MonitorService)
            override fun servicePending(requestCode: Int, action: String) =
                this@MonitorService.servicePending(requestCode, action)
        })
    }

    private fun acceptsRunningCheck(ctx: Context): Boolean = activeService === this && running &&
        !destroyed && !stopping && RecoveryCoordinator.state == RecoveryState.READY &&
        Prefs.isEnabled(ctx) && !BackupManager.hasPending()

    /**
     * Ограниченный пул; один зависший адрес не занимает новые потоки при повторных проверках.
     */
    private val probeExecutor: ExecutorService = NetworkProbe.executor()
    private val extraProbeExecutor: ExecutorService = NetworkProbe.extraExecutor()
    private val extraCoordinator = ExtraProbeCoordinator()

    private val networkTransitionsHandler = NetworkTransitionHandler(object : NetworkTransitionHost {
        override val publicationLock: Any get() = this@MonitorService
        override fun invalidateExtras() = extraCoordinator.invalidate()
        override fun clearDeferredExtra() { deferredExtra = null }
        override fun onCheckScheduleNetworkChanged(delayMs: Long): Long {
            scheduling.checkSchedule.networkChanged(delayMs)
            return scheduling.checkSchedule.revision
        }
        override fun onTargetMonitoringNetworkChanged(revision: Long) {
            targetMonitoring?.networkChanged(revision)
        }
        override fun onRegionalChanged() { regionalMonitor?.changed() }
        override fun refreshEgressCountry(force: Boolean) { EgressCountryUi.refreshActive(this@MonitorService, force) }
    })

    @Suppress("TooManyFunctions")
    private val telegramPublication = TelegramPublicationController(this, object : TelegramPublicationHost {
        override val publicationLock: Any get() = this@MonitorService
        override fun acceptsRunningCheck() = this@MonitorService.acceptsRunningCheck(this@MonitorService)
        override fun acceptsExtras(token: ExtraProbeCoordinator.Token) =
            acceptsRunningCheck(this@MonitorService) &&
                extraCoordinator.accepts(token, scheduling.checkSchedule.revision, cm.activeNetwork?.networkHandle)
        override var deferredExtra
            get() = this@MonitorService.deferredExtra
            set(value) { this@MonitorService.deferredExtra = value }
        override fun setLastEndpoints(outcomes: List<ProbeOutcome>) { lastEndpoints = outcomes }
        override fun currentState() = state
        override fun publishState(newState: State) { state = newState }
        override fun persistState(newState: State) {
            Prefs.saveLastState(this@MonitorService, newState.status, newState.checkedAt, newState.since,
                newState.latencyMs, newState.reason, newState.lastVibrationAt, newState.diagnostics,
                newState.expectedIntervalSec)
        }
        override fun historySession() = historySession
        override fun probeNetwork() = probeNetwork
        override fun scheduleRevision() = scheduling.checkSchedule.revision
        override val worker get() = this@MonitorService.worker
        override fun extraCoordinator() = extraCoordinator
        override fun targetHasInFlight() = targetMonitoring?.hasInFlight == true
        override fun slowUnmeasured() { slowController?.unmeasured() }
        override fun slowOnCheck(status: String, latencyMs: Long, mono: Long) {
            slowController?.onCheck(status, latencyMs, mono)
        }
        override fun onTelegramPublished(state: State, outcomes: List<ProbeOutcome>) {
            targetMonitoring?.onTelegram(state, outcomes)
        }
        override fun recordNetworkStats(now: Long, status: String) {
            NetworkStats.record(this@MonitorService, now, probeNetwork, status)
        }
        override fun refreshEgressCountry() { EgressCountryUi.refreshActive(this@MonitorService) }
        override fun ongoingPost(state: State) { ongoing.post(state) }
        override fun refreshOngoingStats(now: Long) { ongoing.refreshStats(now) }
        override fun broadcastState() = this@MonitorService.broadcastState()
        override fun scheduleCheck(delayMs: Long) = scheduling.scheduleCheck(delayMs)
        override fun eventNotifications() = eventNotifications
        override fun lastVibrationMono() = lastVibrationMono
        override fun setLastVibrationMono(mono: Long) { lastVibrationMono = mono }
        override fun onMeasuredFollowUp(primary: Probe) { targetMonitoring?.startDue() }
    }, offlineBackoff)

    private val primaryChecks = PrimaryCheckController(this, object : PrimaryCheckHost {
        override val publicationLock: Any get() = this@MonitorService
        override fun acceptsRunningCheck() = this@MonitorService.acceptsRunningCheck(this@MonitorService)
        override fun currentScheduleRevision() = scheduling.checkSchedule.revision
        override fun createProbe() = PrimaryAndroidProbe.create(cm, probeExecutor, extraProbeExecutor,
            extraCoordinator, ::informationalEndpoints)
        override fun onNetworkKind(kind: NetworkKind) { probeNetwork = kind }
        override fun onMeasured(result: Probe) = telegramPublication.publishMeasured(result)
        override fun onUnmeasured(result: Probe) = telegramPublication.publishUnmeasured(result)
    })

    private var wakeLock: PowerManager.WakeLock? = null
    private var loopStarted = false
    private var lastVibrationMono = -1L
    private var probeNetwork = NetworkKind.UNKNOWN
    @Volatile private var lastProgressMono = 0L
    @Volatile private var checkStartedMono = 0L
    private val healthHandler = Handler(android.os.Looper.getMainLooper())
    private val healthTick = object : Runnable {
        override fun run() {
            if (destroyed) return
            if (RecoveryCoordinator.state == RecoveryState.FAILED) { stopSelf(); return }
            slowController?.reconcile()
            targetAlertController?.reconcile()
            regionalMonitor?.tick()
            ongoing.post(state, periodic = true)
            StatusWidget.refreshIfChanged(this@MonitorService)
            ongoing.scheduleStatisticsRefresh()
            ensureProgress()
            healthHandler.postDelayed(this, 15_000L)
        }
    }
    private fun ensureProgress() {
        val now = SystemClock.elapsedRealtime()
        // Primary checks have a 12-second network budget. If overdue, cancel wait and retry.
        if (checkStartedMono > 0 && now - checkStartedMono > 30_000L) {
            workerThread.interrupt()
        } else if (checkStartedMono == 0L && ServiceHealth.isOverdue(lastProgressMono, now,
            TargetServiceHealth.expectedIntervalSec(this))) {
            scheduling.scheduleCheck(0L)
        }
    }

    private fun scheduleCheck(delayMs: Long) = scheduling.scheduleCheck(delayMs)

    @Volatile
    private var destroyed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        activeService = this
        historySession = HistorySessions.queue(this).open()
        nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        OngoingNotification.createChannels(this, nm)
        eventNotifications = EventNotifications(this, nm)
        targetAlertController = TargetAlertController(this, nm) { acceptsRunningCheck(this) }
        slowController = SlowAlertController(this, eventNotifications, {
            acceptsRunningCheck(this) && TargetPreferences.definition(this, TargetId.TELEGRAM).enabled
        }, { text ->
            HistorySessions.queue(this).submit(historySession) { EventLog.add(this, text) }
        })
        restorePersistedState(this)
        seedVibrationCooldown()

        workerThread = HandlerThread("tg-check")
        workerThread.start()
        worker = Handler(workerThread.looper)
        targetMonitoring = createTargetMonitoring()
        regionalMonitor = RegionalMonitor(checkNotNull(targetMonitoring).host).also { regionalRequest = it::request }

        running = true
        lastProgressMono = SystemClock.elapsedRealtime()
        healthHandler.postDelayed(healthTick, 15_000L)
        WatchdogReceiver.schedule(this)
        try {
            cm.registerDefaultNetworkCallback(networkTransitionsHandler.networkCallback)
        } catch (e: Exception) {
            Log.w(TAG, "registerDefaultNetworkCallback", e)
        }
        // SCREEN_ON/OFF are protected system broadcasts, so no export flag is needed.
        val screen = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }
        registerReceiver(scheduling.screenReceiver, screen)
    }

    private fun createTargetMonitoring() = TargetMonitoring(object : TargetMonitorHost {
        override val context: Context get() = this@MonitorService
        override val worker: Handler get() = this@MonitorService.worker
        override val primaryPool: ExecutorService get() = probeExecutor
        override val secondaryPool: ExecutorService get() = extraProbeExecutor
        override fun isCurrent(): Boolean =
            activeService === this@MonitorService && acceptsRunningCheck(this@MonitorService)
        override fun acquireWakeLock() = acquireWakeLockForCheck()
        override fun onProgress() {
            lastProgressMono = SystemClock.elapsedRealtime()
            WatchdogReceiver.schedule(this@MonitorService)
            releaseWakeLock()
            telegramPublication.drainDeferredExtras()
            scheduling.rearmChecks()
        }
        override fun onPublished(snapshot: TargetSnapshot, report: TargetReport) {
            if (snapshot.id != TargetId.TELEGRAM && report.publishable) {
                TargetHistories.publish(this@MonitorService, historySession, snapshot, report.publishable) { recovery ->
                    val current = targetMonitoring?.repository?.snapshot(snapshot.id) === snapshot
                    if (isCurrent() && current) targetAlertController?.recovered(snapshot, recovery)
                }
                runCatching { targetAlertController?.onCheck(snapshot) }.onFailure {
                    Log.w(TAG, "target alert: ${it.javaClass.simpleName}")
                }
                ObservationPublisher.publish(this@MonitorService, TargetWebhookObservation.from(snapshot, report,
                    targetMonitoring?.repository?.currentNetworkRevision ?: 0L,
                    System.currentTimeMillis(), SystemClock.elapsedRealtime()))
                ongoing.post(state)
                broadcastState()
            }
        }
        override fun onUnmeasured(id: TargetId) { targetAlertController?.unmeasured(id) }
    })

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val intended = TargetId.entries.filterTo(mutableSetOf()) {
            Prefs.isEnabled(this) && TargetPreferences.storedDefinition(this, it).enabled
        }
        val command = TargetServiceCommands.route(intent?.action,
            intent?.getStringExtra(TargetAutomation.EXTRA_TARGET_ID), intended,
            Prefs.isEnabled(this) && RegionalPreferences.anyEnabled(this))
        if (command.ignored) return START_STICKY
        val action = command.action
        if (command.stopTarget) TargetPreferences.stop(this, command.targetId)
        recordRequestedTrigger(action)
        if (command.stopAll) Prefs.setEnabled(this, false)
        if (awaitingRecovery()) return START_NOT_STICKY
        if (action == ACTION_SETTINGS || action == ACTION_CHECK_NOW) offlineBackoff.reset()
        if (!Prefs.isEnabled(this) || BackupManager.hasPending()) {
            stopSelf()
            return START_NOT_STICKY
        }

        worker.post { targetMonitoring?.refresh(); regionalMonitor?.tick() }
        if (action == ACTION_HEALTH) ensureProgress()
        val first = beginLoop()
        slowController?.reconcile()
        targetAlertController?.reconcile()
        dispatchStartAction(action, first, command.targetId)

        return START_STICKY
    }

    private fun dispatchStartAction(action: String?, first: Boolean, targetId: TargetId) {
        if (action == ACTION_ALARM) {
            val now = SystemClock.elapsedRealtime()
            if (targetMonitoring == null || telegramDueElapsed?.let { it <= now } == true)
                scheduleDiagnostics.arrived(now, pm.isDeviceIdleMode, checkStartedMono > 0L)
            // Будильник разбудил процессор лишь на мгновение: держим его, пока не пройдёт проверка.
            acquireWakeLockForCheck(force = true)
        }
        if (first) {
            scheduleCheck(0L)
        } else if (action == ACTION_CHECK_NOW || action == ACTION_SETTINGS) {
            if (targetId == TargetId.TELEGRAM && TargetPreferences.definition(this, targetId).enabled) {
                scheduleCheck(0L)
            } else worker.post {
                targetMonitoring?.let { targets ->
                    targets.refresh(notify = false)
                    if (action == ACTION_CHECK_NOW) targets.request(targetId)
                    scheduling.rearmChecks()
                }
            }
        } else if (action == ACTION_ALARM) {
            // The alarm duplicates the pending timer; it must not queue a check after a running one.
            if (targetMonitoring == null) scheduling.checkSchedule.wake() else scheduling.rearmChecks()
        }

    }

    private fun beginLoop(): Boolean {
        val first = !loopStarted
        loopStarted = true
        if (first) HistorySessions.queue(this).submit(historySession) {
            EventLog.add(this, this.renderString(R.string.copy_monitor_service_monitoring_started))
        }
        return first
    }

    private fun awaitingRecovery(): Boolean {
        val current = RecoveryCoordinator.state
        if (current == RecoveryState.INITIALIZING && !stopping) RecoveryCoordinator.whenReady(resumeAfterRecovery)
        if (current == RecoveryState.FAILED || stopping) stopSelf()
        return current != RecoveryState.READY || stopping
    }

    @Synchronized private fun recordRequestedTrigger(action: String?) {
        if (action == ACTION_STOP) {
            stopping = true
            extraCoordinator.invalidate()
        }
        if (action == ACTION_CHECK_NOW) scheduleDiagnostics.manual(checkStartedMono > 0L)
    }

    @Synchronized override fun onDestroy() {
        MonitorTeardownSequencer.teardown(
            teardownHost,
            MonitorTeardownHandles(
                nm,
                NOTIFICATION_ID,
                networkTransitionsHandler.networkCallback,
                scheduling.screenReceiver,
            ) { super.onDestroy() },
        )
    }

    @Suppress("TooManyFunctions")
    private val teardownHost = object : MonitorTeardownHost {
        override val context get() = this@MonitorService
        override fun markDestroyed() { destroyed = true }
        override fun markStopping() { stopping = true }
        override fun flushNetworkStats() { NetworkStats.flush(this@MonitorService) }
        override fun closeSlowController() { slowController?.close() }
        override fun closeTargetAlertController() { targetAlertController?.close() }
        override fun closeTargetMonitoring() { targetMonitoring?.close() }
        override fun closeRegionalMonitor() { regionalMonitor?.close() }
        override fun clearRegionalRequest() { if (activeService === this@MonitorService) regionalRequest = null }
        override fun clearDeferredExtra() { deferredExtra = null }
        override fun closeExtraCoordinator() { extraCoordinator.close() }
        override fun cancelScheduleDiagnostics() { scheduleDiagnostics.canceled() }
        override fun snapshotScheduleDiagnostics() = scheduleDiagnostics.snapshot()
        override fun clearLastEndpoints() { lastEndpoints = emptyList() }
        override fun removeHealthCallbacks() { healthHandler.removeCallbacksAndMessages(null) }
        override fun setRunning(value: Boolean) { running = value }
        override fun clearWorkerCallbacks() { worker.removeCallbacksAndMessages(null) }
        override fun quitWorkerThread() { workerThread.quitSafely() }
        override fun interruptWorkerThread() { workerThread.interrupt() }
        override fun cancelAlarms() { scheduling.cancelAlarm() }
        override fun shutdownProbeExecutors() = listOf(probeExecutor, extraProbeExecutor)
        override fun connectivityManager() = cm
        override fun unregisterNetworkCallback(callback: ConnectivityManager.NetworkCallback) {
            @Suppress("TooGenericExceptionCaught")
            try {
                cm.unregisterNetworkCallback(callback)
            } catch (e: Exception) {
                Log.w(TAG, "unregisterNetworkCallback", e)
            }
        }
        override fun unregisterScreenReceiver(receiver: BroadcastReceiver) {
            @Suppress("TooGenericExceptionCaught")
            try {
                unregisterReceiver(receiver)
            } catch (e: Exception) {
                Log.w(TAG, "unregisterReceiver", e)
            }
        }
        override fun releaseWakeLock() = this@MonitorService.releaseWakeLock()
        override fun stopForeground() { stopForeground(STOP_FOREGROUND_REMOVE) }
        override fun cancelOngoingNotification(notificationManager: NotificationManager, id: Int) {
            notificationManager.cancel(id)
        }
        override fun closeHistorySession(at: Long) {
            HistorySessions.queue(this@MonitorService).close(historySession, at)
        }
        override fun shouldClearPersistedState() = !Prefs.isEnabled(this@MonitorService)
        override fun clearPersistedStateIfNeeded() {
            if (loopStarted) Prefs.clearLastState(this@MonitorService)
        }
        override fun resetPublishedState() { state = State() }
        override fun broadcastState() = this@MonitorService.broadcastState()
        override val stopped get() = this@MonitorService.stopped
        override fun wasActiveService() = activeService === this@MonitorService
        override fun clearActiveService() { activeService = null }
    }

    private fun seedVibrationCooldown() {
        val last = state.lastVibrationAt
        if (last <= 0L) return
        val age = System.currentTimeMillis() - last
        if (age in 0 until VIBRATION_GAP_MS) {
            lastVibrationMono = SystemClock.elapsedRealtime() - age
        }
    }

    // ---------------------------------------------------------------- проверка

    private fun servicePending(requestCode: Int, action: String): PendingIntent {
        val intent = Intent(this, MonitorService::class.java).setAction(action)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return if (Build.VERSION.SDK_INT >= 26) {
            PendingIntent.getForegroundService(this, requestCode, intent, flags)
        } else {
            PendingIntent.getService(this, requestCode, intent, flags)
        }
    }

    private fun armAlarmManager(at: Long) {
        val intent = servicePending(3, ACTION_ALARM)
        try {
            ElapsedAlarmScheduler.scheduleAllowWhileIdle(am, at, intent) { exact ->
                scheduleDiagnostics.recordAlarmSchedule(exact)
            }
        } catch (e: Exception) {
            Log.w(TAG, "alarm", e)
        }
    }

    private fun disarmAlarmManager() {
        try {
            am.cancel(servicePending(3, ACTION_ALARM))
        } catch (e: Exception) {
            Log.w(TAG, "cancel alarm", e)
        }
    }

    private fun runCheck() {
        if (!acceptsRunningCheck(this)) return
        // An interrupt from the health monitor must not poison the following check.
        Thread.interrupted()
        deferredExtra = null
        extraCoordinator.invalidate()
        checkStartedMono = SystemClock.elapsedRealtime()
        val revision = scheduling.checkSchedule.begin()
        primaryChecks.beginCheck()
        var retryDelayMs: Long? = null
        acquireWakeLockForCheck()
        try {
            val result = primaryChecks.performCheck(revision)
            if (Thread.currentThread().isInterrupted) throw InterruptedException("cancelled")
            if (!acceptsRunningCheck(this)) return
            publishCheckedResult(result, revision)
            lastProgressMono = SystemClock.elapsedRealtime()
        } catch (_: InterruptedException) {
            // No completed observation: retain the prior state/alerts and let freshness expire.
            if (acceptsRunningCheck(this)) slowController?.unmeasured()
            Thread.currentThread().interrupt()
            retryDelayMs = INTERRUPTED_RETRY_MS
            lastProgressMono = SystemClock.elapsedRealtime()
        } catch (e: Exception) {
            if (Thread.currentThread().isInterrupted) retryDelayMs = INTERRUPTED_RETRY_MS
            else if (acceptsRunningCheck(this)) {
                try {
                    publishCheckedResult(Probe(Status.UNKNOWN, -1,
                        this.renderString(
                            R.string.copy_monitor_service_check_did_not_finish,
                            describeProbeError(e))), revision)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    retryDelayMs = INTERRUPTED_RETRY_MS
                }
            }
            lastProgressMono = SystemClock.elapsedRealtime()
        } finally {
            primaryChecks.finishCheck()
            checkStartedMono = 0L
            releaseWakeLock()
        }
        if (acceptsRunningCheck(this)) {
            scheduling.checkSchedule.afterCheck(revision, retryDelayMs ?: state.expectedIntervalSec * 1000L)
            // Re-arming replaces the pending watchdog: it wakes the phone only when checks stop landing.
            WatchdogReceiver.schedule(this, ServiceHealth.watchdogDelayMs(state.expectedIntervalSec))
        }
    }

    private fun informationalEndpoints(): List<ProbeEndpoint> {
        val extras = Prefs.extraProbeEndpoints(this)
        val targets = targetMonitoring ?: return extras
        return TargetEndpoints.informational(extras, targets.repository.definitions()) {
            TargetPreferences.endpoint(this, it)
        }
    }

    private fun publishCheckedResult(result: Probe, revision: Long) =
        primaryChecks.publishCheckedResult(result, revision)

    /** Reflection seam for ExtraPublicationIntegrationTest after the publication controller split. */
    private fun publishExtras(
        primary: Probe,
        token: ExtraProbeCoordinator.Token,
        outcomes: List<ProbeOutcome>,
    ) = telegramPublication.publishExtras(primary, token, outcomes)

    private fun broadcastState() {
        StatusWidget.updateAll(this)
        try {
            sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
        } catch (e: Exception) {
            Log.w(TAG, "broadcastState", e)
        }
    }

    // ------------------------------------------------------------ уведомление

    private fun goForeground(): Boolean {
        val notification = ongoing.buildForForeground()
        return try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            ongoing.scheduleStatisticsRefresh()
            true
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed", e)
            false
        }
    }

    // --------------------------------------------------------------- wake lock

    /** Держим wake lock только на время одной проверки, а не весь день. */
    private fun acquireWakeLockForCheck(force: Boolean = false) {
        if (!force && !Prefs.keepAwake(this)) return
        try {
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TgWatch:check").apply {
                    setReferenceCounted(false)
                }
            }
            wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS)
        } catch (e: Exception) {
            Log.w(TAG, "wakeLock", e)
        }
    }

    private fun releaseWakeLock() {
        val checksActive = checkStartedMono > 0L || targetMonitoring?.hasInFlight == true ||
            regionalMonitor?.hasInFlight == true
        if (!destroyed && checksActive) return
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
    }
}
