import Foundation

private final class SubscriptionToken: @unchecked Sendable {
    private let onDeinit: @Sendable () -> Void

    init(onDeinit: @escaping @Sendable () -> Void) {
        self.onDeinit = onDeinit
    }

    deinit {
        onDeinit()
    }
}

private final class SubscriptionChannel: @unchecked Sendable {
    private let lock = NSLock()
    private var pending: [[SyncReason]] = []
    private var waiter: CheckedContinuation<[SyncReason]?, Never>?
    private var terminated = false
    private var notifiedTermination = false
    private let onTerminate: (@Sendable () -> Void)?

    init(onTerminate: (@Sendable () -> Void)? = nil) {
        self.onTerminate = onTerminate
    }

    func yield(_ reasons: [SyncReason]) {
        let cont: CheckedContinuation<[SyncReason]?, Never>? = lock.withLock {
            guard !terminated else { return nil }
            if let existing = waiter {
                waiter = nil
                return existing
            }
            pending.append(reasons)
            return nil
        }
        cont?.resume(returning: reasons)
    }

    func finish(clearBuffer: Bool, notify: Bool = false) {
        let (cont, callback): (CheckedContinuation<[SyncReason]?, Never>?, (@Sendable () -> Void)?) = lock.withLock {
            terminated = true
            if clearBuffer {
                pending.removeAll()
            }
            let existing = waiter
            waiter = nil
            var cb: (@Sendable () -> Void)?
            if notify && !notifiedTermination {
                notifiedTermination = true
                cb = onTerminate
            }
            return (existing, cb)
        }
        cont?.resume(returning: nil)
        callback?()
    }

    func next() async -> [SyncReason]? {
        enum Immediate {
            case value([SyncReason]?)
            case suspend
        }
        let immediate: Immediate = lock.withLock {
            if Task.isCancelled {
                terminated = true
                pending.removeAll()
                return .value(nil)
            }
            if !pending.isEmpty {
                return .value(pending.removeFirst())
            }
            if terminated {
                return .value(nil)
            }
            return .suspend
        }
        if case let .value(val) = immediate {
            return val
        }

        return await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                enum Action {
                    case resume([SyncReason]?)
                    case wait
                }
                let action: Action = lock.withLock {
                    if Task.isCancelled {
                        terminated = true
                        pending.removeAll()
                        return .resume(nil)
                    }
                    if !pending.isEmpty {
                        return .resume(pending.removeFirst())
                    }
                    if terminated {
                        return .resume(nil)
                    }
                    waiter = continuation
                    return .wait
                }
                if case let .resume(val) = action {
                    continuation.resume(returning: val)
                }
            }
        } onCancel: {
            self.finish(clearBuffer: true, notify: true)
        }
    }
}

actor RealtimeHub {
    static let readyTimeout: Duration = .seconds(10)
    static let silenceTimeout: Duration = .seconds(60)
    static let reconnectDelays: [Duration] = [.seconds(5), .seconds(10), .seconds(30), .seconds(60)]

    private struct Subscription {
        let topic: RealtimeTopic
        let key: String?
        let channel: SubscriptionChannel
    }

    private let openStream: RealtimeStreamOpener
    private let clock: any RealtimeClock
    private let onMismatch: (@Sendable () -> Void)?

    private var session: RealtimeSessionContext?
    private var lastAuthenticatedAccountId: String?
    private var isForeground: Bool = true
    private var currentHealth: Health = .idle
    private var subscriptions: [UUID: Subscription] = [:]
    private var healthContinuations: [UUID: AsyncStream<Health>.Continuation] = [:]

    private var connectionGeneration: UInt64 = 0
    private var streamTask: Task<Void, Never>?
    private var activeClose: (@Sendable () -> Void)?
    private var readyTimerTask: Task<Void, Never>?
    private var silenceTimerTask: Task<Void, Never>?
    private var reconnectTask: Task<Void, Never>?
    private var reconnectAttempt: Int = 0

    private var forbiddenEpoch: UInt64?
    private var evictedAwaitingForegroundCycle: Bool = false
    private var sawBackgroundSinceEvicted: Bool = false

    init(
        openStream: @escaping RealtimeStreamOpener,
        clock: any RealtimeClock = SystemRealtimeClock(),
        initiallyForeground: Bool = true,
        onMismatch: (@Sendable () -> Void)? = nil
    ) {
        self.openStream = openStream
        self.clock = clock
        self.isForeground = initiallyForeground
        self.onMismatch = onMismatch
    }

    func health() -> Health {
        currentHealth
    }

    func subscriberCount() -> Int {
        subscriptions.count
    }

    func setSession(_ nextSession: RealtimeSessionContext?, invalidateSubscribers: Bool = false) {
        let accountChanged = nextSession != nil
            && lastAuthenticatedAccountId != nil
            && nextSession?.accountId != lastAuthenticatedAccountId

        if invalidateSubscribers || accountChanged {
            finishAllSubscriptions()
            if invalidateSubscribers {
                lastAuthenticatedAccountId = nil
                forbiddenEpoch = nil
                evictedAwaitingForegroundCycle = false
                sawBackgroundSinceEvicted = false
            }
        }

        if let nextSession {
            lastAuthenticatedAccountId = nextSession.accountId
        }

        if session == nextSession && !invalidateSubscribers {
            return
        }
        let epochChanged = session?.epoch != nextSession?.epoch
        session = nextSession

        if nextSession == nil || epochChanged || invalidateSubscribers {
            teardownConnection(resetReconnect: true)
            if epochChanged || invalidateSubscribers {
                forbiddenEpoch = nil
                evictedAwaitingForegroundCycle = false
                sawBackgroundSinceEvicted = false
            }
            setHealth(.idle)
        }

        evaluateConnection()
    }

    func setForeground(_ active: Bool) {
        guard isForeground != active else { return }
        isForeground = active

        if !active {
            if evictedAwaitingForegroundCycle {
                sawBackgroundSinceEvicted = true
            }
            // Cancel any sleeping reconnect timer while backgrounded without resetting the backoff step.
            reconnectTask?.cancel()
            reconnectTask = nil
            teardownConnection(resetReconnect: false)
            setHealth(.idle)
            return
        }

        if evictedAwaitingForegroundCycle && sawBackgroundSinceEvicted {
            evictedAwaitingForegroundCycle = false
            sawBackgroundSinceEvicted = false
            reconnectAttempt = 0
        }

        reconnectTask?.cancel()
        reconnectTask = nil
        evaluateConnection()
    }

    func subscribe(topic: RealtimeTopic, key: String? = nil) -> AsyncStream<[SyncReason]> {
        let id = UUID()
        let channel = SubscriptionChannel(onTerminate: { [weak self] in
            Task {
                await self?.removeSubscription(id)
            }
        })
        let token = SubscriptionToken {
            channel.finish(clearBuffer: true, notify: true)
        }
        subscriptions[id] = Subscription(topic: topic, key: key, channel: channel)
        evaluateConnection()
        return AsyncStream(unfolding: {
            _ = token
            return await channel.next()
        }, onCancel: {
            channel.finish(clearBuffer: true, notify: true)
        })
    }

    func healthStream() -> AsyncStream<Health> {
        let id = UUID()
        return AsyncStream { continuation in
            self.healthContinuations[id] = continuation
            continuation.yield(self.currentHealth)
            continuation.onTermination = { [weak self] _ in
                Task {
                    await self?.removeHealthContinuation(id)
                }
            }
        }
    }

    func stop() {
        finishAllSubscriptions()
        teardownConnection(resetReconnect: true)
        session = nil
        lastAuthenticatedAccountId = nil
        forbiddenEpoch = nil
        evictedAwaitingForegroundCycle = false
        sawBackgroundSinceEvicted = false
        setHealth(.idle)
    }

    private func finishAllSubscriptions() {
        let active = subscriptions.values
        subscriptions.removeAll()
        for sub in active {
            // Discard buffered signals from the ending account/session so stale subscribers never wake after switch.
            sub.channel.finish(clearBuffer: true)
        }
    }

    private func removeSubscription(_ id: UUID) {
        guard subscriptions.removeValue(forKey: id) != nil else { return }
        if subscriptions.isEmpty {
            teardownConnection(resetReconnect: true)
            setHealth(.idle)
        }
    }

    private func removeHealthContinuation(_ id: UUID) {
        healthContinuations.removeValue(forKey: id)
    }

    private func setHealth(_ next: Health) {
        guard currentHealth != next else { return }
        currentHealth = next
        for continuation in healthContinuations.values {
            continuation.yield(next)
        }
    }

    private var canConnect: Bool {
        guard isForeground,
              !subscriptions.isEmpty,
              let session,
              !session.accountId.isEmpty,
              !session.principal.isEmpty
        else {
            return false
        }
        if let forbiddenEpoch, forbiddenEpoch == session.epoch {
            return false
        }
        if evictedAwaitingForegroundCycle {
            return false
        }
        return true
    }

    private func evaluateConnection() {
        guard canConnect else {
            return
        }
        guard streamTask == nil, reconnectTask == nil else {
            return
        }
        startConnection()
    }

    private func startConnection() {
        guard let activeSession = session, canConnect else { return }
        teardownConnection(resetReconnect: false)
        connectionGeneration &+= 1
        let gen = connectionGeneration
        setHealth(.connecting)

        streamTask = Task { [weak self] in
            await self?.runConnection(generation: gen, expectedSession: activeSession)
        }
    }

    private func runConnection(generation gen: UInt64, expectedSession: RealtimeSessionContext) async {
        // Start the 10s ready timeout before openStream so proxies buffering response headers still fall back at 10s.
        startReadyTimer(generation: gen)
        do {
            let result = try await openStream(expectedSession)
            guard !Task.isCancelled,
                  gen == connectionGeneration,
                  isForeground,
                  !subscriptions.isEmpty,
                  session == expectedSession
            else {
                if case let .open(_, _, close) = result {
                    close()
                }
                return
            }

            switch result {
            case let .open(headerPrincipal, frames, close):
                if let headerPrincipal, !headerPrincipal.isEmpty, headerPrincipal != expectedSession.principal {
                    close()
                    handleMismatch(generation: gen)
                    return
                }
                activeClose = close

                do {
                    for try await frame in frames {
                        guard !Task.isCancelled,
                              gen == connectionGeneration,
                              isForeground,
                              session == expectedSession
                        else {
                            close()
                            return
                        }
                        let shouldContinue = handleFrame(frame, generation: gen)
                        if !shouldContinue {
                            return
                        }
                    }
                    guard !Task.isCancelled, gen == connectionGeneration else { return }
                    handleStreamEnded(generation: gen, reason: .eof)
                } catch is CancellationError {
                    return
                } catch {
                    guard !Task.isCancelled, gen == connectionGeneration else { return }
                    handleStreamEnded(generation: gen, reason: .error)
                }

            case let .rejected(statusCode, _):
                if statusCode == 403 {
                    teardownConnection(resetReconnect: true)
                    forbiddenEpoch = expectedSession.epoch
                    setHealth(.unhealthy(.forbidden))
                } else if statusCode == 401 {
                    handleStreamEnded(generation: gen, reason: .closed)
                } else {
                    handleStreamEnded(generation: gen, reason: .error)
                }

            case .mismatch:
                handleMismatch(generation: gen)
            }
        } catch is CancellationError {
            return
        } catch let principalError as PrincipalError {
            guard gen == connectionGeneration else { return }
            switch principalError {
            case .mismatch:
                handleMismatch(generation: gen)
            case .staleSessionEpoch, .missingPrincipal:
                teardownConnection(resetReconnect: true)
                setHealth(.idle)
            }
        } catch {
            guard !Task.isCancelled, gen == connectionGeneration else { return }
            handleStreamEnded(generation: gen, reason: .error)
        }
    }

    private func handleFrame(_ frame: SseFrame, generation gen: UInt64) -> Bool {
        switch frame.event {
        case "ready":
            readyTimerTask?.cancel()
            readyTimerTask = nil
            reconnectAttempt = 0
            let now = clock.now
            setHealth(.healthy(lastFrameAt: now))
            resetSilenceTimer(generation: gen)
            broadcastToAll([.ready])
            return true

        case "ping":
            if currentHealth.isHealthy {
                currentHealth = .healthy(lastFrameAt: clock.now)
                resetSilenceTimer(generation: gen)
            }
            return true

        case "resync":
            if currentHealth.isHealthy {
                currentHealth = .healthy(lastFrameAt: clock.now)
                resetSilenceTimer(generation: gen)
            }
            broadcastToAll([.resync])
            return true

        case "evicted":
            teardownConnection(resetReconnect: true)
            evictedAwaitingForegroundCycle = true
            sawBackgroundSinceEvicted = false
            setHealth(.unhealthy(.evicted))
            return false

        default:
            if currentHealth.isHealthy {
                currentHealth = .healthy(lastFrameAt: clock.now)
                resetSilenceTimer(generation: gen)
            }
            if let topic = RealtimeTopic(rawValue: frame.event) {
                for sub in subscriptions.values where sub.topic == topic {
                    if sub.key == nil || frame.key == nil || sub.key == frame.key {
                        sub.channel.yield([.signal])
                    }
                }
            }
            return true
        }
    }

    private func broadcastToAll(_ reasons: [SyncReason]) {
        for sub in subscriptions.values {
            sub.channel.yield(reasons)
        }
    }

    private func startReadyTimer(generation gen: UInt64) {
        readyTimerTask?.cancel()
        readyTimerTask = Task { [weak self] in
            guard let self else { return }
            do {
                try await self.clock.sleep(for: Self.readyTimeout)
            } catch {
                return
            }
            await self.handleReadyTimeout(generation: gen)
        }
    }

    private func handleReadyTimeout(generation gen: UInt64) {
        guard gen == connectionGeneration, !currentHealth.isHealthy else { return }
        handleStreamEnded(generation: gen, reason: .readyTimeout)
    }

    private func resetSilenceTimer(generation gen: UInt64) {
        silenceTimerTask?.cancel()
        silenceTimerTask = Task { [weak self] in
            guard let self else { return }
            do {
                try await self.clock.sleep(for: Self.silenceTimeout)
            } catch {
                return
            }
            await self.handleSilenceTimeout(generation: gen)
        }
    }

    private func handleSilenceTimeout(generation gen: UInt64) {
        guard gen == connectionGeneration, currentHealth.isHealthy else { return }
        handleStreamEnded(generation: gen, reason: .silent)
    }

    private func handleStreamEnded(generation gen: UInt64, reason: UnhealthyReason) {
        guard gen == connectionGeneration else { return }
        teardownConnection(resetReconnect: false)
        setHealth(.unhealthy(reason))
        if canConnect {
            scheduleReconnect()
        }
    }

    private func handleMismatch(generation gen: UInt64) {
        guard gen == connectionGeneration else { return }
        teardownConnection(resetReconnect: true)
        session = nil
        setHealth(.unhealthy(.closed))
        onMismatch?()
    }

    private func scheduleReconnect() {
        guard reconnectTask == nil, canConnect else { return }
        let idx = min(reconnectAttempt, Self.reconnectDelays.count - 1)
        let delay = Self.reconnectDelays[idx]
        reconnectAttempt += 1

        let expectedSession = session
        reconnectTask = Task { [weak self] in
            guard let self else { return }
            do {
                try await self.clock.sleep(for: delay)
            } catch {
                return
            }
            await self.fireReconnect(expectedSession: expectedSession)
        }
    }

    private func fireReconnect(expectedSession: RealtimeSessionContext?) {
        reconnectTask = nil
        guard session == expectedSession, canConnect else { return }
        startConnection()
    }

    private func teardownConnection(resetReconnect: Bool) {
        connectionGeneration &+= 1
        readyTimerTask?.cancel()
        readyTimerTask = nil
        silenceTimerTask?.cancel()
        silenceTimerTask = nil
        let close = activeClose
        activeClose = nil
        close?()
        streamTask?.cancel()
        streamTask = nil
        if resetReconnect {
            reconnectTask?.cancel()
            reconnectTask = nil
            reconnectAttempt = 0
        }
    }
}
