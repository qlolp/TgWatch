import SwiftUI
import TgWatchCore

struct MqttView: View {
    @ObservedObject var controller: MonitorController
    @State private var enabled = false
    @State private var host = ""
    @State private var port = "\(MqttSettings.defaultPort)"
    @State private var useTls = true
    @State private var topic = ""
    @State private var saved = false

    var body: some View {
        Form {
            Section {
                Label("mqttExperimental", systemImage: "exclamationmark.triangle")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                Text("mqttHint").font(.subheadline)
                Toggle("mqttEnabled", isOn: $enabled)
                TextField("mqttHost", text: $host)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                TextField("mqttPort", text: $port)
                    .keyboardType(.numberPad)
                Toggle("mqttTls", isOn: $useTls)
                TextField("mqttTopic", text: $topic)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                Button("saveService") {
                    let portValue = Int(port) ?? MqttSettings.defaultPort
                    controller.saveMqtt(.init(
                        enabled: enabled,
                        host: host.isEmpty ? controller.mqttSettings.host : host,
                        port: portValue,
                        useTls: useTls,
                        topic: topic.isEmpty ? controller.mqttSettings.topic : topic
                    ))
                    saved = !controller.mqttError
                    host = ""
                    topic = ""
                }
                .disabled(enabled && (host.isEmpty && controller.mqttSettings.host.isEmpty || topic.isEmpty && controller.mqttSettings.topic.isEmpty))
                if saved { Label("mqttSaved", systemImage: "checkmark.circle") }
                if controller.mqttError { Text("mqttFailed").foregroundStyle(.red) }
                Text("mqttPrivacy").font(.caption).foregroundStyle(.secondary)
            }
        }
        .navigationTitle("mqtt")
        .onAppear {
            enabled = controller.mqttSettings.enabled
            useTls = controller.mqttSettings.useTls
            port = String(controller.mqttSettings.port)
            host = ""
            topic = ""
        }
    }
}