import Foundation
import CryptoKit
import CommonCrypto

public enum TgwbImportError: Error, Equatable, LocalizedError {
    case invalidPasswordLength
    case invalidFormat
    case authenticationFailed
    case payloadTooLarge
    case unsupportedVersion
    case corruptedPayload

    public var errorDescription: String? {
        switch self {
        case .invalidPasswordLength: "Password must be between 12 and 256 characters"
        case .invalidFormat: "Not a TGWB container"
        case .authenticationFailed: "Incorrect password or tampered backup"
        case .payloadTooLarge: "Backup exceeds supported size"
        case .unsupportedVersion: "Unsupported TGWB version"
        case .corruptedPayload: "Invalid backup JSON"
        }
    }
}

/// Read-only Android TGWB v3 import: histories only, no private URLs or credentials.
public enum TgwbImport {
    public static let magic = Data("TGWB".utf8)
    public static let containerVersion: UInt8 = 3
    public static let headerBytes = 33
    public static let tagBytes = 16
    public static let pbkdf2Iterations: UInt32 = 600_000
    public static let maxPlaintextBytes = 24 * 1024 * 1024
    public static let maxEnvelopeBytes = maxPlaintextBytes + headerBytes + tagBytes

    private static let allowedTargets: Set<String> = [
        "telegram", "matrix", "whatsapp", "custom", "custom2", "custom3", "custom4", "custom5"
    ]

    public struct Preview: Sendable, Equatable {
        public let formatVersion: Int
        public let createdAt: Date
        public let targetIDs: [String]
        public let observationCounts: [String: Int]
    }

    public static func previewHeader(_ data: Data) throws -> UInt8 {
        guard data.count >= 5, data.prefix(4) == magic else { throw TgwbImportError.invalidFormat }
        return data[4]
    }

    public static func decrypt(_ envelope: Data, password: String) throws -> Data {
        guard (12...256).contains(password.count) else { throw TgwbImportError.invalidPasswordLength }
        guard envelope.count >= headerBytes + tagBytes, envelope.count <= maxEnvelopeBytes else {
            throw TgwbImportError.invalidFormat
        }
        guard envelope.prefix(4) == magic else { throw TgwbImportError.invalidFormat }
        let version = envelope[4]
        guard version == containerVersion else { throw TgwbImportError.unsupportedVersion }
        let header = envelope.prefix(headerBytes)
        let salt = header.subdata(in: 5..<21)
        let nonce = header.subdata(in: 21..<33)
        let key = try deriveKey(password: password, salt: salt)
        let tail = envelope.subdata(in: headerBytes..<envelope.count)
        guard tail.count >= tagBytes else { throw TgwbImportError.authenticationFailed }
        let tag = tail.suffix(tagBytes)
        let ciphertext = tail.prefix(tail.count - tagBytes)
        let box = try AES.GCM.SealedBox(nonce: AES.GCM.Nonce(data: nonce), ciphertext: ciphertext, tag: tag)
        do {
            let plaintext = try AES.GCM.open(box, using: key, authenticating: header)
            guard plaintext.count <= maxPlaintextBytes else { throw TgwbImportError.payloadTooLarge }
            return plaintext
        } catch {
            throw TgwbImportError.authenticationFailed
        }
    }

    public static func preview(plaintext: Data) throws -> Preview {
        let parsed = try parseJSON(plaintext)
        var counts: [String: Int] = [:]
        for (id, rows) in parsed.observations {
            counts[id] = rows.count
        }
        return Preview(
            formatVersion: parsed.formatVersion,
            createdAt: Date(timeIntervalSince1970: TimeInterval(parsed.createdAtMs) / 1000),
            targetIDs: parsed.targetIDs,
            observationCounts: counts
        )
    }

    public static func importHistories(plaintext: Data) throws -> [String: [HistoryEntry]] {
        let parsed = try parseJSON(plaintext)
        var result: [String: [HistoryEntry]] = [:]
        for (id, rows) in parsed.observations {
            // Keep Android arrival/epoch order. Sorting by wall time alone merges clock segments.
            var entries: [HistoryEntry] = []
            entries.reserveCapacity(rows.count)
            for row in rows {
                guard let entry = historyEntry(from: row) else { throw TgwbImportError.corruptedPayload }
                entries.append(entry)
            }
            result[id] = entries
        }
        return result
    }

    public static func importFromEnvelope(_ envelope: Data, password: String) throws -> [String: [HistoryEntry]] {
        let plaintext = try decrypt(envelope, password: password)
        return try importHistories(plaintext: plaintext)
    }

    private static func deriveKey(password: String, salt: Data) throws -> SymmetricKey {
        guard salt.count == 16 else { throw TgwbImportError.invalidFormat }
        var derivedKey = Data(count: 32)
        let status = derivedKey.withUnsafeMutableBytes { derivedKeyBytes in
            salt.withUnsafeBytes { saltBytes in
                CCKeyDerivationPBKDF(
                    CCPBKDFAlgorithm(kCCPBKDF2),
                    password,
                    password.utf8.count,
                    saltBytes.bindMemory(to: UInt8.self).baseAddress,
                    salt.count,
                    CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                    pbkdf2Iterations,
                    derivedKeyBytes.bindMemory(to: UInt8.self).baseAddress,
                    32
                )
            }
        }
        guard status == kCCSuccess else { throw TgwbImportError.corruptedPayload }
        return SymmetricKey(data: derivedKey)
    }

    private struct ParsedBackup {
        let formatVersion: Int
        let createdAtMs: Int64
        let targetIDs: [String]
        let observations: [String: [ObservationTuple]]
    }

    private struct ObservationTuple {
        let atMs: Int64
        let untilMs: Int64
        let kind: String
        let latencyMs: Int64
        let clockEpoch: UInt64
    }

    private static func parseJSON(_ data: Data) throws -> ParsedBackup {
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw TgwbImportError.corruptedPayload
        }
        guard let formatVersion = numericInt(root["formatVersion"]),
              (3...5).contains(formatVersion),
              let createdAtMs = numericInt64(root["createdAt"]),
              createdAtMs >= 0,
              let targets = root["targets"] as? [[String: Any]],
              let observations = root["observations"] as? [Any],
              let log = root["log"] as? [Any],
              log.count <= 10_000 else {
            throw TgwbImportError.corruptedPayload
        }
        if let settings = root["settings"] as? [String: Any] {
            // Histories-only import: ignore settings values, but reject known private/credential keys.
            for key in settings.keys where BackupGlobalSettings.rejectedKeys.contains(key) {
                throw TgwbImportError.corruptedPayload
            }
        }
        var targetIDs: [String] = []
        var seenTargets = Set<String>()
        for target in targets {
            guard let id = target["id"] as? String,
                  allowedTargets.contains(id),
                  target["endpoint"] == nil,
                  target["url"] == nil,
                  seenTargets.insert(id).inserted else {
                throw TgwbImportError.corruptedPayload
            }
            targetIDs.append(id)
        }
        guard !targetIDs.isEmpty else { throw TgwbImportError.corruptedPayload }
        var parsedObservations: [String: [ObservationTuple]] = [:]
        for value in observations {
            guard let tuple = value as? [Any], tuple.count == 7,
                  let targetID = tuple[0] as? String,
                  allowedTargets.contains(targetID) else {
                throw TgwbImportError.corruptedPayload
            }
            guard let atMs = numericInt64(tuple[1]),
                  let untilMs = numericInt64(tuple[2]),
                  let kind = tuple[3] as? String,
                  let latencyMs = numericInt64(tuple[4]),
                  let epoch = numericInt64(tuple[5]),
                  epoch >= 0 else {
                throw TgwbImportError.corruptedPayload
            }
            _ = numericInt64(tuple[6])
            guard TargetStatusKinds.allowed.contains(kind) else { throw TgwbImportError.corruptedPayload }
            let row = ObservationTuple(atMs: atMs, untilMs: untilMs, kind: kind, latencyMs: latencyMs, clockEpoch: UInt64(epoch))
            // Android epoch metadata uses UNKNOWN with at == until; measured rows need positive width.
            if kind == "UNKNOWN" {
                guard untilMs >= atMs else { throw TgwbImportError.corruptedPayload }
            } else {
                guard untilMs > atMs else { throw TgwbImportError.corruptedPayload }
            }
            parsedObservations[targetID, default: []].append(row)
        }
        return ParsedBackup(formatVersion: formatVersion, createdAtMs: createdAtMs, targetIDs: targetIDs, observations: parsedObservations)
    }

    private static func historyEntry(from tuple: ObservationTuple) -> HistoryEntry? {
        let status: ProbeStatus
        switch tuple.kind {
        case "OK": status = .ok
        case "PARTIAL": status = .partial
        case "DOWN", "TG_DOWN": status = .down
        case "NO_NETWORK": status = .noNetwork
        case "UNKNOWN":
            // Epoch markers retain clock boundaries without becoming measured coverage.
            let observed = Date(timeIntervalSince1970: TimeInterval(tuple.atMs) / 1000)
            return HistoryEntry(
                epoch: tuple.clockEpoch,
                observedAt: observed,
                status: .unknown,
                validForSeconds: tuple.untilMs == tuple.atMs ? 0.001 : TimeInterval(tuple.untilMs - tuple.atMs) / 1000,
                latencyMilliseconds: nil
            )
        default: return nil
        }
        let observed = Date(timeIntervalSince1970: TimeInterval(tuple.atMs) / 1000)
        let duration = TimeInterval(tuple.untilMs - tuple.atMs) / 1000
        let latency = tuple.latencyMs >= 0 ? Double(tuple.latencyMs) : nil
        return HistoryEntry(
            epoch: tuple.clockEpoch,
            observedAt: observed,
            status: status,
            validForSeconds: duration,
            latencyMilliseconds: latency
        )
    }

    private static func numericInt(_ value: Any?) -> Int? {
        guard let value else { return nil }
        if let v = value as? Int { return v }
        if let v = value as? NSNumber { return v.intValue }
        return nil
    }

    private static func numericInt64(_ value: Any) -> Int64? {
        if let v = value as? Int64 { return v }
        if let v = value as? Int { return Int64(v) }
        if let v = value as? NSNumber { return v.int64Value }
        return nil
    }
}

private enum TargetStatusKinds {
    static let allowed: Set<String> = ["OK", "PARTIAL", "DOWN", "TG_DOWN", "NO_NETWORK", "UNKNOWN"]
}

/// Public global settings keys from Android `BackupCodec` / `BackupManager`.
public enum BackupGlobalSettings {
    public static let allowedKeys: Set<String> = [
        "power_profile", "interval_sec", "keep_awake", "vibrate",
        "vibrate_partial", "vibrate_offline", "vibrate_recovery",
        "notify_recovery", "event_sound", "vibration_pattern",
        "quiet_hours", "quiet_start_hour", "quiet_end_hour",
        "quiet_start_minute", "quiet_end_minute",
        "notify_outage", "notify_partial",
        "sound_outage", "sound_partial", "sound_recovery",
        "daily_summary", "daily_summary_minute",
        "extra_probe_matrix", "extra_probe_whatsapp", "extra_probe_custom",
        "notify_slow", "history_retention"
    ]
    /// Private endpoint URLs and credentials must never appear in portable backups.
    public static let rejectedKeys: Set<String> = [
        "extra_probe_custom_url", "webhook_url", "mqtt_password", "mqtt_username"
    ]
}