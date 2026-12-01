import Foundation
import Testing
@testable import TgWatchCore

struct IncidentCenterTests {
    let start = Date(timeIntervalSince1970: 1_700_000_000)

    @Test func boundedCrossTargetEvents() {
        let history = [
            HistoryEntry(epoch: 1, observedAt: start.addingTimeInterval(100), status: .down),
            HistoryEntry(epoch: 1, observedAt: start.addingTimeInterval(200), status: .ok),
            HistoryEntry(epoch: 1, observedAt: start.addingTimeInterval(250), status: .noNetwork),
        ]
        let sources = [
            IncidentCenter.Source(id: "telegram", displayName: "Telegram", history: history),
            IncidentCenter.Source(id: "matrix", displayName: "Matrix", history: history)
        ]
        let events = IncidentCenter.build(sources: sources, from: start, to: start.addingTimeInterval(500))
        #expect(events.count <= IncidentCenter.maxEvents)
        #expect(events.contains { $0.kind == .outage })
        #expect(events.contains { $0.kind == .network })
    }
}