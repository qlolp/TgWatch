import SwiftUI
import TgWatchCore

struct IncidentCenterView: View {
    @ObservedObject var catalog: ServiceCatalog
    @State private var events: [IncidentCenter.Event] = []
    @State private var loading = false

    var body: some View {
        List {
            Section {
                Text("incidentCenterHint").font(.subheadline).foregroundStyle(.secondary)
            }
            if events.isEmpty {
                Section { Text(loading ? "checking" : "incidentCenterEmpty") }
            } else {
                Section {
                    ForEach(events) { event in
                        VStack(alignment: .leading, spacing: 6) {
                            HStack {
                                Text(event.serviceName).font(.headline)
                                Spacer()
                                Text(event.kind.rawValue).font(.caption.bold()).foregroundStyle(.secondary)
                            }
                            Text(event.statusSummary).font(.subheadline)
                            if event.from == event.to {
                                Text(event.from, format: .dateTime.day().month().hour().minute())
                                    .font(.caption).foregroundStyle(.secondary)
                            } else {
                                Text("\(event.from.formatted(date: .abbreviated, time: .shortened)) – \(event.to.formatted(date: .omitted, time: .shortened))")
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }
            }
        }
        .navigationTitle("incidentCenter")
        .refreshable { await reload() }
        .task { await reload() }
    }

    @MainActor
    private func reload() async {
        loading = true
        defer { loading = false }
        let now = Date()
        let from = now.addingTimeInterval(-IncidentCenter.defaultWindow)
        var sources: [IncidentCenter.Source] = []
        for monitor in catalog.monitors {
            let history = monitor.historySnapshot()
            sources.append(.init(id: monitor.definition.id, displayName: monitor.definition.displayName, history: history))
        }
        events = IncidentCenter.build(sources: sources, from: from, to: now)
    }
}