import Foundation

/// Android JSON allowlist; private endpoints and response contents never enter the payload.
public struct WebhookEvent: Encodable, Sendable {
    public let serviceID: String
    public let event: String
    public let status: String?
    public let previousStatus: String?
    public let checkedAtMilliseconds: Int64?
    public let latencyMilliseconds: Double?
    public let network: String
    public let hasMeasurement: Bool

    public init(
        serviceID: String,
        snapshot: ProbeSnapshot?,
        previous: ProbeStatus?,
        networkWire: String = "UNKNOWN",
        eventOverride: String? = nil
    ) {
        self.serviceID = serviceID
        status = snapshot.map { Self.wire($0.status) }
        previousStatus = previous.map(Self.wire)
        checkedAtMilliseconds = snapshot.map { Int64(($0.finishedAt.timeIntervalSince1970 * 1000).rounded()) }
        latencyMilliseconds = snapshot?.latencyMilliseconds
        network = Self.webhookNetwork(networkWire)
        hasMeasurement = snapshot != nil
        if let eventOverride {
            event = eventOverride
        } else {
            switch snapshot?.status {
            case .down: event = "unreachable"
            case .partial: event = "partial"
            case .noNetwork: event = "network_lost"
            case .ok: event = previous == .noNetwork ? "network_restored" : "recovery"
            default: event = "test"
            }
        }
    }

    public static func heartbeat(
        serviceID: String,
        snapshot: ProbeSnapshot?,
        networkWire: String
    ) -> WebhookEvent {
        WebhookEvent(
            serviceID: serviceID,
            snapshot: snapshot,
            previous: nil,
            networkWire: networkWire,
            eventOverride: "heartbeat"
        )
    }

    public static func wire(_ status: ProbeStatus) -> String {
        switch status {
        case .ok: "OK"
        case .partial: "PARTIAL"
        case .down: "DOWN"
        case .noNetwork: "NO_NETWORK"
        case .unknown: "UNKNOWN"
        }
    }

    public static func webhookNetwork(_ value: String) -> String {
        switch value.lowercased() {
        case "wifi": "WIFI"
        case "cellular": "CELLULAR"
        case "wired", "ethernet": "ETHERNET"
        case "vpn": "VPN"
        case "unavailable", "other": "OTHER"
        default: "UNKNOWN"
        }
    }

    fileprivate enum CodingKeys: String, CodingKey {
        case schemaVersion = "schema_version"
        case serviceID = "service_id"
        case event
        case status
        case previousStatus = "previous_status"
        case checkedAtMilliseconds = "checked_at_ms"
        case latencyMilliseconds = "latency_ms"
        case network
        case sentAtMilliseconds = "sent_at_ms"
        case monitoring
        case isStale = "is_stale"
    }

    fileprivate func encode(
        to encoder: Encoder,
        schemaVersion: Int,
        sentAtMilliseconds: Int64?
    ) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encode(schemaVersion, forKey: .schemaVersion)
        try container.encode(serviceID, forKey: .serviceID)
        try container.encode(event, forKey: .event)
        if event == "heartbeat" {
            try container.encodeNil(forKey: .previousStatus)
        } else {
            try container.encode(previousStatus, forKey: .previousStatus)
        }
        try container.encode(status, forKey: .status)
        try container.encode(checkedAtMilliseconds, forKey: .checkedAtMilliseconds)
        try container.encode(latencyMilliseconds, forKey: .latencyMilliseconds)
        try container.encode(network, forKey: .network)
        if schemaVersion >= 2 {
            try container.encode(sentAtMilliseconds, forKey: .sentAtMilliseconds)
            try container.encode(hasMeasurement, forKey: .monitoring)
            try container.encode(!hasMeasurement, forKey: .isStale)
        }
    }

    public func encode(to encoder: Encoder) throws {
        try encode(to: encoder, schemaVersion: 1, sentAtMilliseconds: nil)
    }
}