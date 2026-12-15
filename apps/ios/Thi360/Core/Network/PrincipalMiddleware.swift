import Foundation
import HTTPTypes
import OpenAPIRuntime

enum PrincipalError: Error, Equatable, Sendable {
    case staleSessionEpoch
    case mismatch(expected: String, received: String)
    case missingPrincipal
}

final class PrincipalHeaderBox: @unchecked Sendable {
    private let lock = NSLock()
    private var _value: String?

    var value: String? {
        lock.withLock { _value }
    }

    func set(_ newValue: String) {
        lock.withLock { _value = newValue }
    }
}

enum PrincipalHeaderCapture {
    @TaskLocal static var box: PrincipalHeaderBox?
}

final class PrincipalStore: @unchecked Sendable {
    private let lock = NSLock()
    private var boundPrincipal: String?
    private var sessionEpoch: UInt64 = 0
    private var mismatchListeners: [UUID: @Sendable () -> Void] = [:]
    private var epochListeners: [UUID: @Sendable (UInt64) -> Void] = [:]

    func current() -> String? {
        lock.withLock { boundPrincipal }
    }

    func epoch() -> UInt64 {
        lock.withLock { sessionEpoch }
    }

    @discardableResult
    func bind(_ principal: String) -> UInt64 {
        let trimmed = principal.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return epoch() }
        let (nextEpoch, listeners) = lock.withLock { () -> (UInt64, [@Sendable (UInt64) -> Void]) in
            boundPrincipal = trimmed
            sessionEpoch &+= 1
            return (sessionEpoch, Array(epochListeners.values))
        }
        for listener in listeners {
            listener(nextEpoch)
        }
        return nextEpoch
    }

    @discardableResult
    func bindIfUnbound(_ principal: String) -> Bool {
        let trimmed = principal.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        let result = lock.withLock { () -> (Bool, UInt64, [@Sendable (UInt64) -> Void]) in
            guard boundPrincipal == nil else {
                return (false, sessionEpoch, [])
            }
            boundPrincipal = trimmed
            sessionEpoch &+= 1
            return (true, sessionEpoch, Array(epochListeners.values))
        }
        if result.0 {
            for listener in result.2 {
                listener(result.1)
            }
        }
        return result.0
    }

    @discardableResult
    func reset() -> UInt64 {
        let (nextEpoch, listeners) = lock.withLock { () -> (UInt64, [@Sendable (UInt64) -> Void]) in
            boundPrincipal = nil
            sessionEpoch &+= 1
            return (sessionEpoch, Array(epochListeners.values))
        }
        for listener in listeners {
            listener(nextEpoch)
        }
        return nextEpoch
    }

    func reportMismatch(expected: String, received: String, requestEpoch: UInt64) {
        _ = expected
        _ = received
        let notification = lock.withLock { () -> (UInt64, [@Sendable () -> Void], [@Sendable (UInt64) -> Void])? in
            guard sessionEpoch == requestEpoch else { return nil }
            boundPrincipal = nil
            sessionEpoch &+= 1
            return (sessionEpoch, Array(mismatchListeners.values), Array(epochListeners.values))
        }
        guard let (nextEpoch, mismatches, epochs) = notification else { return }
        for listener in mismatches {
            listener()
        }
        for listener in epochs {
            listener(nextEpoch)
        }
    }

    @discardableResult
    func addMismatchListener(_ listener: @escaping @Sendable () -> Void) -> UUID {
        let id = UUID()
        lock.withLock { mismatchListeners[id] = listener }
        return id
    }

    func removeMismatchListener(_ id: UUID) {
        lock.withLock { _ = mismatchListeners.removeValue(forKey: id) }
    }

    @discardableResult
    func addEpochListener(_ listener: @escaping @Sendable (UInt64) -> Void) -> UUID {
        let id = UUID()
        lock.withLock { epochListeners[id] = listener }
        return id
    }

    func removeEpochListener(_ id: UUID) {
        lock.withLock { _ = epochListeners.removeValue(forKey: id) }
    }
}

struct PrincipalMiddleware: ClientMiddleware {
    static let headerField = HTTPField.Name("Thi360-Principal")!

    static let publicCacheableOperationIDs: Set<String> = AuthBearerMiddleware.publicOperationIDs.union([
        Operations.getStorefrontFilters.id,
        Operations.listStorefrontProducts.id,
        Operations.getStorefrontProduct.id,
        Operations.getOptions.id,
        Operations.getAvatar.id
    ])

    let store: PrincipalStore

    init(store: PrincipalStore) {
        self.store = store
    }

    func intercept(
        _ request: HTTPRequest,
        body: HTTPBody?,
        baseURL: URL,
        operationID: String,
        next: @Sendable (HTTPRequest, HTTPBody?, URL) async throws -> (HTTPResponse, HTTPBody?)
    ) async throws -> (HTTPResponse, HTTPBody?) {
        guard !Self.publicCacheableOperationIDs.contains(operationID) else {
            return try await next(request, body, baseURL)
        }

        let requestEpoch = store.epoch()
        let (response, responseBody) = try await next(request, body, baseURL)

        // An unrecoverable 401 triggers SessionStore.reset() inside AuthBearerMiddleware before returning;
        // preserve 401 only when no new principal has been bound so a switched-in account is never shadowed.
        if response.status.code == 401 && store.current() == nil {
            return (response, responseBody)
        }

        guard store.epoch() == requestEpoch else {
            throw PrincipalError.staleSessionEpoch
        }

        if let rawHeader = response.headerFields[Self.headerField] {
            let trimmed = rawHeader.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty {
                PrincipalHeaderCapture.box?.set(trimmed)
                if let expected = store.current(), expected != trimmed {
                    store.reportMismatch(expected: expected, received: trimmed, requestEpoch: requestEpoch)
                    throw PrincipalError.mismatch(expected: expected, received: trimmed)
                }
            }
        }

        return (response, responseBody)
    }
}
