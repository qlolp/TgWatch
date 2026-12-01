import SwiftUI
import UIKit
@main struct TgWatchApp: App {
    @StateObject private var catalog = ServiceCatalog()
    @Environment(\.scenePhase) private var phase
    init() {
        if !ProcessInfo.processInfo.arguments.contains("--fixture") {
            BackgroundRefreshCoordinator.shared.schedule()
        }
    }
    var body: some Scene {
        WindowGroup {
            ServicesRootView(catalog: catalog)
                .onReceive(NotificationCenter.default.publisher(for: UIApplication.significantTimeChangeNotification)) { _ in catalog.clockChanged() }
                .onAppear { catalog.setActive(phase == .active) }
                .onChange(of: phase) { _, value in
                    catalog.setActive(value == .active)
                    if value == .background,
                       !ProcessInfo.processInfo.arguments.contains("--fixture") {
                        BackgroundRefreshCoordinator.shared.schedule()
                    }
                }
        }
    }
}
