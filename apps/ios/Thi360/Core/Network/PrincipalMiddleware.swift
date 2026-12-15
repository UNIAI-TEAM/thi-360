import Foundation
import HTTPTypes
import OpenAPIRuntime

enum PrincipalError: Error, Equatable, Sendable {
    case staleSessionEpoch
    case mismatch(expected: String, received: String)
    case missingPrincipal
}

struct SessionAuthSnapshot: Sendable {
    let epoch: UInt64
    let tokens: SessionTokens?
}

enum PrincipalRequestContext {
    @TaskLocal static var snapshot: SessionAuthSnapshot?
}

final class SnapshotAwareTokenStore: TokenStore, @unchecked Sendable {
    private let underlying: any TokenStore

    init(underlying: any TokenStore) {
        self.underlying = underlying
    }

    func read() throws -> SessionTokens? {
        if let snapshot = PrincipalRequestContext.snapshot {
            return snapshot.tokens
        }
        return try underlying.read()
    }

    func write(_ tokens: SessionTokens) throws {
        try underlying.write(tokens)
    }

    func clear() throws {
        try underlying.clear()
    }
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

enum PrincipalCheckResult: Equatable, Sendable {
    case ok
    case staleEpoch
    case mismatch(expected: String)
}

final class PrincipalStore: @unchecked Sendable {
    private let lock = NSLock()
    private var boundPrincipal: String?
    private var sessionEpoch: UInt64 = 0
    private var mismatchListeners: [UUID: @Sendable (UInt64) -> Void] = [:]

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
        return lock.withLock {
            boundPrincipal = trimmed
            sessionEpoch &+= 1
            return sessionEpoch
        }
    }

    @discardableResult
    func bindIfUnbound(_ principal: String, expectedEpoch: UInt64? = nil) -> Bool {
        let trimmed = principal.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        return lock.withLock {
            if let expectedEpoch, sessionEpoch != expectedEpoch {
                return false
            }
            guard boundPrincipal == nil else {
                return false
            }
            // Binding the principal for the first time on an already-open session does not start a new session epoch (QC-3).
            boundPrincipal = trimmed
            return true
        }
    }

    @discardableResult
    func reset() -> UInt64 {
        lock.withLock {
            boundPrincipal = nil
            sessionEpoch &+= 1
            return sessionEpoch
        }
    }

    func resetIfEpochMatches(_ expectedEpoch: UInt64) -> UInt64? {
        lock.withLock {
            guard sessionEpoch == expectedEpoch else { return nil }
            boundPrincipal = nil
            sessionEpoch &+= 1
            return sessionEpoch
        }
    }

    func atomicReadSnapshot(reading readTokens: () throws -> SessionTokens?) rethrows -> SessionAuthSnapshot {
        try lock.withLock {
            SessionAuthSnapshot(epoch: sessionEpoch, tokens: try readTokens())
        }
    }

    @discardableResult
    func atomicResetAndMutateTokens(_ mutate: () throws -> Void) rethrows -> UInt64 {
        try lock.withLock {
            try mutate()
            boundPrincipal = nil
            sessionEpoch &+= 1
            return sessionEpoch
        }
    }

    func atomicResetAndMutateTokensIfEpochMatches(
        _ expectedEpoch: UInt64,
        mutate: () throws -> Void
    ) rethrows -> UInt64? {
        try lock.withLock {
            guard sessionEpoch == expectedEpoch else { return nil }
            try mutate()
            boundPrincipal = nil
            sessionEpoch &+= 1
            return sessionEpoch
        }
    }

    @discardableResult
    func atomicUpdateTokensIfEpochMatches(_ expectedEpoch: UInt64, update: () throws -> Void) rethrows -> Bool {
        try lock.withLock {
            guard sessionEpoch == expectedEpoch else { return false }
            try update()
            return true
        }
    }

    func checkResponsePrincipal(_ received: String, requestEpoch: UInt64) -> PrincipalCheckResult {
        let outcome = lock.withLock { () -> (PrincipalCheckResult, UInt64?, [@Sendable (UInt64) -> Void]) in
            guard sessionEpoch == requestEpoch else {
                return (.staleEpoch, nil, [])
            }
            if let expected = boundPrincipal, expected != received {
                boundPrincipal = nil
                sessionEpoch &+= 1
                return (.mismatch(expected: expected), sessionEpoch, Array(mismatchListeners.values))
            }
            return (.ok, nil, [])
        }
        if let nextEpoch = outcome.1 {
            for listener in outcome.2 {
                listener(nextEpoch)
            }
        }
        return outcome.0
    }

    func reportMismatch(expected: String, received: String, requestEpoch: UInt64) {
        _ = expected
        _ = received
        let notification = lock.withLock { () -> (UInt64, [@Sendable (UInt64) -> Void])? in
            guard sessionEpoch == requestEpoch else { return nil }
            boundPrincipal = nil
            sessionEpoch &+= 1
            return (sessionEpoch, Array(mismatchListeners.values))
        }
        guard let (nextEpoch, mismatches) = notification else { return }
        for listener in mismatches {
            listener(nextEpoch)
        }
    }

    @discardableResult
    func addMismatchListener(_ listener: @escaping @Sendable (UInt64) -> Void) -> UUID {
        let id = UUID()
        lock.withLock { mismatchListeners[id] = listener }
        return id
    }

    func removeMismatchListener(_ id: UUID) {
        lock.withLock { _ = mismatchListeners.removeValue(forKey: id) }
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
    private let tokenStore: (any TokenStore)?

    init(store: PrincipalStore, tokenStore: (any TokenStore)? = nil) {
        self.store = store
        self.tokenStore = tokenStore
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

        let snapshot = try store.atomicReadSnapshot {
            try tokenStore?.read()
        }
        let (response, responseBody) = try await PrincipalRequestContext.$snapshot.withValue(snapshot) {
            try await next(request, body, baseURL)
        }

        // An unrecoverable 401 triggers SessionStore.reset() inside AuthBearerMiddleware before returning;
        // preserve 401 only when no new principal has been bound so a switched-in account is never shadowed.
        if response.status.code == 401 && store.current() == nil {
            return (response, responseBody)
        }

        guard store.epoch() == snapshot.epoch else {
            throw PrincipalError.staleSessionEpoch
        }

        if let rawHeader = response.headerFields[Self.headerField] {
            let trimmed = rawHeader.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty {
                PrincipalHeaderCapture.box?.set(trimmed)
                switch store.checkResponsePrincipal(trimmed, requestEpoch: snapshot.epoch) {
                case .ok:
                    break
                case .staleEpoch:
                    throw PrincipalError.staleSessionEpoch
                case let .mismatch(expected):
                    throw PrincipalError.mismatch(expected: expected, received: trimmed)
                }
            }
        }

        return (response, responseBody)
    }
}
