import Foundation
import XCTest
@testable import Thi360

final class SupportReceiptTests: XCTestCase {
    private actor MemoryStore: SupportDraftStorage {
        var rows: [SupportTarget: Data] = [:]
        func load(_ t: SupportTarget) throws -> SupportDraft? {
            try rows[t].map { try JSONDecoder().decode(SupportDraft.self, from: $0) }
        }
        func save(_ d: SupportDraft) throws { rows[d.target] = try JSONEncoder().encode(d) }
        func erase(_ t: SupportTarget) { rows[t] = nil }
    }

    private actor Rail: SupportSubmissionService {
        enum Loss { case none, beforeCommit, afterCommit, refused }
        var loss: Loss
        var allowed: Bool
        var posts = [SupportDraft]()
        var receipts: [String: SupportConfirmation] = [:]
        var queries = 0
        init(_ loss: Loss = .none, allowed: Bool = true) { self.loss = loss; self.allowed = allowed }
        var removed: [String] = []
        func remove(key: String, fileKey: String) { removed.append(key + "/" + fileKey) }
        func intakeAllowed() -> Bool { allowed }
        func post(_ d: SupportDraft) throws -> SupportConfirmation {
            posts.append(d)
            let current = loss
            loss = .none
            if current == .beforeCommit { throw URLError(.networkConnectionLost) }
            if current == .refused { throw SupportFailure.rejected }
            let ack: SupportConfirmation
            switch d.target {
            case .ticket, .contextualTicket: ack = .init(key: d.key, ticketID: UUID(), messageID: nil, fileIDs: [])
            case let .message(ticket): ack = .init(key: d.key, ticketID: ticket, messageID: UUID(), fileIDs: d.intent.fileIDs)
            }
            receipts[d.key] = ack
            if current == .afterCommit { throw URLError(.timedOut) }
            return ack
        }
        func receipt(for d: SupportDraft) -> SupportConfirmation? { queries += 1; return receipts[d.key] }
        func substitute(_ ack: SupportConfirmation, for key: String) { receipts[key] = ack }
    }

    private let intent = SupportIntent(category: .other, text: "Fixture", source: nil, relatedTicketID: nil)

    func testDiscardRemovesOnlyUnsentDraftAndItsOwnUpload() async throws {
        let rail = Rail(.afterCommit), box = SupportOutbox(owner: "A", storage: MemoryStore(), service: rail)
        var value = intent
        value.attachments = [.init(id: "selected", suffix: "pdf", fileID: UUID(), state: "READY")]
        let first = try await box.edit(.ticket, intent: value)
        try await box.discardUnsent(.ticket, key: first.key)
        let cleared = try await box.draft(.ticket), removed = await rail.removed
        XCTAssertNil(cleared); XCTAssertEqual(removed, [first.key + "/selected"])
        let replacement = try await box.edit(.ticket, intent: intent)
        XCTAssertNotEqual(first.key, replacement.key)
        do { try await box.discardUnsent(.ticket, key: first.key); XCTFail("Stale confirmation erased new draft") }
        catch SupportFailure.lockedIntent {}
        do { _ = try await box.send(.ticket, online: true); XCTFail("Expected response loss") } catch is URLError {}
        do { try await box.discardUnsent(.ticket, key: replacement.key); XCTFail("Dispatched intent erased") }
        catch SupportFailure.lockedIntent {}
        let recovered = try await box.recover(.ticket)
        XCTAssertEqual(recovered?.confirmation?.key, replacement.key)
    }

    func testMessageUpdatesAreSilentForHistoryPaginationAndRepeatedRefresh() {
        var updates = SupportMessageUpdates()
        let ticket = UUID(), first = UUID(), older = UUID(), incoming = UUID(), own = UUID()
        XCTAssertTrue(updates.record(owner: "A", ticket: ticket, ids: [first], firstPage: true).isEmpty)
        XCTAssertTrue(updates.record(owner: "A", ticket: ticket, ids: [older], firstPage: false).isEmpty)
        updates.acknowledge(message: own)
        let refreshed = [incoming, incoming, own, first, older]
        XCTAssertEqual(updates.record(owner: "A", ticket: ticket, ids: refreshed, firstPage: true), [incoming])
        XCTAssertTrue(updates.record(owner: "A", ticket: ticket, ids: refreshed, firstPage: true).isEmpty)
    }

    func testMessageUpdatesResetAtAnOwnerOrTicketBoundary() {
        var updates = SupportMessageUpdates()
        let old = UUID(), next = UUID(), message = UUID(), another = UUID()
        XCTAssertTrue(updates.record(owner: "A", ticket: old, ids: [], firstPage: true).isEmpty)
        XCTAssertEqual(updates.record(owner: "A", ticket: old, ids: [message], firstPage: true), [message])
        XCTAssertTrue(updates.record(owner: "A", ticket: next, ids: [another], firstPage: true).isEmpty)
        XCTAssertTrue(updates.record(owner: "B", ticket: next, ids: [message], firstPage: true).isEmpty)
        XCTAssertEqual(updates.record(owner: "B", ticket: next, ids: [message, another], firstPage: true), [another])
    }

    func testOfflineAndClosedDoNotDispatch() async throws {
        let store = MemoryStore(), rail = Rail(allowed: false)
        let box = SupportOutbox(owner: "A", storage: store, service: rail)
        let d = try await box.edit(.ticket, intent: intent)
        do { _ = try await box.send(.ticket, online: false); XCTFail("Offline send reported success") }
        catch SupportFailure.offline {}
        do { _ = try await box.send(.ticket, online: true); XCTFail("Closed channel sent") }
        catch SupportFailure.channelClosed {}
        let reloaded = try await box.draft(.ticket), count = await rail.posts.count
        XCTAssertEqual(reloaded, d); XCTAssertEqual(count, 0)
    }

    func testRefusedPayloadReturnsToAnEditableDraft() async throws {
        let rail = Rail(.refused), box = SupportOutbox(owner: "A", storage: MemoryStore(), service: rail)
        var value = intent
        value.attachments = [.init(id: "expired", suffix: "pdf", fileID: UUID(), state: "READY")]
        let initial = try await box.edit(.ticket, intent: value)
        do { _ = try await box.send(.ticket, online: true); XCTFail("Refusal reported success") }
        catch SupportFailure.rejected {}
        let refused = try await box.draft(.ticket), reads = await rail.queries
        XCTAssertEqual(refused?.phase, .unsent); XCTAssertEqual(reads, 1)
        let edited = try await box.edit(.ticket, intent: intent)
        XCTAssertEqual(edited.key, initial.key)
        let sent = try await box.send(.ticket, online: true), posts = await rail.posts
        XCTAssertEqual(sent.phase, .recorded)
        XCTAssertEqual(posts.map(\.intent), [value, intent])
    }

    func testRefusalOfAnAlreadyRecordedKeyConfirmsInsteadOfUnlocking() async throws {
        let rail = Rail(.refused), box = SupportOutbox(owner: "A", storage: MemoryStore(), service: rail)
        let draft = try await box.edit(.ticket, intent: intent)
        let ack = SupportConfirmation(key: draft.key, ticketID: UUID(), messageID: nil, fileIDs: [])
        await rail.substitute(ack, for: draft.key)
        let sent = try await box.send(.ticket, online: true)
        XCTAssertEqual(sent.phase, .recorded); XCTAssertEqual(sent.confirmation, ack)
    }

    func testAIRequestNeedsItsSource() throws {
        var value = intent
        value.category = .ai
        XCTAssertThrowsError(try value.validate()) { XCTAssertEqual($0 as? SupportFailure, .missingSource) }
        value.source = SupportSource(kind: .ai, id: UUID())
        XCTAssertNoThrow(try value.validate())
        value.source = SupportSource(kind: .order, id: UUID())
        XCTAssertThrowsError(try value.validate())
    }

    func testDispatchedAIDraftWithoutSourceCanStillBeCheckedAndResent() async throws {
        let store = MemoryStore(), rail = Rail()
        let box = SupportOutbox(owner: "A", storage: store, service: rail)
        var legacy = intent
        legacy.category = .ai
        let checking = SupportDraft(owner: "A", target: .ticket, key: "legacy-checking", intent: legacy, phase: .checking)
        let ack = SupportConfirmation(key: checking.key, ticketID: UUID(), messageID: nil, fileIDs: [])
        try await store.save(checking)
        await rail.substitute(ack, for: checking.key)
        let checked = try await box.send(.ticket, online: true)
        XCTAssertEqual(checked.confirmation, ack)

        let target = SupportTarget.message(UUID())
        let retryable = SupportDraft(owner: "A", target: target, key: "legacy-retry", intent: legacy, phase: .retryable)
        try await store.save(retryable)
        let resent = try await box.send(target, online: true), posts = await rail.posts
        XCTAssertEqual(resent.phase, .recorded)
        XCTAssertEqual(posts.map(\.key), ["legacy-retry"])
    }

    func testRefusalStatusesExcludeAuthTimeoutAndRateLimit() {
        XCTAssertEqual([400, 403, 404, 409, 410, 413, 422].filter(SupportGateway.refuses).count, 7)
        XCTAssertTrue([401, 408, 429, 500, 502, 503].allSatisfy { !SupportGateway.refuses($0) })
    }

    func testIntakeErrorKeepsTheLastDecision() {
        XCTAssertEqual(SupportRouteView.admitted(current: "open", candidate: "next", allowed: nil, decided: true), "open")
        XCTAssertNil(SupportRouteView.admitted(current: nil, candidate: "next", allowed: nil, decided: true))
        XCTAssertEqual(SupportRouteView.admitted(current: nil, candidate: "next", allowed: nil, decided: false), "next")
        XCTAssertNil(SupportRouteView.admitted(current: "open", candidate: "next", allowed: false, decided: true))
        XCTAssertEqual(SupportRouteView.admitted(current: nil, candidate: "next", allowed: true, decided: true), "next")
    }

    func testChannelAdmissionDoesNotFlashPendingOnRecheckOrTransientError() {
        XCTAssertEqual(SupportChannelAdmission.next(current: .pending, allowed: true), .allowed)
        XCTAssertEqual(SupportChannelAdmission.next(current: .pending, allowed: false), .closed)
        XCTAssertEqual(SupportChannelAdmission.next(current: .pending, allowed: nil), .allowed)
        XCTAssertEqual(SupportChannelAdmission.next(current: .allowed, allowed: true), .allowed)
        XCTAssertEqual(SupportChannelAdmission.next(current: .allowed, allowed: nil), .allowed)
        XCTAssertEqual(SupportChannelAdmission.next(current: .allowed, allowed: false), .closed)
        XCTAssertEqual(SupportChannelAdmission.next(current: .closed, allowed: nil), .closed)
        XCTAssertEqual(SupportChannelAdmission.next(current: .closed, allowed: true), .allowed)
    }

    func testUpdateAttachmentPreservesConcurrentTextEdits() async throws {
        let store = MemoryStore(), rail = Rail()
        let box = SupportOutbox(owner: "A", storage: store, service: rail)
        var initial = intent
        initial.text = "Initial text"
        initial.attachments = [.init(id: "file-1", suffix: "pdf", fileID: nil, state: "PENDING", name: "proof.pdf")]
        let saved = try await box.edit(.ticket, intent: initial)

        var typed = initial
        typed.text = "Typed while polling"
        _ = try await box.edit(.ticket, intent: typed)

        let readyId = UUID()
        let updated = try await box.updateAttachment(
            .ticket,
            key: saved.key,
            file: .init(id: "file-1", suffix: "pdf", fileID: readyId, state: "READY", name: "proof.pdf")
        )
        XCTAssertEqual(updated?.intent.text, "Typed while polling")
        XCTAssertEqual(updated?.intent.attachments.first?.state, "READY")
        XCTAssertEqual(updated?.intent.attachments.first?.fileID, readyId)
    }

    func testLostAcknowledgementSurvivesRelaunchAndNeverReposts() async throws {
        let storage = MemoryStore(), rail = Rail(.afterCommit)
        let target = SupportTarget.message(UUID())
        var msg = intent
        msg.attachments = ["pdf","png"].map { .init(id: UUID().uuidString, suffix: $0, fileID: UUID(), state: "READY") }
        let box = SupportOutbox(owner: "A", storage: storage, service: rail)
        let d = try await box.edit(target, intent: msg)
        do { _ = try await box.send(target, online: true); XCTFail("Expected a lost response") } catch is URLError {}
        let relaunched = SupportOutbox(owner: "A", storage: storage, service: rail)
        let before = try await relaunched.draft(target)
        XCTAssertEqual(before?.phase, .checking)
        let read = try await relaunched.recover(target)
        XCTAssertEqual(read?.phase, .recorded)
        XCTAssertEqual(read?.confirmation?.key, d.key)
        XCTAssertEqual(read?.confirmation?.fileIDs, msg.fileIDs)
        _ = try await relaunched.send(target, online: true)
        let posts = await rail.posts, reads = await rail.queries
        XCTAssertEqual(posts.count, 1); XCTAssertEqual(reads, 1)
    }

    func testMissingReceiptRequiresExplicitRetryOfOriginalIntent() async throws {
        let storage = MemoryStore(), rail = Rail(.beforeCommit)
        let box = SupportOutbox(owner: "A", storage: storage, service: rail)
        let initial = try await box.edit(.ticket, intent: intent)
        do { _ = try await box.send(.ticket, online: true); XCTFail("Expected interruption") } catch is URLError {}
        let restored = try await box.recover(.ticket)
        XCTAssertEqual(restored?.phase, .retryable)
        let attemptsBefore = await rail.posts.count
        XCTAssertEqual(attemptsBefore, 1)
        do { _ = try await box.edit(.ticket, intent: intent); XCTFail("Ambiguous intent must remain frozen") }
        catch SupportFailure.lockedIntent {}
        let ack = try await box.send(.ticket, online: true)
        let attempts = await rail.posts
        XCTAssertEqual(ack.confirmation?.key, initial.key)
        XCTAssertEqual(attempts.map(\.intent), [initial.intent, initial.intent])
        XCTAssertEqual(attempts.map(\.key), [initial.key, initial.key])
    }

    func testLateReceiptBetweenRecoveryAndRetryDoesNotPost() async throws {
        let rail = Rail(.beforeCommit), box = SupportOutbox(owner:"A",storage:MemoryStore(),service:rail)
        let draft = try await box.edit(.ticket,intent:intent)
        do { _ = try await box.send(.ticket,online:true); XCTFail() } catch is URLError {}
        let missing = try await box.recover(.ticket)
        XCTAssertEqual(missing?.phase,.retryable)
        let ack = SupportConfirmation(key:draft.key,ticketID:UUID(),messageID:nil,fileIDs:[])
        await rail.substitute(ack,for:draft.key)
        let actual = try await box.send(.ticket,online:true)
        XCTAssertEqual(actual.confirmation,ack)
        let posts = await rail.posts.count
        XCTAssertEqual(posts,1)
    }

    func testDistinctOriginsKeepIndependentDraftsAndFileKeys() async throws {
        let store = MemoryStore(), box = SupportOutbox(owner: "A", storage: store, service: Rail(.beforeCommit))
        let first = SupportSource(kind: .order, id: UUID()), second = SupportSource(kind: .order, id: UUID())
        let parent = UUID()
        let targets: [SupportTarget] = [.newTicket(source: first, related: nil), .newTicket(source: second, related: nil),
                                       .newTicket(source: first, related: parent), .newTicket(source: nil, related: nil)]
        XCTAssertEqual(Set(targets.map(\.storageKey)).count, 4)
        var keys = Set<String>()
        for (i, target) in targets.enumerated() {
            var value = intent
            value.text = "context " + String(i)
            let saved = try await box.edit(target, intent: value)
            XCTAssertTrue(keys.insert(saved.key).inserted)
        }
        for (i, target) in targets.enumerated() {
            let saved = try await box.draft(target)
            XCTAssertEqual(saved?.intent.text, "context " + String(i))
        }
    }

    func testAnotherAccountCannotRecoverSavedIntent() async throws {
        let store = MemoryStore(), rail = Rail(.afterCommit)
        let a = SupportOutbox(owner: "A", storage: store, service: rail)
        _ = try await a.edit(.ticket, intent: intent)
        do { _ = try await a.send(.ticket, online: true); XCTFail() } catch is URLError {}
        let b = SupportOutbox(owner: "B", storage: store, service: rail)
        do { _ = try await b.recover(.ticket); XCTFail("Wrong owner") } catch SupportFailure.inactiveAccount {}
        let queries = await rail.queries
        XCTAssertEqual(queries, 0)
        let fresh = SupportOutbox(owner: "A", storage: MemoryStore(), service: rail)
        let empty = try await fresh.draft(.ticket)
        XCTAssertNil(empty)
    }

    func testMismatchedMessageReceiptRemainsUnconfirmed() async throws {
        let store = MemoryStore(), rail = Rail(.afterCommit), target = SupportTarget.message(UUID())
        let box = SupportOutbox(owner: "A", storage: store, service: rail)
        let d = try await box.edit(target, intent: intent)
        do { _ = try await box.send(target, online: true); XCTFail() } catch is URLError {}
        await rail.substitute(.init(key: d.key, ticketID: UUID(), messageID: UUID(), fileIDs: []), for: d.key)
        do { _ = try await box.recover(target); XCTFail("Wrong ticket") } catch SupportFailure.inconsistentReceipt {}
        let state = try await box.draft(target)
        XCTAssertEqual(state?.phase, .checking); XCTAssertNil(state?.confirmation)
    }
}
