import Foundation
import Observation

struct PushTapLoadFailure: Equatable, Sendable {
    let notificationId: String
}

@Observable
@MainActor
final class PushNotificationTapCoordinator {
    private(set) var pendingTap: PendingNotificationTap?
    private(set) var isResolvingTap: Bool = false
    private(set) var loadFailure: PushTapLoadFailure?

    @ObservationIgnored private var currentSessionState: SessionState = .signedOut(reason: .none)
    @ObservationIgnored private var currentSessionId: String?
    @ObservationIgnored private var activeGeneration: UInt64 = 0
    @ObservationIgnored private var markedReadIds: Set<String> = []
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

    var hasPendingTap: Bool {
        pendingTap != nil
    }

    func receiveTap(_ tap: PendingNotificationTap) {
        loadFailure = nil
        pendingTap = tap
        activeGeneration &+= 1
        resolveTask?.cancel()
        resolveTask = nil
        flushIfEligible()
    }

    func notifySessionChanged(state: SessionState, sessionId: String?) {
        let sessionChanged = (sessionId != currentSessionId)
        currentSessionState = state
        currentSessionId = sessionId

        if sessionChanged {
            activeGeneration &+= 1
            resolveTask?.cancel()
            resolveTask = nil
            isResolvingTap = false
            loadFailure = nil
            markedReadIds.removeAll()
        }

        if state == .active {
            flushIfEligible()
        }
    }

    func clearForSignOut() {
        activeGeneration &+= 1
        resolveTask?.cancel()
        resolveTask = nil
        pendingTap = nil
        isResolvingTap = false
        loadFailure = nil
        markedReadIds.removeAll()
        currentSessionState = .signedOut(reason: .none)
        currentSessionId = nil
    }

    func retryFailedTap() {
        guard let failure = loadFailure else { return }
        loadFailure = nil
        pendingTap = PendingNotificationTap(notificationId: failure.notificationId)
        activeGeneration &+= 1
        resolveTask?.cancel()
        resolveTask = nil
        flushIfEligible()
    }

    func dismissFailure() {
        loadFailure = nil
    }

    func markReadLocallyKnown(_ notificationId: String) {
        markedReadIds.insert(notificationId)
    }

    @discardableResult
    func flushIfEligible() -> Task<Void, Never>? {
        guard currentSessionState == .active,
              let tap = pendingTap,
              let repository = repositoryProvider()
        else {
            return nil
        }

        pendingTap = nil
        let expectedSessionId = currentSessionId
        let generation = activeGeneration
        isResolvingTap = true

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

    private func resolve(
        notificationId: String,
        repository: NotificationsRepository,
        expectedSessionId: String?,
        generation: UInt64
    ) async {
        defer {
            if self.activeGeneration == generation {
                self.isResolvingTap = false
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

            if notification.isUnread && !markedReadIds.contains(notification.id) {
                markedReadIds.insert(notification.id)
                bellModelProvider()?.decrementUnreadIfPositive()
                try? await repository.markRead(id: notification.id)
                guard !Task.isCancelled,
                      activeGeneration == generation,
                      currentSessionState == .active,
                      currentSessionId == expectedSessionId
                else {
                    return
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
