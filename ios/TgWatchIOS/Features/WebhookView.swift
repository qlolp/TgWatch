import SwiftUI
import TgWatchCore

actor WebhookSender {
    private var busy = false
    func send(settings: WebhookSettings, event: WebhookEvent) async throws -> Bool {
        guard !busy, settings.enabled, WebhookAddress.isValid(settings.address),
              let url = URL(string: settings.address) else { return false }
        busy = true; defer { busy = false }
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 5; config.timeoutIntervalForResource = 10
        config.urlCache = nil; config.httpCookieStorage = nil; config.httpShouldSetCookies = false
        let session = URLSession(configuration: config, delegate: WebhookRedirectPolicy(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        let format = settings.format
        if format != .text {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            let sentAt = Int64((Date().timeIntervalSince1970 * 1000).rounded())
            request.httpBody = try WebhookPayload.encode(event: event, format: format, sentAtMilliseconds: format == .jsonV2 ? sentAt : nil).body
        } else {
            request.setValue("text/plain; charset=utf-8", forHTTPHeaderField: "Content-Type")
            request.httpBody = Data("TgWatch: \(event.serviceID) — \(event.status ?? "test")".utf8)
        }
        let (_, response) = try await session.bytes(for: request)
        try Task.checkCancellation()
        return (response as? HTTPURLResponse).map { (200...299).contains($0.statusCode) } ?? false
    }
}

private final class WebhookRedirectPolicy: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}

struct WebhookView: View {
    @ObservedObject var controller: MonitorController
    @State private var address = ""
    @State private var enabled = false
    @State private var json = true
    @State private var jsonV2 = false
    @State private var heartbeat = false
    @State private var saved = false
    @State private var topic = ""
    @State private var server = ""
    @State private var token = ""
    @State private var presetFailed = false
    var body: some View {
        Form {
            Section {
                Text("webhookHint").font(.subheadline)
                Toggle("webhookEnabled", isOn: $enabled)
                SecureField("endpointAddress", text: $address).textInputAutocapitalization(.never).autocorrectionDisabled()
                Text("webhookAddress").font(.caption).foregroundStyle(.secondary)
                Toggle("webhookJSON", isOn: $json)
                if json {
                    Toggle("webhookJSONV2", isOn: $jsonV2)
                    Toggle("webhookHeartbeat", isOn: $heartbeat).disabled(!jsonV2)
                }
                Button("saveService") {
                    controller.saveWebhook(.init(
                        enabled: enabled,
                        address: address.isEmpty ? controller.webhookSettings.address : address,
                        json: json,
                        jsonV2: jsonV2,
                        heartbeatEnabled: heartbeat && jsonV2
                    ))
                    saved = !controller.webhookError
                    address = ""
                }.disabled(enabled && address.isEmpty && controller.webhookSettings.address.isEmpty)
                if saved { Label("webhookSaved", systemImage: "checkmark.circle") }
            }
            Section {
                Button("webhookTest") { controller.sendWebhook(.unknown) }.disabled(!controller.webhookSettings.enabled)
                if let value = controller.webhookDelivered {
                    Label(value ? "webhookDelivered" : "webhookFailed", systemImage: value ? "checkmark.circle" : "exclamationmark.triangle")
                }
                if controller.webhookError { Text("webhookFailed").foregroundStyle(.red) }
                Text("webhookPrivacy").font(.caption).foregroundStyle(.secondary)
            }
            Section("ntfyPreset") {
                Text("ntfyHint").font(.caption).foregroundStyle(.secondary)
                TextField("ntfyTopic", text: $topic).textInputAutocapitalization(.never).autocorrectionDisabled()
                TextField("ntfyServer", text: $server).textInputAutocapitalization(.never).autocorrectionDisabled()
                SecureField("ntfyToken", text: $token)
                Button("ntfyApply") {
                    guard let composed = NtfyPreset.url(server: server, topic: topic, token: token) else { presetFailed = true; return }
                    address = composed
                    enabled = true
                    presetFailed = false
                    token = ""
                }
                if presetFailed { Text("ntfyInvalid").foregroundStyle(.red) }
            }
        }
        .navigationTitle("webhook")
        .onAppear {
            enabled = controller.webhookSettings.enabled
            json = controller.webhookSettings.json
            jsonV2 = controller.webhookSettings.jsonV2
            heartbeat = controller.webhookSettings.heartbeatEnabled
        }
    }
}
