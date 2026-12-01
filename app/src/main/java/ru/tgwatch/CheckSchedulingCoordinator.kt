package ru.tgwatch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.SystemClock

/** Narrow service contract for check timers, worker runnable, and exact alarms. */
@Suppress("TooManyFunctions")
internal interface CheckSchedulingHost {
    val destroyed: Boolean
    val stopping: Boolean
    val worker: Handler
    fun targetMonitoring(): TargetMonitoring?
    fun regionalMonitor(): RegionalMonitor?
    var telegramDueElapsed: Long?
    val scheduleDiagnostics: ScheduleDiagnostics
    fun isDeviceIdleMode(): Boolean
    fun runCheck()
    fun releaseWakeLock()
    fun acceptsRunningCheck(): Boolean
    val checkStartedMono: Long
    fun acquireWakeLockForCheck(force: Boolean)
    fun keepAwake(): Boolean
    fun armAlarmManager(at: Long)
    fun disarmAlarmManager()
    fun isInteractive(): Boolean
    fun currentState(): MonitorService.State
}

/** Worker scheduling, coalesced enqueue, and CheckAlarm coupling (including screen on/off). */
internal class CheckSchedulingCoordinator(
    resetBackoff: () -> Unit,
    private val host: CheckSchedulingHost,
    private val alarmMinDelayMs: Long,
) {
    @Volatile var checkSchedule = CheckSchedule(resetBackoff, ::enqueueCheck)
        private set

    /** Test seam: replace the schedule fence without rewiring MonitorService fields. */
    internal fun replaceCheckScheduleForTest(schedule: CheckSchedule) {
        checkSchedule = schedule
    }

    val checkRunnable = Runnable {
        val targets = host.targetMonitoring()
        val now = SystemClock.elapsedRealtime()
        val ready = host.telegramDueElapsed?.let { it <= now } == true
        if (targets == null || targets.telegramEnabled && ready) {
            host.telegramDueElapsed = null
            host.scheduleDiagnostics.arrived(now, host.isDeviceIdleMode())
            host.runCheck()
        }
        targets?.startDue()
        host.regionalMonitor()?.tick()
        if (targets != null) {
            host.releaseWakeLock()
            rearmChecks()
        }
    }

    val checkAlarm = CheckAlarm(::armAlarm, ::disarmAlarm, host::isInteractive)

    /** Unlocking after sleep should not show a result from the long screen-off interval. */
    val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                checkAlarm.screenOff(SystemClock.elapsedRealtime())
                return
            }
            if (host.checkStartedMono == 0L &&
                ProbeRules.refreshOnScreenOn(host.currentState().checkedElapsed, SystemClock.elapsedRealtime())) {
                scheduleCheck(0L)
            }
        }
    }

    fun scheduleCheck(delayMs: Long) {
        checkSchedule.request(delayMs)
    }

    fun enqueueCheck(delayMs: Long) {
        if (host.destroyed || host.stopping) return
        val now = SystemClock.elapsedRealtime()
        host.telegramDueElapsed = now + delayMs
        if (delayMs >= alarmMinDelayMs) host.scheduleDiagnostics.scheduled(now, delayMs)
        else host.scheduleDiagnostics.canceled()
        if (host.targetMonitoring() != null) {
            rearmChecks()
            return
        }
        host.worker.removeCallbacks(checkRunnable)
        host.worker.postDelayed(checkRunnable, delayMs)
        if (delayMs >= alarmMinDelayMs) scheduleAlarm(delayMs)
    }

    fun rearmChecks() {
        if (host.destroyed || host.stopping) return
        val targets = host.targetMonitoring() ?: return
        val primary = host.telegramDueElapsed.takeIf { targets.telegramEnabled }
        val delay = nextMonitoringDelay(primary, targets, host.regionalMonitor())
        host.worker.removeCallbacks(checkRunnable)
        if (delay == null) cancelAlarm() else {
            host.worker.postDelayed(checkRunnable, delay)
            if (delay >= alarmMinDelayMs) scheduleAlarm(delay)
        }
    }

    fun scheduleAlarm(delayMs: Long) {
        if (host.keepAwake()) checkAlarm.schedule(SystemClock.elapsedRealtime(), delayMs)
        else cancelAlarm()
    }

    private fun armAlarm(at: Long) {
        host.armAlarmManager(at)
    }

    fun cancelAlarm() = checkAlarm.cancel()

    private fun disarmAlarm() {
        host.disarmAlarmManager()
    }
}
