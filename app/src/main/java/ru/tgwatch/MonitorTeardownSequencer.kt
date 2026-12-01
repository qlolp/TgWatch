package ru.tgwatch

import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService

/** Mutable service teardown surface; implementation remains [MonitorService.onDestroy]. */
@Suppress("TooManyFunctions")
internal interface MonitorTeardownHost {
    val context: Context
    fun markDestroyed()
    fun markStopping()
    fun flushNetworkStats()
    fun closeSlowController()
    fun closeTargetAlertController()
    fun closeTargetMonitoring()
    fun closeRegionalMonitor()
    fun clearRegionalRequest()
    fun clearDeferredExtra()
    fun closeExtraCoordinator()
    fun cancelScheduleDiagnostics()
    fun snapshotScheduleDiagnostics(): ScheduleDiagnostics.Snapshot
    fun clearLastEndpoints()
    fun removeHealthCallbacks()
    fun setRunning(value: Boolean)
    fun clearWorkerCallbacks()
    fun quitWorkerThread()
    fun interruptWorkerThread()
    fun cancelAlarms()
    fun shutdownProbeExecutors(): List<ExecutorService>
    fun connectivityManager(): ConnectivityManager
    fun unregisterNetworkCallback(callback: ConnectivityManager.NetworkCallback)
    fun unregisterScreenReceiver(receiver: android.content.BroadcastReceiver)
    fun releaseWakeLock()
    fun stopForeground()
    fun cancelOngoingNotification(notificationManager: NotificationManager, id: Int)
    fun closeHistorySession(at: Long)
    fun shouldClearPersistedState(): Boolean
    fun clearPersistedStateIfNeeded()
    fun resetPublishedState()
    fun broadcastState()
    val stopped: CountDownLatch
    fun wasActiveService(): Boolean
    fun clearActiveService()
}

internal data class MonitorTeardownHandles(
    val notificationManager: NotificationManager,
    val notificationId: Int,
    val networkCallback: ConnectivityManager.NetworkCallback,
    val screenReceiver: android.content.BroadcastReceiver,
    val superOnDestroy: () -> Unit,
)

/** Ordered resource teardown previously inlined in [MonitorService.onDestroy]. */
internal object MonitorTeardownSequencer {
    fun teardown(host: MonitorTeardownHost, handles: MonitorTeardownHandles) {
        try {
            host.markDestroyed()
            host.markStopping()
            host.flushNetworkStats()
            host.closeSlowController()
            host.closeTargetAlertController()
            host.closeTargetMonitoring()
            host.closeRegionalMonitor()
            host.clearRegionalRequest()
            host.clearDeferredExtra()
            host.closeExtraCoordinator()
            host.cancelScheduleDiagnostics()
            MonitorService.updateLastScheduleDiagnostics(host.snapshotScheduleDiagnostics())
            host.clearLastEndpoints()
            host.removeHealthCallbacks()
            host.setRunning(false)
            host.clearWorkerCallbacks()
            host.quitWorkerThread()
            host.interruptWorkerThread()
            host.cancelAlarms()
            host.shutdownProbeExecutors().forEach { it.shutdownNow() }
            host.unregisterNetworkCallback(handles.networkCallback)
            host.unregisterScreenReceiver(handles.screenReceiver)
            host.releaseWakeLock()
            host.stopForeground()
            host.cancelOngoingNotification(handles.notificationManager, handles.notificationId)
            host.closeHistorySession(System.currentTimeMillis())
            if (host.shouldClearPersistedState()) {
                host.clearPersistedStateIfNeeded()
                WatchdogReceiver.cancel(host.context)
            } else {
                WatchdogReceiver.schedule(host.context)
            }
            host.resetPublishedState()
            host.broadcastState()
            handles.superOnDestroy()
        } finally {
            if (host.wasActiveService()) host.clearActiveService()
            host.stopped.countDown()
        }
    }
}
