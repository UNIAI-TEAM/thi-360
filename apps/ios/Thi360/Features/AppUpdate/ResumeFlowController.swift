import Foundation
import Observation

struct ResumableAttemptItem: Equatable, Identifiable, Sendable {
    let attemptId: String
    let examName: String
    let examCode: String
    let examKindName: String
    let isStarting: Bool

    var id: String { attemptId }

    var subtitle: String {
        [examCode, examKindName]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: " · ")
    }
}

enum ResumeAttemptListState: Equatable, Sendable {
    case idle
    case loading
    case empty
    case loaded([ResumableAttemptItem])
    case error
}

enum ResumeFlowStep: Equatable, Sendable {
    case list
    case player(attemptId: String)
}

@Observable
@MainActor
final class ResumeFlowController {
    private(set) var isOpen: Bool = false
    private(set) var step: ResumeFlowStep = .list
    private(set) var listState: ResumeAttemptListState = .idle
    private(set) var showClosedNotice: Bool = false
    private(set) var activeAttemptOwnerKey: String?
    private(set) var activeSessionEpoch: UInt64?
    private(set) var sawInProgressForActiveAttempt: Bool = false
    private(set) var notifiedClosedForActiveAttempt: Bool = false

    @ObservationIgnored private var loadGeneration: UInt64 = 0
    @ObservationIgnored private var loadTask: Task<Void, Never>?

    var activeAttemptId: String? {
        guard isOpen, case let .player(attemptId) = step else { return nil }
        return attemptId
    }

    var isInPlayer: Bool {
        activeAttemptId != nil
    }

    func open(
        sessionState: SessionState,
        accountKey: String?,
        sessionEpoch: UInt64? = nil,
        locale: AppLocale,
        fetchExams: @escaping @Sendable () async throws -> [MyExamCard]
    ) {
        loadTask?.cancel()
        loadTask = nil
        isOpen = true
        step = .list
        listState = .idle
        showClosedNotice = false
        activeAttemptOwnerKey = accountKey
        activeSessionEpoch = sessionEpoch
        sawInProgressForActiveAttempt = false
        notifiedClosedForActiveAttempt = false

        if sessionState == .active {
            loadAttempts(
                accountKey: accountKey,
                sessionEpoch: sessionEpoch,
                locale: locale,
                fetchExams: fetchExams
            )
        }
    }

    func close(releaseAttempt: (String) -> Void) {
        loadTask?.cancel()
        loadTask = nil
        loadGeneration &+= 1
        if case let .player(attemptId) = step {
            releaseAttempt(attemptId)
        }
        isOpen = false
        step = .list
        listState = .idle
        showClosedNotice = false
        activeAttemptOwnerKey = nil
        activeSessionEpoch = nil
        sawInProgressForActiveAttempt = false
        notifiedClosedForActiveAttempt = false
    }

    func selectAttempt(_ attemptId: String, accountKey: String?, sessionEpoch: UInt64? = nil) {
        guard isOpen else { return }
        loadTask?.cancel()
        loadTask = nil
        loadGeneration &+= 1
        showClosedNotice = false
        activeAttemptOwnerKey = accountKey
        if let sessionEpoch {
            activeSessionEpoch = sessionEpoch
        }
        sawInProgressForActiveAttempt = false
        notifiedClosedForActiveAttempt = false
        step = .player(attemptId: attemptId)
    }

    func markActiveAttemptSawInProgress(_ attemptId: String) {
        guard activeAttemptId == attemptId else { return }
        sawInProgressForActiveAttempt = true
    }

    func handleSessionChange(
        state: SessionState,
        accountKey: String?,
        sessionEpoch: UInt64? = nil,
        locale: AppLocale,
        fetchExams: @escaping @Sendable () async throws -> [MyExamCard],
        releaseAttempt: (String) -> Void
    ) {
        guard isOpen else { return }

        switch state {
        case .locked:
            // Preserve active attempt across biometric lock/unlock so unlocking the same account
            // returns straight to the player even when offline.
            break

        case .signedOut, .mustChangePassword:
            loadTask?.cancel()
            loadTask = nil
            loadGeneration &+= 1
            if case let .player(attemptId) = step {
                releaseAttempt(attemptId)
            }
            step = .list
            listState = .idle
            showClosedNotice = false
            activeAttemptOwnerKey = nil
            activeSessionEpoch = nil
            sawInProgressForActiveAttempt = false
            notifiedClosedForActiveAttempt = false

        case .active:
            let sameOwner = isSameSessionOwner(newAccountKey: accountKey, newSessionEpoch: sessionEpoch)
            if case let .player(attemptId) = step {
                if sameOwner {
                    activeAttemptOwnerKey = accountKey ?? activeAttemptOwnerKey
                    activeSessionEpoch = sessionEpoch ?? activeSessionEpoch
                    return
                }
                releaseAttempt(attemptId)
                step = .list
                sawInProgressForActiveAttempt = false
                notifiedClosedForActiveAttempt = false
            }
            if !sameOwner || listState == .idle {
                activeAttemptOwnerKey = accountKey
                activeSessionEpoch = sessionEpoch
                showClosedNotice = false
                loadAttempts(
                    accountKey: accountKey,
                    sessionEpoch: sessionEpoch,
                    locale: locale,
                    fetchExams: fetchExams
                )
            } else {
                activeAttemptOwnerKey = accountKey ?? activeAttemptOwnerKey
                activeSessionEpoch = sessionEpoch ?? activeSessionEpoch
            }
        }
    }

    func matchesSessionOwner(accountKey: String?, sessionEpoch: UInt64?) -> Bool {
        isSameSessionOwner(newAccountKey: accountKey, newSessionEpoch: sessionEpoch)
    }

    private func isSameSessionOwner(newAccountKey: String?, newSessionEpoch: UInt64?) -> Bool {
        if let owner = activeAttemptOwnerKey, let newAccountKey {
            return owner == newAccountKey
        }
        if let activeSessionEpoch, let newSessionEpoch, activeSessionEpoch == newSessionEpoch {
            return true
        }
        return false
    }

    func retryLoad(
        accountKey: String?,
        sessionEpoch: UInt64? = nil,
        locale: AppLocale,
        fetchExams: @escaping @Sendable () async throws -> [MyExamCard]
    ) {
        guard isOpen else { return }
        loadAttempts(
            accountKey: accountKey,
            sessionEpoch: sessionEpoch,
            locale: locale,
            fetchExams: fetchExams
        )
    }

    func handleAttemptAlreadyClosed(
        attemptId: String,
        accountKey: String?,
        sessionEpoch: UInt64? = nil,
        locale: AppLocale,
        fetchExams: @escaping @Sendable () async throws -> [MyExamCard],
        releaseAttempt: (String) -> Void
    ) {
        guard isOpen, activeAttemptId == attemptId, !notifiedClosedForActiveAttempt else { return }
        notifiedClosedForActiveAttempt = true
        releaseAttempt(attemptId)
        step = .list
        sawInProgressForActiveAttempt = false
        showClosedNotice = true
        loadAttempts(
            accountKey: accountKey,
            sessionEpoch: sessionEpoch,
            locale: locale,
            autoEnterSingleAttempt: false,
            fetchExams: fetchExams
        )
    }

    func loadAttempts(
        accountKey: String?,
        sessionEpoch: UInt64? = nil,
        locale: AppLocale,
        autoEnterSingleAttempt: Bool = true,
        fetchExams: @escaping @Sendable () async throws -> [MyExamCard]
    ) {
        loadTask?.cancel()
        loadGeneration &+= 1
        let generation = loadGeneration
        listState = .loading

        loadTask = Task { @MainActor [weak self] in
            guard let self else { return }
            do {
                let cards = try await fetchExams()
                guard !Task.isCancelled, self.isOpen, self.loadGeneration == generation else { return }
                let items = Self.extractResumableItems(from: cards, locale: locale)
                if items.isEmpty {
                    self.step = .list
                    self.listState = .empty
                } else if items.count == 1 && autoEnterSingleAttempt && !self.showClosedNotice {
                    self.listState = .loaded(items)
                    self.selectAttempt(
                        items[0].attemptId,
                        accountKey: self.activeAttemptOwnerKey ?? accountKey,
                        sessionEpoch: self.activeSessionEpoch ?? sessionEpoch
                    )
                } else {
                    self.step = .list
                    self.listState = .loaded(items)
                }
            } catch {
                guard !Task.isCancelled, self.isOpen, self.loadGeneration == generation else { return }
                self.step = .list
                self.listState = .error
            }
        }
    }

    static func extractResumableItems(from cards: [MyExamCard], locale: AppLocale) -> [ResumableAttemptItem] {
        var seen = Set<String>()
        var result: [ResumableAttemptItem] = []

        for card in cards {
            guard let rawId = card.activeAttemptId?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !rawId.isEmpty,
                  seen.insert(rawId).inserted
            else {
                continue
            }

            let kindName = card.examKind.displayName(for: locale)
            let isStarting = card.activeAttemptState?.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() == "STARTING"
            result.append(
                ResumableAttemptItem(
                    attemptId: rawId,
                    examName: card.name,
                    examCode: card.code,
                    examKindName: kindName,
                    isStarting: isStarting
                )
            )
        }

        return result
    }
}
