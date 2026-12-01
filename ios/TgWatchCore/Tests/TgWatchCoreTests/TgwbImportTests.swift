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

    @Test func rejectsWrongMagic() {
        #expect(throws: TgwbImportError.invalidFormat) {
            _ = try TgwbImport.previewHeader(Data("TGWIOS01".utf8))
        }
    }
}