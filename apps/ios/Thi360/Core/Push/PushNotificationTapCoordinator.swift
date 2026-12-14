import Foundation
import Observation

struct PushTapLoadFailure: Equatable, Sendable {
    let notificationId: String
}

@Observable
@MainActor
final class PushNotificationTapCoordinator {
    private(set) var isResolvingTap: Bool = false
    private(set) var loadFailure: PushTapLoadFailure?

    @ObservationIgnored var onRequeueTapOnSessionExpired: (@MainActor (PendingNotificationTap) -> Void)?

    @ObservationIgnored private var currentSessionState: SessionState = .signedOut(reason: .none)
    @ObservationIgnored private var currentSessionId: String?
    @ObservationIgnored private var activeGeneration: UInt64 = 0
    @ObservationIgnored private var inFlightNotificationId: String?
    @ObservationIgnored private var inFlightReadGenerations: [String: UInt64] = [:]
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
        loadFailure = nil
        activeGeneration &+= 1
        resolveTask?.cancel()
        resolveTask = nil
        inFlightNotificationId = nil
        isResolvingTap = false

        guard currentSessionState == .active,
              let repository = repositoryProvider()
        else {
            return nil
        }

        let expectedSessionId = currentSessionId
        let generation = activeGeneration
        isResolvingTap = true
        inFlightNotificationId = tap.notificationId

        let task = Task<Void, Never> { [weak self] in
            guard let self else { return }
            await self.resolve(
                notificationId: tap.notificationId,
                repository: repository,
                expectedSessionId: expectedSessionId,
                generation: generation
            )
        }
        resolveTask = task
        return task
    }

    func notifySessionChanged(state: SessionState, sessionId: String?) {
        let sessionChanged = (sessionId != currentSessionId)
        currentSessionState = state
        currentSessionId = sessionId

        if sessionChanged || !state.isAuthenticated {
            activeGeneration &+= 1
            resolveTask?.cancel()
            resolveTask = nil
            inFlightNotificationId = nil
            isResolvingTap = false
            loadFailure = nil
            inFlightReadGenerations.removeAll()
            confirmedReadIds.removeAll()
        }
    }

    func handleSessionCleared(reason: SignedOutReason) {
        let interruptedId = inFlightNotificationId
        activeGeneration &+= 1
        resolveTask?.cancel()
        resolveTask = nil
        inFlightNotificationId = nil
        isResolvingTap = false
        loadFailure = nil
        inFlightReadGenerations.removeAll()
        confirmedReadIds.removeAll()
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

    private func resolve(
        notificationId: String,
        repository: NotificationsRepository,
        expectedSessionId: String?,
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
            guard !Task.isCancelled,
                  activeGeneration == generation,
                  currentSessionState == .active,
                  currentSessionId == expectedSessionId
            else {
                return
            }

            if !notification.isUnread {
                confirmedReadIds.insert(notification.id)
            } else if !confirmedReadIds.contains(notification.id),
                      inFlightReadGenerations[notification.id] == nil
            {
                inFlightReadGenerations[notification.id] = generation
                let didMarkRead: Bool
                do {
                    try await repository.markRead(id: notification.id)
                    didMarkRead = true
                } catch {
                    didMarkRead = false
                }
                if inFlightReadGenerations[notification.id] == generation {
                    inFlightReadGenerations.removeValue(forKey: notification.id)
                }
                guard !Task.isCancelled,
                      activeGeneration == generation,
                      currentSessionState == .active,
                      currentSessionId == expectedSessionId
                else {
                    return
                }
                if didMarkRead {
                    confirmedReadIds.insert(notification.id)
                    bellModelProvider()?.decrementUnreadIfPositive()
                } else {
                    await bellModelProvider()?.refreshUnreadCountNow()
                }
            }

            switch notification {
            case let .system(system):
                onOpenAttemptResult(system.attemptId)
            case let .announcement(announcement):
                onOpenAnnouncementDetail(announcement)
            }
        } catch {
            guard !Task.isCancelled,
                  activeGeneration == generation,
                  currentSessionState == .active,
                  currentSessionId == expectedSessionId
            else {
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
