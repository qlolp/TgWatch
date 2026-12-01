import Foundation

/// Opt-in MQTT broker settings (experimental iOS skeleton). Disabled by default; not in TGWB export.
public struct MqttSettings: Codable, Equatable, Sendable {
    public static let defaultPort = 8883
    public static let maxHostBytes = 253
    public static let maxTopicBytes = 256

    public var enabled: Bool
    public var host: String
    public var port: Int
    public var useTls: Bool
    public var topic: String

    public init(
        enabled: Bool = false,
        host: String = "",
        port: Int = Self.defaultPort,
        useTls: Bool = true,
        topic: String = ""
    ) {
        self.enabled = enabled
        self.host = host
        self.port = port
        self.useTls = useTls
        self.topic = topic
    }

    public var valid: Bool {
        guard host.utf8.count <= Self.maxHostBytes, topic.utf8.count <= Self.maxTopicBytes else { return false }
        guard (1...65_535).contains(port) else { return false }
        if enabled { return !host.isEmpty && !topic.isEmpty }
        return true
    }

    enum CodingKeys: String, CodingKey {
        case enabled, host, port, useTls, topic
    }
}