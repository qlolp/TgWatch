import SwiftUI
import UniformTypeIdentifiers
import TgWatchCore

struct TgwbImportView: View {
    @ObservedObject var catalog: ServiceCatalog
    @State private var picking = false
    @State private var password = ""
    @State private var preview: TgwbImport.Preview?
    @State private var histories: [String: [HistoryEntry]]?
    @State private var busy = false
    @State private var error: String?
    @State private var confirming = false

    var body: some View {
        Form {
            Section {
                Text("tgwbImportHint").font(.subheadline)
                SecureField("backupPassword", text: $password)
                Button("importTGWB") { picking = true }.disabled(busy || password.count < 12)
            }
            if let preview {
                Section("importPreview") {
                    LabeledContent("formatVersion", value: "\(preview.formatVersion)")
                    ForEach(preview.targetIDs, id: \.self) { id in
                        LabeledContent(catalog.monitors.first { $0.definition.id == id }?.definition.displayName ?? id,
                                       value: (preview.observationCounts[id] ?? 0).formatted())
                    }
                    Button("replaceHistory", role: .destructive) { confirming = true }
                        .disabled(busy || histories == nil)
                }
            }
            if let error { Section { Text(error).foregroundStyle(.red).font(.caption) } }
        }
        .navigationTitle("tgwbImport")
        .fileImporter(isPresented: $picking, allowedContentTypes: [.data]) { result in
            guard case .success(let url) = result else { return }
            busy = true; error = nil; preview = nil; histories = nil
            Task {
                do {
                    let imported = try await Task.detached { [password] in
                        let scoped = url.startAccessingSecurityScopedResource()
                        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                        let handle = try FileHandle(forReadingFrom: url)
                        defer { try? handle.close() }
                        let data = try handle.read(upToCount: TgwbImport.maxEnvelopeBytes + 1) ?? Data()
                        guard data.count <= TgwbImport.maxEnvelopeBytes else { throw TgwbImportError.payloadTooLarge }
                        let plaintext = try TgwbImport.decrypt(data, password: password)
                        let preview = try TgwbImport.preview(plaintext: plaintext)
                        let histories = try TgwbImport.importHistories(plaintext: plaintext)
                        return (preview, histories)
                    }.value
                    preview = imported.0
                    histories = imported.1
                } catch {
                    self.error = (error as? LocalizedError)?.errorDescription ?? "tgwbImportFailed"
                }
                busy = false
            }
        }
        .confirmationDialog("replaceHistory", isPresented: $confirming) {
            Button("replaceHistory", role: .destructive) {
                guard let histories else { return }
                Task { await catalog.importHistories(histories) }
            }
        }
    }
}