package vn.unicom.thi360.feature.prepare

import java.util.UUID
import vn.unicom.thi360.core.network.generated.model.AttemptPrepareResponse
import vn.unicom.thi360.core.network.generated.model.GrantSourceView
import vn.unicom.thi360.core.network.generated.model.OpenAttemptView
import vn.unicom.thi360.core.ui.LoadState

const val PREPARE_BUILD_MODE_REVIEW = "REVIEW"

sealed interface StartGate {
    data object Open : StartGate
    data class InProgress(val attemptId: UUID) : StartGate
    data class Exhausted(val isClassAssigned: Boolean) : StartGate
    data object NoServingOption : StartGate
}

fun resolveStartGate(response: AttemptPrepareResponse): StartGate {
    val open = response.openAttempt
    if (open?.state == OpenAttemptView.State.IN_PROGRESS && open.attemptId != null) {
        return StartGate.InProgress(open.attemptId)
    }

    if (response.attemptsLeft <= 0) {
        return StartGate.Exhausted(
            isClassAssigned = response.grantSource?.source == GrantSourceView.Source.CLASS,
        )
    }

    if (response.afterStartChoices.any { it.options.orEmpty().isEmpty() }) {
        return StartGate.NoServingOption
    }

    return StartGate.Open
}

sealed interface StartRefusal {
    data object NoAttemptsLeft : StartRefusal
    data object NoServingOption : StartRefusal
    data object RateLimited : StartRefusal
    data object Generic : StartRefusal
}

sealed interface StartState {
    data object Idle : StartState
    data object Sending : StartState
    data class Refused(val refusal: StartRefusal) : StartState
}

sealed interface StartOutcome {
    sealed interface OpenedState {
        data object Starting : OpenedState
        data object InProgress : OpenedState
        data class Aborted(val abortReason: String?) : OpenedState
        data object Closed : OpenedState
    }

    data class Opened(val attemptId: UUID, val state: OpenedState) : StartOutcome
    data class Refused(val refusal: StartRefusal) : StartOutcome
    data object ReloadPreparation : StartOutcome
}

sealed interface WaitingPhase {
    data class Polling(val elapsedMs: Long) : WaitingPhase
    data object Busy : WaitingPhase
    data class Failed(val abortReason: String?) : WaitingPhase
    data object Retrying : WaitingPhase
    data class AutoRetrying(val used: Int, val showsBusy: Boolean) : WaitingPhase
    data class RetryRefused(val refusal: StartRefusal) : WaitingPhase
}

enum class WaitingOrigin {
    Prepare,
    Player,
}

enum class PrepareTimingDisplay {
    Free,
    PerPart,
    Shared,
}

fun resolvePrepareTimingDisplay(response: AttemptPrepareResponse): PrepareTimingDisplay = when {
    response.navigationMode == AttemptPrepareResponse.NavigationMode.FREE -> PrepareTimingDisplay.Free
    response.timing == AttemptPrepareResponse.Timing.PER_PART -> PrepareTimingDisplay.PerPart
    else -> PrepareTimingDisplay.Shared
}

data class PrepareScreenState(
    val load: LoadState<AttemptPrepareResponse> = LoadState.Loading,
    val gate: StartGate = StartGate.Open,
    val start: StartState = StartState.Idle,
    val waiting: WaitingPhase? = null,
    val waitingAttemptId: UUID? = null,
    val waitingContext: StartContext? = null,
    val waitingAbortReason: String? = null,
)
