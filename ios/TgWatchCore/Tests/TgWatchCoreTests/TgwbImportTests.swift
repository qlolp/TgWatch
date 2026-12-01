import Foundation
import Testing
@testable import TgWatchCore

struct TgwbImportTests {
    @Test func plaintextJSONImportsHistoriesWithoutSecrets() throws {
        let url = Bundle.module.url(forResource: "tgwb-v4-plaintext", withExtension: "json", subdirectory: "Fixtures")!
        let data = try Data(contentsOf: url)
        let preview = try TgwbImport.preview(plaintext: data)
        #expect(preview.formatVersion == 4)
        #expect(preview.targetIDs == ["telegram"])
        let histories = try TgwbImport.importHistories(plaintext: data)
        #expect(histories["telegram"]?.count == 2)
        #expect(histories["telegram"]?.first?.status == .down)
        #expect(!String(data: data, encoding: .utf8)!.contains("https://"))
    }

    @Test func acceptsAndroidPublicSettingsAndEpochMarkers() throws {
        let json = """
        {"formatVersion":4,"createdAt":10000,"settings":{"vibrate_partial":true,"notify_partial":false,"quiet_hours":true,"interval_sec":30},
        "targets":[{"id":"telegram","enabled":true,"intervalSec":30,"requiresEndpoint":false,"alerts":{"notifyOutage":true,"notifyRecovery":true,"notifySlow":true,"slowThresholdMs":1000}}],
        "observations":[["telegram",1000,1000,"UNKNOWN",-1,0,0],["telegram",2000,3000,"DOWN",-1,0,0],["telegram",500,600,"OK",10,1,0]],
        "log":[]}
        """
        let data = Data(json.utf8)
        let histories = try TgwbImport.importHistories(plaintext: data)
        let rows = try #require(histories["telegram"])
        #expect(rows.count == 3)
        #expect(rows[0].status == .unknown)
        #expect(rows[0].epoch == 0)
        #expect(rows[1].status == .down)
        #expect(rows[2].status == .ok)
        #expect(rows[2].epoch == 1)
        #expect(rows[2].observedAt < rows[1].observedAt)
    }

    @Test func rejectsPrivateCustomURLSetting() {
        let json = """
        {"formatVersion":4,"createdAt":1,"settings":{"extra_probe_custom_url":"https://secret.example/"},
        "targets":[{"id":"telegram","enabled":true,"intervalSec":30,"requiresEndpoint":false,"alerts":{"notifyOutage":true,"notifyRecovery":true,"notifySlow":true,"slowThresholdMs":1000}}],
        "observations":[],"log":[]}
        """
        #expect(throws: TgwbImportError.corruptedPayload) {
            _ = try TgwbImport.importHistories(plaintext: Data(json.utf8))
        }
    }

    @Test func rejectsWrongMagic() {
        #expect(throws: TgwbImportError.invalidFormat) {
            _ = try TgwbImport.previewHeader(Data("TGWIOS01".utf8))
        }
    }
}