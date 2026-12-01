import Foundation

/// Service-assessment window fraction (Android `CoverageStats`): OK+PARTIAL+DOWN vs full window; offline excluded from assessed.
public struct CoverageStats: Sendable, Equatable {
    public let assessedSeconds: TimeInterval
    public let offlineSeconds: TimeInterval
    public let unknownSeconds: TimeInterval
    public let windowSeconds: TimeInterval
    /// Assessed share of the window, 0…100; nil when nothing was assessed.
    public var percent: Double? {
        guard windowSeconds > 0, assessedSeconds > 0 else { return nil }
        return assessedSeconds / windowSeconds * 100
    }
}

/// Observation completeness (Android `ObservationCoverage`): offline counts as observed; unknown is a gap.
public struct ObservationCoverage: Sendable, Equatable {
    public let observedSeconds: TimeInterval
    public let unknownSeconds: TimeInterval
    public let windowSeconds: TimeInterval
    /// Observed share of the window, 0…100; nil when the window is empty.
    public var percent: Double? {
        guard windowSeconds > 0 else { return nil }
        return observedSeconds / windowSeconds * 100
    }
    public var complete: Bool { observedSeconds > 0 && unknownSeconds == 0 }
}

/// Bounded observations: missing time never contributes to availability.
public struct HistoryAnalytics: Sendable {
    public let from: Date
    public let to: Date
    public let intervals: [ObservationInterval]
    public let checks: Int
    public let outageCount: Int
    public let longestOutage: TimeInterval
    public let outageEpisodes: [OutageEpisode]

    /// Arrival-order segment after the latest backward timestamp. Earlier segments stay archived.
    public static func currentClockSegment(entries: [HistoryEntry]) -> [HistoryEntry] {
        var current: [HistoryEntry] = []
        for entry in entries {
            if let last = current.last, entry.observedAt < last.observedAt {
                current.removeAll(keepingCapacity: true)
            }
            current.append(entry)
        }
        return current
    }

    public init(entries: [HistoryEntry], from: Date, to: Date) {
        let lower = min(from, to)
        self.from = lower
        self.to = to
        let current = Self.currentClockSegment(entries: entries)
        checks = current.filter { $0.observedAt >= lower && $0.observedAt <= to }.count
        var clipped: [ObservationInterval] = []
        var cursor = lower
        let fullIntervals = HistoryCoverage.intervals(entries: current, now: to)
        for value in fullIntervals {
            let start = max(lower, value.from), end = min(to, value.to)
            guard end > start else { continue }
            if start > cursor { clipped.append(.init(from: cursor, to: start, status: .unknown)) }
            clipped.append(.init(from: start, to: end, status: value.status))
            cursor = end
        }
        if cursor < to { clipped.append(.init(from: cursor, to: to, status: .unknown)) }
        intervals = clipped
        let episodes = Self.episodes(intervals: fullIntervals, from: lower, to: to)
        outageEpisodes = episodes
        outageCount = episodes.count
        longestOutage = episodes.map(\.duration).max() ?? 0
    }

    public func duration(_ status: ProbeStatus) -> TimeInterval {
        intervals.filter { $0.status == status }.reduce(0) { $0 + $1.to.timeIntervalSince($1.from) }
    }

    public var availability: Double? {
        let assessed = duration(.ok) + duration(.partial) + duration(.down)
        return assessed > 0 ? duration(.ok) / assessed : nil
    }

    /// Observation completeness fraction 0…1 (legacy name; see `observationCompleteness`).
    public var coverage: Double { observationCompleteness }

    /// Fraction of the window with any observation, including offline (`noNetwork`).
    public var observationCompleteness: Double {
        let window = to.timeIntervalSince(from)
        return window > 0 ? max(0, min(1, 1 - duration(.unknown) / window)) : 0
    }

    public var serviceAssessment: CoverageStats {
        let window = max(0, to.timeIntervalSince(from))
        let assessed = duration(.ok) + duration(.partial) + duration(.down)
        let offline = duration(.noNetwork)
        let unknown = duration(.unknown)
        return CoverageStats(
            assessedSeconds: assessed,
            offlineSeconds: offline,
            unknownSeconds: unknown,
            windowSeconds: window
        )
    }

    public var observationCoverage: ObservationCoverage {
        let window = max(0, to.timeIntervalSince(from))
        let assessed = duration(.ok) + duration(.partial) + duration(.down)
        let offline = duration(.noNetwork)
        let unknown = duration(.unknown)
        return ObservationCoverage(
            observedSeconds: assessed + offline,
            unknownSeconds: unknown,
            windowSeconds: window
        )
    }

    /// Android's legacy Telegram CSV columns; latency is unavailable, not zero.
    public var csv: String {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        var rows = ["from_utc,until_utc,status,duration_ms,latency_ms"]
        for value in intervals {
            let status: String
            switch value.status {
            case .ok: status = "OK"
            case .partial: status = "PARTIAL"
            case .down: status = "TG_DOWN"
            case .noNetwork: status = "NO_NETWORK"
            case .unknown: status = "UNKNOWN"
            }
            let start = formatter.string(from: value.from), end = formatter.string(from: value.to)
            // Calculate from serialized millisecond timestamps so Android's strict reader agrees.
            guard let startDate = formatter.date(from: start), let endDate = formatter.date(from: end) else { continue }
            let milliseconds = Int64((endDate.timeIntervalSince(startDate) * 1000).rounded())
            guard milliseconds > 0 else { continue }
            rows.append("\(start),\(end),\(status),\(milliseconds),-1")
        }
        return rows.joined(separator: "\n") + "\n"
    }

    public func chartSlices(count: Int = 24) -> [HistoryChartSlice] {
        let count = max(1, min(168, count))
        let width = to.timeIntervalSince(from) / Double(count)
        guard width > 0 else { return [] }
        let statuses: [ProbeStatus] = [.ok, .partial, .down, .noNetwork, .unknown]
        var values = Array(repeating: Array(repeating: 0.0, count: statuses.count), count: count)
        for interval in intervals {
            guard let statusIndex = statuses.firstIndex(of: interval.status) else { continue }
            let first = max(0, min(count - 1, Int(interval.from.timeIntervalSince(from) / width)))
            let last = max(first, min(count - 1, Int(interval.to.timeIntervalSince(from) / width)))
            for index in first...last {
                let lower = from.addingTimeInterval(Double(index) * width)
                let upper = lower.addingTimeInterval(width)
                values[index][statusIndex] += max(0, min(upper, interval.to).timeIntervalSince(max(lower, interval.from)))
            }
        }
        return (0..<count).flatMap { index in
            statuses.indices.compactMap { statusIndex in
                let duration = values[index][statusIndex]
                return duration > 0 ? HistoryChartSlice(id: index * 5 + statusIndex,
                    date: from.addingTimeInterval((Double(index) + 0.5) * width),
                    status: statuses[statusIndex], seconds: duration) : nil
            }
        }
    }
}

public struct HistoryChartSlice: Identifiable, Sendable {
    public let id: Int
    public let date: Date
    public let status: ProbeStatus
    public let seconds: Double
}
