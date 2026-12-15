import SwiftUI
import PDFKit
#if DEBUG
import CryptoKit
#endif

/// Tracks only public IDs in the visible thread. A batch produces at most one spoken notice.
struct SupportMessageUpdates {
    private var owner: String?
    private var ticket: UUID?
    private var seen: Set<UUID> = []
    private var hasFirstPage = false

    mutating func record(owner: String, ticket: UUID, ids: [UUID], firstPage: Bool) -> Set<UUID> {
        if owner != self.owner || ticket != self.ticket {
            self = Self()
            self.owner = owner
            self.ticket = ticket
        }
        let ids = Set(ids)
        let arrivals = firstPage && hasFirstPage ? ids.subtracting(seen) : []
        seen.formUnion(ids)
        if firstPage { hasFirstPage = true }
        return arrivals
    }

    mutating func acknowledge(message: UUID?) {
        if let message { seen.insert(message) }
    }
}

struct SupportConversation: View {
    let id: UUID
    let services: SupportServices
    let locale: AppLocale
    let open: (SupportScreen) -> Void
    @Environment(\.scenePhase) private var scene
    @Environment(\.sessionStore) private var session
    @Environment(\.brandPalette) private var palette
    @State private var updates = SupportMessageUpdates()
    @State private var presentation = UUID()
    @State private var visible = false
    @State private var ticket: SupportTicket?
    @State private var messages: [SupportMessage] = []
    @State private var cursor: String?
    @State private var loadFailed = false
    @State private var loading = false
    @State private var files = SupportFilePreview()
    private func s(_ k: String) -> String { SupportStrings.text(k, locale) }

    var body: some View {
        List {
            if let ticket {
                Section {
                    if let summary = ticket.shortTitle?.trimmingCharacters(in: .whitespacesAndNewlines), !summary.isEmpty {
                        Text(verbatim: summary)
                            .font(.headline)
                            .foregroundStyle(palette.textColor)
                    }
                    HStack(spacing: 8) {
                        SupportStatusChip(
                            label: SupportFormatting.ticketStateLabel(for: ticket.state, locale: locale),
                            tone: SupportFormatting.ticketStateTone(for: ticket.state)
                        )
                        Text(SupportFormatting.categoryLabel(for: ticket.category.rawValue, locale: locale))
                            .font(.subheadline)
                            .foregroundStyle(palette.textSecondaryColor)
                    }
                    if let code = ticket.displayCode {
                        SupportCodeCopyButton(code: code, locale: locale, codeIdentifier: "support.detail.code")
                    }
                    LabeledContent(s("support.received")) {
                        Text(verbatim: SupportInbox.time(ticket.receivedAt)).monospacedDigit()
                    }
                    if let due = ticket.publicDeadlineAt {
                        LabeledContent(s("support.deadline")) {
                            Text(verbatim: SupportInbox.time(due)).monospacedDigit()
                        }
                    } else {
                        Text(s("support.deadlineUnavailable"))
                            .font(.caption)
                            .foregroundStyle(palette.textMutedColor)
                    }
                    if let linked = ticket.relatedTicketId {
                        Button(s("support.related")) { open(.detail(linked)) }
                            .frame(minHeight: 44)
                    }
                }
                Section(s("support.conversation")) {
                    if messages.isEmpty {
                        Text(s("support.noMessages"))
                            .foregroundStyle(palette.textMutedColor)
                    } else {
                        ForEach(messages) { m in
                            VStack(alignment: .leading, spacing: 6) {
                                Text(SupportFormatting.authorLabel(for: m.author, locale: locale)).font(.headline)
                                Text(verbatim: m.text).accessibilityIdentifier("support.message." + m.id.uuidString.lowercased())
                                Text(verbatim: SupportInbox.time(m.receivedAt))
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(palette.textMutedColor)
                                ForEach(m.files) { file in
                                    Button { show(file) } label: {
                                        Label(file.name, systemImage: "paperclip").frame(minHeight: 44)
                                    }
                                    .buttonStyle(.borderless)
                                    .accessibilityIdentifier("support.file." + file.id.uuidString.lowercased())
                                }
                            }
                            .padding(.vertical, 2)
                        }
                    }
                    if cursor != nil {
                        Button(s("support.more")) { Task { await load(reset: false) } }.disabled(loading)
                    }
                }
                Section {
                    if SupportFormatting.isReplyAllowed(ticketState: ticket.state) {
                        SupportEditor(services: services, target: .message(id), source: nil, related: nil, locale: locale,
                                      onRecorded: { ack in
                                          updates.acknowledge(message: ack.messageID)
                                          Task { await load(reset: true) }
                                      })
                    } else {
                        Button(s("support.followup")) { open(.compose(ticket.source, id)) }
                            .frame(minHeight: 44)
                    }
                }
            }
            if loading && ticket == nil { ProgressView() }
            if loadFailed {
                Button(s("support.retry")) { Task { await load(reset: true) } }
                    .accessibilityIdentifier("support.detail.unavailable")
            }
            if files.failed {
                Text(s("support.fileUnavailable")).accessibilityIdentifier("support.fileUnavailable")
            }
        }
        .toolbar {
            if ticket != nil {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { Task { await load(reset: true) } } label: {
                        Label(s("support.refresh"), systemImage: "arrow.clockwise")
                    }
                    .disabled(loading)
                    .accessibilityIdentifier("support.detail.refresh")
                }
            }
        }
        .onAppear { visible = true }
        .onDisappear {
            visible = false
            presentation = UUID()
            files.close()
            loading = false
            updates = SupportMessageUpdates()
        }
        .task(id: id) { await load(reset: true) }.refreshable { await load(reset: true) }
        .onChange(of: scene) { _, new in if new != .active { files.close() } }
        .onChange(of: id) { _, _ in files.close() }
        .onChange(of: session?.currentAccountId) { _, _ in files.close() }
        .onChange(of: session?.state) { _, new in if new != .active { files.close() } }
        .sheet(item: Binding(get: { files.item }, set: { if $0 == nil { files.close() } })) { item in
            NavigationStack {
                Group {
                    if item.content.media == .pdf { SupportPDF(data: item.content.data) }
                    else if let image = UIImage(data: item.content.data) { Image(uiImage: image).resizable().scaledToFit() }
                    else { Text(s("support.fileUnavailable")) }
                }
                #if DEBUG
                .accessibilityIdentifier("support.preview." + SHA256.hash(data: item.content.data).map { String(format: "%02x", $0) }.joined())
                #endif
                .toolbar { Button(s("support.close")) { files.close() }.accessibilityIdentifier("support.preview.close") }
                .task(id: item.id) {
                    await SupportFilePreviewMonitor.monitor(
                        ticketId: id,
                        fileId: item.fileID,
                        realtimeHub: session?.realtimeHub,
                        headCheck: {
                            guard case .ok = try await services.gateway.client.headMySupportFile(path: .init(id: item.fileID.uuidString)) else {
                                return false
                            }
                            return true
                        },
                        onRevoked: {
                            files.revoked(item.id)
                        }
                    )
                }
            }
        }
    }

    @MainActor private func show(_ file: SupportFile) {
        let thread = presentation
        files.open(file.id, isCurrent: {
            visible && presentation == thread && scene == .active && ticket?.id == id
                && session?.state == .active && session?.currentAccountId == services.owner
        }, load: { try await services.gateway.content($0) })
    }

    @MainActor private func load(reset: Bool) async {
        guard !loading else { return }
        let requestPresentation = presentation
        loading = true; defer { if presentation == requestPresentation { loading = false } }
        do {
            let row = try await services.gateway.ticket(id)
            let page = try await services.gateway.messages(id, cursor: reset ? nil : cursor)
            try Task.checkCancellation()
            guard visible, presentation == requestPresentation, scene == .active,
                  session?.state == .active, session?.currentAccountId == services.owner else { return }
            let arrived = updates.record(owner: services.owner, ticket: id,
                                         ids: page.items.map(\.messageId), firstPage: reset)
            ticket = row
            messages = reset ? page.items : messages + page.items.filter { m in !messages.contains { $0.id == m.id } }
            cursor = page.nextCursor; loadFailed = false
            if !arrived.isEmpty && UIAccessibility.isVoiceOverRunning {
                // Do not queue message text or account data across a lock, Back or account switch.
                UIAccessibility.post(notification: .announcement, argument: s("support.newMessage"))
            }
        } catch where MobileApiError.classify(error).isOfflineOrConnectivity {
            guard presentation == requestPresentation, !Task.isCancelled else { return }
            // Keep existing thread & embedded reply editor intact on transient connectivity failures.
            loadFailed = true
        } catch {
            guard presentation == requestPresentation, !Task.isCancelled else { return }
            ticket = nil; messages = []; cursor = nil; files.close(); loadFailed = true
        }
    }
}

private struct SupportPDF: UIViewRepresentable {
    let data: Data
    func makeUIView(context: Context) -> PDFView {
        let view = PDFView()
        view.autoScales = true; view.document = PDFDocument(data: data)
        return view
    }
    func updateUIView(_ view: PDFView, context: Context) {}
}

@MainActor
enum SupportFilePreviewMonitor {
    nonisolated static let defaultInterval: Duration = .seconds(5)

    static func monitor(
        ticketId: UUID,
        fileId: UUID,
        interval: Duration = defaultInterval,
        clock: any RealtimeClock = SystemRealtimeClock(),
        realtimeHub: RealtimeHub? = nil,
        headCheck: @escaping @Sendable () async throws -> Bool,
        onRevoked: @escaping @MainActor () -> Void
    ) async {
        _ = fileId
        var isCheckInFlight = false
        var pendingSignalCheck = false
        var stopped = false
        var sleepTask: Task<Void, Never>?

        @MainActor
        func runHeadCheck() async -> Bool {
            isCheckInFlight = true
            defer { isCheckInFlight = false }
            do {
                let allowed = try await headCheck()
                guard !Task.isCancelled else { return false }
                if !allowed {
                    stopped = true
                    onRevoked()
                    return false
                }
                return true
            } catch is CancellationError {
                return false
            } catch {
                guard !Task.isCancelled else { return false }
                stopped = true
                onRevoked()
                return false
            }
        }

        let realtimeTask: Task<Void, Never>?
        if let realtimeHub {
            let key = ticketId.uuidString.lowercased()
            realtimeTask = Task { @MainActor in
                let stream = await realtimeHub.subscribe(topic: .supportUpload, key: key)
                for await reasons in stream {
                    guard !Task.isCancelled, !stopped else { return }
                    guard reasons.contains(.signal) || reasons.contains(.resync) else { continue }
                    pendingSignalCheck = true
                    if !isCheckInFlight {
                        sleepTask?.cancel()
                        sleepTask = nil
                    }
                }
            }
        } else {
            realtimeTask = nil
        }

        defer {
            stopped = true
            sleepTask?.cancel()
            realtimeTask?.cancel()
        }

        while !Task.isCancelled && !stopped {
            if !pendingSignalCheck {
                let task = Task<Void, Never> {
                    _ = try? await clock.sleep(for: interval)
                }
                sleepTask = task
                await withTaskCancellationHandler {
                    await task.value
                } onCancel: {
                    task.cancel()
                    realtimeTask?.cancel()
                }
                if sleepTask == task {
                    sleepTask = nil
                }
                guard !Task.isCancelled, !stopped else { return }
            }

            pendingSignalCheck = false
            let ok = await runHeadCheck()
            if !ok {
                return
            }
        }
    }
}
