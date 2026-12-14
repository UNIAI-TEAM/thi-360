import Foundation
import Security

struct ActivePushRegistration: Codable, Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    let sessionId: String
    let accountId: String?
    let token: String
    let apnsEnvironment: APSEnvironment
    let registrationVersion: Int32
    let appVersion: String?
    let appLocale: String?
    let sequence: Int64

    var description: String {
        "ActivePushRegistration(sessionId: \(sessionId), version: \(registrationVersion), env: \(apnsEnvironment.rawValue), seq: \(sequence), token: <redacted>)"
    }

    var debugDescription: String { description }
}

struct PendingPushPut: Codable, Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    let sessionId: String
    let accountId: String?
    let sequence: Int64
    let token: String
    let apnsEnvironment: APSEnvironment
    let appVersion: String?
    let appLocale: String?

    var description: String {
        "PendingPushPut(sessionId: \(sessionId), seq: \(sequence), env: \(apnsEnvironment.rawValue), token: <redacted>)"
    }

    var debugDescription: String { description }
}

struct PendingPushUnregister: Codable, Equatable, Sendable {
    let sessionId: String
    let registrationVersion: Int32?
}

struct PushPersistedState: Codable, Equatable, Sendable {
    let installationId: String
    var activeRegistration: ActivePushRegistration?
    var pendingPut: PendingPushPut?
    var pendingUnregister: PendingPushUnregister?

    init(
        installationId: String,
        activeRegistration: ActivePushRegistration? = nil,
        pendingPut: PendingPushPut? = nil,
        pendingUnregister: PendingPushUnregister? = nil
    ) {
        self.installationId = installationId
        self.activeRegistration = activeRegistration
        self.pendingPut = pendingPut
        self.pendingUnregister = pendingUnregister
    }
}

protocol PushStateStoring: Sendable {
    func read(expectedInstallationId: String) -> PushPersistedState?
    func write(_ state: PushPersistedState)
    func clear()
}

final class KeychainPushStateStore: PushStateStoring, @unchecked Sendable {
    static let defaultService = "vn.unicom.thi360.push"
    static let defaultAccount = "push-registration-state"

    let service: String
    let account: String

    init(
        service: String = KeychainPushStateStore.defaultService,
        account: String = KeychainPushStateStore.defaultAccount
    ) {
        self.service = service
        self.account = account
    }

    func read(expectedInstallationId: String) -> PushPersistedState? {
        var query = baseQuery()
        query[kSecReturnData as String] = kCFBooleanTrue
        query[kSecMatchLimit as String] = kSecMatchLimitOne

        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        guard status == errSecSuccess,
              let data = item as? Data,
              let decoded = try? JSONDecoder().decode(PushPersistedState.self, from: data)
        else {
            return nil
        }

        if decoded.installationId != expectedInstallationId {
            clear()
            return nil
        }
        return decoded
    }

    func write(_ state: PushPersistedState) {
        guard let data = try? JSONEncoder().encode(state) else { return }
        _ = SecItemDelete(baseQuery() as CFDictionary)
        var addQuery = baseQuery()
        addQuery[kSecValueData as String] = data
        addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        _ = SecItemAdd(addQuery as CFDictionary, nil)
    }

    func clear() {
        _ = SecItemDelete(baseQuery() as CFDictionary)
    }

    private func baseQuery() -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
    }
}

final class InMemoryPushStateStore: PushStateStoring, @unchecked Sendable {
    private let lock = NSLock()
    private var state: PushPersistedState?

    init(initialState: PushPersistedState? = nil) {
        self.state = initialState
    }

    func read(expectedInstallationId: String) -> PushPersistedState? {
        lock.lock()
        defer { lock.unlock() }
        guard let stored = state else { return nil }
        if stored.installationId != expectedInstallationId {
            state = nil
            return nil
        }
        return stored
    }

    func write(_ state: PushPersistedState) {
        lock.lock()
        defer { lock.unlock() }
        self.state = state
    }

    func clear() {
        lock.lock()
        defer { lock.unlock() }
        state = nil
    }
}
