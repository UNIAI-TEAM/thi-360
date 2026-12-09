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
    @State private var item: SupportDraft?
    @State private var intent = SupportIntent(category: .other, text: "", source: nil, relatedTicketID: nil)
    @State private var busy = false
    @State private var ready = false
    @State private var restoreFailed = false
    @State private var showPicker = false
    @State private var confirmDiscard = false
    @State private var aiUnavailable = false
    @State private var errorKey: String?
    @State private var saveTask: Task<Void,Never>?
    @State private var choices: [SupportSource] = []
    @FocusState private var focus: Bool

    private enum FieldAnchor { case validation }
    private var editable: Bool { ready && !busy && item?.phase == .unsent }
    private func s(_ k: String) -> String { SupportStrings.text(k,locale) }
    var body: some View {
        Group {
            if target.isTicket {
                ScrollViewReader { scroll in
                    ScrollView { fields.padding().frame(maxWidth:620,alignment:.leading).frame(maxWidth:.infinity) }
                        .scrollDismissesKeyboard(.interactively)
                        .onChange(of: errorKey) { revealValidation(in: scroll) }
                        .onChange(of: voiceOverEnabled) { revealValidation(in: scroll) }
                        .onGeometryChange(for: CGSize.self) { $0.size } action: { _ in
                            revealValidation(in: scroll)
                        }
                }
            } else { fields }
        }
        .task(id:target) { await restore() }
        .task(id:intent.category) {
            let kind=intent.category
            choices=[]
            guard kind != .other else { return }
            do {
                let found = try await services.gateway.sources(kind)
                guard !Task.isCancelled, kind == intent.category else { return }
                choices=found
                if Self.shouldFallbackFromAi(found: found, selected: intent.source, editable: editable), kind == .ai {
                    var other = intent
                    other.category = .other; other.source = nil
                    aiUnavailable = true
                    edit(other)
                }
            } catch { if !Task.isCancelled { choices=[] } }
        }
        .fileImporter(isPresented:$showPicker,allowedContentTypes:[.pdf,.png,.jpeg],allowsMultipleSelection:false) { result in
            switch result {
            case .success(let urls): Task { await add(urls) }
            case .failure(let error) where (error as NSError).code != NSUserCancelledError: errorKey = "support.invalidFile"
            default: break
            }
        }
        .confirmationDialog(s("support.discardPrompt"), isPresented: $confirmDiscard, titleVisibility: .visible) {
            Button(s("support.discard"), role: .destructive) { Task { await discard() } }
            Button(s("support.keep"), role: .cancel) {}
        }
        .onChange(of: errorKey) { _, key in
            guard let key else { return }
            var announcement = AttributedString(s(key))
            if key == "support.invalid" { announcement.accessibilitySpeechAnnouncementPriority = .high }
            AccessibilityNotification.Announcement(announcement).post()
        }
    }
    private var fields: some View {
        VStack(alignment:.leading,spacing:12) {
            if target.isTicket {
                Picker(s("support.category"),selection:Binding(get:{intent.category},set:{ kind in
                    aiUnavailable = false
                    var copy=intent; copy.category=kind; copy.source=nil; edit(copy)
                })) {
                    ForEach(SupportCategory.allCases,id:\.self) { c in Text(s("support."+c.rawValue)).tag(c) }
                }.disabled(!editable)
                if aiUnavailable { Text(s("support.aiUnavailable")) }
                let pickerChoices = Self.resolvedSourceChoices(choices: choices, selected: intent.source, category: intent.category)
                if !pickerChoices.isEmpty {
                    Picker(s("support.source"),selection:Binding(get:{intent.source},set:{ value in
                        var copy=intent; copy.source=value; edit(copy)
                    })) {
                        Text(s("support.noSource")).tag(Optional<SupportSource>.none)
                        ForEach(pickerChoices,id:\.self) { option in Text(verbatim:option.label(locale)).tag(Optional(option)) }
                    }.disabled(!editable)
                }
            }
            Text(s(target.isTicket ? "support.description" : "support.reply")).font(.headline)
            TextEditor(text:Binding(get:{intent.text},set:{ value in
                var copy=intent; copy.text=value; edit(copy)
            }))
            .frame(minHeight:100).focused($focus).disabled(!editable)
            .accessibilityLabel(s(target.isTicket ? "support.description" : "support.reply"))
            .accessibilityIdentifier("support.editor.text")
            if errorKey == "support.invalid" {
                errorMessage("support.invalid").id(FieldAnchor.validation)
            }
            ForEach(intent.attachments) { file in
                VStack(alignment:.leading) {
                    Text(file.suffix.uppercased()+" · "+s("support."+file.state))
                    HStack {
                        if file.state != "READY" { Button(s("support.check")) { Task { await refresh(file) } } }
                        Button(role:.destructive) { Task { await remove(file) } } label: { Text(s("support.remove")).frame(minHeight:44) }.accessibilityIdentifier("support.attachment.remove")
                    }.disabled(!editable).frame(minHeight:44)
                }
            }
            Button { focus=false; showPicker=true } label: { Label(s("support.attach"),systemImage:"paperclip").frame(minHeight:44) }
                .disabled(!editable || intent.attachments.count >= SupportMedia.maximumFiles)
                .accessibilityIdentifier("support.editor.attach")
            if editable && (!intent.text.isEmpty || !intent.attachments.isEmpty) {
                Button(s("support.discard"), role: .destructive) { confirmDiscard = true }
                    .frame(minHeight: 44).accessibilityIdentifier("support.editor.discard")
            }
            if let phase=item?.phase {
                Text(s("support."+phase.rawValue)).accessibilityIdentifier("support.editor.status")
            }
            if let errorKey, errorKey != "support.invalid" { errorMessage(errorKey) }
            if restoreFailed {
                Button(s("support.retry")) { Task { await restore() } }
                    .frame(minHeight:44).disabled(busy).accessibilityIdentifier("support.editor.retry")
            }
            if let ack=item?.confirmation {
                if target.isTicket { Button(s("support.openReceipt")) { onRecorded(ack) }.frame(minHeight:44) }
                Button(s(target.isTicket ? "support.new" : "support.nextMessage")) { Task { await newDraft() } }
                    .frame(minHeight:44).disabled(busy)
            } else {
                Button { Task { await send() } } label: {
                    Text(item?.phase == .checking ? s("support.check") : s("support.send"))
                        .padding(.horizontal, 8).frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
                }
                .disabled(busy || !ready).accessibilityIdentifier("support.editor.send")
            }
        }
        .frame(maxWidth:.infinity,alignment:.leading)
        .animation(
            Motion.resolve(Motion.smooth, reduceMotion: reduceMotion, fallback: nil),
            value: intent.attachments.map(\.id)
        )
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
            .foregroundStyle(.red).accessibilityIdentifier("support.editor.error")
    }
    @MainActor private func restore() async {
        busy=true; defer { busy=false }
        restoreFailed=false; errorKey=nil
        do {
            if let old = try await services.outbox.draft(target) {
                item=old; intent=old.intent
                if old.phase == .checking {
                    item = try await services.outbox.recover(target)
                }
            } else {
                let initial=SupportIntent(category:source?.kind ?? .other,text:"",source:source,relatedTicketID:related)
                let saved=try await services.outbox.edit(target,intent:initial)
                item=saved; intent=saved.intent
            }
            ready=true
        } catch { ready=item != nil; restoreFailed=item == nil; errorKey="support.failed" }
    }
    @MainActor private func edit(_ next: SupportIntent) {
        guard editable else { return }
        intent=next; errorKey=nil
        let pending=saveTask
        saveTask=Task { @MainActor in
            await pending?.value
            do { item=try await services.outbox.edit(target,intent:next) }
            catch { errorKey="support.failed" }
        }
    }
    @MainActor private func persist(_ value: SupportIntent) async throws {
        item=try await services.outbox.edit(target,intent:value)
        intent=value
    }
    @MainActor private func send() async {
        guard !busy else { return }
        if item?.phase == .unsent {
            do { try intent.validate() } catch {
                focus=true; errorKey = error as? SupportFailure == .missingSource ? "support.sourceRequired" : "support.invalid"; return
            }
        }
        focus=false; busy=true; defer { busy=false }
        errorKey=nil
        do {
            await saveTask?.value
            if item?.phase == .unsent { try await persist(intent) }
            let sent=try await services.outbox.send(target,online: session?.connectivityState == .online)
            item=sent
            if let ack=sent.confirmation {
                AccessibilityNotification.Announcement(s("support.recorded")).post()
                onRecorded(ack)
            }
        } catch {
            item = (try? await services.outbox.draft(target)) ?? item
            switch error as? SupportFailure {
            case .offline?: errorKey="support.offline"
            case .rejected?: errorKey="support.notRecorded"
            default: errorKey="support.failed"
            }
        }
    }
    @MainActor private func discard() async {
        guard editable, let key = item?.key else { return }
        busy = true; defer { busy = false }
        await saveTask?.value
        do {
            try await services.outbox.discardUnsent(target, key: key)
            item = nil; ready = false; errorKey = nil
            await restore()
        } catch { errorKey = "support.failed" }
    }
    @MainActor private func newDraft() async {
        guard !busy else { return }
        do { try await services.outbox.clearRecorded(target); errorKey=nil; await restore() }
        catch { errorKey="support.failed" }
    }
    @MainActor private func add(_ urls: [URL]) async {
        guard editable, !urls.isEmpty else { return }
        guard urls.count <= SupportMedia.maximumFiles-intent.attachments.count else { errorKey="support.invalidFile"; return }
        busy=true; defer { busy=false }
        await saveTask?.value
        guard let key=item?.key else { return }
        errorKey=nil
        for url in urls {
            var staged: String?
            do {
                guard try await services.gateway.intakeAllowed() else { throw SupportFailure.channelClosed }
                let selection=try await Task.detached { try SupportSelection.read(url) }.value
                let fileKey=UUID().uuidString.lowercased()
                var next=intent
                next.attachments.append(.init(id:fileKey,suffix:selection.media.rawValue,fileID:nil,state:"PENDING"))
                try await persist(next)
                staged=fileKey
                let uploaded=try await services.gateway.upload(selection,key:key,fileKey:fileKey)
                next.attachments[next.attachments.count-1]=uploaded
                try await persist(next)
            } catch {
                errorKey="support.invalidFile"
                // A file the server never received must not stay PENDING and block Send.
                if let staged {
                    try? await services.gateway.remove(key:key,fileKey:staged)
                    try? await forget(staged)
                }
            }
        }
    }
    @MainActor private func remove(_ file: SupportAttachment) async {
        guard editable, let key=item?.key else { return }
        busy=true; defer { busy=false }; await saveTask?.value
        do {
            try await services.gateway.remove(key:key,fileKey:file.id)
            try await forget(file.id)
            errorKey=nil
        } catch { errorKey="support.failed" }
    }
    @MainActor private func forget(_ fileKey: String) async throws {
        var next=intent; next.attachments.removeAll { $0.id==fileKey }; try await persist(next)
    }
    @MainActor private func refresh(_ file: SupportAttachment) async {
        guard editable, let key=item?.key else { return }
        busy=true; defer { busy=false }; await saveTask?.value
        do {
            let row=try await services.gateway.status(file,key:key)
            var next=intent
            guard let i=next.attachments.firstIndex(where:{$0.id==file.id}) else { return }
            next.attachments[i]=row; try await persist(next); errorKey=nil
        } catch { errorKey="support.fileUnavailable" }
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
    /// The sources endpoint carries only kind and id: show the localized kind with a short reference.
    func label(_ locale: AppLocale) -> String {
        SupportStrings.text("support." + kind.rawValue, locale) + " · " + id.uuidString.prefix(8).lowercased()
    }
}
