import Foundation

@MainActor
final class RealtimeSyncGate {
    private let load: @MainActor (_ generation: UInt64, _ reasons: [SyncReason]) async -> Void
    private var isRunning = false
    private var pendingReasons: [SyncReason] = []
    private var waiters: [CheckedContinuation<Void, Never>] = []
    private var generation: UInt64 = 0
    private var disposed = false
    private var activeTask: Task<Void, Never>?

    init(load: @escaping @MainActor (_ generation: UInt64, _ reasons: [SyncReason]) async -> Void) {
        self.load = load
    }

    var currentGeneration: UInt64 {
        generation
    }

    func isCurrent(_ candidate: UInt64) -> Bool {
        !disposed && candidate == generation
    }

    func request(_ reasons: [SyncReason]) {
        guard !disposed, !reasons.isEmpty else { return }
        appendReasons(reasons)
        startLoopIfNeeded()
    }

    func request(_ reason: SyncReason) {
        request([reason])
    }

    func requestAndWait(_ reasons: [SyncReason]) async {
        guard !disposed, !reasons.isEmpty else { return }
        appendReasons(reasons)
        startLoopIfNeeded()
        await withCheckedContinuation { continuation in
            if !isRunning && pendingReasons.isEmpty {
                continuation.resume()
            } else {
                waiters.append(continuation)
            }
        }
    }

    func reset() {
        generation &+= 1
        pendingReasons.removeAll()
        activeTask?.cancel()
        activeTask = nil
        isRunning = false
        resumeWaiters()
    }

    func dispose() {
        disposed = true
        reset()
    }

    private func appendReasons(_ reasons: [SyncReason]) {
        for reason in reasons where !pendingReasons.contains(reason) {
            pendingReasons.append(reason)
        }
    }

    private func startLoopIfNeeded() {
        guard !isRunning else { return }
        isRunning = true
        activeTask = Task { @MainActor [weak self] in
            await self?.drainLoop()
        }
    }

    private func drainLoop() async {
        while !disposed && !Task.isCancelled && !pendingReasons.isEmpty {
            let batch = pendingReasons
            pendingReasons.removeAll()
            generation &+= 1
            let activeGen = generation
            await load(activeGen, batch)
        }
        isRunning = false
        activeTask = nil
        resumeWaiters()
    }

    private func resumeWaiters() {
        guard !waiters.isEmpty else { return }
        let pending = waiters
        waiters.removeAll()
        for waiter in pending {
            waiter.resume()
        }
    }
}
