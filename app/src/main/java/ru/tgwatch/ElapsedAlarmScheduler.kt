package ru.tgwatch

import android.app.AlarmManager
import android.app.PendingIntent
import android.os.Build

/** Exact-alarm scheduling with inexact fallback; records which mode was used. */
object ElapsedAlarmScheduler {
    private const val EXACT_ALARM_API = 31

    data class ScheduleResult(val exact: Boolean)

    fun scheduleAllowWhileIdle(
        am: AlarmManager,
        atElapsed: Long,
        intent: PendingIntent,
        onSchedule: (exact: Boolean) -> Unit = {},
    ): ScheduleResult {
        val exact = Build.VERSION.SDK_INT < EXACT_ALARM_API || am.canScheduleExactAlarms()
        @Suppress("TooGenericExceptionCaught")
        try {
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, atElapsed, intent)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, atElapsed, intent)
            }
            onSchedule(exact)
        } catch (_: Exception) {
            return ScheduleResult(exact)
        }
        return ScheduleResult(exact)
    }

    fun scheduleRtcAllowWhileIdle(
        am: AlarmManager,
        atWallClock: Long,
        intent: PendingIntent,
    ): ScheduleResult {
        val exact = Build.VERSION.SDK_INT < EXACT_ALARM_API || am.canScheduleExactAlarms()
        @Suppress("TooGenericExceptionCaught")
        try {
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atWallClock, intent)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atWallClock, intent)
            }
        } catch (_: Exception) {
            return ScheduleResult(exact)
        }
        return ScheduleResult(exact)
    }
}
