import XCTest
@testable import TgWatchCore

final class MqttPublisherTests: XCTestCase {
    func testDisabledPublisherNeverCreatesSession() async {
        var sessionCreated = false
        let publisher = MqttUrlSessionPublisher {
            sessionCreated = true
            return URLSession(configuration: .ephemeral)
        }
        let settings = MqttSettings(enabled: false, host: "broker.example", port: 8883, useTls: true, topic: "tgwatch/events")
        let event = WebhookEvent(serviceID: "telegram", snapshot: nil, previous: nil, networkWire: "wifi")
        let delivered = await publisher.publish(settings: settings, event: event)
        XCTAssertFalse(delivered)
        XCTAssertFalse(sessionCreated, "Disabled MQTT must not open URLSession")
    }

    func testInvalidEnabledConfigDoesNotCreateSession() async {
        var sessionCreated = false
        let publisher = MqttUrlSessionPublisher {
            sessionCreated = true
            return URLSession(configuration: .ephemeral)
        }
        let settings = MqttSettings(enabled: true, host: "", port: 8883, useTls: true, topic: "")
        let event = WebhookEvent(serviceID: "telegram", snapshot: nil, previous: nil, networkWire: "wifi")
        let delivered = await publisher.publish(settings: settings, event: event)
        XCTAssertFalse(delivered)
        XCTAssertFalse(sessionCreated)
    }
}