import Foundation

@MainActor
final class RealtimeSyncGate {
    private let load: @MainActor (_ generation: UInt64, _ reasons: [SyncReason]) async -> Void
    private var isRunning = false
    private var pendingReasons: [SyncReason] = []
    private var waiters: [UUID: CheckedContinuation<Void, Never>] = [:]
    private var generation: UInt64 = 0
    private var loopGeneration: UInt64 = 0
    private var disposed = false
    private var activeTask: Task<Void, Never>?

    init(load: @escaping @MainActor (_ generation: UInt64, _ reasons: [SyncReason]) async -> Void) {
        self.load = load
    }

    var currentGeneration: UInt64 {
        generation
    }

    var isBusy: Bool {
        isRunning || !pendingReasons.isEmpty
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
        guard !disposed, !reasons.isEmpty, !Task.isCancelled else { return }
        appendReasons(reasons)
        startLoopIfNeeded()

        let waiterId = UUID()
        await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                if Task.isCancelled || disposed || (!isRunning && pendingReasons.isEmpty) {
                    continuation.resume()
                } else {
                    waiters[waiterId] = continuation
                }
            }
        } onCancel: { [weak self] in
            Task { @MainActor [weak self] in
                self?.cancelWaiter(id: waiterId)
            }
        }
    }

    func reset() {
        loopGeneration &+= 1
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
        loopGeneration &+= 1
        let myLoopGen = loopGeneration
        isRunning = true
        activeTask = Task { @MainActor [weak self] in
            await self?.drainLoop(loopGen: myLoopGen)
        }
    }

    private func drainLoop(loopGen: UInt64) async {
        while !disposed && !Task.isCancelled && loopGen == loopGeneration && !pendingReasons.isEmpty {
            let batch = pendingReasons
            pendingReasons.removeAll()
            generation &+= 1
            let activeGen = generation
            await load(activeGen, batch)
        }
        guard loopGen == loopGeneration else { return }
        isRunning = false
        activeTask = nil
        resumeWaiters()
    }

    private func cancelWaiter(id: UUID) {
        if let waiter = waiters.removeValue(forKey: id) {
            waiter.resume()
        }
    }

    private func resumeWaiters() {
        guard !waiters.isEmpty else { return }
        let pending = Array(waiters.values)
        waiters.removeAll()
        for waiter in pending {
            waiter.resume()
        }
    }
}
