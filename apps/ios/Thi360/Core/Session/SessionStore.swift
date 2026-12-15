import Foundation
import Observation
import OpenAPIRuntime
import SwiftUI

@Observable
@MainActor
final class SessionStore {
    private(set) var state: SessionState
    private(set) var connectivityState: SessionConnectivityState = .online
    private(set) var isRetryingConnection: Bool = false
    private(set) var accountIdentityRevision: UInt64 = 0

    let tokenStore: any TokenStore
    let apiClient: MobileAPIClient
    let realtimeHub: RealtimeHub
    let biometricManager: BiometricManager?
    let storeProvider: AccountScopedStoreProvider
    let sessionCleanup: SessionCleanup
    var onSessionCleared: (@MainActor () -> Void)?
    var onSessionReplaced: (@MainActor () -> Void)?
    var onBeforeSignOut: (@Sendable (PushSessionContext?) async -> Void)?

    private struct ActiveSignOut {
        let generation: UInt64
        var latestRefreshToken: String?
    }

    private let logger: RedactingAppLogger
    private let principalRetryClock: any RealtimeClock
    private let skipsLaunchValidation: Bool
    private var hasTriggeredLaunchValidation = false
    private var sessionGeneration: UInt64 = 0
    private var activeSignOut: ActiveSignOut?
    @ObservationIgnored private var handlingMismatchEpoch: UInt64?
    @ObservationIgnored private var isRealtimeForeground = true
    @ObservationIgnored private var realtimeSessionQueueTask: Task<Void, Never>?
    @ObservationIgnored private var foregroundPrincipalFetchTask: Task<Void, Never>?
    @ObservationIgnored private var foregroundPrincipalFetchGeneration: UInt64 = 0
    @ObservationIgnored private var principalRetryTask: Task<Void, Never>?
    @ObservationIgnored private var principalRetryAttempt = 0
    @ObservationIgnored private var serverOmittedPrincipalEpoch: UInt64?
    @ObservationIgnored private var supportBinding: SupportServices?
    @ObservationIgnored private var principalMismatchObserverId: UUID?

    private var isSigningOutCurrentSession: Bool {
        activeSignOut?.generation == sessionGeneration
    }

    var isSigningOut: Bool {
        isSigningOutCurrentSession
    }

    func currentSupportServices() -> SupportServices? {
        guard state == .active, !isSigningOutCurrentSession, let owner = currentAccountId, let store = currentAccountStore() else {
            supportBinding = nil
            return nil
        }
        if let existing = supportBinding, existing.store === store { return existing }
        let service = SupportServices(owner: owner, store: store, client: apiClient)
        supportBinding = service
        return service
    }

    init(
        tokenStore: any TokenStore,
        apiClient: MobileAPIClient,
        realtimeHub: RealtimeHub? = nil,
        principalRetryClock: any RealtimeClock = SystemRealtimeClock(),
        firstRunCleaner: FirstRunKeychainCleaner? = nil,
        biometricManager: BiometricManager? = nil,
        storeProvider: AccountScopedStoreProvider = AccountScopedStoreProvider(),
        sessionCleanup: SessionCleanup? = nil,
        logger: RedactingAppLogger = RedactingAppLogger(),
        initialStateOverride: SessionState? = nil,
        skipsLaunchValidation: Bool = false,
        onBeforeSignOut: (@Sendable (PushSessionContext?) async -> Void)? = nil
    ) {
        self.tokenStore = tokenStore
        self.apiClient = apiClient
        self.realtimeHub = realtimeHub ?? RealtimeHub(
            openStream: SSEClient.makeOpener(apiClient: apiClient)
        )
        self.principalRetryClock = principalRetryClock
        self.biometricManager = biometricManager
        self.storeProvider = storeProvider
        self.sessionCleanup = sessionCleanup ?? SessionCleanup(storeProvider: storeProvider, logger: logger)
        self.logger = logger
        self.skipsLaunchValidation = skipsLaunchValidation
        self.onBeforeSignOut = onBeforeSignOut

        if let initialStateOverride {
            self.state = initialStateOverride
        } else {
            _ = try? firstRunCleaner?.cleanIfNeeded()
            if let existing = try? tokenStore.read() {
                let pendingLogoutIds = SessionCleanup.pendingLogoutAccountIds(
                    rootDirectoryURL: storeProvider.rootDirectoryURL
                )
                let existingAccountId = existing.accountId?.trimmingCharacters(in: .whitespacesAndNewlines)
                if let existingAccountId, !existingAccountId.isEmpty, pendingLogoutIds.contains(existingAccountId) {
                    try? tokenStore.clear()
                    biometricManager?.clearForSessionEnd()
                    self.state = .signedOut(reason: .none)
                } else if existing.mustChangePassword {
                    self.state = .mustChangePassword
                } else if biometricManager?.shouldLockOnColdLaunch() == true {
                    self.state = .locked
                } else {
                    self.state = .active
                }
            } else {
                biometricManager?.clearForSessionEnd()
                self.state = .signedOut(reason: .none)
            }
        }

        apiClient.refresher.eventSink.setHandler { [weak self] event, expectedEpoch in
            guard let self else { return }
            await self.applyRefreshEvent(event, expectedEpoch: expectedEpoch)
        }

        self.principalMismatchObserverId = apiClient.principalStore.addMismatchListener { [weak self] mismatchEpoch in
            Task { @MainActor [weak self] in
                await self?.handlePrincipalMismatch(expectedEpoch: mismatchEpoch)
            }
        }
    }

    func setRealtimeForeground(_ active: Bool) async {
        isRealtimeForeground = active
        if !active {
            cancelPrincipalRetry()
            cancelForegroundPrincipalFetch()
            await enqueueRealtimeWork { [weak self] in
                guard let self, !self.isRealtimeForeground else { return }
                await self.realtimeHub.setForeground(false)
            }
            return
        }

        // Read state inside the FIFO closure so lockSession() queued ahead of foregrounding cannot be bypassed.
        await enqueueRealtimeWork { [weak self] in
            guard let self, self.isRealtimeForeground else { return }
            if self.state != .active || self.isSigningOutCurrentSession {
                await self.realtimeHub.setSession(nil)
            }
            await self.realtimeHub.setForeground(true)
        }

        if state == .active,
           !isSigningOutCurrentSession,
           apiClient.principalStore.current()?.isEmpty != false,
           serverOmittedPrincipalEpoch != apiClient.principalStore.epoch()
        {
            launchForegroundPrincipalFetchIfNeeded()
        }
    }

    func syncRealtimeSessionNow() async {
        await enqueueRealtimeWork { [weak self] in
            guard let self else { return }
            let context = self.makeRealtimeSessionContext()
            await self.realtimeHub.setSession(context)
        }
    }

    private func closeRealtimeForAccountBoundary(expectedEpoch: UInt64? = nil) async {
        cancelPrincipalRetry()
        cancelForegroundPrincipalFetch()
        serverOmittedPrincipalEpoch = nil
        await enqueueRealtimeWork { [weak self] in
            guard let self else { return }
            if let expectedEpoch, self.apiClient.principalStore.epoch() != expectedEpoch {
                return
            }
            await self.realtimeHub.setSession(nil, invalidateSubscribers: true)
        }
    }

    private func enqueueRealtimeWork(_ operation: @escaping @MainActor () async -> Void) async {
        let previous = realtimeSessionQueueTask
        let task = Task { @MainActor in
            _ = await previous?.value
            await operation()
        }
        realtimeSessionQueueTask = task
        await task.value
    }

    private func enqueueRealtimeWorkFireAndForget(_ operation: @escaping @MainActor () async -> Void) {
        let previous = realtimeSessionQueueTask
        realtimeSessionQueueTask = Task { @MainActor in
            _ = await previous?.value
            await operation()
        }
    }

    private func launchForegroundPrincipalFetchIfNeeded() {
        guard !isSigningOutCurrentSession, foregroundPrincipalFetchTask == nil else { return }
        foregroundPrincipalFetchGeneration &+= 1
        let gen = foregroundPrincipalFetchGeneration
        foregroundPrincipalFetchTask = Task { @MainActor [weak self] in
            guard let self else { return }
            defer {
                if self.foregroundPrincipalFetchGeneration == gen {
                    self.foregroundPrincipalFetchTask = nil
                }
            }
            await self.fetchAndPersistAccountIdIfMissing()
        }
    }

    private func cancelForegroundPrincipalFetch() {
        foregroundPrincipalFetchGeneration &+= 1
        foregroundPrincipalFetchTask?.cancel()
        foregroundPrincipalFetchTask = nil
    }

    private func cancelPrincipalRetry() {
        principalRetryTask?.cancel()
        principalRetryTask = nil
        principalRetryAttempt = 0
    }

    private func schedulePrincipalRetryIfNeeded(expectedEpoch: UInt64) {
        guard state == .active,
              !isSigningOutCurrentSession,
              isRealtimeForeground,
              apiClient.principalStore.current()?.isEmpty != false,
              apiClient.principalStore.epoch() == expectedEpoch,
              principalRetryTask == nil
        else {
            return
        }
        let delays = RealtimeHub.reconnectDelays
        let idx = min(principalRetryAttempt, delays.count - 1)
        let delay = delays[idx]
        principalRetryAttempt += 1

        let clock = principalRetryClock
        principalRetryTask = Task { @MainActor [weak self] in
            do {
                try await clock.sleep(for: delay)
            } catch {
                return
            }
            guard let self, !Task.isCancelled else { return }
            self.principalRetryTask = nil
            guard self.state == .active,
                  !self.isSigningOutCurrentSession,
                  self.isRealtimeForeground,
                  self.apiClient.principalStore.epoch() == expectedEpoch,
                  (try? self.tokenStore.read()) != nil
            else {
                return
            }
            await self.fetchAndPersistAccountIdIfMissing()
        }
    }

    private func makeRealtimeSessionContext() -> RealtimeSessionContext? {
        guard state == .active,
              !isSigningOutCurrentSession,
              let rawAccountId = currentAccountId?.trimmingCharacters(in: .whitespacesAndNewlines),
              !rawAccountId.isEmpty,
              let principal = apiClient.principalStore.current(),
              !principal.isEmpty
        else {
            return nil
        }
        return RealtimeSessionContext(
            accountId: rawAccountId,
            principal: principal,
            epoch: apiClient.principalStore.epoch()
        )
    }

    private func handlePrincipalMismatch(expectedEpoch: UInt64) async {
        let startGeneration = sessionGeneration
        guard !isSigningOutCurrentSession,
              handlingMismatchEpoch != expectedEpoch,
              apiClient.principalStore.epoch() == expectedEpoch
        else {
            return
        }
        handlingMismatchEpoch = expectedEpoch
        defer {
            if handlingMismatchEpoch == expectedEpoch {
                handlingMismatchEpoch = nil
            }
        }

        let oldAccountId = currentAccountId
        cancelPrincipalRetry()
        cancelForegroundPrincipalFetch()
        serverOmittedPrincipalEpoch = nil

        await apiClient.refresher.invalidate()
        guard !isSigningOutCurrentSession,
              sessionGeneration == startGeneration,
              apiClient.principalStore.epoch() == expectedEpoch
        else { return }

        await closeRealtimeForAccountBoundary(expectedEpoch: expectedEpoch)
        guard !isSigningOutCurrentSession,
              sessionGeneration == startGeneration,
              apiClient.principalStore.epoch() == expectedEpoch
        else { return }

        await sessionCleanup.runLogout(accountId: oldAccountId)
        guard !isSigningOutCurrentSession,
              sessionGeneration == startGeneration,
              apiClient.principalStore.epoch() == expectedEpoch
        else { return }

        let cleared = apiClient.principalStore.atomicUpdateTokensIfEpochMatches(expectedEpoch) {
            try? tokenStore.clear()
        }
        guard cleared else { return }

        sessionGeneration &+= 1
        biometricManager?.clearForSessionEnd()
        supportBinding = nil
        connectivityState = .online
        state = .signedOut(reason: .expired)
        onSessionCleared?()
    }

    func validateSessionOnLaunch() async {
        guard !skipsLaunchValidation, !hasTriggeredLaunchValidation, !isSigningOutCurrentSession else { return }
        hasTriggeredLaunchValidation = true
        // Wait until biometric unlock succeeds before refreshing a locked session (Spec AC-65).
        guard state == .active || state == .mustChangePassword else { return }
        await probeStoredSession()
    }

    func validateSessionAfterUnlock() async {
        guard !isSigningOutCurrentSession, state == .active || state == .mustChangePassword else { return }
        await probeStoredSession()
    }

    func retryConnection() async {
        guard !isSigningOutCurrentSession, state.isAuthenticated, !isRetryingConnection else { return }
        isRetryingConnection = true
        defer { isRetryingConnection = false }
        await probeStoredSession()
    }

    func lockSession() {
        guard state == .active, !isSigningOutCurrentSession else { return }
        state = .locked
        cancelPrincipalRetry()
        cancelForegroundPrincipalFetch()
        enqueueRealtimeWorkFireAndForget { [weak self] in
            guard let self, self.state != .active else { return }
            await self.realtimeHub.setSession(nil)
        }
    }

    func unlockSession() {
        guard state == .locked, !isSigningOutCurrentSession else { return }
        state = .active
        enqueueRealtimeWorkFireAndForget { [weak self] in
            guard let self else { return }
            let context = self.makeRealtimeSessionContext()
            await self.realtimeHub.setSession(context)
        }
    }

    func login(identifier: String, password: String) async throws {
        let trimmedIdentifier = identifier.trimmingCharacters(in: .whitespacesAndNewlines)
        let hadPreviousSession = state.isAuthenticated || ((try? tokenStore.read()) != nil)
        do {
            let tokens = try await apiClient.login(identifier: trimmedIdentifier, password: password)
            let established = try await establishAuthenticatedSession(
                tokens: tokens,
                notifySessionReplaced: hadPreviousSession
            )
            if established && !tokens.mustChangePassword {
                biometricManager?.presentEnablePromptIfEligible()
            }
            logger.log(.info, category: "session", message: "Mobile login succeeded")
        } catch {
            let apiError = MobileApiError.classify(error)
            if apiError.statusCode == 403, apiError.apiCode == "APP_STUDENT_ONLY" {
                sessionGeneration &+= 1
                let clearGeneration = sessionGeneration
                let resetEpoch = apiClient.principalStore.reset()
                await closeRealtimeForAccountBoundary(expectedEpoch: resetEpoch)
                await apiClient.refresher.invalidate()
                guard !isSigningOutCurrentSession, sessionGeneration == clearGeneration else { return }
                apiClient.principalStore.atomicResetAndMutateTokens {
                    try? tokenStore.clear()
                }
                accountIdentityRevision &+= 1
                biometricManager?.clearForSessionEnd()
                supportBinding = nil
                connectivityState = .online
                state = .signedOut(reason: .studentOnly(username: trimmedIdentifier))
                onSessionCleared?()
                logger.log(.info, category: "session", message: "Login rejected: APP_STUDENT_ONLY")
                return
            }
            logger.log(
                .warning,
                category: "session",
                message: "Mobile login failed code=\(apiError.apiCode ?? "network_or_unknown")"
            )
            throw apiError
        }
    }

    func reauthenticateFromLock(identifier: String, password: String) async throws {
        let trimmedIdentifier = identifier.trimmingCharacters(in: .whitespacesAndNewlines)
        let previousTokens = try? tokenStore.read()
        let previousRefreshToken = previousTokens?.refreshToken

        do {
            let newTokens = try await apiClient.login(identifier: trimmedIdentifier, password: password)
            let established = try await establishAuthenticatedSession(
                tokens: newTokens,
                notifySessionReplaced: true,
                clearBiometricOnReplace: true
            )

            if established,
               let previousRefreshToken,
               !previousRefreshToken.isEmpty,
               previousRefreshToken != newTokens.refreshToken
            {
                await revokeRefreshTokenIfSafe(previousRefreshToken, reason: .none)
            }

            if established && !newTokens.mustChangePassword {
                biometricManager?.presentEnablePromptIfEligible()
            }
            logger.log(.info, category: "session", message: "Lock password fallback re-authentication succeeded")
        } catch {
            let apiError = MobileApiError.classify(error)
            if apiError.statusCode == 403, apiError.apiCode == "APP_STUDENT_ONLY" {
                sessionGeneration &+= 1
                let clearGeneration = sessionGeneration
                let resetEpoch = apiClient.principalStore.reset()
                await closeRealtimeForAccountBoundary(expectedEpoch: resetEpoch)
                await apiClient.refresher.invalidate()
                guard !isSigningOutCurrentSession, sessionGeneration == clearGeneration else { return }
                apiClient.principalStore.atomicResetAndMutateTokens {
                    try? tokenStore.clear()
                }
                accountIdentityRevision &+= 1
                biometricManager?.clearForSessionEnd()
                supportBinding = nil
                connectivityState = .online
                state = .signedOut(reason: .studentOnly(username: trimmedIdentifier))
                onSessionCleared?()
                if let previousRefreshToken, !previousRefreshToken.isEmpty {
                    await revokeRefreshTokenIfSafe(previousRefreshToken, reason: .none)
                }
                logger.log(.info, category: "session", message: "Lock fallback rejected: APP_STUDENT_ONLY")
                return
            }
            logger.log(
                .warning,
                category: "session",
                message: "Lock password fallback failed code=\(apiError.apiCode ?? "network_or_unknown")"
            )
            throw apiError
        }
    }

    private func establishAuthenticatedSession(
        tokens: SessionTokens,
        notifySessionReplaced: Bool,
        clearBiometricOnReplace: Bool = false
    ) async throws -> Bool {
        sessionGeneration &+= 1
        let establishGeneration = sessionGeneration
        let resetEpoch = apiClient.principalStore.reset()
        await closeRealtimeForAccountBoundary(expectedEpoch: resetEpoch)
        await apiClient.refresher.invalidate()
        guard !isSigningOutCurrentSession, sessionGeneration == establishGeneration else {
            return false
        }
        let sessionEpoch = try apiClient.principalStore.atomicResetAndMutateTokens {
            try tokenStore.write(tokens)
        }
        accountIdentityRevision &+= 1
        if clearBiometricOnReplace {
            biometricManager?.clearForSessionEnd()
        }
        supportBinding = nil
        connectivityState = .online

        // Resolve accountId and principal before exposing .active so UI/PlayerRuntime never fall back to "anonymous".
        let needsPrincipalRetry = await fetchAndPersistAccountIdIfMissing(
            allowPreActiveEpoch: sessionEpoch
        )
        guard !isSigningOutCurrentSession,
              sessionGeneration == establishGeneration,
              apiClient.principalStore.epoch() == sessionEpoch
        else {
            return false
        }

        if notifySessionReplaced {
            onSessionReplaced?()
        }
        state = tokens.mustChangePassword ? .mustChangePassword : .active
        if needsPrincipalRetry {
            schedulePrincipalRetryIfNeeded(expectedEpoch: sessionEpoch)
        } else {
            await syncRealtimeSessionNow()
        }
        return true
    }

    var currentUsername: String? {
        _ = state
        _ = accountIdentityRevision
        return (try? tokenStore.read())?.username
    }

    var currentAccountId: String? {
        _ = state
        _ = accountIdentityRevision
        return (try? tokenStore.read())?.accountId
    }

    var currentRefreshToken: String? {
        (try? tokenStore.read())?.refreshToken
    }

    var currentPushSessionContext: PushSessionContext? {
        guard let stored = try? tokenStore.read() else { return nil }
        return Self.pushSessionContext(from: stored)
    }

    static func pushSessionContext(from tokens: SessionTokens) -> PushSessionContext {
        let sid = extractJWTSessionId(from: tokens.accessToken)
            ?? "tok:\(AccountScopedStore.digest(tokens.refreshToken))"
        return PushSessionContext(sessionId: sid, accountId: tokens.accountId)
    }

    private static func extractJWTSessionId(from jwt: String) -> String? {
        let parts = jwt.split(separator: ".")
        guard parts.count == 3 else { return nil }
        var base64 = String(parts[1])
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        let remainder = base64.count % 4
        if remainder != 0 {
            base64.append(String(repeating: "=", count: 4 - remainder))
        }
        guard let data = Data(base64Encoded: base64),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let sid = json["sid"] as? String
        else {
            return nil
        }
        let trimmed = sid.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : "sid:\(trimmed)"
    }

    func currentAccountStore() -> AccountScopedStore? {
        storeProvider.store(for: currentAccountId)
    }

    func adoptSession(_ tokens: SessionTokens) async throws {
        let hadPreviousSession = state.isAuthenticated || ((try? tokenStore.read()) != nil)
        _ = try await establishAuthenticatedSession(
            tokens: tokens,
            notifySessionReplaced: hadPreviousSession
        )
        logger.log(.info, category: "session", message: "Mobile session established")
    }

    func completeForcedPasswordChange() async throws {
        guard !isSigningOutCurrentSession else { return }
        let startGeneration = sessionGeneration
        if let stored = try tokenStore.read() {
            let updated = SessionTokens(
                accessToken: stored.accessToken,
                refreshToken: stored.refreshToken,
                accessExpiresIn: stored.accessExpiresIn,
                refreshExpiresIn: stored.refreshExpiresIn,
                mustChangePassword: false,
                username: stored.username,
                accountId: stored.accountId,
                issuedAt: stored.issuedAt
            )
            try tokenStore.write(updated)
            accountIdentityRevision &+= 1
        }
        connectivityState = .online
        if state == .mustChangePassword {
            let currentEpoch = apiClient.principalStore.epoch()
            let needsPrincipalRetry = await fetchAndPersistAccountIdIfMissing(
                allowPreActiveEpoch: currentEpoch
            )
            guard !isSigningOutCurrentSession,
                  sessionGeneration == startGeneration,
                  apiClient.principalStore.epoch() == currentEpoch
            else {
                return
            }
            state = .active
            biometricManager?.presentEnablePromptIfEligible()
            if needsPrincipalRetry {
                schedulePrincipalRetryIfNeeded(expectedEpoch: currentEpoch)
            } else {
                await syncRealtimeSessionNow()
            }
        }
        logger.log(.info, category: "session", message: "Forced password change completed")
    }

    func clearLocalSession(reason: SignedOutReason = .none) async {
        sessionGeneration &+= 1
        let clearGeneration = sessionGeneration
        let resetEpoch = apiClient.principalStore.reset()
        await closeRealtimeForAccountBoundary(expectedEpoch: resetEpoch)
        await apiClient.refresher.invalidate()
        guard !isSigningOutCurrentSession, sessionGeneration == clearGeneration else { return }
        apiClient.principalStore.atomicResetAndMutateTokens {
            try? tokenStore.clear()
        }
        biometricManager?.clearForSessionEnd()
        supportBinding = nil
        connectivityState = .online
        state = .signedOut(reason: reason)
        onSessionCleared?()
    }

    func acknowledgeRoleNotice() {
        if case .signedOut(.studentOnly) = state {
            state = .signedOut(reason: .none)
        }
    }

    func signOut(reason: SignedOutReason = .none) async {
        guard !isSigningOutCurrentSession else { return }
        let storedTokens = try? tokenStore.read()
        let initialRefreshToken = storedTokens?.refreshToken
        let initialAccountId = storedTokens?.accountId
        let hasRefreshToken = (initialRefreshToken?.isEmpty == false)
        guard state.isAuthenticated || hasRefreshToken else {
            return
        }

        let logoutGeneration = sessionGeneration
        activeSignOut = ActiveSignOut(generation: logoutGeneration, latestRefreshToken: initialRefreshToken)
        defer {
            if activeSignOut?.generation == logoutGeneration {
                activeSignOut = nil
            }
        }

        func latestTokenForRevocation() -> String? {
            if activeSignOut?.generation == logoutGeneration,
               let latest = activeSignOut?.latestRefreshToken,
               !latest.isEmpty
            {
                return latest
            }
            return initialRefreshToken
        }

        await closeRealtimeForAccountBoundary()
        guard sessionGeneration == logoutGeneration else {
            await revokeRefreshTokenIfSafe(latestTokenForRevocation(), reason: reason)
            return
        }

        if reason != .accountDeleted {
            let pushSession = storedTokens.map(Self.pushSessionContext(from:))
            await onBeforeSignOut?(pushSession)
        }

        guard sessionGeneration == logoutGeneration else {
            await revokeRefreshTokenIfSafe(latestTokenForRevocation(), reason: reason)
            return
        }

        // Atomically capture post-rotation tokens and bump principal epoch so in-flight PUT/DELETE
        // finish under the old principal while late responses are rejected before wipe starts.
        var latestTokens: SessionTokens?
        let resetEpoch = apiClient.principalStore.atomicResetAndMutateTokens {
            latestTokens = try? tokenStore.read()
        }
        let effectiveAccountId = latestTokens?.accountId ?? initialAccountId
        var effectiveRefreshToken = latestTokens?.refreshToken ?? latestTokenForRevocation()

        await closeRealtimeForAccountBoundary(expectedEpoch: resetEpoch)
        guard sessionGeneration == logoutGeneration else {
            await revokeRefreshTokenIfSafe(effectiveRefreshToken, reason: reason)
            return
        }

        // Run per-account cleanup before clearing tokens so an interrupted logout can resume cleanly on next launch.
        await sessionCleanup.runLogout(accountId: effectiveAccountId)
        guard sessionGeneration == logoutGeneration else {
            await revokeRefreshTokenIfSafe(effectiveRefreshToken, reason: reason)
            return
        }

        await apiClient.refresher.invalidate()
        guard sessionGeneration == logoutGeneration else {
            await revokeRefreshTokenIfSafe(effectiveRefreshToken, reason: reason)
            return
        }

        apiClient.principalStore.atomicResetAndMutateTokens {
            if let currentToken = (try? tokenStore.read())?.refreshToken, !currentToken.isEmpty {
                effectiveRefreshToken = currentToken
            }
            try? tokenStore.clear()
        }
        sessionGeneration &+= 1
        if activeSignOut?.generation == logoutGeneration {
            activeSignOut = nil
        }
        biometricManager?.clearForSessionEnd()
        supportBinding = nil
        connectivityState = .online
        state = .signedOut(reason: reason)
        onSessionCleared?()

        await revokeRefreshTokenIfSafe(effectiveRefreshToken, reason: reason)
    }

    private func revokeRefreshTokenIfSafe(_ refreshToken: String?, reason: SignedOutReason) async {
        guard reason != .accountDeleted,
              let refreshToken,
              !refreshToken.isEmpty,
              refreshToken != currentRefreshToken
        else {
            return
        }
        _ = try? await apiClient.logout(refreshToken: refreshToken)
    }

    func applyRefreshEvent(_ event: TokenRefreshEvent, expectedEpoch: UInt64? = nil) {
        guard state.isAuthenticated else { return }
        if let expectedEpoch, apiClient.principalStore.epoch() != expectedEpoch {
            return
        }
        if isSigningOutCurrentSession {
            if case let .refreshed(tokens) = event, !tokens.refreshToken.isEmpty {
                activeSignOut?.latestRefreshToken = tokens.refreshToken
            }
            return
        }

        switch event {
        case let .refreshed(tokens):
            connectivityState = .online
            if tokens.mustChangePassword {
                state = .mustChangePassword
            } else if state != .locked {
                state = .active
            }
        case .expired:
            sessionGeneration &+= 1
            cancelPrincipalRetry()
            cancelForegroundPrincipalFetch()
            serverOmittedPrincipalEpoch = nil
            if expectedEpoch == nil {
                apiClient.principalStore.reset()
            }
            enqueueRealtimeWorkFireAndForget { [weak self] in
                guard let self else { return }
                if let expectedEpoch, self.apiClient.principalStore.epoch() != expectedEpoch {
                    return
                }
                await self.realtimeHub.setSession(nil, invalidateSubscribers: true)
            }
            biometricManager?.clearForSessionEnd()
            supportBinding = nil
            connectivityState = .online
            state = .signedOut(reason: .expired)
            onSessionCleared?()
        case let .studentOnly(username):
            sessionGeneration &+= 1
            cancelPrincipalRetry()
            cancelForegroundPrincipalFetch()
            serverOmittedPrincipalEpoch = nil
            if expectedEpoch == nil {
                apiClient.principalStore.reset()
            }
            enqueueRealtimeWorkFireAndForget { [weak self] in
                guard let self else { return }
                if let expectedEpoch, self.apiClient.principalStore.epoch() != expectedEpoch {
                    return
                }
                await self.realtimeHub.setSession(nil, invalidateSubscribers: true)
            }
            biometricManager?.clearForSessionEnd()
            supportBinding = nil
            connectivityState = .online
            state = .signedOut(reason: .studentOnly(username: username))
            onSessionCleared?()
        }
    }

    private func probeStoredSession() async {
        let startGeneration = sessionGeneration
        guard !isSigningOutCurrentSession else { return }
        do {
            _ = try await apiClient.refresher.refreshIfNeeded(failedAccessToken: nil)
            if state.isAuthenticated, !isSigningOutCurrentSession, sessionGeneration == startGeneration {
                connectivityState = .online
                await fetchAndPersistAccountIdIfMissing()
            }
        } catch {
            guard state.isAuthenticated, !isSigningOutCurrentSession, sessionGeneration == startGeneration else { return }
            let apiError = MobileApiError.classify(error)
            if apiError.isOfflineOrConnectivity {
                // Offline launch never signs out regardless of device clock (Spec AC-36, AC-90).
                connectivityState = .offline
                logger.log(.info, category: "session", message: "Session launch probe offline; retaining session")
            }
        }
    }

    @discardableResult
    func fetchAndPersistAccountIdIfMissing(allowPreActiveEpoch: UInt64? = nil) async -> Bool {
        let startGeneration = sessionGeneration
        guard !isSigningOutCurrentSession else { return false }
        let initialSnapshot = try? apiClient.principalStore.atomicReadSnapshot { try tokenStore.read() }
        guard let initialSnapshot, let stored = initialSnapshot.tokens else {
            return false
        }
        let startEpoch = initialSnapshot.epoch
        let storedAccountId = stored.accountId?.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasAccountId = storedAccountId?.isEmpty == false
        let hasPrincipal = apiClient.principalStore.current()?.isEmpty == false

        if hasAccountId && hasPrincipal {
            if allowPreActiveEpoch == nil {
                await syncRealtimeSessionNow()
            }
            return false
        }

        do {
            let (me, capturedPrincipal) = try await apiClient.meWithPrincipal()
            let trimmedId = me.id.trimmingCharacters(in: .whitespacesAndNewlines)
            let isSessionEligible = state.isAuthenticated || (allowPreActiveEpoch == startEpoch)
            guard !trimmedId.isEmpty,
                  isSessionEligible,
                  !isSigningOutCurrentSession,
                  sessionGeneration == startGeneration,
                  apiClient.principalStore.epoch() == startEpoch
            else {
                return false
            }

            if let storedAccountId, !storedAccountId.isEmpty, storedAccountId != trimmedId {
                if let mismatchEpoch = apiClient.principalStore.resetIfEpochMatches(startEpoch) {
                    await handlePrincipalMismatch(expectedEpoch: mismatchEpoch)
                }
                return false
            }

            var hadCurrentTokens = false
            var didPersistAccountId = false
            let updatedInEpoch = apiClient.principalStore.atomicUpdateTokensIfEpochMatches(startEpoch) {
                guard let current = try? tokenStore.read() else { return }
                hadCurrentTokens = true
                guard !hasAccountId else { return }
                let updated = SessionTokens(
                    accessToken: current.accessToken,
                    refreshToken: current.refreshToken,
                    accessExpiresIn: current.accessExpiresIn,
                    refreshExpiresIn: current.refreshExpiresIn,
                    mustChangePassword: current.mustChangePassword,
                    username: current.username ?? me.username,
                    accountId: trimmedId,
                    issuedAt: current.issuedAt
                )
                try? tokenStore.write(updated)
                didPersistAccountId = true
            }
            guard updatedInEpoch, hadCurrentTokens else { return false }
            if didPersistAccountId {
                accountIdentityRevision &+= 1
            }

            cancelPrincipalRetry()
            if let capturedPrincipal, !capturedPrincipal.isEmpty {
                serverOmittedPrincipalEpoch = nil
                _ = apiClient.principalStore.bindIfUnbound(capturedPrincipal, expectedEpoch: startEpoch)
            } else {
                // Legacy server returned 200 without Thi360-Principal: keep session and do not spam /me.
                serverOmittedPrincipalEpoch = startEpoch
            }

            if allowPreActiveEpoch == nil {
                await syncRealtimeSessionNow()
            }
            return false
        } catch is PrincipalError {
            return false
        } catch is CancellationError {
            return false
        } catch {
            guard !Task.isCancelled,
                  !isSigningOutCurrentSession,
                  sessionGeneration == startGeneration,
                  apiClient.principalStore.epoch() == startEpoch
            else {
                return false
            }
            let apiError = MobileApiError.classify(error)
            if apiError.isOfflineOrConnectivity {
                connectivityState = .offline
            }
            let isTransient = apiError.isOfflineOrConnectivity
                || apiError.statusCode == 408
                || apiError.statusCode == 429
                || (apiError.statusCode.map { $0 >= 500 } == true)
            if isTransient {
                if allowPreActiveEpoch == nil {
                    schedulePrincipalRetryIfNeeded(expectedEpoch: startEpoch)
                } else {
                    return true
                }
            }
            logger.log(.info, category: "session", message: "Deferred accountId/principal fetch; will retry when online")
            return false
        }
    }

    static func makeForCurrentProcess(
        preferences: AppPreferences,
        biometricManager: BiometricManager? = nil,
        storeProvider: AccountScopedStoreProvider = AccountScopedStoreProvider(),
        sessionCleanup: SessionCleanup? = nil,
        arguments: [String] = ProcessInfo.processInfo.arguments,
        environment: AppEnvironment = .current
    ) -> SessionStore {
        let logger = RedactingAppLogger(environment: environment.kind)

        let defaults: UserDefaults
        let keychainService: String
        let serverURL: URL
        let initialStateOverride: SessionState?
        let resetSession: Bool

        if environment.isDev {
            if let suiteName = argumentValue(after: "-uitest-defaults-suite", in: arguments),
               let suite = UserDefaults(suiteName: suiteName)
            {
                defaults = suite
            } else {
                defaults = .standard
            }

            keychainService = argumentValue(after: "-uitest-keychain-service", in: arguments)
                ?? KeychainTokenStore.defaultService

            if let rawURL = argumentValue(after: "-uitest-api-base-url", in: arguments),
               let parsed = URL(string: rawURL),
               let host = parsed.host?.lowercased(),
               host == "127.0.0.1" || host == "localhost"
            {
                serverURL = parsed
            } else {
                serverURL = environment.apiBaseURL
            }

            if arguments.contains("-uitest-locked") {
                initialStateOverride = .locked
            } else if arguments.contains("-uitest-must-change-password") {
                initialStateOverride = .mustChangePassword
            } else if arguments.contains("-uitest-authenticated") {
                initialStateOverride = .active
            } else {
                initialStateOverride = nil
            }
            resetSession = arguments.contains("-uitest-reset-session")
        } else {
            defaults = .standard
            keychainService = KeychainTokenStore.defaultService
            serverURL = environment.apiBaseURL
            initialStateOverride = nil
            resetSession = false
        }

        let tokenStore = KeychainTokenStore(service: keychainService)
        if resetSession {
            try? tokenStore.clear()
            defaults.removeObject(forKey: FirstRunKeychainCleaner.defaultFlagKey)
        }

        let biometricSecretStore = biometricManager?.secretStore
        let cleaner = FirstRunKeychainCleaner(
            userDefaults: defaults,
            tokenStore: tokenStore,
            additionalCleanup: {
                try? biometricSecretStore?.deleteProtectedSecret()
            }
        )
        let client = MobileAPIClient(
            serverURL: serverURL,
            tokenStore: tokenStore,
            logger: logger,
            localeProvider: {
                await MainActor.run { preferences.locale }
            }
        )

        return SessionStore(
            tokenStore: tokenStore,
            apiClient: client,
            firstRunCleaner: cleaner,
            biometricManager: biometricManager,
            storeProvider: storeProvider,
            sessionCleanup: sessionCleanup,
            logger: logger,
            initialStateOverride: initialStateOverride,
            skipsLaunchValidation: initialStateOverride != nil
        )
    }

    private static func argumentValue(after flag: String, in arguments: [String]) -> String? {
        guard let index = arguments.firstIndex(of: flag), index + 1 < arguments.count else {
            return nil
        }
        return arguments[index + 1]
    }
}

private struct SessionStoreEnvironmentKey: EnvironmentKey {
    static let defaultValue: SessionStore? = nil
}

extension EnvironmentValues {
    var sessionStore: SessionStore? {
        get { self[SessionStoreEnvironmentKey.self] }
        set { self[SessionStoreEnvironmentKey.self] = newValue }
    }
}
