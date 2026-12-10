package vn.unicom.thi360.feature.prepare.waiting

import java.util.UUID
import vn.unicom.thi360.core.network.generated.model.AttemptPrepareResponse
import vn.unicom.thi360.feature.prepare.StartCommand
import vn.unicom.thi360.feature.prepare.StartContext
import vn.unicom.thi360.feature.prepare.StartContextStore
import vn.unicom.thi360.feature.prepare.StartOutcome
import vn.unicom.thi360.feature.prepare.StartRefusal
import vn.unicom.thi360.feature.prepare.WaitingOrigin

sealed interface WaitingRetryOutcome {
    data class Restarted(
        val newAttemptId: UUID,
        val state: StartOutcome.OpenedState,
        val context: StartContext?,
    ) : WaitingRetryOutcome

    data class Refused(val refusal: StartRefusal) : WaitingRetryOutcome
    data object ReloadPrepare : WaitingRetryOutcome
    data class OpenPrepare(val entitlementId: String) : WaitingRetryOutcome
    data object GoToMyExams : WaitingRetryOutcome
    data object AlreadyInFlight : WaitingRetryOutcome
}

class WaitingRetry(
    private val startCommand: StartCommand,
    private val startContextStore: StartContextStore,
) {
    suspend fun retry(
        attemptId: UUID,
        origin: WaitingOrigin,
        entitlementId: UUID? = null,
        prepareResponse: AttemptPrepareResponse? = null,
        inMemoryContext: StartContext? = null,
        fallbackContextBuilder: (() -> StartContext?)? = null,
    ): WaitingRetryOutcome = when (origin) {
        WaitingOrigin.Prepare -> retryFromPrepare(
            attemptId = attemptId,
            entitlementId = entitlementId,
            prepareResponse = prepareResponse,
            inMemoryContext = inMemoryContext,
            fallbackContextBuilder = fallbackContextBuilder,
        )

        WaitingOrigin.Player -> retryFromPlayer(
            attemptId = attemptId,
            inMemoryContext = inMemoryContext,
        )
    }

    private suspend fun retryFromPrepare(
        attemptId: UUID,
        entitlementId: UUID?,
        prepareResponse: AttemptPrepareResponse?,
        inMemoryContext: StartContext?,
        fallbackContextBuilder: (() -> StartContext?)?,
    ): WaitingRetryOutcome {
        val savedContext = startContextStore.read(attemptId)
        val resolvedEntitlementId = entitlementId
            ?: prepareResponse?.entitlementId
            ?: savedContext?.entitlementId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return WaitingRetryOutcome.ReloadPrepare

        // A freshly loaded preparation supersedes the token saved with the waiting attempt.
        val preparationToken = prepareResponse?.preparationToken
            ?: inMemoryContext?.preparationToken
            ?: savedContext?.preparationToken
        val outcome = startCommand.start(
            entitlementId = resolvedEntitlementId,
            preparationToken = preparationToken,
        ) ?: return WaitingRetryOutcome.AlreadyInFlight

        return when (outcome) {
            is StartOutcome.Opened -> {
                val baseContext = inMemoryContext ?: savedContext ?: fallbackContextBuilder?.invoke()
                val updatedContext = baseContext?.copy(preparationToken = preparationToken)
                if (updatedContext != null) {
                    startContextStore.moveTo(
                        oldAttemptId = attemptId,
                        newAttemptId = outcome.attemptId,
                        updatedContext = updatedContext,
                    )
                }
                WaitingRetryOutcome.Restarted(
                    newAttemptId = outcome.attemptId,
                    state = outcome.state,
                    context = updatedContext,
                )
            }

            StartOutcome.ReloadPreparation -> WaitingRetryOutcome.ReloadPrepare
            is StartOutcome.Refused -> WaitingRetryOutcome.Refused(outcome.refusal)
        }
    }

    private suspend fun retryFromPlayer(
        attemptId: UUID,
        inMemoryContext: StartContext?,
    ): WaitingRetryOutcome {
        val context = inMemoryContext ?: startContextStore.read(attemptId)
            ?: return WaitingRetryOutcome.GoToMyExams
        val entitlementUuid = runCatching { UUID.fromString(context.entitlementId) }.getOrNull()
            ?: return WaitingRetryOutcome.GoToMyExams

        val outcome = startCommand.start(
            entitlementId = entitlementUuid,
            preparationToken = context.preparationToken,
        ) ?: return WaitingRetryOutcome.AlreadyInFlight

        return when (outcome) {
            is StartOutcome.Opened -> {
                startContextStore.moveTo(
                    oldAttemptId = attemptId,
                    newAttemptId = outcome.attemptId,
                    updatedContext = context,
                )
                WaitingRetryOutcome.Restarted(
                    newAttemptId = outcome.attemptId,
                    state = outcome.state,
                    context = context,
                )
            }

            StartOutcome.ReloadPreparation -> WaitingRetryOutcome.OpenPrepare(context.entitlementId)
            is StartOutcome.Refused -> WaitingRetryOutcome.Refused(outcome.refusal)
        }
    }
}
