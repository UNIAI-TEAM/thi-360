import SwiftUI
import UniformTypeIdentifiers

struct SupportEditor: View {
    let services: SupportServices
    let target: SupportTarget
    let source: SupportSource?
    let related: UUID?
    let locale: AppLocale
    let onRecorded: (SupportConfirmation) -> Void
    @Environment(\.sessionStore) private var session
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOverEnabled
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.brandPalette) private var palette
    @State private var item: SupportDraft?
    @State private var intent = SupportIntent(category: .other, text: "", source: nil, relatedTicketID: nil)
    @State private var localFiles: [String: SupportSelection] = [:]
    @State private var busy = false
    @State private var ready = false
    @State private var restoreFailed = false
    @State private var showPicker = false
    @State private var confirmDiscard = false
    @State private var aiUnavailable = false
    @State private var errorKey: String?
    @State private var fileErrorKey: String?
    @State private var pollTrigger = 0
    @State private var saveTask: Task<Void, Never>?
    @State private var choices: [SupportSource] = []
    @FocusState private var focus: Bool

    private enum FieldAnchor { case validation }
    private var editable: Bool { ready && !busy && item?.phase == .unsent }
    private var isDirty: Bool {
        !intent.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
            !intent.attachments.isEmpty ||
            (target.isTicket && (intent.category != (source?.kind ?? .other) || intent.source != source))
    }
    private var hasUnreadyFiles: Bool {
        intent.attachments.contains { $0.fileID == nil || $0.state != "READY" }
    }
    private var pendingPollKey: String {
        let pendingIds = intent.attachments.filter { $0.state == "PENDING" }.map(\.id).joined(separator: ",")
        return "\(item?.key ?? ""):\(pendingIds):\(pollTrigger):\(ready && item?.phase == .unsent)"
    }
    private func s(_ k: String) -> String { SupportStrings.text(k, locale) }

    var body: some View {
        Group {
            if target.isTicket {
                ScrollViewReader { scroll in
                    ScrollView { fields.padding().frame(maxWidth: 620, alignment: .leading).frame(maxWidth: .infinity) }
                        .scrollDismissesKeyboard(.interactively)
                        .onChange(of: errorKey) { revealValidation(in: scroll) }
                        .onChange(of: voiceOverEnabled) { revealValidation(in: scroll) }
                        .onGeometryChange(for: CGSize.self) { $0.size } action: { _ in
                            revealValidation(in: scroll)
                        }
                }
            } else { fields }
        }
        .task(id: target) { await restore() }
        .task(id: intent.category) {
            let kind = intent.category
            choices = []
            guard kind != .other else { return }
            do {
                let found = try await services.gateway.sources(kind)
                guard !Task.isCancelled, kind == intent.category else { return }
                choices = found
                if Self.shouldFallbackFromAi(found: found, selected: intent.source, editable: editable), kind == .ai {
                    var other = intent
                    other.category = .other; other.source = nil
                    aiUnavailable = true
                    edit(other)
                }
            } catch { if !Task.isCancelled { choices = [] } }
        }
        .task(id: pendingPollKey) {
            await pollPendingAttachments()
        }
        .fileImporter(isPresented: $showPicker, allowedContentTypes: [.pdf, .png, .jpeg], allowsMultipleSelection: false) { result in
            switch result {
            case .success(let urls): Task { await add(urls) }
            case .failure(let error) where (error as NSError).code != NSUserCancelledError:
                fileErrorKey = "support.invalidFile"
            default: break
            }
        }
        .alert(s("support.discardTitle"), isPresented: $confirmDiscard) {
            Button(s("support.discardConfirm"), role: .destructive) { Task { await discard() } }
            Button(s("support.keep"), role: .cancel) {}
        } message: {
            Text(s("support.discardDescription"))
        }
        .onChange(of: errorKey) { _, key in
            guard let key else { return }
            var announcement = AttributedString(s(key))
            if key == "support.invalid" { announcement.accessibilitySpeechAnnouncementPriority = .high }
            AccessibilityNotification.Announcement(announcement).post()
        }
        .onChange(of: fileErrorKey) { _, key in
            guard let key else { return }
            AccessibilityNotification.Announcement(s(key)).post()
        }
    }

    private var fields: some View {
        VStack(alignment: .leading, spacing: 12) {
            if target.isTicket {
                Picker(s("support.category"), selection: Binding(get: { intent.category }, set: { kind in
                    aiUnavailable = false
                    var copy = intent; copy.category = kind; copy.source = nil; edit(copy)
                })) {
                    ForEach(SupportCategory.allCases, id: \.self) { c in Text(s("support." + c.rawValue)).tag(c) }
                }.disabled(!editable)
                if aiUnavailable { Text(s("support.aiUnavailable")) }
                let pickerChoices = Self.resolvedSourceChoices(choices: choices, selected: intent.source, category: intent.category)
                if !pickerChoices.isEmpty {
                    Picker(s("support.source"), selection: Binding(get: { intent.source }, set: { value in
                        var copy = intent; copy.source = value; edit(copy)
                    })) {
                        Text(s("support.noSource")).tag(Optional<SupportSource>.none)
                        ForEach(pickerChoices, id: \.self) { option in Text(verbatim: option.displayLabel(locale)).tag(Optional(option)) }
                    }.disabled(!editable)
                }
            }
            Text(s(target.isTicket ? "support.description" : "support.reply")).font(.headline)
            TextEditor(text: Binding(get: { intent.text }, set: { value in
                var copy = intent; copy.text = value; edit(copy)
            }))
            .frame(minHeight: 100).focused($focus).disabled(!editable)
            .accessibilityLabel(s(target.isTicket ? "support.description" : "support.reply"))
            .accessibilityIdentifier("support.editor.text")
            if errorKey == "support.invalid" {
                errorMessage("support.invalid").id(FieldAnchor.validation)
            }

            // Attachments section matching web attachments.tsx
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text(s("support.files"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.textColor)
                    Spacer()
                    Text("\(intent.attachments.count)/\(SupportMedia.maximumFiles)")
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(palette.textMutedColor)
                }

                let isFull = intent.attachments.count >= SupportMedia.maximumFiles
                let pickerDisabled = !editable || isFull
                Button {
                    focus = false
                    showPicker = true
                } label: {
                    VStack(spacing: 6) {
                        Image(systemName: "arrow.up.doc")
                            .font(.title3)
                            .foregroundStyle(palette.primaryTextColor)
                        Text(s(isFull ? "support.filesFull" : "support.attach"))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(palette.primaryTextColor)
                        Text(s("support.fileHint"))
                            .font(.caption)
                            .foregroundStyle(palette.textSecondaryColor)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 14)
                    .background(
                        RoundedRectangle(cornerRadius: 12)
                            .fill(palette.bgSubtleColor)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 12)
                            .stroke(pickerDisabled ? palette.borderColor : palette.borderStrongColor, style: StrokeStyle(lineWidth: 1, dash: [6, 4]))
                    )
                    .opacity(pickerDisabled ? 0.6 : 1)
                }
                .buttonStyle(.plain)
                .disabled(pickerDisabled)
                .accessibilityIdentifier("support.editor.attach")

                if let fileErrorKey {
                    Text(s(fileErrorKey))
                        .font(.caption)
                        .foregroundStyle(palette.dangerTextColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityIdentifier("support.editor.fileError")
                }

                ForEach(intent.attachments) { file in
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(spacing: 10) {
                            Image(systemName: file.isPDF ? "doc.text" : "photo")
                                .foregroundStyle(palette.textMutedColor)
                                .accessibilityHidden(true)
                            Text(verbatim: file.displayName)
                                .font(.subheadline)
                                .foregroundStyle(palette.textColor)
                                .lineLimit(2)
                                .frame(maxWidth: .infinity, alignment: .leading)
                            Button {
                                Task { await remove(file) }
                            } label: {
                                Image(systemName: "xmark")
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(palette.textMutedColor)
                                    .frame(minWidth: 44, minHeight: 44)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .disabled(!editable)
                            .accessibilityLabel(s("support.remove"))
                            .accessibilityIdentifier("support.attachment.remove")
                        }
                        HStack(spacing: 10) {
                            SupportStatusChip(
                                label: s(SupportFormatting.attachmentStateKey(for: file.state)),
                                tone: SupportFormatting.attachmentTone(for: file.state)
                            )
                            if file.state == "UNKNOWN" {
                                Button(s("support.retry")) { Task { await refreshOrRetry(file) } }
                                    .font(.subheadline.weight(.medium))
                                    .disabled(!editable)
                                    .frame(minHeight: 36)
                            } else if file.state == "PENDING" {
                                Button(s("support.check")) { Task { await refreshOrRetry(file) } }
                                    .font(.subheadline.weight(.medium))
                                    .disabled(!editable)
                                    .frame(minHeight: 36)
                            }
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(
                        RoundedRectangle(cornerRadius: 10)
                            .fill(palette.bgSurfaceColor)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 10)
                            .stroke(palette.borderColor, lineWidth: 1)
                    )
                }
            }

            if hasUnreadyFiles {
                Text(s("support.notReady"))
                    .font(.caption)
                    .foregroundStyle(palette.textSecondaryColor)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if let statusKey = visibleStatusKey {
                Text(s(statusKey))
                    .font(.caption)
                    .foregroundStyle(palette.textSecondaryColor)
                    .accessibilityIdentifier("support.editor.status")
            }

            if let errorKey, errorKey != "support.invalid" { errorMessage(errorKey) }
            if restoreFailed {
                Button(s("support.retry")) { Task { await restore() } }
                    .frame(minHeight: 44).disabled(busy).accessibilityIdentifier("support.editor.retry")
            }

            if let ack = item?.confirmation {
                if target.isTicket {
                    Button(s("support.openReceipt")) { onRecorded(ack) }.frame(minHeight: 44)
                }
                Button(s(target.isTicket ? "support.new" : "support.nextMessage")) { Task { await newDraft() } }
                    .frame(minHeight: 44).disabled(busy)
            } else {
                HStack(spacing: 12) {
                    Button { Task { await send() } } label: {
                        Text(item?.phase == .checking ? s("support.check") : s("support.send"))
                            .padding(.horizontal, 8).frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(palette.primaryFillColor)
                    .disabled(busy || !ready)
                    .accessibilityIdentifier("support.editor.send")

                    if editable && isDirty {
                        Button(s("support.discard"), role: .destructive) { confirmDiscard = true }
                            .frame(minHeight: 44)
                            .accessibilityIdentifier("support.editor.discard")
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .animation(
            Motion.resolve(Motion.smooth, reduceMotion: reduceMotion, fallback: nil),
            value: intent.attachments.map(\.id)
        )
    }

    private var visibleStatusKey: String? {
        if let phase = item?.phase {
            switch phase {
            case .checking: return "support.checking"
            case .retryable: return "support.retryable"
            case .recorded: return "support.recorded"
            case .unsent: return busy ? "support.busy" : nil
            }
        }
        return busy ? "support.busy" : nil
    }

    private func revealValidation(in scroll: ScrollViewProxy) {
        guard errorKey == "support.invalid" else { return }
        // Scroll after the viewport has adopted the new keyboard or VoiceOver layout.
        Task { @MainActor in
            await Task.yield()
            if errorKey == "support.invalid" { scroll.scrollTo(FieldAnchor.validation, anchor: .center) }
        }
    }

    private func errorMessage(_ key: String) -> some View {
        Text(s(key)).fixedSize(horizontal: false, vertical: true)
            .foregroundStyle(palette.dangerTextColor).accessibilityIdentifier("support.editor.error")
    }

    @MainActor private func restore() async {
        busy = true; defer { busy = false }
        restoreFailed = false; errorKey = nil; fileErrorKey = nil
        do {
            if let old = try await services.outbox.draft(target) {
                item = old; intent = old.intent
                if old.phase == .checking {
                    item = try await services.outbox.recover(target)
                }
            } else {
                let initial = SupportIntent(category: source?.kind ?? .other, text: "", source: source, relatedTicketID: related)
                let saved = try await services.outbox.edit(target, intent: initial)
                item = saved; intent = saved.intent
            }
            ready = true
        } catch { ready = item != nil; restoreFailed = item == nil; errorKey = "support.failed" }
    }

    @MainActor private func edit(_ next: SupportIntent) {
        guard editable else { return }
        intent = next; errorKey = nil
        let pending = saveTask
        saveTask = Task { @MainActor in
            await pending?.value
            do { item = try await services.outbox.edit(target, intent: next) }
            catch { errorKey = "support.failed" }
        }
    }

    @MainActor private func persist(_ value: SupportIntent) async throws {
        item = try await services.outbox.edit(target, intent: value)
        intent = value
    }

    @MainActor private func send() async {
        guard !busy else { return }
        if item?.phase == .unsent {
            do { try intent.validate() } catch {
                switch error as? SupportFailure {
                case .missingSource?:
                    errorKey = "support.sourceRequired"
                case .filesNotReady?:
                    errorKey = "support.notReady"
                default:
                    focus = true
                    errorKey = "support.invalid"
                }
                return
            }
        }
        focus = false; busy = true; defer { busy = false }
        errorKey = nil
        do {
            await saveTask?.value
            if item?.phase == .unsent { try await persist(intent) }
            let sent = try await services.outbox.send(target, online: session?.connectivityState == .online)
            item = sent
            if let ack = sent.confirmation {
                AccessibilityNotification.Announcement(s("support.recorded")).post()
                localFiles.removeAll()
                onRecorded(ack)
                if !target.isTicket {
                    try? await services.outbox.clearRecorded(target)
                    let initial = SupportIntent(category: .other, text: "", source: nil, relatedTicketID: nil)
                    if let fresh = try? await services.outbox.edit(target, intent: initial) {
                        item = fresh
                        intent = fresh.intent
                    }
                }
            }
        } catch {
            item = (try? await services.outbox.draft(target)) ?? item
            switch error as? SupportFailure {
            case .offline?: errorKey = "support.offline"
            case .rejected?: errorKey = "support.notRecorded"
            case .channelClosed?: errorKey = "support.closed"
            case .filesNotReady?: errorKey = "support.notReady"
            default: errorKey = "support.failed"
            }
        }
    }

    @MainActor private func discard() async {
        guard editable, let key = item?.key else { return }
        busy = true; defer { busy = false }
        await saveTask?.value
        do {
            try await services.outbox.discardUnsent(target, key: key)
            localFiles.removeAll()
            item = nil; ready = false; errorKey = nil; fileErrorKey = nil
            await restore()
        } catch { errorKey = "support.failed" }
    }

    @MainActor private func newDraft() async {
        guard !busy else { return }
        do {
            try await services.outbox.clearRecorded(target)
            localFiles.removeAll()
            errorKey = nil; fileErrorKey = nil
            await restore()
        } catch { errorKey = "support.failed" }
    }

    @MainActor private func add(_ urls: [URL]) async {
        guard editable, !urls.isEmpty else { return }
        guard urls.count <= SupportMedia.maximumFiles - intent.attachments.count else {
            fileErrorKey = "support.invalidFile"
            return
        }
        busy = true; defer { busy = false }
        await saveTask?.value
        guard let key = item?.key else { return }
        fileErrorKey = nil
        for url in urls {
            let fileName = url.lastPathComponent
            let selection: SupportSelection
            do {
                selection = try await Task.detached { try SupportSelection.read(url) }.value
            } catch {
                fileErrorKey = SupportFormatting.fileErrorKey(for: error)
                continue
            }
            let fileKey = UUID().uuidString.lowercased()
            var next = intent
            next.attachments.append(.init(id: fileKey, suffix: selection.media.rawValue, fileID: nil, state: "UNKNOWN", name: fileName))
            localFiles[fileKey] = selection
            do {
                try await persist(next)
            } catch {
                localFiles.removeValue(forKey: fileKey)
                fileErrorKey = "support.uploadFailed"
                continue
            }
            do {
                guard try await services.gateway.intakeAllowed() else { throw SupportFailure.channelClosed }
                let uploaded = try await services.gateway.upload(selection, key: key, fileKey: fileKey, name: fileName)
                if uploaded.state != "UNKNOWN" {
                    localFiles.removeValue(forKey: fileKey)
                }
                var updated = intent
                if let idx = updated.attachments.firstIndex(where: { $0.id == fileKey }) {
                    updated.attachments[idx] = uploaded
                    try await persist(updated)
                }
                pollTrigger += 1
            } catch {
                let errKey = SupportFormatting.fileErrorKey(for: error)
                fileErrorKey = errKey
                if errKey == "support.invalidFile" {
                    localFiles.removeValue(forKey: fileKey)
                    try? await services.gateway.remove(key: key, fileKey: fileKey)
                    try? await forget(fileKey)
                }
            }
        }
    }

    @MainActor private func remove(_ file: SupportAttachment) async {
        guard editable, let key = item?.key else { return }
        busy = true; defer { busy = false }; await saveTask?.value
        do {
            try await services.gateway.remove(key: key, fileKey: file.id)
            localFiles.removeValue(forKey: file.id)
            try await forget(file.id)
            fileErrorKey = nil
        } catch { fileErrorKey = "support.failed" }
    }

    @MainActor private func forget(_ fileKey: String) async throws {
        var next = intent; next.attachments.removeAll { $0.id == fileKey }; try await persist(next)
    }

    @MainActor private func refreshOrRetry(_ file: SupportAttachment) async {
        guard editable, let key = item?.key else { return }
        busy = true; defer { busy = false }; await saveTask?.value
        fileErrorKey = nil
        do {
            let latest: SupportAttachment
            if let remote = try await services.gateway.status(file, key: key) {
                latest = remote
            } else if let cached = localFiles[file.id] {
                guard try await services.gateway.intakeAllowed() else { throw SupportFailure.channelClosed }
                latest = try await services.gateway.upload(cached, key: key, fileKey: file.id, name: file.name)
            } else {
                fileErrorKey = "support.fileUnavailable"
                return
            }
            if latest.state != "UNKNOWN" {
                localFiles.removeValue(forKey: file.id)
            }
            var next = intent
            guard let i = next.attachments.firstIndex(where: { $0.id == file.id }) else { return }
            next.attachments[i] = latest
            try await persist(next)
            pollTrigger += 1
        } catch {
            let errKey = SupportFormatting.fileErrorKey(for: error)
            fileErrorKey = errKey
            if errKey == "support.invalidFile" {
                localFiles.removeValue(forKey: file.id)
                try? await forget(file.id)
            }
        }
    }

    @MainActor private func pollPendingAttachments() async {
        guard ready, item?.phase == .unsent, let key = item?.key else { return }
        let initialPending = intent.attachments.filter { $0.state == "PENDING" }
        guard !initialPending.isEmpty else { return }

        let poller = SupportUploadPoller(
            messageKey: key,
            realtimeHub: session?.realtimeHub ?? RealtimeHubRegistry.shared.defaultHub
        )
        await poller.run(
            initialPending: initialPending,
            isStillActive: {
                !Task.isCancelled && self.item?.key == key && self.item?.phase == .unsent
            },
            checkStatus: { file in
                try await self.services.gateway.status(file, key: key)
            },
            onUpdate: { remote in
                if let updatedDraft = try await self.services.outbox.updateAttachment(self.target, key: key, file: remote) {
                    self.item = updatedDraft
                    if let idx = self.intent.attachments.firstIndex(where: { $0.id == remote.id }) {
                        self.intent.attachments[idx] = remote
                    }
                }
            }
        )
    }

    static func shouldFallbackFromAi(
        found: [SupportSource],
        selected: SupportSource?,
        editable: Bool
    ) -> Bool {
        found.isEmpty && selected == nil && editable
    }

    static func resolvedSourceChoices(
        choices: [SupportSource],
        selected: SupportSource?,
        category: SupportCategory
    ) -> [SupportSource] {
        guard let selected, selected.kind == category, !choices.contains(selected) else {
            return choices
        }
        return [selected] + choices
    }
}

extension SupportSource {
    func displayLabel(_ locale: AppLocale) -> String {
        let trimmed = label?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !trimmed.isEmpty { return trimmed }
        return SupportStrings.text("support." + kind.rawValue, locale)
    }
}

@MainActor
final class SupportUploadPoller {
    private let messageKey: String
    private let delaysSeconds: [TimeInterval]
    private let clock: any RealtimeClock
    private let realtimeHub: RealtimeHub?

    init(
        messageKey: String,
        delaysSeconds: [TimeInterval] = SupportFormatting.pendingPollDelaysSeconds,
        clock: any RealtimeClock = SystemRealtimeClock(),
        realtimeHub: RealtimeHub? = nil
    ) {
        self.messageKey = messageKey
        self.delaysSeconds = delaysSeconds
        self.clock = clock
        self.realtimeHub = realtimeHub
    }

    func run(
        initialPending: [SupportAttachment],
        isStillActive: @escaping @MainActor () -> Bool = { true },
        checkStatus: @escaping @MainActor (SupportAttachment) async throws -> SupportAttachment?,
        onUpdate: @escaping @MainActor (SupportAttachment) async throws -> Void
    ) async {
        guard !initialPending.isEmpty else { return }

        var remaining = initialPending
        var isCheckInFlight = false
        var pendingSignalMakeup = false
        var scheduleFinished = false
        var finished = false
        var checkWaiters: [CheckedContinuation<Void, Never>] = []
        var scheduleTask: Task<Void, Never>?

        func notifyCheckFinished() {
            let waiters = checkWaiters
            checkWaiters.removeAll()
            for waiter in waiters {
                waiter.resume()
            }
        }

        func runSerializedCheck(allowMakeupAfterwards: Bool) async {
            if isCheckInFlight {
                if allowMakeupAfterwards {
                    pendingSignalMakeup = true
                }
                await withCheckedContinuation { continuation in
                    if !isCheckInFlight {
                        continuation.resume()
                    } else {
                        checkWaiters.append(continuation)
                    }
                }
                return
            }

            while !finished && !Task.isCancelled && isStillActive() && !remaining.isEmpty {
                isCheckInFlight = true
                let currentBatch = remaining
                var stillPending: [SupportAttachment] = []

                for file in currentBatch {
                    guard !Task.isCancelled, isStillActive() else {
                        isCheckInFlight = false
                        finished = true
                        notifyCheckFinished()
                        return
                    }
                    do {
                        if let remote = try await checkStatus(file) {
                            try await onUpdate(remote)
                            if remote.state == "PENDING" {
                                stillPending.append(remote)
                            }
                        } else {
                            // 404 keeps the file queued for the next scheduled check.
                            stillPending.append(file)
                        }
                    } catch is CancellationError {
                        isCheckInFlight = false
                        finished = true
                        notifyCheckFinished()
                        return
                    } catch {
                        stillPending.append(file)
                    }
                }

                remaining = stillPending
                isCheckInFlight = false
                notifyCheckFinished()

                if remaining.isEmpty {
                    finished = true
                    scheduleTask?.cancel()
                    return
                }

                if pendingSignalMakeup {
                    pendingSignalMakeup = false
                    continue
                }
                break
            }
        }

        var realtimeTask: Task<Void, Never>?
        if let realtimeHub {
            let key = messageKey
            realtimeTask = Task { @MainActor in
                let stream = await realtimeHub.subscribe(topic: .supportUpload, key: key)
                for await reasons in stream {
                    guard !Task.isCancelled, !finished, isStillActive(), !remaining.isEmpty else {
                        return
                    }
                    guard reasons.contains(.signal) || reasons.contains(.resync) else {
                        continue
                    }
                    if isCheckInFlight {
                        pendingSignalMakeup = true
                    } else if !scheduleFinished {
                        await runSerializedCheck(allowMakeupAfterwards: false)
                    }
                }
            }
        }
        defer {
            finished = true
            scheduleTask?.cancel()
            realtimeTask?.cancel()
        }

        let task = Task { @MainActor in
            for seconds in delaysSeconds {
                let duration = Duration.milliseconds(Int64((seconds * 1000.0).rounded()))
                do {
                    try await clock.sleep(for: duration)
                } catch {
                    return
                }
                guard !Task.isCancelled, !finished, isStillActive(), !remaining.isEmpty else {
                    return
                }
                await runSerializedCheck(allowMakeupAfterwards: false)
                if remaining.isEmpty || finished {
                    return
                }
            }
            scheduleFinished = true
            if pendingSignalMakeup && !remaining.isEmpty && !Task.isCancelled && isStillActive() {
                pendingSignalMakeup = false
                await runSerializedCheck(allowMakeupAfterwards: false)
            }
        }
        scheduleTask = task
        await task.value
    }
}
