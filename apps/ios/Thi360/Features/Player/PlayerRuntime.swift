import Foundation
import SwiftUI

@MainActor
final class PlayerRuntime {
    static let shared = PlayerRuntime()

    let engineRegistry = AttemptEngineRegistry()
    let bodyStore = PlayerQuestionBodyStore()

    private var assetSources: [String: AttemptAssetSource] = [:]
    private var attachmentHosts: [String: LivePlayerAttachmentHost] = [:]
    private var registeredCleanupIds: Set<ObjectIdentifier> = []
    private var boundRouterIds: Set<ObjectIdentifier> = []

    func bindLifecycleIfNeeded(router: AppRouter, sessionStore: SessionStore?) {
        let routerId = ObjectIdentifier(router)
        if !boundRouterIds.contains(routerId) {
            boundRouterIds.insert(routerId)
            engineRegistry.bindForegroundHook(to: router.inboundLinkRouter)
        }
        if let sessionStore {
            let cleanupId = ObjectIdentifier(sessionStore.sessionCleanup)
            if !registeredCleanupIds.contains(cleanupId) {
                registeredCleanupIds.insert(cleanupId)
                let participant = engineRegistry.makeCleanupParticipant(storeProvider: sessionStore.storeProvider)
                Task {
                    await sessionStore.sessionCleanup.register(participant)
                }
            }
        }
    }

    private let fallbackStoreProvider = AccountScopedStoreProvider()

    func engine(
        for attemptId: String,
        sessionStore: SessionStore?,
        connectivity: ConnectivityMonitor?
    ) -> AttemptEngine {
        let rawAccountId = sessionStore?.currentAccountId?.trimmingCharacters(in: .whitespacesAndNewlines)
        let accountId = (rawAccountId?.isEmpty == false) ? rawAccountId! : "anonymous"
        let resolvedConnectivity = connectivity ?? ConnectivityMonitor()
        return engineRegistry.engine(for: attemptId, accountId: accountId) { [bodyStore, fallbackStoreProvider] in
            let api: any AttemptAPIClient
            let store: AccountScopedStore
            if let sessionStore {
                api = PlayerAttemptAPIFactory.make(apiClient: sessionStore.apiClient, bodyStore: bodyStore)
                store = sessionStore.currentAccountStore() ?? fallbackStoreProvider.store(for: accountId)!
            } else {
                api = PlayerOfflineFallbackAPI()
                store = fallbackStoreProvider.store(for: accountId)!
            }
            return AttemptEngine(
                attemptId: attemptId,
                accountId: accountId,
                api: api,
                store: store,
                connectivity: resolvedConnectivity,
                realtimeHub: sessionStore?.realtimeHub
            )
        }
    }

    func assetSource(
        for attemptId: String,
        sessionStore: SessionStore?,
        localeProvider: @escaping @Sendable () async -> AppLocale
    ) -> AttemptAssetSource? {
        if let existing = assetSources[attemptId] {
            return existing
        }
        guard let sessionStore else { return nil }
        let created = AttemptAssetSource(
            attemptId: attemptId,
            mobileAPIClient: sessionStore.apiClient,
            tokenStore: sessionStore.tokenStore,
            localeProvider: localeProvider
        )
        assetSources[attemptId] = created
        return created
    }

    func attachmentHost(
        for attemptId: String,
        engine: AttemptEngine,
        sessionStore: SessionStore?,
        assets: AttemptAssetSource?
    ) -> LivePlayerAttachmentHost? {
        if let existing = attachmentHosts[attemptId] {
            return existing
        }
        guard let sessionStore, let assets else { return nil }
        let gateway = OpenAPIAttemptAudioGateway(
            attemptId: attemptId,
            apiClient: sessionStore.apiClient,
            activeSessionIdProvider: { @MainActor [weak engine] in
                engine?.state.session.activeSessionId
            }
        )
        let created = LivePlayerAttachmentHost(
            attemptId: attemptId,
            engine: engine,
            gateway: gateway,
            assetSource: assets
        )
        attachmentHosts[attemptId] = created
        return created
    }

    func release(attemptId: String) {
        attachmentHosts.removeValue(forKey: attemptId)?.close()
        engineRegistry.release(attemptId)
        bodyStore.remove(for: attemptId)
        assetSources.removeValue(forKey: attemptId)?.purgeAll()
    }

    func releaseAll() {
        for host in attachmentHosts.values {
            host.close()
        }
        attachmentHosts.removeAll()
        engineRegistry.releaseAll()
        bodyStore.removeAll()
        for source in assetSources.values {
            source.purgeAll()
        }
        assetSources.removeAll()
    }
}

private struct PlayerOfflineFallbackAPI: AttemptAPIClient {
    func getState(attemptId _: String) async throws -> AttemptStateSnapshot {
        throw AttemptAPIError.network(.notConnectedToInternet)
    }

    func claimSession(attemptId _: String, sessionId _: String, takeover _: Bool) async throws -> Components.Schemas.ClaimSessionResponse {
        throw AttemptAPIError.network(.notConnectedToInternet)
    }

    func heartbeat(attemptId _: String, sessionId _: String) async throws -> Components.Schemas.HeartbeatResponse {
        throw AttemptAPIError.network(.notConnectedToInternet)
    }

    func saveAnswers(
        attemptId _: String,
        sessionId _: String,
        changes _: [AttemptAnswerChangeInput],
        flags _: [AttemptFlagChangeInput],
        position _: Position?
    ) async throws -> Components.Schemas.SaveAnswersResponse {
        throw AttemptAPIError.network(.notConnectedToInternet)
    }

    func finishPart(
        attemptId _: String,
        partId _: PartID,
        sessionId _: String,
        finalAnswers _: [AttemptAnswerChangeInput]
    ) async throws -> Components.Schemas.FinishPartResponse {
        throw AttemptAPIError.network(.notConnectedToInternet)
    }

    func submit(
        attemptId _: String,
        sessionId _: String,
        idempotencyKey _: String,
        finalAnswers _: [AttemptAnswerChangeInput]
    ) async throws -> Components.Schemas.SubmitAttemptResponse {
        throw AttemptAPIError.network(.notConnectedToInternet)
    }

    func confirmPartChoice(
        attemptId _: String,
        partId _: PartID,
        sessionId _: String,
        idempotencyKey _: String,
        optionCode _: String,
        subjectCodes _: [String]?
    ) async throws -> Components.Schemas.PartChoiceResponse {
        throw AttemptAPIError.network(.notConnectedToInternet)
    }

    func retryPartGeneration(
        attemptId _: String,
        partId _: PartID,
        sessionId _: String,
        idempotencyKey _: String,
        reason _: String?
    ) async throws -> Components.Schemas.PartChoiceResponse {
        throw AttemptAPIError.network(.notConnectedToInternet)
    }
}
