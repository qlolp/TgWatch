import Foundation

public struct CompanionSnapshot: Codable, Equatable, Sendable {
    public struct Item: Codable, Equatable, Sendable, Identifiable {
        public let id: String
        public let displayName: String
        public let statusRaw: String
        public let latencyMilliseconds: Double?
        public let observedAt: Date
        public let validUntil: Date
        public let countryFlag: String?

        public init(
            id: String,
            displayName: String,
            statusRaw: String,
            latencyMilliseconds: Double?,
            observedAt: Date,
            validUntil: Date,
            countryFlag: String? = nil
        ) {
            self.id = id
            self.displayName = displayName
            self.statusRaw = statusRaw
            self.latencyMilliseconds = latencyMilliseconds
            self.observedAt = observedAt
            self.validUntil = validUntil
            self.countryFlag = countryFlag
        }

        public func isStale(at date: Date = Date()) -> Bool {
            guard date.timeIntervalSince1970.isFinite, observedAt.timeIntervalSince1970.isFinite,
                  validUntil.timeIntervalSince1970.isFinite, validUntil >= observedAt else { return true }
            return date < observedAt || date > validUntil
        }
    }

    public struct IncidentBadge: Codable, Equatable, Sendable {
        public let openOutages: Int
        public let recentChanges: Int

        public init(openOutages: Int, recentChanges: Int) {
            self.openOutages = min(999, max(0, openOutages))
            self.recentChanges = min(999, max(0, recentChanges))
        }
    }

    public struct HistorySliceEntry: Codable, Equatable, Sendable, Identifiable {
        public let id: String
        public let serviceID: String
        public let statusRaw: String
        public let observedAt: Date

        public init(serviceID: String, statusRaw: String, observedAt: Date) {
            self.serviceID = serviceID
            self.statusRaw = statusRaw
            self.observedAt = observedAt
            id = "\(serviceID)-\(Int(observedAt.timeIntervalSince1970))"
        }
    }

    public let generatedAt: Date
    public let items: [Item]
    public let incidentBadge: IncidentBadge?
    public let recentHistory: [HistorySliceEntry]

    public init(
        generatedAt: Date = Date(),
        items: [Item],
        incidentBadge: IncidentBadge? = nil,
        recentHistory: [HistorySliceEntry] = []
    ) {
        self.generatedAt = generatedAt
        self.items = items
        self.incidentBadge = incidentBadge
        self.recentHistory = Array(recentHistory.prefix(12))
    }

    enum CodingKeys: String, CodingKey {
        case generatedAt, items, incidentBadge, recentHistory
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        generatedAt = try container.decode(Date.self, forKey: .generatedAt)
        items = try container.decode([Item].self, forKey: .items)
        incidentBadge = try container.decodeIfPresent(IncidentBadge.self, forKey: .incidentBadge)
        recentHistory = try container.decodeIfPresent([HistorySliceEntry].self, forKey: .recentHistory) ?? []
    }

    public func encode(to encoder: Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encode(generatedAt, forKey: .generatedAt)
        try container.encode(items, forKey: .items)
        try container.encodeIfPresent(incidentBadge, forKey: .incidentBadge)
        if !recentHistory.isEmpty { try container.encode(recentHistory, forKey: .recentHistory) }
    }

    public func isStale(_ item: Item, at date: Date = Date()) -> Bool {
        !generatedAt.timeIntervalSince1970.isFinite || date < generatedAt ||
        generatedAt < item.observedAt || item.isStale(at: date)
    }

    public var telegramItem: Item? {
        items.first(where: { $0.id == "telegram" })
    }
}
