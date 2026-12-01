import Foundation

/// Hook for future observation delivery alongside webhook. Implementations must not connect when disabled.
public protocol MqttPublishing: Sendable {
    func publish(settings: MqttSettings, event: WebhookEvent) async -> Bool
}

/// Skeleton publisher: validates settings only. No MQTT wire protocol yet; no sockets when disabled.
public struct MqttUrlSessionPublisher: MqttPublishing {
    public typealias SessionFactory = @Sendable () -> URLSession

    private let makeSession: SessionFactory

    public init(makeSession: @escaping SessionFactory = MqttUrlSessionPublisher.defaultSessionFactory) {
        self.makeSession = makeSession
    }

    public func publish(settings: MqttSettings, event: WebhookEvent) async -> Bool {
        guard settings.enabled, settings.valid, !settings.host.isEmpty, !settings.topic.isEmpty else { return false }
        // Reserved for future TLS/MQTT session; skeleton does not connect.
        _ = makeSession
        _ = event
        return false
    }

    public static let defaultSessionFactory: SessionFactory = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 5
        config.timeoutIntervalForResource = 10
        config.urlCache = nil
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        return URLSession(configuration: config)
    }
}