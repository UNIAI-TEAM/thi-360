import SwiftUI

struct SupportInbox: View {
    let gateway: SupportGateway
    let locale: AppLocale
    let open: (SupportScreen) -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var rows: [SupportTicket] = []
    @State private var cursor: String?
    @State private var filter = "ALL"
    @State private var lastRead: Date?
    @State private var loading = false
    @State private var failed = false
    private var visibleRows: [SupportTicket] {
        rows.filter { filter == "ALL" || $0.state == filter }
    }

    var body: some View {
        let visible = visibleRows
        List {
            Button { open(.compose(nil,nil)) } label: { Label(s("support.new"), systemImage: "square.and.pencil").frame(minHeight: 44) }
                .accessibilityIdentifier("support.new")
            Picker(s("support.filter"), selection: $filter) {
                ForEach(["ALL","NEW","IN_PROGRESS","RESOLVED"], id: \.self) { Text(s("support." + $0)).tag($0) }
            }
            if failed { Button(s("support.retry")) { Task { await load(reset: true) } } }
            if let lastRead { LabeledContent(s("support.lastRead")) { Text(verbatim: Self.time(lastRead)) } }
            if loading { ProgressView() }
            if visible.isEmpty && !loading && !failed { Text(s("support.empty")).accessibilityIdentifier("support.empty") }
            ForEach(visible) { row in
                Button { open(.detail(row.id)) } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        if let title = row.shortTitle { Text(verbatim: title).font(.headline) }
                        Text(s("support." + row.category.rawValue) + " · " + s("support." + row.state))
                        Text(verbatim: Self.time(row.latestVisibleAt ?? row.receivedAt))
                        Text(verbatim: row.id.uuidString.lowercased()).font(.caption)
                    }.frame(minHeight: 44)
                }.accessibilityIdentifier("support.ticket." + row.id.uuidString.lowercased())
            }
            if cursor != nil { Button(s("support.more")) { Task { await load(reset: false) } }.disabled(loading) }
        }
        .animation(
            Motion.resolve(Motion.smooth, reduceMotion: reduceMotion, fallback: Motion.fast),
            value: visible.map(\.id)
        )
        .task { await load(reset: true) }
        .refreshable { await load(reset: true) }
    }
    private func s(_ key: String) -> String { SupportStrings.text(key,locale) }
    /// Same Vietnam-time format as results and Android support.
    nonisolated static func time(_ date: Date) -> String { ResultFormat.formatAttemptDateTime(date) ?? "" }
    @MainActor private func load(reset: Bool) async {
        guard !loading else { return }
        loading = true; defer { loading = false }
        do {
            let result = try await gateway.tickets(cursor: reset ? nil : cursor)
            try Task.checkCancellation()
            rows = reset ? result.items : rows + result.items.filter { item in !rows.contains { $0.id == item.id } }
            cursor = result.nextCursor; lastRead = Date(); failed = false
        } catch where MobileApiError.classify(error).isOfflineOrConnectivity {
            failed = true // Keep the last successful read time with its account-scoped rows.
        } catch { rows = []; cursor = nil; lastRead = nil; failed = true }
    }
}
