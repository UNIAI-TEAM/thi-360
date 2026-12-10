import Foundation

enum WaitingRetryOutcome: Equatable, Sendable {
    case restarted(
        newAttemptId: String,
        state: AttemptOpenState,
        context: StartContext?
    )
    case refused(StartRefusal)
    case reloadPrepare
    case openPrepare(entitlementId: String)
    case goToMyExams
    case alreadyInFlight
}

final class WaitingRetry: Sendable {
    private let startCommand: StartCommand
    private let startContextStore: StartContextStore

    init(
        startCommand: StartCommand,
        startContextStore: StartContextStore
    ) {
        self.startCommand = startCommand
        self.startContextStore = startContextStore
    }

    func retry(
        attemptId: String,
        origin: WaitingOrigin,
        entitlementId: String? = nil,
        prepareResponse: AttemptPrepareResponse? = nil,
        inMemoryContext: StartContext? = nil,
        fallbackContextBuilder: (() -> StartContext?)? = nil
    ) async -> WaitingRetryOutcome {
        switch origin {
        case .prepare:
            return await retryFromPrepare(
                attemptId: attemptId,
                entitlementId: entitlementId,
                prepareResponse: prepareResponse,
                inMemoryContext: inMemoryContext,
                fallbackContextBuilder: fallbackContextBuilder
            )
        case .player:
            return await retryFromPlayer(
                attemptId: attemptId,
                inMemoryContext: inMemoryContext
            )
        }
    }

    private func retryFromPrepare(
        attemptId: String,
        entitlementId: String?,
        prepareResponse: AttemptPrepareResponse?,
        inMemoryContext: StartContext?,
        fallbackContextBuilder: (() -> StartContext?)?
    ) async -> WaitingRetryOutcome {
        let savedContext = await startContextStore.read(attemptId: attemptId)
        let resolvedEntitlementId = nonEmpty(entitlementId)
            ?? nonEmpty(prepareResponse?.entitlementId)
            ?? nonEmpty(savedContext?.entitlementId)
            ?? nonEmpty(inMemoryContext?.entitlementId)
        guard let resolvedEntitlementId else {
            return .reloadPrepare
        }

        // A freshly loaded preparation supersedes the token saved with the waiting attempt.
        let preparationToken = prepareResponse?.preparationToken
            ?? inMemoryContext?.preparationToken
            ?? savedContext?.preparationToken
        guard let outcome = await startCommand.start(
            entitlementId: resolvedEntitlementId,
            preparationToken: preparationToken
        ) else {
            return .alreadyInFlight
        }

        switch outcome {
        case let .opened(newAttemptId, openedState):
            let baseContext = inMemoryContext ?? savedContext ?? fallbackContextBuilder?()
            let updatedContext = baseContext?.with(preparationToken: preparationToken)
            if let updatedContext {
                _ = try? await startContextStore.move(
                    from: attemptId,
                    to: newAttemptId,
                    updatedContext: updatedContext
                )
            }
            return .restarted(
                newAttemptId: newAttemptId,
                state: openedState,
                context: updatedContext
            )

        case .reloadPreparation:
            return .reloadPrepare
        case let .refused(refusal):
            return .refused(refusal)
        }
    }

    private func retryFromPlayer(
        attemptId: String,
        inMemoryContext: StartContext?
    ) async -> WaitingRetryOutcome {
        let stored = await startContextStore.read(attemptId: attemptId)
        guard let context = inMemoryContext ?? stored,
              let resolvedEntitlementId = nonEmpty(context.entitlementId)
        else {
            return .goToMyExams
        }

        guard let outcome = await startCommand.start(
            entitlementId: resolvedEntitlementId,
            preparationToken: context.preparationToken
        ) else {
            return .alreadyInFlight
        }

        switch outcome {
        case let .opened(newAttemptId, openedState):
            _ = try? await startContextStore.move(
                from: attemptId,
                to: newAttemptId,
                updatedContext: context
            )
            return .restarted(
                newAttemptId: newAttemptId,
                state: openedState,
                context: context
            )

        case .reloadPreparation:
            return .openPrepare(entitlementId: resolvedEntitlementId)
        case let .refused(refusal):
            return .refused(refusal)
        }
    }

    private func nonEmpty(_ value: String?) -> String? {
        guard let trimmed = value?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else {
            return nil
        }
        return trimmed
    }
}
