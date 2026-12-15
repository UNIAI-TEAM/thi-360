import Foundation
import OpenAPIRuntime

struct SupportTicketCategory: Codable, Hashable, Sendable {
    let rawValue: String

    var known: SupportCategory? {
        SupportCategory(rawValue: rawValue)
    }

    init(rawValue: String) {
        self.rawValue = rawValue
    }

    init(_ category: SupportCategory) {
        self.rawValue = category.rawValue
    }

    init(from decoder: Decoder) throws {
        self.rawValue = try decoder.singleValueContainer().decode(String.self)
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        try container.encode(rawValue)
    }
}

struct SupportTicket: Codable, Identifiable, Sendable {
    let ticketId: UUID
    var id: UUID { ticketId }
    let category: SupportTicketCategory
    let state: String
    let receivedAt: Date
    let code: String?
    let shortTitle: String?
    let latestVisibleAt: Date?
    let publicDeadlineAt: Date?
    let relatedTicketId: UUID?
    let source: SupportSource?

    var displayCode: String? {
        SupportFormatting.normalizedTicketCode(code)
    }

    private enum CodingKeys: String, CodingKey {
        case ticketId, category, state, receivedAt, code, shortTitle, latestVisibleAt, publicDeadlineAt, relatedTicketId, source
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        ticketId = try c.decode(UUID.self, forKey: .ticketId)
        category = try c.decode(SupportTicketCategory.self, forKey: .category)
        state = try c.decode(String.self, forKey: .state)
        receivedAt = try c.decode(Date.self, forKey: .receivedAt)
        code = try c.decodeIfPresent(String.self, forKey: .code)
        shortTitle = try c.decodeIfPresent(String.self, forKey: .shortTitle)
        latestVisibleAt = try c.decodeIfPresent(Date.self, forKey: .latestVisibleAt)
        publicDeadlineAt = try c.decodeIfPresent(Date.self, forKey: .publicDeadlineAt)
        relatedTicketId = try c.decodeIfPresent(UUID.self, forKey: .relatedTicketId)
        source = try? c.decodeIfPresent(SupportSource.self, forKey: .source)
    }
}

struct SupportReceipt: Codable, Identifiable, Sendable {
    let requestKey: String
    let result: String
    let ticketId: UUID?
    let receivedAt: Date?
    let code: String?

    var id: String { requestKey }

    var displayCode: String? {
        SupportFormatting.normalizedTicketCode(code)
    }
}

struct SupportMessage: Codable, Identifiable, Sendable {
    let messageId: UUID
    var id: UUID { messageId }
    let author: String
    let text: String
    let receivedAt: Date
    let files: [SupportFile]
}

struct SupportFile: Codable, Identifiable, Sendable {
    let id: UUID
    let name: String
}

struct SupportPage<Row: Decodable & Sendable>: Decodable, Sendable {
    let items: [Row]
    let nextCursor: String?
}

struct SupportGateway: SupportSubmissionService {
    let client: Client

    func intakeAllowed() async throws -> Bool {
        guard case let .ok(r) = try await client.getMySupportIntakeState() else { throw SupportFailure.channelClosed }
        return try r.body.json.intakeAllowed
    }

    func tickets(cursor: String? = nil) async throws -> SupportPage<SupportTicket> {
        guard case let .ok(r) = try await client.listMySupportTickets(query: .init(cursor: cursor)) else { throw SupportFailure.service }
        return try await MobileAPIClient.decodeJSONBody(SupportPage<SupportTicket>.self, from: r.body.any)
    }

    func receipts(cursor: String? = nil) async throws -> SupportPage<SupportReceipt> {
        guard case let .ok(r) = try await client.listMySupportReceipts(query: .init(cursor: cursor)) else { throw SupportFailure.service }
        return try await MobileAPIClient.decodeJSONBody(SupportPage<SupportReceipt>.self, from: r.body.any)
    }

    func ticket(_ id: UUID) async throws -> SupportTicket {
        guard case let .ok(r) = try await client.getMySupportTicket(path: .init(id: id.uuidString)) else { throw SupportFailure.service }
        let row = try await MobileAPIClient.decodeJSONBody(SupportTicket.self, from: r.body.any)
        guard row.ticketId == id else { throw SupportFailure.inconsistentReceipt }
        return row
    }

    func messages(_ id: UUID, cursor: String? = nil) async throws -> SupportPage<SupportMessage> {
        guard case let .ok(r) = try await client.listMySupportMessages(path: .init(id: id.uuidString), query: .init(cursor: cursor)) else { throw SupportFailure.service }
        return try await MobileAPIClient.decodeJSONBody(SupportPage<SupportMessage>.self, from: r.body.any)
    }

    private func queryEnum<T: RawRepresentable>(_ value: String) throws -> T where T.RawValue == String {
        guard let result = T(rawValue: value) else { throw SupportFailure.service }
        return result
    }

    func sources(_ kind: SupportCategory) async throws -> [SupportSource] {
        guard case let .ok(r) = try await client.listMySupportSources(query: .init(kind: queryEnum(kind.rawValue))) else { throw SupportFailure.service }
        let rows = try await MobileAPIClient.decodeJSONBody([SupportSource].self, from: r.body.any)
        guard rows.allSatisfy({ $0.kind == kind }) else { throw SupportFailure.service }
        return rows
    }

    private struct TicketInput: Encodable {
        let category: SupportCategory, description: String, fileIds: [UUID], relatedTicketId: UUID?, requestKey: String, source: SupportSource?
    }
    private struct MessageInput: Encodable { let fileIds: [UUID], messageKey: String, text: String }
    private struct TicketAck: Decodable { let requestKey: String, result: String, ticketId: UUID?, code: String? }
    private struct MessageAck: Decodable { let fileIds: [UUID], messageId: UUID?, messageKey: String, result: String, ticketId: UUID }

    private func input<T: Decodable>(_ value: some Encodable, as: T.Type) throws -> T {
        try JSONDecoder().decode(T.self, from: JSONEncoder().encode(value))
    }

    func post(_ draft: SupportDraft) async throws -> SupportConfirmation {
        let body: HTTPBody
        switch draft.target {
        case .ticket, .contextualTicket:
            let value = TicketInput(category: draft.intent.category, description: draft.intent.text, fileIds: draft.intent.fileIDs,
                                    relatedTicketId: draft.intent.relatedTicketID, requestKey: draft.key, source: draft.intent.source)
            let req = try input(value, as: Components.Schemas.CreateTicket.self)
            switch try await client.createSupportTicket(body: .json(req)) {
            case let .ok(r): body = try r.body.any
            case .badRequest, .forbidden, .notFound, .conflict, .preconditionFailed, .contentTooLarge, .unprocessableContent:
                throw SupportFailure.rejected
            case let .undocumented(status, _) where Self.refuses(status): throw SupportFailure.rejected
            default: throw SupportFailure.service
            }
        case let .message(id):
            let req = try input(MessageInput(fileIds: draft.intent.fileIDs, messageKey: draft.key, text: draft.intent.text), as: Components.Schemas.AddMessage.self)
            switch try await client.addMySupportMessage(path: .init(id: id.uuidString), body: .json(req)) {
            case let .ok(r): body = try r.body.any
            case .badRequest, .forbidden, .notFound, .conflict, .preconditionFailed, .contentTooLarge, .unprocessableContent:
                throw SupportFailure.rejected
            case let .undocumented(status, _) where Self.refuses(status): throw SupportFailure.rejected
            default: throw SupportFailure.service
            }
        }
        guard let ack = try await parse(body, for: draft) else { throw SupportFailure.inconsistentReceipt }
        return ack
    }

    /// A definite refusal of the payload. Auth (401), timeout (408) and rate limiting (429) stay retryable.
    static func refuses(_ status: Int) -> Bool {
        (400..<500).contains(status) && ![401, 408, 429].contains(status)
    }

    func receipt(for draft: SupportDraft) async throws -> SupportConfirmation? {
        let body: HTTPBody
        switch draft.target {
        case .ticket, .contextualTicket:
            guard case let .ok(r) = try await client.getMySupportReceipt(path: .init(requestKey: draft.key)) else { throw SupportFailure.service }
            body = try r.body.any
        case let .message(id):
            guard case let .ok(r) = try await client.getMySupportMessageReceipt(path: .init(id: id.uuidString, messageKey: draft.key)) else { throw SupportFailure.service }
            body = try r.body.any
        }
        return try await parse(body, for: draft)
    }

    private func parse(_ body: HTTPBody, for draft: SupportDraft) async throws -> SupportConfirmation? {
        switch draft.target {
        case .ticket, .contextualTicket:
            let r = try await MobileAPIClient.decodeJSONBody(TicketAck.self, from: body)
            guard r.requestKey == draft.key else { throw SupportFailure.inconsistentReceipt }
            if r.result == "NOT_RECORDED", r.ticketId == nil { return nil }
            guard r.result == "RECORDED", let id = r.ticketId else { throw SupportFailure.inconsistentReceipt }
            return .init(key: r.requestKey, ticketID: id, messageID: nil, fileIDs: [], code: r.code)
        case let .message(id):
            let r = try await MobileAPIClient.decodeJSONBody(MessageAck.self, from: body)
            guard r.ticketId == id, r.messageKey == draft.key else { throw SupportFailure.inconsistentReceipt }
            if r.result == "NOT_RECORDED", r.messageId == nil, r.fileIds.isEmpty { return nil }
            guard r.result == "RECORDED", let msg = r.messageId else { throw SupportFailure.inconsistentReceipt }
            return .init(key: r.messageKey, ticketID: id, messageID: msg, fileIDs: r.fileIds)
        }
    }

    func upload(_ selected: SupportSelection, key: String, fileKey: String, name: String? = nil) async throws -> SupportAttachment {
        let body: Operations.putMySupportUpload.Input.Body
        switch selected.media {
        case .pdf: body = .pdf(HTTPBody(selected.data))
        case .png: body = .png(HTTPBody(selected.data))
        case .jpeg: body = .jpeg(HTTPBody(selected.data))
        }
        switch try await client.putMySupportUpload(path: .init(messageKey: key, fileKey: fileKey), body: body) {
        case let .ok(r):
            let status = try r.body.json
            let mappedState = status.state == .UNKNOWN_DEFAULT ? "UNKNOWN" : status.state.rawValue
            return .init(id: fileKey, suffix: selected.media.rawValue, fileID: try fileID(status.fileId), state: mappedState, name: name)
        case .contentTooLarge, .unsupportedMediaType:
            throw SupportFailure.invalidFile
        case .forbidden:
            throw SupportFailure.channelClosed
        default:
            throw SupportFailure.uploadFailed
        }
    }

    private func fileID(_ raw: String) throws -> UUID {
        guard let id = UUID(uuidString: raw) else { throw SupportFailure.service }
        return id
    }

    /// Returns `nil` when the server has no record of this upload (404), allowing a client-side re-upload.
    func status(_ attachment: SupportAttachment, key: String) async throws -> SupportAttachment? {
        switch try await client.getMySupportUpload(path: .init(messageKey: key, fileKey: attachment.id)) {
        case let .ok(r):
            let remote = try await MobileAPIClient.decodeJSONBody(Components.Schemas.SupportUploadStatus.self, from: r.body.any)
            let mappedState = remote.state == .UNKNOWN_DEFAULT ? "UNKNOWN" : remote.state.rawValue
            return .init(id: attachment.id, suffix: attachment.suffix, fileID: try fileID(remote.fileId), state: mappedState, name: attachment.name)
        case .notFound:
            return nil
        case .forbidden:
            throw SupportFailure.channelClosed
        default:
            throw SupportFailure.uploadFailed
        }
    }

    func remove(key: String, fileKey: String) async throws {
        switch try await client.removeMySupportUpload(path: .init(messageKey: key, fileKey: fileKey)) {
        case .noContent, .notFound: return
        default: throw SupportFailure.service
        }
    }

    func content(_ id: UUID) async throws -> SupportSelection {
        guard case .ok = try await client.headMySupportFile(path: .init(id: id.uuidString)),
              case let .ok(r) = try await client.getMySupportFile(path: .init(id: id.uuidString)) else { throw SupportFailure.service }
        let media: SupportMedia, body: HTTPBody
        switch r.body {
        case let .pdf(b): media = .pdf; body = b
        case let .jpeg(b): media = .jpeg; body = b
        case let .png(b): media = .png; body = b
        }
        let data = try await Data(collecting: body, upTo: SupportMedia.maxBytes)
        return try .init(media: SupportMedia.inspect(bytes: data, extension: media.rawValue), data: data)
    }
}

struct AccountSupportStorage: SupportDraftStorage {
    let store: AccountScopedStore
    private static let ns = "support.outbox.v1"

    init(store: AccountScopedStore) { self.store = store }

    func load(_ target: SupportTarget) async throws -> SupportDraft? {
        guard let data = await store.read(namespace: Self.ns, key: target.storageKey) else { return nil }
        return try JSONDecoder().decode(SupportDraft.self, from: data)
    }
    func save(_ draft: SupportDraft) async throws {
        try await store.write(JSONEncoder().encode(draft), namespace: Self.ns, key: draft.target.storageKey)
    }
    func erase(_ target: SupportTarget) async throws {
        try await store.delete(namespace: Self.ns, key: target.storageKey)
    }
}
