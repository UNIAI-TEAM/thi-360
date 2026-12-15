import Foundation

enum TokenRefreshEvent: Equatable, Sendable {
    case refreshed(SessionTokens)
    case expired
    case studentOnly(username: String)
}

final class RefreshEventSink: @unchecked Sendable {
    typealias Handler = @Sendable (TokenRefreshEvent, UInt64?) async -> Void

    private let lock = NSLock()
    private var handler: Handler?

    func setHandler(_ handler: @escaping Handler) {
        lock.lock()
        self.handler = handler
        lock.unlock()
    }

    func emit(_ event: TokenRefreshEvent, expectedEpoch: UInt64? = nil) async {
        let activeHandler: Handler? = {
            lock.lock()
            defer { lock.unlock() }
            return handler
        }()
        await activeHandler?(event, expectedEpoch)
    }
}

actor TokenRefresher {
    typealias RefreshExecutor = @Sendable (String) async throws -> SessionTokens

    private let tokenStore: any TokenStore
    private let principalStore: PrincipalStore?
    private let refreshExecutor: RefreshExecutor
    let eventSink: RefreshEventSink
    private var sessionEpoch: UInt64 = 0
    private var inFlightTask: Task<SessionTokens, Error>?

    init(
        tokenStore: any TokenStore,
        principalStore: PrincipalStore? = nil,
        refreshExecutor: @escaping RefreshExecutor,
        eventSink: RefreshEventSink = RefreshEventSink()
    ) {
        self.tokenStore = tokenStore
        self.principalStore = principalStore
        self.refreshExecutor = refreshExecutor
        self.eventSink = eventSink
    }

    func invalidate() {
        sessionEpoch &+= 1
        inFlightTask?.cancel()
        inFlightTask = nil
    }

    nonisolated func captureAuthSnapshot(
        using fallbackTokenStore: (any TokenStore)? = nil
    ) throws -> SessionAuthSnapshot? {
        guard let principalStore else { return nil }
        let store = fallbackTokenStore ?? tokenStore
        return try principalStore.atomicReadSnapshot { try store.read() }
    }

    nonisolated func isAuthSnapshotCurrent(_ snapshot: SessionAuthSnapshot) -> Bool {
        guard let principalStore else { return true }
        return principalStore.epoch() == snapshot.epoch
    }

    func refreshIfNeeded(failedAccessToken: String? = nil) async throws -> SessionTokens {
        let requestSnapshotEpoch = PrincipalRequestContext.snapshot?.epoch
        if let requestSnapshotEpoch, let principalStore, principalStore.epoch() != requestSnapshotEpoch {
            throw PrincipalError.staleSessionEpoch
        }

        if let existingTask = inFlightTask {
            let tokens = try await existingTask.value
            if let requestSnapshotEpoch, let principalStore, principalStore.epoch() != requestSnapshotEpoch {
                throw PrincipalError.staleSessionEpoch
            }
            return tokens
        }

        let currentTokens: SessionTokens?
        let principalEpochAtStart: UInt64?
        if let principalStore {
            let snapshot = try principalStore.atomicReadSnapshot { try tokenStore.read() }
            if let requestSnapshotEpoch, snapshot.epoch != requestSnapshotEpoch {
                throw PrincipalError.staleSessionEpoch
            }
            currentTokens = snapshot.tokens
            principalEpochAtStart = snapshot.epoch
        } else {
            currentTokens = try tokenStore.read()
            principalEpochAtStart = nil
        }

        guard let currentTokens else {
            let eventEpoch: UInt64?
            if let principalStore, let principalEpochAtStart {
                guard let nextEpoch = principalStore.resetIfEpochMatches(principalEpochAtStart) else {
                    throw MobileApiError.api(statusCode: 401, error: ApiError(code: "SESSION_REVOKED"))
                }
                eventEpoch = nextEpoch
            } else {
                eventEpoch = nil
            }
            await eventSink.emit(.expired, expectedEpoch: eventEpoch)
            throw MobileApiError.api(statusCode: 401, error: ApiError(code: "SESSION_REVOKED"))
        }

        if let failedAccessToken, currentTokens.accessToken != failedAccessToken {
            return currentTokens
        }

        let startEpoch = sessionEpoch
        let refreshToken = currentTokens.refreshToken
        let storedUsername = currentTokens.username
        let storedAccountId = currentTokens.accountId

        // Wrap the full actor-isolated commit so coalesced followers receive mergedTokens after persistence and event delivery.
        let task = Task<SessionTokens, Error> {
            try await self.performRefresh(
                startEpoch: startEpoch,
                principalEpochAtStart: principalEpochAtStart,
                refreshToken: refreshToken,
                storedUsername: storedUsername,
                storedAccountId: storedAccountId
            )
        }
        inFlightTask = task
        return try await task.value
    }

    func handleUnrecoverableUnauthorized(accessToken: String) async {
        let requestSnapshotEpoch = PrincipalRequestContext.snapshot?.epoch
        if let principalStore {
            let snapshot = try? principalStore.atomicReadSnapshot { try tokenStore.read() }
            guard let snapshot, snapshot.tokens?.accessToken == accessToken else {
                return
            }
            if let requestSnapshotEpoch, snapshot.epoch != requestSnapshotEpoch {
                return
            }
            invalidate()
            guard let nextEpoch = principalStore.atomicResetAndMutateTokensIfEpochMatches(snapshot.epoch, mutate: {
                try? tokenStore.clear()
            }) else {
                return
            }
            await eventSink.emit(.expired, expectedEpoch: nextEpoch)
            return
        }

        guard let current = try? tokenStore.read(), current.accessToken == accessToken else {
            return
        }
        invalidate()
        try? tokenStore.clear()
        await eventSink.emit(.expired, expectedEpoch: nil)
    }

    private func performRefresh(
        startEpoch: UInt64,
        principalEpochAtStart: UInt64?,
        refreshToken: String,
        storedUsername: String?,
        storedAccountId: String?
    ) async throws -> SessionTokens {
        do {
            let newTokens = try await refreshExecutor(refreshToken)
            if sessionEpoch == startEpoch {
                inFlightTask = nil
            }

            guard sessionEpoch == startEpoch else {
                throw MobileApiError.api(statusCode: 401, error: ApiError(code: "SESSION_REVOKED"))
            }

            let mergedTokens = SessionTokens(
                accessToken: newTokens.accessToken,
                refreshToken: newTokens.refreshToken,
                accessExpiresIn: newTokens.accessExpiresIn,
                refreshExpiresIn: newTokens.refreshExpiresIn,
                mustChangePassword: newTokens.mustChangePassword,
                username: newTokens.username ?? storedUsername,
                accountId: newTokens.accountId ?? storedAccountId,
                issuedAt: newTokens.issuedAt
            )

            if let principalStore, let principalEpochAtStart {
                let persisted = try principalStore.atomicUpdateTokensIfEpochMatches(principalEpochAtStart) {
                    try tokenStore.write(mergedTokens)
                }
                guard persisted else {
                    throw MobileApiError.api(statusCode: 401, error: ApiError(code: "SESSION_REVOKED"))
                }
            } else {
                guard (try? tokenStore.read())?.refreshToken == refreshToken else {
                    throw MobileApiError.api(statusCode: 401, error: ApiError(code: "SESSION_REVOKED"))
                }
                try tokenStore.write(mergedTokens)
            }

            await eventSink.emit(.refreshed(mergedTokens), expectedEpoch: principalEpochAtStart)
            return mergedTokens
        } catch {
            if sessionEpoch == startEpoch {
                inFlightTask = nil
            }

            let classified = MobileApiError.classify(error)

            guard sessionEpoch == startEpoch else {
                throw classified
            }

            if let principalStore, let principalEpochAtStart {
                guard principalStore.epoch() == principalEpochAtStart else {
                    throw classified
                }
            } else {
                guard (try? tokenStore.read())?.refreshToken == refreshToken else {
                    throw classified
                }
            }

            if classified.statusCode == 403, classified.apiCode == "APP_STUDENT_ONLY" {
                let eventEpoch: UInt64?
                if let principalStore, let principalEpochAtStart {
                    guard let nextEpoch = principalStore.atomicResetAndMutateTokensIfEpochMatches(principalEpochAtStart, mutate: {
                        try? tokenStore.clear()
                    }) else {
                        throw classified
                    }
                    eventEpoch = nextEpoch
                } else {
                    try? tokenStore.clear()
                    eventEpoch = nil
                }
                await eventSink.emit(.studentOnly(username: storedUsername ?? ""), expectedEpoch: eventEpoch)
                throw classified
            }

            if classified.statusCode == 401 {
                let eventEpoch: UInt64?
                if let principalStore, let principalEpochAtStart {
                    guard let nextEpoch = principalStore.atomicResetAndMutateTokensIfEpochMatches(principalEpochAtStart, mutate: {
                        try? tokenStore.clear()
                    }) else {
                        throw classified
                    }
                    eventEpoch = nextEpoch
                } else {
                    try? tokenStore.clear()
                    eventEpoch = nil
                }
                await eventSink.emit(.expired, expectedEpoch: eventEpoch)
                throw classified
            }

            throw classified
        }
    }
}
