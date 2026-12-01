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

    @Test func ongoingFlagTracksOpenOutagesOnly() {
        let recovered = [
            HistoryEntry(epoch: 1, observedAt: start.addingTimeInterval(100), status: .down),
            HistoryEntry(epoch: 1, observedAt: start.addingTimeInterval(160), status: .ok)
        ]
        let open = [
            HistoryEntry(epoch: 1, observedAt: start.addingTimeInterval(200), status: .down)
        ]
        let events = IncidentCenter.build(
            sources: [
                .init(id: "telegram", displayName: "Telegram", history: recovered),
                .init(id: "matrix", displayName: "Matrix", history: open)
            ],
            from: start,
            to: start.addingTimeInterval(260)
        )
        let outages = events.filter { $0.kind == .outage }
        #expect(outages.contains { $0.serviceID == "matrix" && $0.ongoing })
        #expect(outages.contains { $0.serviceID == "telegram" && !$0.ongoing })
    }
}