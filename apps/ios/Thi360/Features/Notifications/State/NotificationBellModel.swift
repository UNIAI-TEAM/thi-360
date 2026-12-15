import Foundation
import Observation

private protocol NotificationClockDriver: Sendable {
    func elapsed() -> Duration
    func sleep(untilElapsed target: Duration) async throws
}

private struct TypedNotificationClockDriver<C: Clock>: NotificationClockDriver where C.Duration == Duration {
    let clock: C
    let origin: C.Instant

    init(_ clock: C) {
        self.clock = clock
        self.origin = clock.now
    }

    func elapsed() -> Duration {
        origin.duration(to: clock.now)
    }

    func sleep(untilElapsed target: Duration) async throws {
        try await clock.sleep(until: origin.advanced(by: target), tolerance: nil)
    }
}

@Observable
@MainActor
final class NotificationBellModel {
    struct MarkReadBadgeToken: Sendable {
        fileprivate let absoluteCountEpoch: UInt64
    }

    struct MarkAllReadToken: Sendable {
        fileprivate let absoluteCountEpoch: UInt64
        fileprivate let refreshSequence: UInt64
    }

    static let pollInterval: Duration = .seconds(60)

    private(set) var unreadCount: Int = 0
    private(set) var isRefreshing: Bool = false

    @ObservationIgnored let repository: NotificationsRepository
    @ObservationIgnored private let driver: any NotificationClockDriver
    @ObservationIgnored private let interval: Duration
    @ObservationIgnored private let realtimeHub: RealtimeHub?
    @ObservationIgnored private var syncGate: RealtimeSyncGate!
    @ObservationIgnored private var isActive: Bool = false
    @ObservationIgnored private var isSceneActive: Bool = true
    @ObservationIgnored private var pollTask: Task<Void, Never>?
    @ObservationIgnored private var realtimeTask: Task<Void, Never>?
    @ObservationIgnored private var generation: UInt64 = 0
    @ObservationIgnored private var absoluteCountEpoch: UInt64 = 0
    @ObservationIgnored private var readMutationEpoch: UInt64 = 0
    @ObservationIgnored private var latestRefreshSequence: UInt64 = 0
    @ObservationIgnored private var lastCommittedRefreshSequence: UInt64 = 0
    @ObservationIgnored private var activeRefreshCount: Int = 0
    @ObservationIgnored private var appliedReadIds: Set<String> = []

    init(
        repository: NotificationsRepository,
        clock: any Clock<Duration> = ContinuousClock(),
        interval: Duration = NotificationBellModel.pollInterval,
        realtimeHub: RealtimeHub? = nil
    ) {
        self.repository = repository
        self.driver = Self.makeDriver(clock)
        self.interval = interval
        self.realtimeHub = realtimeHub
        self.syncGate = RealtimeSyncGate { [weak self] _, _ in
            await self?.executeUnreadRefresh()
        }
    }

    private static func makeDriver<C: Clock>(_ clock: C) -> any NotificationClockDriver where C.Duration == Duration {
        TypedNotificationClockDriver(clock)
    }

    var badgeText: String? {
        NotificationFormat.badgeText(unreadCount: unreadCount)
    }

    func start(isSceneActive: Bool = true) {
        self.isActive = true
        self.isSceneActive = isSceneActive
        if isSceneActive {
            restartLoop(fetchImmediately: true)
        } else {
            cancelLoop()
        }
    }

    func stop() {
        isActive = false
        cancelLoop()
    }

    func setSceneActive(_ active: Bool) {
        let wasActive = isSceneActive
        isSceneActive = active
        guard isActive else { return }
        if !active {
            cancelLoop()
        } else if !wasActive || pollTask == nil {
            restartLoop(fetchImmediately: true)
        }
    }

    func requestSync(reason: SyncReason) {
        guard isActive || reason == .push else { return }
        syncGate.request(reason)
    }

    func handleForegroundPush() async {
        await syncGate.requestAndWait([.push])
    }

    func refreshUnreadCountNow() async {
        await syncGate.requestAndWait([.push])
    }

    private func executeUnreadRefresh() async {
        activeRefreshCount += 1
        isRefreshing = true
        defer {
            activeRefreshCount -= 1
            isRefreshing = activeRefreshCount > 0
        }

        while !Task.isCancelled {
            let mutationEpochAtStart = readMutationEpoch
            latestRefreshSequence &+= 1
            let refreshSequence = latestRefreshSequence
            do {
                let count = try await repository.unreadCount()
                guard !Task.isCancelled else { return }
                if readMutationEpoch != mutationEpochAtStart {
                    continue
                }
                guard refreshSequence >= lastCommittedRefreshSequence else {
                    return
                }
                lastCommittedRefreshSequence = refreshSequence
                unreadCount = max(0, count)
                absoluteCountEpoch &+= 1
                return
            } catch {
                return
            }
        }
    }

    func applyUnreadCount(_ count: Int) {
        unreadCount = max(0, count)
        absoluteCountEpoch &+= 1
    }

    func beginMarkRead() -> MarkReadBadgeToken {
        MarkReadBadgeToken(absoluteCountEpoch: absoluteCountEpoch)
    }

    func completeMarkRead(notificationId: String, token: MarkReadBadgeToken) async {
        guard appliedReadIds.insert(notificationId).inserted else {
            return
        }
        readMutationEpoch &+= 1
        if absoluteCountEpoch == token.absoluteCountEpoch {
            if unreadCount > 0 {
                unreadCount -= 1
            }
        } else {
            await executeUnreadRefresh()
        }
    }

    func beginMarkAllRead() -> MarkAllReadToken {
        MarkAllReadToken(
            absoluteCountEpoch: absoluteCountEpoch,
            refreshSequence: lastCommittedRefreshSequence
        )
    }

    func isMarkAllReadCurrent(_ token: MarkAllReadToken) -> Bool {
        absoluteCountEpoch == token.absoluteCountEpoch
            && lastCommittedRefreshSequence == token.refreshSequence
    }

    @discardableResult
    func completeMarkAllRead(token: MarkAllReadToken) -> Bool {
        guard isMarkAllReadCurrent(token) else {
            return false
        }
        clearUnread()
        return true
    }

    func clearUnread() {
        unreadCount = 0
        absoluteCountEpoch &+= 1
        readMutationEpoch &+= 1
    }

    private func cancelLoop() {
        generation &+= 1
        pollTask?.cancel()
        pollTask = nil
        realtimeTask?.cancel()
        realtimeTask = nil
    }

    private func restartLoop(fetchImmediately: Bool) {
        generation &+= 1
        let activeGen = generation
        pollTask?.cancel()
        realtimeTask?.cancel()
        realtimeTask = nil

        if let realtimeHub {
            realtimeTask = Task { @MainActor [weak self] in
                let stream = await realtimeHub.subscribe(topic: .learnerBell, key: nil)
                for await reasons in stream {
                    guard let self, !Task.isCancelled, self.generation == activeGen, self.isActive, self.isSceneActive else {
                        return
                    }
                    self.syncGate.request(reasons)
                }
            }
        }

        pollTask = Task { [weak self] in
            await self?.runLoop(generation: activeGen, fetchImmediately: fetchImmediately)
        }
    }

    private func runLoop(generation activeGen: UInt64, fetchImmediately: Bool) async {
        var shouldFetchNow = fetchImmediately

        while !Task.isCancelled {
            guard activeGen == self.generation, isActive, isSceneActive else {
                return
            }

            if !shouldFetchNow {
                let wakeAt = driver.elapsed() + interval
                do {
                    try await driver.sleep(untilElapsed: wakeAt)
                } catch {
                    return
                }
                guard !Task.isCancelled, activeGen == self.generation, isActive, isSceneActive else {
                    return
                }
            }
            shouldFetchNow = false

            await refreshUnreadCountNow()
        }
    }
}

@MainActor
final class NotificationBellRegistry {
    static let shared = NotificationBellRegistry()

    private final class WeakSessionBox {
        weak var value: SessionStore?
        init(_ value: SessionStore) { self.value = value }
    }

    private weak var activeSessionStore: SessionStore?
    private var activeAccountId: String?
    private var activeUsername: String?
    private var activeModel: NotificationBellModel?
    private var hookedSessions: [WeakSessionBox] = []

    func model(sessionStore: SessionStore) -> NotificationBellModel {
        installSessionHooksIfNeeded(on: sessionStore)
        let currentAccount = Self.trimmed(sessionStore.currentAccountId)
        let currentUsername = Self.trimmed(sessionStore.currentUsername)?.lowercased()

        if let existing = activeModel,
           activeSessionStore === sessionStore,
           activeAccountId == currentAccount,
           activeUsername == currentUsername
        {
            return existing
        }

        activeModel?.stop()
        let created = NotificationBellModel(
            repository: NotificationsRepository(apiClient: sessionStore.apiClient),
            realtimeHub: sessionStore.realtimeHub
        )
        activeSessionStore = sessionStore
        activeAccountId = currentAccount
        activeUsername = currentUsername
        activeModel = created
        return created
    }

    func reset() {
        activeModel?.stop()
        activeModel = nil
        activeSessionStore = nil
        activeAccountId = nil
        activeUsername = nil
    }

    private func installSessionHooksIfNeeded(on sessionStore: SessionStore) {
        hookedSessions.removeAll { $0.value == nil }
        guard !hookedSessions.contains(where: { $0.value === sessionStore }) else {
            return
        }
        hookedSessions.append(WeakSessionBox(sessionStore))

        let previousCleared = sessionStore.onSessionCleared
        sessionStore.onSessionCleared = {
            previousCleared?()
            NotificationBellRegistry.shared.reset()
        }

        let previousReplaced = sessionStore.onSessionReplaced
        sessionStore.onSessionReplaced = {
            previousReplaced?()
            NotificationBellRegistry.shared.reset()
        }
    }

    private static func trimmed(_ value: String?) -> String? {
        guard let value = value?.trimmingCharacters(in: .whitespacesAndNewlines), !value.isEmpty else {
            return nil
        }
        return value
    }
}
