import Foundation
import Observation

struct PushTapLoadFailure: Equatable, Sendable {
    let notificationId: String
}

@Observable
@MainActor
final class PushNotificationTapCoordinator {
    private enum MarkReadOutcome: Sendable {
        case succeeded
        case failed
    }

    private struct InFlightReadOperation {
        let epoch: UInt64
        let task: Task<MarkReadOutcome, Never>
    }

    private(set) var isResolvingTap: Bool = false
    private(set) var loadFailure: PushTapLoadFailure?

    @ObservationIgnored var onRequeueTapOnSessionExpired: (@MainActor (PendingNotificationTap) -> Void)?
    @ObservationIgnored var onBecameReadyForPendingTap: (@MainActor () -> Void)?

    @ObservationIgnored private var currentSessionState: SessionState = .signedOut(reason: .none)
    @ObservationIgnored private var currentSessionId: String?
    @ObservationIgnored private var sessionEpoch: UInt64 = 0
    @ObservationIgnored private var activeGeneration: UInt64 = 0
    @ObservationIgnored private var inFlightNotificationId: String?
    @ObservationIgnored private var inFlightReadTasks: [String: InFlightReadOperation] = [:]
    @ObservationIgnored private var confirmedReadIds: Set<String> = []
    @ObservationIgnored private var resolveTask: Task<Void, Never>?

    @ObservationIgnored private let repositoryProvider: @MainActor () -> NotificationsRepository?
    @ObservationIgnored private let bellModelProvider: @MainActor () -> NotificationBellModel?
    @ObservationIgnored private let onOpenAttemptResult: @MainActor (String) -> Void
    @ObservationIgnored private let onOpenAnnouncementDetail: @MainActor (AnnouncementNotificationData) -> Void
    @ObservationIgnored private let onOpenUnavailableNotificationsList: @MainActor () -> Void

    init(
        repositoryProvider: @escaping @MainActor () -> NotificationsRepository?,
        bellModelProvider: @escaping @MainActor () -> NotificationBellModel?,
        onOpenAttemptResult: @escaping @MainActor (String) -> Void,
        onOpenAnnouncementDetail: @escaping @MainActor (AnnouncementNotificationData) -> Void,
        onOpenUnavailableNotificationsList: @escaping @MainActor () -> Void
    ) {
        self.repositoryProvider = repositoryProvider
        self.bellModelProvider = bellModelProvider
        self.onOpenAttemptResult = onOpenAttemptResult
        self.onOpenAnnouncementDetail = onOpenAnnouncementDetail
        self.onOpenUnavailableNotificationsList = onOpenUnavailableNotificationsList
    }

    @discardableResult
    func resolveTap(_ tap: PendingNotificationTap) -> Task<Void, Never>? {
        guard currentSessionState == .active,
              let repository = repositoryProvider()
        else {
            return nil
        }

        loadFailure = nil
        activeGeneration &+= 1
        resolveTask?.cancel()
        resolveTask = nil
        inFlightNotificationId = tap.notificationId
        isResolvingTap = true

        let expectedSessionId = currentSessionId
        let expectedEpoch = sessionEpoch
        let generation = activeGeneration

        let task = Task<Void, Never> { [weak self] in
            guard let self else { return }
            await self.resolve(
                notificationId: tap.notificationId,
                repository: repository,
                expectedSessionId: expectedSessionId,
                expectedEpoch: expectedEpoch,
                generation: generation
            )
        }
        resolveTask = task
        return task
    }

    func notifySessionChanged(state: SessionState, sessionId: String?) {
        let wasActive = (currentSessionState == .active)
        let sessionChanged = (sessionId != currentSessionId)
        currentSessionState = state
        currentSessionId = sessionId

        if sessionChanged || !state.isAuthenticated {
            resetSessionScopedWork()
        }

        if state == .active && (!wasActive || sessionChanged) {
            onBecameReadyForPendingTap?()
        }
    }

    func handleSessionCleared(reason: SignedOutReason) {
        let interruptedId = inFlightNotificationId
        resetSessionScopedWork()
        currentSessionState = .signedOut(reason: reason)
        currentSessionId = nil

        if reason == .expired,
           let interruptedId,
           let tap = PendingNotificationTap(notificationId: interruptedId)
        {
            onRequeueTapOnSessionExpired?(tap)
        }
    }

    func retryFailedTap() {
        guard let failure = loadFailure,
              let tap = PendingNotificationTap(notificationId: failure.notificationId)
        else {
            return
        }
        resolveTap(tap)
    }

    func dismissFailure() {
        loadFailure = nil
    }

    private func resetSessionScopedWork() {
        sessionEpoch &+= 1
        activeGeneration &+= 1
        resolveTask?.cancel()
        resolveTask = nil
        inFlightNotificationId = nil
        isResolvingTap = false
        loadFailure = nil
        for operation in inFlightReadTasks.values {
            operation.task.cancel()
        }
        inFlightReadTasks.removeAll()
        confirmedReadIds.removeAll()
    }

    private func isResolutionStillValid(
        generation: UInt64,
        expectedEpoch: UInt64,
        expectedSessionId: String?
    ) -> Bool {
        !Task.isCancelled
            && activeGeneration == generation
            && sessionEpoch == expectedEpoch
            && currentSessionState == .active
            && currentSessionId == expectedSessionId
    }

    private func performOrJoinMarkRead(
        notificationId: String,
        repository: NotificationsRepository,
        expectedEpoch: UInt64,
        expectedSessionId: String?
    ) async -> MarkReadOutcome {
        if confirmedReadIds.contains(notificationId) {
            return .succeeded
        }
        if let existing = inFlightReadTasks[notificationId], existing.epoch == expectedEpoch {
            return await existing.task.value
        }

        // Detached from resolveTask so a duplicate tap of the same notification does not abort the in-flight POST /read.
        let task = Task<MarkReadOutcome, Never> { [weak self] in
            let didMarkRead: Bool
            do {
                try await repository.markRead(id: notificationId)
                didMarkRead = true
            } catch {
                didMarkRead = false
            }

            guard let self else { return .failed }
            if let current = self.inFlightReadTasks[notificationId], current.epoch == expectedEpoch {
                self.inFlightReadTasks.removeValue(forKey: notificationId)
            }

            guard !Task.isCancelled,
                  self.sessionEpoch == expectedEpoch,
                  self.currentSessionState.isAuthenticated,
                  self.currentSessionId == expectedSessionId
            else {
                return .failed
            }

            if didMarkRead {
                if self.confirmedReadIds.insert(notificationId).inserted {
                    self.bellModelProvider()?.decrementUnreadIfPositive()
                }
                return .succeeded
            }
            return .failed
        }

        inFlightReadTasks[notificationId] = InFlightReadOperation(epoch: expectedEpoch, task: task)
        return await task.value
    }

    private func resolve(
        notificationId: String,
        repository: NotificationsRepository,
        expectedSessionId: String?,
        expectedEpoch: UInt64,
        generation: UInt64
    ) async {
        defer {
            if self.activeGeneration == generation {
                self.isResolvingTap = false
                self.inFlightNotificationId = nil
                self.resolveTask = nil
            }
        }

        do {
            let notification = try await repository.getNotification(id: notificationId)
            guard isResolutionStillValid(
                generation: generation,
                expectedEpoch: expectedEpoch,
                expectedSessionId: expectedSessionId
            ) else {
                return
            }

            if !notification.isUnread {
                confirmedReadIds.insert(notification.id)
            } else {
                let outcome = await performOrJoinMarkRead(
                    notificationId: notification.id,
                    repository: repository,
                    expectedEpoch: expectedEpoch,
                    expectedSessionId: expectedSessionId
                )
                guard isResolutionStillValid(
                    generation: generation,
                    expectedEpoch: expectedEpoch,
                    expectedSessionId: expectedSessionId
                ) else {
                    return
                }
                if outcome == .failed {
                    await bellModelProvider()?.refreshUnreadCountNow()
                }
            }

            guard isResolutionStillValid(
                generation: generation,
                expectedEpoch: expectedEpoch,
                expectedSessionId: expectedSessionId
            ) else {
                return
            }

            switch notification {
            case let .system(system):
                onOpenAttemptResult(system.attemptId)
            case let .announcement(announcement):
                onOpenAnnouncementDetail(announcement)
            }
        } catch {
            guard isResolutionStillValid(
                generation: generation,
                expectedEpoch: expectedEpoch,
                expectedSessionId: expectedSessionId
            ) else {
                return
            }

            let apiError = MobileApiError.classify(error)
            if apiError.statusCode == 404 {
                onOpenUnavailableNotificationsList()
            } else {
                loadFailure = PushTapLoadFailure(notificationId: notificationId)
            }
        }
    }
}
