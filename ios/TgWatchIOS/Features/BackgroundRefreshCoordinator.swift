import BackgroundTasks
import Foundation
import TgWatchCore

/// Opportunistic catalog refresh when iOS grants background time (not Android FGS parity).
@MainActor
final class BackgroundRefreshCoordinator {
    static let shared = BackgroundRefreshCoordinator()
    static let refreshIdentifier = "ru.tgwatch.ios.refresh"
    static let processingIdentifier = "ru.tgwatch.ios.processing"

    private weak var catalog: ServiceCatalog?

    func register(catalog: ServiceCatalog) {
        self.catalog = catalog
        BGTaskScheduler.shared.register(forTaskWithIdentifier: Self.refreshIdentifier, using: nil) { [weak self] task in
            guard let refresh = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            self?.handleRefresh(refresh)
        }
        BGTaskScheduler.shared.register(forTaskWithIdentifier: Self.processingIdentifier, using: nil) { [weak self] task in
            guard let processing = task as? BGProcessingTask else {
                task.setTaskCompleted(success: false)
                return
            }
            self?.handleProcessing(processing)
        }
    }

    func schedule() {
        let refresh = BGAppRefreshTaskRequest(identifier: Self.refreshIdentifier)
        refresh.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        try? BGTaskScheduler.shared.submit(refresh)
        let processing = BGProcessingTaskRequest(identifier: Self.processingIdentifier)
        processing.requiresNetworkConnectivity = true
        processing.requiresExternalPower = false
        processing.earliestBeginDate = Date(timeIntervalSinceNow: 60 * 60)
        try? BGTaskScheduler.shared.submit(processing)
    }

    private func handleRefresh(_ task: BGAppRefreshTask) {
        schedule()
        task.expirationHandler = { [weak self] in self?.catalog?.cancelBackgroundChecks() }
        Task { @MainActor in
            await self.catalog?.runBackgroundChecks()
            task.setTaskCompleted(success: true)
        }
    }

    private func handleProcessing(_ task: BGProcessingTask) {
        schedule()
        task.expirationHandler = { [weak self] in self?.catalog?.cancelBackgroundChecks() }
        Task { @MainActor in
            await self.catalog?.runBackgroundChecks()
            task.setTaskCompleted(success: true)
        }
    }
}