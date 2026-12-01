import Foundation

/// Cross-target incident timeline without private endpoints or health criteria.
public enum IncidentCenter {
    public static let maxEvents = 200
    public static let defaultWindow: TimeInterval = 7 * 86_400

    public enum Kind: String, Sendable {
        case outage
        case network
        case statusChange
    }

    public struct Event: Identifiable, Sendable, Equatable {
        public let id: String
        public let serviceID: String
        public let serviceName: String
        public let kind: Kind
        public let from: Date
        public let to: Date
        public let statusSummary: String
        public let ongoing: Bool

        public init(serviceID: String, serviceName: String, kind: Kind, from: Date, to: Date,
                    statusSummary: String, ongoing: Bool = false) {
            self.serviceID = serviceID
            self.serviceName = serviceName
            self.kind = kind
            self.from = from
            self.to = to
            self.statusSummary = statusSummary
            self.ongoing = ongoing
            id = "\(serviceID)-\(kind.rawValue)-\(Int(from.timeIntervalSince1970))"
        }
    }

    public struct Source: Sendable {
        public let id: String
        public let displayName: String
        public let history: [HistoryEntry]

        public init(id: String, displayName: String, history: [HistoryEntry]) {
            self.id = id
            self.displayName = displayName
            self.history = history
        }
    }

    public static func build(
        sources: [Source],
        from: Date,
        to: Date = Date(),
        limit: Int = maxEvents
    ) -> [Event] {
        let lower = min(from, to)
        let upper = max(from, to)
        var events: [Event] = []
        for source in sources {
            let analytics = HistoryAnalytics(entries: source.history, from: lower, to: upper)
            for episode in analytics.outageEpisodes where episode.to > lower && episode.from < upper {
                let start = max(lower, episode.from)
                let end = min(upper, episode.to)
                guard end > start else { continue }
                let ongoing = episode.ending == .ongoing
                events.append(Event(
                    serviceID: source.id,
                    serviceName: source.displayName,
                    kind: .outage,
                    from: start,
                    to: end,
                    statusSummary: ongoing ? "down ongoing" : "down",
                    ongoing: ongoing
                ))
            }
            let segment = HistoryAnalytics.currentClockSegment(entries: source.history)
                .filter { $0.observedAt >= lower && $0.observedAt <= upper }
                .sorted { $0.observedAt < $1.observedAt }
            var previous: ProbeStatus?
            for entry in segment {
                defer { previous = entry.status }
                guard let previous, previous != entry.status else { continue }
                let kind: Kind
                let summary: String
                if previous == .noNetwork || entry.status == .noNetwork {
                    kind = .network
                    summary = entry.status == .noNetwork ? "offline" : "online"
                } else {
                    kind = .statusChange
                    summary = "\(Self.wire(previous))→\(Self.wire(entry.status))"
                }
                events.append(Event(
                    serviceID: source.id,
                    serviceName: source.displayName,
                    kind: kind,
                    from: entry.observedAt,
                    to: entry.observedAt,
                    statusSummary: summary
                ))
            }
        }
        return events
            .sorted { $0.from > $1.from }
            .prefix(max(0, min(limit, maxEvents)))
            .map { $0 }
    }

    private static func wire(_ status: ProbeStatus) -> String {
        switch status {
        case .ok: "OK"
        case .partial: "PARTIAL"
        case .down: "DOWN"
        case .noNetwork: "NO_NETWORK"
        case .unknown: "UNKNOWN"
        }
    }
}