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

        guard let notificationId = tap.notificationId else {
            loadFailure = nil
            onOpenUnavailableNotificationsList()
            return nil
        }

        loadFailure = nil
        activeGeneration &+= 1
        resolveTask?.cancel()
        resolveTask = nil
        inFlightNotificationId = notificationId
        isResolvingTap = true

        let expectedSessionId = currentSessionId
        let expectedEpoch = sessionEpoch
        let generation = activeGeneration

        let task = Task<Void, Never> { [weak self] in
            guard let self else { return }
            await self.resolve(
                notificationId: notificationId,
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

    private func applyMarkReadBadgeUpdate(
        notificationId: String,
        capturedBell: NotificationBellModel?,
        token: NotificationBellModel.MarkReadBadgeToken?
    ) async {
        guard let currentBell = bellModelProvider() else {
            return
        }
        if let capturedBell, let token, currentBell === capturedBell {
            await currentBell.completeMarkRead(notificationId: notificationId, token: token)
        } else {
            await currentBell.refreshUnreadCountNow()
        }
    }

    private func synchronizeReadState(
        for notification: StudentNotification,
        repository: NotificationsRepository,
        expectedEpoch: UInt64,
        expectedSessionId: String?
    ) async -> MarkReadOutcome? {
        let notificationId = notification.id
        if let existing = inFlightReadTasks[notificationId], existing.epoch == expectedEpoch {
            let outcome = await existing.task.value
            if !notification.isUnread, sessionEpoch == expectedEpoch {
                confirmedReadIds.insert(notificationId)
            }
            return outcome
        }

        if !notification.isUnread {
            confirmedReadIds.insert(notificationId)
            return nil
        }

        if confirmedReadIds.contains(notificationId) {
            return .succeeded
        }

        let capturedBell = bellModelProvider()
        let badgeToken = capturedBell?.beginMarkRead()

        // Detached from resolveTask so a duplicate tap of the same notification does not abort the in-flight POST /read.
        let task = Task<MarkReadOutcome, Never> { [weak self] in
            defer {
                if let self,
                   let current = self.inFlightReadTasks[notificationId],
                   current.epoch == expectedEpoch
                {
                    self.inFlightReadTasks.removeValue(forKey: notificationId)
                }
            }

            let didMarkRead: Bool
            do {
                try await repository.markRead(id: notificationId)
                didMarkRead = true
            } catch {
                didMarkRead = false
            }

            guard let self,
                  !Task.isCancelled,
                  self.sessionEpoch == expectedEpoch,
                  self.currentSessionState.isAuthenticated,
                  self.currentSessionId == expectedSessionId
            else {
                return .failed
            }

            if didMarkRead {
                self.confirmedReadIds.insert(notificationId)
                await self.applyMarkReadBadgeUpdate(
                    notificationId: notificationId,
                    capturedBell: capturedBell,
                    token: badgeToken
                )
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

            let readOutcome = await synchronizeReadState(
                for: notification,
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
            if readOutcome == .failed {
                await bellModelProvider()?.refreshUnreadCountNow()
                guard isResolutionStillValid(
                    generation: generation,
                    expectedEpoch: expectedEpoch,
                    expectedSessionId: expectedSessionId
                ) else {
                    return
                }
            }

            switch notification {
            case let .system(system):
                onOpenAttemptResult(system.attemptId)
            case let .announcement(announcement):
                onOpenAnnouncementDetail(announcement)
            case .unknown:
                onOpenUnavailableNotificationsList()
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
