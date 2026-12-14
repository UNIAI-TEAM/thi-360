import Foundation

struct PushSessionContext: Equatable, Sendable {
    let sessionId: String
    let accountId: String?
}

actor PushRegistrationCoordinator {
    let installationStore: any InstallationIdStoring
    let stateStore: any PushStateStoring
    let api: any PushDeviceAPIClient
    let apsEnvironmentReader: any APSEnvironmentReading
    let appVersionProvider: @Sendable () -> String?
    let localeProvider: @Sendable () async -> AppLocale
    let logger: RedactingAppLogger

    private enum PermissionKnowledge: Equatable {
        case unknown
        case denied
        case granted
    }

    private var persisted: PushPersistedState
    private var currentSession: PushSessionContext?
    private var permissionKnowledge: PermissionKnowledge = .unknown
    private var latestToken: String?
    private var closingSessionIds: Set<String> = []
    private var closingResolvedVersions: [String: Int32] = [:]
    private var queueTail: Task<Void, Never>?

    init(
        installationStore: any InstallationIdStoring,
        stateStore: any PushStateStoring,
        api: any PushDeviceAPIClient,
        apsEnvironmentReader: any APSEnvironmentReading = BundleAPSEnvironmentReader(),
        appVersionProvider: @escaping @Sendable () -> String? = {
            Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String
        },
        localeProvider: @escaping @Sendable () async -> AppLocale = { .vi },
        logger: RedactingAppLogger = RedactingAppLogger()
    ) {
        self.installationStore = installationStore
        self.stateStore = stateStore
        self.api = api
        self.apsEnvironmentReader = apsEnvironmentReader
        self.appVersionProvider = appVersionProvider
        self.localeProvider = localeProvider
        self.logger = logger
        let installId = installationStore.installationId
        self.persisted = stateStore.read(expectedInstallationId: installId)
            ?? PushPersistedState(installationId: installId)
    }

    var installationId: String {
        installationStore.installationId
    }

    var activeRegistration: ActivePushRegistration? {
        persisted.activeRegistration
    }

    var pendingPut: PendingPushPut? {
        persisted.pendingPut
    }

    var pendingUnregister: PendingPushUnregister? {
        persisted.pendingUnregister
    }

    func updateSession(_ session: PushSessionContext?) async {
        if let session, closingSessionIds.contains(session.sessionId) {
            return
        }
        currentSession = session
        await enqueue { [weak self] in
            await self?.reconcileLocked()
        }
    }

    func setPermissionGranted(_ granted: Bool) async {
        permissionKnowledge = granted ? .granted : .denied
        await enqueue { [weak self] in
            await self?.reconcileLocked()
        }
    }

    func onDeviceToken(_ hexToken: String) async {
        let trimmed = hexToken.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        latestToken = trimmed
        guard permissionKnowledge == .granted else { return }
        await enqueue { [weak self] in
            await self?.reconcileLocked()
        }
    }

    func onDeviceTokenData(_ tokenData: Data) async {
        let hex = tokenData.map { String(format: "%02x", $0) }.joined()
        await onDeviceToken(hex)
    }

    func onFailedToRegister(errorDescription: String) {
        logger.log(.warning, category: "push", message: "apns_register_failed error=\(errorDescription)")
    }

    func reconcile() async {
        await enqueue { [weak self] in
            await self?.reconcileLocked()
        }
    }

    func unregisterForLogout(session: PushSessionContext?, timeout: Duration = .seconds(5)) async {
        let targetSession = session ?? currentSession
        if currentSession?.sessionId == targetSession?.sessionId {
            currentSession = nil
        }

        guard let targetSession else {
            clearSessionBoundState()
            return
        }

        let sessionId = targetSession.sessionId
        closingSessionIds.insert(sessionId)
        defer {
            closingSessionIds.remove(sessionId)
            closingResolvedVersions.removeValue(forKey: sessionId)
        }

        final class RaceState: @unchecked Sendable {
            private let lock = NSLock()
            private var resumed = false
            private var continuation: CheckedContinuation<Void, Never>?

            func setContinuation(_ continuation: CheckedContinuation<Void, Never>) {
                lock.lock()
                if resumed {
                    lock.unlock()
                    continuation.resume()
                } else {
                    self.continuation = continuation
                    lock.unlock()
                }
            }

            func finish() {
                lock.lock()
                guard !resumed else {
                    lock.unlock()
                    return
                }
                resumed = true
                let cont = continuation
                continuation = nil
                lock.unlock()
                cont?.resume()
            }
        }

        let race = RaceState()
        let workTask = Task { [weak self] in
            await self?.enqueue { [weak self] in
                await self?.executeLogoutUnregisterLocked(for: targetSession)
            }
            race.finish()
        }
        let timeoutTask = Task {
            try? await Task.sleep(for: timeout)
            workTask.cancel()
            race.finish()
        }

        await withCheckedContinuation { continuation in
            race.setContinuation(continuation)
        }
        timeoutTask.cancel()
        workTask.cancel()
        clearSessionBoundState(for: targetSession.sessionId)
    }

    private func enqueue(_ operation: @escaping @Sendable () async -> Void) async {
        let previous = queueTail
        let task = Task {
            await previous?.value
            guard !Task.isCancelled else { return }
            await operation()
        }
        queueTail = task
        await withTaskCancellationHandler {
            await task.value
        } onCancel: {
            task.cancel()
        }
    }

    private func reconcileLocked() async {
        guard let session = currentSession else { return }
        guard !closingSessionIds.contains(session.sessionId) else { return }

        switch permissionKnowledge {
        case .unknown:
            return
        case .denied:
            clearStalePendingState(keepingSessionId: session.sessionId)
            await handlePermissionDisabledLocked(for: session)
            return
        case .granted:
            clearStalePendingState(keepingSessionId: session.sessionId)
        }

        if persisted.pendingUnregister != nil {
            persisted.pendingUnregister = nil
            if persisted.activeRegistration?.sessionId == session.sessionId {
                persisted.activeRegistration = nil
            }
            persistState()
        }

        guard let apsEnv = apsEnvironmentReader.read() else {
            return
        }
        guard let token = latestToken, !token.isEmpty else {
            return
        }

        if let pending = persisted.pendingPut, pending.sessionId == session.sessionId {
            if pending.token == token && pending.apnsEnvironment == apsEnv {
                await executePutLocked(pending: pending, expectedSessionId: session.sessionId)
                return
            }
        } else if let active = persisted.activeRegistration,
                  active.sessionId == session.sessionId,
                  active.token == token,
                  active.apnsEnvironment == apsEnv
        {
            return
        }

        let seq = installationStore.nextSequence()
        let locale = await localeProvider()
        let appVersion = appVersionProvider()
        let pending = PendingPushPut(
            sessionId: session.sessionId,
            accountId: session.accountId,
            sequence: seq,
            token: token,
            apnsEnvironment: apsEnv,
            appVersion: appVersion,
            appLocale: locale.rawValue
        )
        persisted.pendingPut = pending
        persistState()

        await executePutLocked(pending: pending, expectedSessionId: session.sessionId)
    }

    private func handlePermissionDisabledLocked(for session: PushSessionContext) async {
        var resolvedVersion: Int32? = {
            if let unreg = persisted.pendingUnregister, unreg.sessionId == session.sessionId, let v = unreg.registrationVersion {
                return v
            }
            if let active = persisted.activeRegistration, active.sessionId == session.sessionId {
                return active.registrationVersion
            }
            return nil
        }()

        if let pending = persisted.pendingPut, pending.sessionId == session.sessionId {
            persisted.pendingUnregister = PendingPushUnregister(
                sessionId: session.sessionId,
                registrationVersion: resolvedVersion
            )
            persistState()

            let replayOutcome = await replayPendingPutForUnregisterLocked(pending: pending)
            guard currentSession?.sessionId == session.sessionId else { return }

            switch replayOutcome {
            case let .resolved(version):
                resolvedVersion = version
                persisted.pendingPut = nil
                persisted.pendingUnregister = PendingPushUnregister(
                    sessionId: session.sessionId,
                    registrationVersion: version
                )
                persistState()
            case .dropped:
                persisted.pendingPut = nil
                persistState()
            case .transientFailure:
                return
            }
        }

        guard let versionToDelete = resolvedVersion else {
            if persisted.pendingUnregister?.sessionId == session.sessionId {
                persisted.pendingUnregister = nil
                persistState()
            }
            return
        }

        persisted.pendingUnregister = PendingPushUnregister(
            sessionId: session.sessionId,
            registrationVersion: versionToDelete
        )
        persistState()

        let seq = installationStore.nextSequence()
        do {
            let result = try await api.unregister(
                installationId: installationStore.installationId,
                registrationVersion: versionToDelete,
                sequence: seq
            )
            switch result {
            case .unregistered, .rejected:
                if persisted.pendingUnregister?.sessionId == session.sessionId {
                    persisted.pendingUnregister = nil
                }
                if persisted.activeRegistration?.sessionId == session.sessionId {
                    persisted.activeRegistration = nil
                }
                persistState()
            }
        } catch {
            logger.log(.info, category: "push", message: "push_unregister_deferred_network")
        }
    }

    private func executeLogoutUnregisterLocked(for session: PushSessionContext) async {
        var resolvedVersion: Int32? = {
            if let closingVersion = closingResolvedVersions[session.sessionId] {
                return closingVersion
            }
            if let unreg = persisted.pendingUnregister, unreg.sessionId == session.sessionId, let v = unreg.registrationVersion {
                return v
            }
            if let active = persisted.activeRegistration, active.sessionId == session.sessionId {
                return active.registrationVersion
            }
            return nil
        }()

        if let pending = persisted.pendingPut, pending.sessionId == session.sessionId {
            let replayOutcome = await replayPendingPutForUnregisterLocked(pending: pending)
            switch replayOutcome {
            case let .resolved(version):
                resolvedVersion = version
            case .dropped, .transientFailure:
                break
            }
        }

        guard let versionToDelete = resolvedVersion else {
            clearSessionBoundState(for: session.sessionId)
            return
        }

        let seq = installationStore.nextSequence()
        _ = try? await api.unregister(
            installationId: installationStore.installationId,
            registrationVersion: versionToDelete,
            sequence: seq
        )
        clearSessionBoundState(for: session.sessionId)
    }

    private enum ReplayOutcome {
        case resolved(Int32)
        case dropped
        case transientFailure
    }

    private func replayPendingPutForUnregisterLocked(pending: PendingPushPut) async -> ReplayOutcome {
        let payload = PushRegisterPayload(
            sequence: pending.sequence,
            token: pending.token,
            apnsEnvironment: pending.apnsEnvironment,
            appVersion: pending.appVersion,
            appLocale: pending.appLocale.flatMap(AppLocale.init(rawValue:))
        )
        do {
            let result = try await api.register(
                installationId: installationStore.installationId,
                payload: payload
            )
            switch result {
            case let .registered(version):
                return .resolved(version)
            case .stale, .rejected:
                return .dropped
            }
        } catch {
            return .transientFailure
        }
    }

    private func executePutLocked(pending: PendingPushPut, expectedSessionId: String) async {
        let payload = PushRegisterPayload(
            sequence: pending.sequence,
            token: pending.token,
            apnsEnvironment: pending.apnsEnvironment,
            appVersion: pending.appVersion,
            appLocale: pending.appLocale.flatMap(AppLocale.init(rawValue:))
        )
        do {
            let result = try await api.register(
                installationId: installationStore.installationId,
                payload: payload
            )
            if currentSession?.sessionId == expectedSessionId && !closingSessionIds.contains(expectedSessionId) {
                switch result {
                case let .registered(version):
                    persisted.activeRegistration = ActivePushRegistration(
                        sessionId: pending.sessionId,
                        accountId: pending.accountId,
                        token: pending.token,
                        apnsEnvironment: pending.apnsEnvironment,
                        registrationVersion: version,
                        appVersion: pending.appVersion,
                        appLocale: pending.appLocale,
                        sequence: pending.sequence
                    )
                    persisted.pendingPut = nil
                    persistState()
                case .stale, .rejected:
                    persisted.pendingPut = nil
                    persistState()
                }
                return
            }

            if closingSessionIds.contains(expectedSessionId) {
                if case let .registered(version) = result {
                    closingResolvedVersions[expectedSessionId] = max(
                        closingResolvedVersions[expectedSessionId] ?? 0,
                        version
                    )
                }
                if persisted.pendingPut?.sessionId == expectedSessionId {
                    persisted.pendingPut = nil
                    persistState()
                }
                return
            }

            if persisted.pendingPut?.sessionId == expectedSessionId {
                persisted.pendingPut = nil
                persistState()
            }
        } catch {
            logger.log(.info, category: "push", message: "push_register_unknown_outcome_retained")
        }
    }

    private func clearStalePendingState(keepingSessionId sessionId: String) {
        var dirty = false
        if let pending = persisted.pendingPut, pending.sessionId != sessionId {
            persisted.pendingPut = nil
            dirty = true
        }
        if let unreg = persisted.pendingUnregister, unreg.sessionId != sessionId {
            persisted.pendingUnregister = nil
            dirty = true
        }
        if dirty {
            persistState()
        }
    }

    private func clearSessionBoundState(for sessionId: String? = nil) {
        if let sessionId {
            if persisted.activeRegistration?.sessionId == sessionId {
                persisted.activeRegistration = nil
            }
            if persisted.pendingPut?.sessionId == sessionId {
                persisted.pendingPut = nil
            }
            if persisted.pendingUnregister?.sessionId == sessionId {
                persisted.pendingUnregister = nil
            }
        } else {
            persisted.activeRegistration = nil
            persisted.pendingPut = nil
            persisted.pendingUnregister = nil
        }
        persistState()
    }

    private func persistState() {
        stateStore.write(persisted)
    }
}
