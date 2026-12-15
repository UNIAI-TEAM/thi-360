import Foundation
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

final class LockedBox<Value>: @unchecked Sendable {
    private let lock = NSLock()
    private var storage: Value

    init(_ value: Value) {
        self.storage = value
    }

    var value: Value {
        get { lock.withLock { storage } }
        set { lock.withLock { storage = newValue } }
    }

    func modify(_ transform: (inout Value) -> Void) {
        lock.withLock {
            transform(&storage)
        }
    }
}
