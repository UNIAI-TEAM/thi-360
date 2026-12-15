import Foundation
import Observation
import SwiftUI
@testable import Thi360

final class StubAppVersionPolicyGateway: AppVersionPolicyGateway, @unchecked Sendable {
    private let lock = NSLock()
    private var handler: @Sendable () async throws -> AppVersionPolicy
    private var calls: Int = 0

    init(policy: AppVersionPolicy) {
        self.handler = { policy }
    }

    init(handler: @escaping @Sendable () async throws -> AppVersionPolicy) {
        self.handler = handler
    }

    func setHandler(_ handler: @escaping @Sendable () async throws -> AppVersionPolicy) {
        lock.lock()
        self.handler = handler
        lock.unlock()
    }

    var callCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return calls
    }

    func fetchPolicy() async throws -> AppVersionPolicy {
        let currentHandler: @Sendable () async throws -> AppVersionPolicy = lock.withLock {
            calls += 1
            return handler
        }
        return try await currentHandler()
    }
}

@MainActor
final class InMemoryAppUpdateSnoozeStore: AppUpdateSnoozeStoring {
    private(set) var stored: UpdateReminderSnooze?
    private(set) var saveCount: Int = 0

    init(initial: UpdateReminderSnooze? = nil) {
        self.stored = initial
    }

    func read() -> UpdateReminderSnooze? {
        stored
    }

    func save(_ snooze: UpdateReminderSnooze) {
        saveCount += 1
        stored = snooze
    }
}

@MainActor
final class RecordingAppStoreLauncher: AppStoreLaunching {
    private(set) var openCount: Int = 0

    func openAppStore() {
        openCount += 1
    }
}

actor AppUpdateAsyncGate {
    private var entered = false
    private var released = false
    private var enteredWaiters: [CheckedContinuation<Void, Never>] = []
    private var releaseWaiters: [CheckedContinuation<Void, Never>] = []

    func enterAndWait() async {
        entered = true
        let waiters = enteredWaiters
        enteredWaiters.removeAll()
        for waiter in waiters {
            waiter.resume()
        }
        guard !released else { return }
        await withCheckedContinuation { continuation in
            releaseWaiters.append(continuation)
        }
    }

    func waitUntilEntered() async {
        guard !entered else { return }
        await withCheckedContinuation { continuation in
            enteredWaiters.append(continuation)
        }
    }

    func release() {
        released = true
        let waiters = releaseWaiters
        releaseWaiters.removeAll()
        for waiter in waiters {
            waiter.resume()
        }
    }
}

@Observable
@MainActor
final class TestScenePhaseDriver {
    var phase: ScenePhase

    init(phase: ScenePhase = .active) {
        self.phase = phase
    }
}

struct TestScenePhaseHost<Content: View>: View {
    @Bindable var driver: TestScenePhaseDriver
    @ViewBuilder let content: () -> Content

    var body: some View {
        content()
            .environment(\.scenePhase, driver.phase)
    }
}
