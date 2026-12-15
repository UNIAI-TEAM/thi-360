import Foundation

enum SupportCategory: String, Codable, CaseIterable, Sendable {
    case order = "ORDER", attempt = "ATTEMPT", result = "RESULT", ai = "AI", other = "OTHER"
}

enum SupportStatusTone: Equatable, Sendable {
    case success, info, neutral, danger
}

enum SupportFormatting {
    static let pendingPollDelaysSeconds: [Double] = [1.5, 3.0, 5.0, 8.0]

    /// Returns a trimmed short ticket code (e.g. `HT261210...`), or `nil` when absent. Never falls back to a UUID.
    static func normalizedTicketCode(_ code: String?) -> String? {
        guard let trimmed = code?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else {
            return nil
        }
        return trimmed
    }

    static func attachmentTone(for state: String) -> SupportStatusTone {
        switch state.uppercased() {
        case "READY": return .success
        case "PENDING": return .info
        case "REJECTED", "QUARANTINED", "REVOKED": return .danger
        case "UNKNOWN": return .neutral
        default: return .neutral
        }
    }

    static func attachmentStateKey(for state: String) -> String {
        switch state.uppercased() {
        case "READY": return "support.READY"
        case "PENDING": return "support.PENDING"
        case "REJECTED": return "support.REJECTED"
        case "QUARANTINED": return "support.QUARANTINED"
        case "REVOKED": return "support.REVOKED"
        default: return "support.UNKNOWN"
        }
    }

    static func ticketStateTone(for state: String) -> SupportStatusTone {
        switch state.uppercased() {
        case "NEW": return .neutral
        case "IN_PROGRESS": return .info
        case "RESOLVED": return .success
        default: return .neutral
        }
    }

    static func ticketStateLabel(for state: String, locale: AppLocale) -> String {
        switch state.uppercased() {
        case "NEW", "IN_PROGRESS", "RESOLVED":
            return SupportStrings.text("support." + state.uppercased(), locale)
        default:
            return UnknownDataStrings.updateToView(locale: locale)
        }
    }

    static func categoryLabel(for rawCategory: String, locale: AppLocale) -> String {
        if let known = SupportCategory(rawValue: rawCategory.uppercased()) {
            return SupportStrings.text("support." + known.rawValue, locale)
        }
        return UnknownDataStrings.updateToView(locale: locale)
    }

    static func authorLabel(for author: String, locale: AppLocale) -> String {
        switch author.uppercased() {
        case "STUDENT", "STAFF", "SYSTEM":
            return SupportStrings.text("support." + author.uppercased(), locale)
        default:
            return UnknownDataStrings.updateToView(locale: locale)
        }
    }

    static func isReplyAllowed(ticketState: String) -> Bool {
        let normalized = ticketState.uppercased()
        return normalized == "NEW" || normalized == "IN_PROGRESS"
    }

    static func fileErrorKey(for error: Error) -> String {
        switch error as? SupportFailure {
        case .invalidFile?, .invalidIntent?:
            return "support.invalidFile"
        case .channelClosed?:
            return "support.closed"
        default:
            return "support.uploadFailed"
        }
    }
}

struct SupportSource: Codable, Hashable, Sendable {
    let kind: SupportCategory
    let id: UUID
    let label: String?

    init(kind: SupportCategory, id: UUID, label: String? = nil) {
        self.kind = kind
        self.id = id
        self.label = label
    }

    static func == (lhs: SupportSource, rhs: SupportSource) -> Bool {
        lhs.kind == rhs.kind && lhs.id == rhs.id
    }

    func hash(into hasher: inout Hasher) {
        hasher.combine(kind)
        hasher.combine(id)
    }
}

enum SupportTarget: Codable, Hashable, Sendable {
    case ticket
    case message(UUID)
    case contextualTicket(SupportSource?, UUID?)

    static func newTicket(source: SupportSource?, related: UUID?) -> Self {
        source == nil && related == nil ? .ticket : .contextualTicket(source, related)
    }

    var isTicket: Bool {
        if case .message = self { return false }
        return true
    }

    var storageKey: String {
        switch self {
        case .ticket: return "new-ticket"
        case let .contextualTicket(source, related):
            return ["new-ticket", source?.kind.rawValue ?? "", source?.id.uuidString.lowercased() ?? "",
                    related?.uuidString.lowercased() ?? ""].joined(separator: ".")
        case let .message(id): return "message-" + id.uuidString.lowercased()
        }
    }
}

struct SupportAttachment: Codable, Equatable, Identifiable, Sendable {
    let id: String
    let suffix: String
    var fileID: UUID?
    var state: String
    var name: String? = nil

    var displayName: String {
        let trimmed = name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return trimmed.isEmpty ? suffix.uppercased() : trimmed
    }

    var isPDF: Bool {
        suffix.lowercased() == "pdf" || displayName.lowercased().hasSuffix(".pdf")
    }
}

struct SupportIntent: Codable, Equatable, Sendable {
    var category: SupportCategory
    var text: String
    var source: SupportSource?
    var relatedTicketID: UUID?
    var attachments: [SupportAttachment] = []
    var fileIDs: [UUID] { attachments.compactMap(\.fileID) }

    func validate() throws {
        guard category != .ai || source != nil else { throw SupportFailure.missingSource }
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, text.utf16.count <= 8_000,
              attachments.count <= SupportMedia.maximumFiles,
              source == nil || source?.kind == category else { throw SupportFailure.invalidIntent }
        guard attachments.allSatisfy({ $0.state == "READY" }),
              fileIDs.count == attachments.count, Set(fileIDs).count == fileIDs.count else {
            throw SupportFailure.filesNotReady
        }
    }
}

struct SupportConfirmation: Codable, Equatable, Sendable {
    let key: String
    let ticketID: UUID
    let messageID: UUID?
    let fileIDs: [UUID]
    let code: String?

    init(key: String, ticketID: UUID, messageID: UUID?, fileIDs: [UUID], code: String? = nil) {
        self.key = key
        self.ticketID = ticketID
        self.messageID = messageID
        self.fileIDs = fileIDs
        self.code = code
    }
}

enum SupportPhase: String, Codable, Sendable {
    case unsent, checking, retryable, recorded
}

struct SupportDraft: Codable, Equatable, Sendable {
    let owner: String
    let target: SupportTarget
    let key: String
    var intent: SupportIntent
    var phase: SupportPhase
    var confirmation: SupportConfirmation?
}

enum SupportFailure: Error, Equatable {
    case inactiveAccount, channelClosed, invalidIntent, invalidFile, filesNotReady, uploadFailed
    case missingSource, lockedIntent, busy, missingDraft, inconsistentReceipt, service
    /// Not attempted because the device is offline.
    case offline
    /// The server definitely refused this payload (a 4xx answer other than auth or rate limiting).
    case rejected
}

protocol SupportDraftStorage: Sendable {
    func load(_ target: SupportTarget) async throws -> SupportDraft?
    func save(_ draft: SupportDraft) async throws
    func erase(_ target: SupportTarget) async throws
}

protocol SupportSubmissionService: Sendable {
    func intakeAllowed() async throws -> Bool
    func remove(key: String, fileKey: String) async throws
    func post(_ draft: SupportDraft) async throws -> SupportConfirmation
    func receipt(for draft: SupportDraft) async throws -> SupportConfirmation?
}

/// One instance per account session. The gateway and storage both bind to that same account.
actor SupportOutbox {
    let owner: String
    private let storage: any SupportDraftStorage
    private let service: any SupportSubmissionService
    private var busy = Set<SupportTarget>()

    init(owner: String, storage: any SupportDraftStorage, service: any SupportSubmissionService) {
        self.owner = owner
        self.storage = storage
        self.service = service
    }

    func draft(_ target: SupportTarget) async throws -> SupportDraft? {
        guard let saved = try await storage.load(target) else { return nil }
        guard saved.owner == owner, saved.target == target else { throw SupportFailure.inactiveAccount }
        return saved
    }

    /// Keeps the key used for staged uploads. A possibly dispatched intent is immutable.
    func edit(_ target: SupportTarget, intent: SupportIntent) async throws -> SupportDraft {
        guard busy.insert(target).inserted else { throw SupportFailure.busy }
        defer { busy.remove(target) }
        var item = try await draft(target) ?? SupportDraft(owner: owner, target: target,
            key: UUID().uuidString.lowercased(), intent: intent, phase: .unsent)
        guard item.phase == .unsent else { throw SupportFailure.lockedIntent }
        item.intent = intent
        try await storage.save(item)
        return item
    }

    /// Updates a single attachment's status on the latest unsent draft without clobbering concurrent text edits.
    func updateAttachment(_ target: SupportTarget, key: String, file: SupportAttachment) async throws -> SupportDraft? {
        guard busy.insert(target).inserted else { return nil }
        defer { busy.remove(target) }
        guard var item = try await draft(target), item.key == key, item.phase == .unsent else { return nil }
        guard let idx = item.intent.attachments.firstIndex(where: { $0.id == file.id }) else { return item }
        item.intent.attachments[idx] = file
        try await storage.save(item)
        return item
    }

    /// A confirmation displayed for an older draft must never erase its replacement.
    func discardUnsent(_ target: SupportTarget, key: String) async throws {
        guard busy.insert(target).inserted else { throw SupportFailure.busy }
        defer { busy.remove(target) }
        guard let item = try await draft(target), item.key == key, item.phase == .unsent else {
            throw SupportFailure.lockedIntent
        }
        for file in item.intent.attachments {
            try await service.remove(key: item.key, fileKey: file.id)
        }
        try await storage.erase(target)
    }

    func clearRecorded(_ target: SupportTarget) async throws {
        guard busy.insert(target).inserted else { throw SupportFailure.busy }
        defer { busy.remove(target) }
        guard try await draft(target)?.phase == .recorded else { throw SupportFailure.lockedIntent }
        try await storage.erase(target)
    }

    func send(_ target: SupportTarget, online: Bool) async throws -> SupportDraft {
        guard busy.insert(target).inserted else { throw SupportFailure.busy }
        defer { busy.remove(target) }
        guard var item = try await draft(target) else { throw SupportFailure.missingDraft }
        if item.phase == .recorded { return item }
        guard online else { throw SupportFailure.offline }
        // A possibly dispatched intent is frozen: it is checked or resent as it was, even if the rules changed since.
        if item.phase == .unsent { try item.intent.validate() }
        guard try await service.intakeAllowed() else { throw SupportFailure.channelClosed }
        if item.phase == .checking { return try await reconcile(&item) }
        if item.phase == .retryable, let late = try await service.receipt(for: item) {
            try confirm(late, in: &item)
            try await storage.save(item)
            return item
        }

        // Persist the exact intent before the request. A process death after this write is ambiguous.
        item.phase = .checking
        try await storage.save(item)
        let ack: SupportConfirmation
        do { ack = try await service.post(item) } catch SupportFailure.rejected {
            // A refused payload never becomes ambiguous. Once the receipt confirms nothing was recorded,
            // the learner can edit, remove files or discard instead of resending the same refused intent.
            if let late = try await service.receipt(for: item) {
                try confirm(late, in: &item)
                try await storage.save(item)
                return item
            }
            item.phase = .unsent
            try await storage.save(item)
            throw SupportFailure.rejected
        }
        try confirm(ack, in: &item)
        try await storage.save(item)
        return item
    }

    /// Relaunch and foreground checks are read-only; only an explicit Send may retry a missing receipt.
    func recover(_ target: SupportTarget) async throws -> SupportDraft? {
        guard busy.insert(target).inserted else { throw SupportFailure.busy }
        defer { busy.remove(target) }
        guard var item = try await draft(target) else { return nil }
        guard item.phase == .checking else { return item }
        return try await reconcile(&item)
    }

    private func reconcile(_ item: inout SupportDraft) async throws -> SupportDraft {
        if let ack = try await service.receipt(for: item) { try confirm(ack, in: &item) }
        else { item.phase = .retryable }
        try await storage.save(item)
        return item
    }

    private func confirm(_ ack: SupportConfirmation, in item: inout SupportDraft) throws {
        guard ack.key == item.key else { throw SupportFailure.inconsistentReceipt }
        switch item.target {
        case .ticket, .contextualTicket:
            guard ack.messageID == nil else { throw SupportFailure.inconsistentReceipt }
        case let .message(ticket):
            guard ack.ticketID == ticket, ack.messageID != nil, ack.fileIDs.count == item.intent.fileIDs.count,
                  Set(ack.fileIDs) == Set(item.intent.fileIDs) else { throw SupportFailure.inconsistentReceipt }
        }
        item.confirmation = ack
        item.phase = .recorded
    }
}
