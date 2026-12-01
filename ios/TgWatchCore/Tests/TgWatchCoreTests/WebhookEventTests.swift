import Foundation
import Testing
@testable import TgWatchCore

struct WebhookEventTests {
    @Test func payloadMatchesAndroidAllowlistAndPreservesMeasurementTime() throws {
        let time = Date(timeIntervalSince1970: 1_700_000_000)
        let snapshot = ProbeSnapshot(epoch: 5, startedAt: time, finishedAt: time, evidence: .init(), measuredStatus: .down)
        let event = WebhookEvent(serviceID: "custom2", snapshot: snapshot, previous: .ok)
        let object = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(event)) as? [String: Any])
        #expect(Set(object.keys) == Set(["schema_version", "service_id", "event", "status", "previous_status", "checked_at_ms", "latency_ms", "network"]))
        #expect(object["network"] as? String == "UNKNOWN")
        #expect(object["checked_at_ms"] as? Int64 == 1_700_000_000_000)
        #expect(object["status"] as? String == "DOWN")
        #expect(object["event"] as? String == "unreachable")
        #expect(object["latency_ms"] is NSNull)
    }
    @Test func testEventCannotClaimAvailability() throws {
        let event = WebhookEvent(serviceID: "telegram", snapshot: nil, previous: nil)
        let object = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(event)) as? [String: Any])
        #expect(object["event"] as? String == "test")
        #expect(object["status"] is NSNull)
        #expect(object["checked_at_ms"] is NSNull)
    }

    @Test func jsonV2HeartbeatMatchesGoldenShape() throws {
        let time = Date(timeIntervalSince1970: 1_731_040_000)
        let snapshot = ProbeSnapshot(epoch: 1, startedAt: time, finishedAt: time,
            evidence: .init(), measuredStatus: .ok, latencyMilliseconds: 42)
        let event = WebhookEvent.heartbeat(serviceID: "telegram", snapshot: snapshot, networkWire: "wifi")
        let body = try WebhookPayload.encode(event: event, format: .jsonV2, sentAtMilliseconds: 1_731_040_300_000).body
        let object = try #require(JSONSerialization.jsonObject(with: body) as? [String: Any])
        #expect(object["schema_version"] as? Int == 2)
        #expect(object["event"] as? String == "heartbeat")
        #expect(object["status"] as? String == "OK")
        #expect(object["sent_at_ms"] as? Int64 == 1_731_040_300_000)
        #expect(object["monitoring"] as? Bool == true)
        #expect(object["is_stale"] as? Bool == false)
        #expect(object["network"] as? String == "WIFI")
        #expect(Set(object.keys) == Set([
            "schema_version", "service_id", "event", "status", "previous_status",
            "checked_at_ms", "latency_ms", "network", "sent_at_ms", "monitoring", "is_stale"
        ]))
        let fixtureURL = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("scripts/schemas/fixtures/webhook-v2-heartbeat.json")
        if FileManager.default.fileExists(atPath: fixtureURL.path) {
            let golden = try JSONSerialization.jsonObject(with: Data(contentsOf: fixtureURL)) as? [String: Any]
            #expect(Set((golden ?? [:]).keys) == Set(object.keys))
        }
    }
}
