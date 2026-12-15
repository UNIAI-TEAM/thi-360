package vn.unicom.thi360.feature.player

import androidx.compose.runtime.Immutable
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.feature.result.GradingPoller
import vn.unicom.thi360.feature.result.PollPhase
import vn.unicom.thi360.feature.result.ResultRepository

@Immutable
data class ClosedGradingUiState(
    val result: AttemptResultResponse? = null,
    val pollPhase: PollPhase = PollPhase.Idle,
    val isReloadingFromTimeout: Boolean = false,
) {
    val isTimedOut: Boolean
        get() = pollPhase is PollPhase.TimedOut
}

class ClosedGradingController(
    private val attemptId: String,
    private val fetchResult: suspend (String) -> ApiResult<AttemptResultResponse>,
    private val scope: CoroutineScope,
    private val poller: GradingPoller = GradingPoller(),
    private val isOnline: () -> Boolean = { true },
) : Closeable {
    constructor(
        attemptId: String,
        repository: ResultRepository,
        scope: CoroutineScope,
        poller: GradingPoller = GradingPoller(),
        isOnline: () -> Boolean = { true },
    ) : this(
        attemptId = attemptId,
        fetchResult = repository::result,
        scope = scope,
        poller = poller,
        isOnline = isOnline,
    )

    private val _state = MutableStateFlow(ClosedGradingUiState())
    val state: StateFlow<ClosedGradingUiState> = _state.asStateFlow()

    private val fetchMutex = Mutex()
    private var closed = false

    init {
        poller.bindAttemptId(attemptId)
    }

    private val observersJob: Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        launch(start = CoroutineStart.UNDISPATCHED) {
            poller.phase.collect { phase ->
                _state.update { it.copy(pollPhase = phase) }
            }
        }
        launch(start = CoroutineStart.UNDISPATCHED) {
            poller.isReloading.collect { reloading ->
                _state.update { it.copy(isReloadingFromTimeout = reloading) }
            }
        }
    }

    fun onClosedAttemptState(attemptState: AttemptStateResponse.State?) {
        if (closed) return
        val resolvedResultState = _state.value.result?.state
        if (resolvedResultState != null && resolvedResultState != AttemptResultResponse.State.GRADING) {
            return
        }
        val mapped = attemptState?.toResultStateOrNull()
        poller.onResultState(mapped, scope) {
            pollOnce()
        }
    }

    fun onBackground() {
        if (closed) return
        poller.onBackground()
    }

    fun onForeground() {
        if (closed) return
        poller.onForeground(scope) {
            pollOnce()
        }
    }

    fun reloadFromTimeout() {
        if (closed) return
        poller.reloadFromTimeout(scope) {
            pollOnce()
        }
    }

    private suspend fun pollOnce(): AttemptResultResponse.State? {
        if (closed || !isOnline()) return null
        return fetchMutex.withLock {
            if (closed || !isOnline()) return@withLock null
            try {
                when (val outcome = fetchResult(attemptId)) {
                    is ApiResult.Success -> {
                        val response = outcome.data
                        _state.update { it.copy(result = response) }
                        response.state
                    }

                    is ApiResult.HttpFailure,
                    is ApiResult.NetworkFailure,
                    -> null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        poller.stop()
        observersJob.cancel()
    }
}

internal fun AttemptStateResponse.State.toResultStateOrNull(): AttemptResultResponse.State? = when (this) {
    AttemptStateResponse.State.GRADING -> AttemptResultResponse.State.GRADING
    AttemptStateResponse.State.SCORED -> AttemptResultResponse.State.SCORED
    AttemptStateResponse.State.PENDING_REVIEW -> AttemptResultResponse.State.PENDING_REVIEW
    AttemptStateResponse.State.GRADING_ERROR -> AttemptResultResponse.State.GRADING_ERROR
    AttemptStateResponse.State.STARTING,
    AttemptStateResponse.State.IN_PROGRESS,
    AttemptStateResponse.State.ABORTED,
    AttemptStateResponse.State.UNKNOWN_DEFAULT_OPEN_API,
    -> null
}

internal fun AttemptResultResponse.State.toAttemptState(): AttemptStateResponse.State = when (this) {
    AttemptResultResponse.State.STARTING -> AttemptStateResponse.State.STARTING
    AttemptResultResponse.State.IN_PROGRESS -> AttemptStateResponse.State.IN_PROGRESS
    AttemptResultResponse.State.ABORTED -> AttemptStateResponse.State.ABORTED
    AttemptResultResponse.State.GRADING -> AttemptStateResponse.State.GRADING
    AttemptResultResponse.State.SCORED -> AttemptStateResponse.State.SCORED
    AttemptResultResponse.State.PENDING_REVIEW -> AttemptStateResponse.State.PENDING_REVIEW
    AttemptResultResponse.State.GRADING_ERROR -> AttemptStateResponse.State.GRADING_ERROR
    AttemptResultResponse.State.UNKNOWN_DEFAULT_OPEN_API -> AttemptStateResponse.State.UNKNOWN_DEFAULT_OPEN_API
}
