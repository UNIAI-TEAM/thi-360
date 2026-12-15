import Foundation

private final class SubscriptionToken: @unchecked Sendable {
    private let channel: SubscriptionChannel

    init(channel: SubscriptionChannel) {
        self.channel = channel
    }

    func next() async -> [SyncReason]? {
        await channel.next()
    }

    deinit {
        channel.finish(clearBuffer: true, notify: true)
    }
}

private final class WeakRealtimeHub: @unchecked Sendable {
    weak var value: RealtimeHub?

    init(_ value: RealtimeHub) {
        self.value = value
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

    private struct Subscription: Sendable {
        let topic: RealtimeTopic
        let key: String?
        let channel: SubscriptionChannel
    }

    private enum StreamAcceptDecision: Sendable {
        case stop
        case consume(AsyncThrowingStream<SseFrame, Error>, @Sendable () -> Void)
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

    deinit {
        for sub in subscriptions.values {
            sub.channel.finish(clearBuffer: true)
        }
        for continuation in healthContinuations.values {
            continuation.onTermination = nil
            continuation.finish()
        }
        activeClose?()
        readyTimerTask?.cancel()
        silenceTimerTask?.cancel()
        reconnectTask?.cancel()
        streamTask?.cancel()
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
        let token = SubscriptionToken(channel: channel)
        subscriptions[id] = Subscription(topic: topic, key: key, channel: channel)
        evaluateConnection()
        return AsyncStream(unfolding: {
            await token.next()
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
        // Start the 10s ready timeout before openStream so proxies buffering response headers still fall back at 10s.
        startReadyTimer(generation: gen)

        streamTask = Self.makeConnectionTask(
            weakHub: WeakRealtimeHub(self),
            openStream: openStream,
            generation: gen,
            expectedSession: activeSession
        )
    }

    private func isGenerationCurrent(_ gen: UInt64) -> Bool {
        gen == connectionGeneration
    }

    private static func makeConnectionTask(
        weakHub: WeakRealtimeHub,
        openStream: @escaping RealtimeStreamOpener,
        generation gen: UInt64,
        expectedSession: RealtimeSessionContext
    ) -> Task<Void, Never> {
        Task {
            await driveConnection(
                weakHub: weakHub,
                openStream: openStream,
                generation: gen,
                expectedSession: expectedSession
            )
        }
    }

    private static func driveConnection(
        weakHub: WeakRealtimeHub,
        openStream: @escaping RealtimeStreamOpener,
        generation gen: UInt64,
        expectedSession: RealtimeSessionContext
    ) async {
        guard !Task.isCancelled, await weakHub.value?.isGenerationCurrent(gen) == true else {
            return
        }
        do {
            let result = try await openStream(expectedSession)
            guard let decision = await weakHub.value?.acceptOpenedStream(
                result,
                generation: gen,
                expectedSession: expectedSession
            ) else {
                if case let .open(_, _, close) = result {
                    close()
                }
                return
            }

            guard case let .consume(frames, close) = decision else {
                return
            }

            do {
                for try await frame in frames {
                    let shouldContinue = await weakHub.value?.consumeFrame(
                        frame,
                        generation: gen,
                        expectedSession: expectedSession
                    ) ?? false
                    if !shouldContinue {
                        close()
                        return
                    }
                }
                guard !Task.isCancelled else { return }
                await weakHub.value?.handleStreamEnded(generation: gen, reason: .eof)
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                await weakHub.value?.handleStreamEnded(generation: gen, reason: .error)
            }
        } catch is CancellationError {
            return
        } catch let principalError as PrincipalError {
            await weakHub.value?.handlePrincipalError(principalError, generation: gen)
        } catch {
            guard !Task.isCancelled else { return }
            await weakHub.value?.handleStreamEnded(generation: gen, reason: .error)
        }
    }

    private func acceptOpenedStream(
        _ result: RealtimeStreamOpenResult,
        generation gen: UInt64,
        expectedSession: RealtimeSessionContext
    ) -> StreamAcceptDecision {
        guard !Task.isCancelled,
              gen == connectionGeneration,
              isForeground,
              !subscriptions.isEmpty,
              session == expectedSession
        else {
            if case let .open(_, _, close) = result {
                close()
            }
            return .stop
        }

        switch result {
        case let .open(headerPrincipal, frames, close):
            if let headerPrincipal, !headerPrincipal.isEmpty, headerPrincipal != expectedSession.principal {
                close()
                handleMismatch(generation: gen)
                return .stop
            }
            activeClose = close
            return .consume(frames, close)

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
            return .stop

        case .mismatch:
            handleMismatch(generation: gen)
            return .stop
        }
    }

    private func consumeFrame(
        _ frame: SseFrame,
        generation gen: UInt64,
        expectedSession: RealtimeSessionContext
    ) -> Bool {
        guard !Task.isCancelled,
              gen == connectionGeneration,
              isForeground,
              session == expectedSession
        else {
            return false
        }
        return handleFrame(frame, generation: gen)
    }

    private func handlePrincipalError(_ principalError: PrincipalError, generation gen: UInt64) {
        guard gen == connectionGeneration else { return }
        switch principalError {
        case .mismatch:
            handleMismatch(generation: gen)
        case .staleSessionEpoch, .missingPrincipal:
            teardownConnection(resetReconnect: true)
            setHealth(.idle)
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
        guard gen == connectionGeneration else { return }
        readyTimerTask?.cancel()
        let clock = self.clock
        readyTimerTask = Task { [weak self] in
            do {
                try await clock.sleep(for: Self.readyTimeout)
            } catch {
                return
            }
            await self?.handleReadyTimeout(generation: gen)
        }
    }

    private func handleReadyTimeout(generation gen: UInt64) {
        guard gen == connectionGeneration, !currentHealth.isHealthy else { return }
        handleStreamEnded(generation: gen, reason: .readyTimeout)
    }

    private func resetSilenceTimer(generation gen: UInt64) {
        silenceTimerTask?.cancel()
        let clock = self.clock
        silenceTimerTask = Task { [weak self] in
            do {
                try await clock.sleep(for: Self.silenceTimeout)
            } catch {
                return
            }
            await self?.handleSilenceTimeout(generation: gen)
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
        let clock = self.clock
        reconnectTask = Task { [weak self] in
            do {
                try await clock.sleep(for: delay)
            } catch {
                return
            }
            await self?.fireReconnect(expectedSession: expectedSession)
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
