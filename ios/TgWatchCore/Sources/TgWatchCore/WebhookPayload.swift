import Foundation

public enum WebhookFormat: Sendable, Equatable {
    case text
    case jsonV1
    case jsonV2
}

/// Versioned allowlist encoder aligned with Android `WebhookPayload`.
public enum WebhookPayload {
    public static let heartbeatIntervalSeconds: TimeInterval = 300

    public static func encode(
        event: WebhookEvent,
        format: WebhookFormat,
        sentAtMilliseconds: Int64? = nil
    ) throws -> (contentType: String, body: Data) {
        switch format {
        case .text:
            let line = "TgWatch: \(event.serviceID) — \(event.status ?? "test")"
            return ("text/plain; charset=utf-8", Data(line.utf8))
        case .jsonV1:
            let encoder = JSONEncoder()
            return ("application/json; charset=utf-8", try encoder.encode(WebhookEventV1Envelope(event: event)))
        case .jsonV2:
            guard let sentAtMilliseconds, sentAtMilliseconds > 0 else {
                throw WebhookPayloadError.missingSentAt
            }
            let encoder = JSONEncoder()
            return ("application/json; charset=utf-8", try encoder.encode(WebhookEventV2Envelope(event: event, sentAtMilliseconds: sentAtMilliseconds)))
        }
    }
}

public enum WebhookPayloadError: Error, Equatable {
    case missingSentAt
}

private struct WebhookEventV1Envelope: Encodable {
    let event: WebhookEvent
    func encode(to encoder: Encoder) throws {
        try event.encode(to: encoder, schemaVersion: 1, sentAtMilliseconds: nil)
    }
}

private struct WebhookEventV2Envelope: Encodable {
    let event: WebhookEvent
    let sentAtMilliseconds: Int64
    func encode(to encoder: Encoder) throws {
        try event.encode(to: encoder, schemaVersion: 2, sentAtMilliseconds: sentAtMilliseconds)
    }
}