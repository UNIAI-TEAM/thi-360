package vn.unicom.thi360.feature.result

import androidx.compose.runtime.Immutable
import java.io.Closeable
import java.math.BigDecimal
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import vn.unicom.thi360.core.catalog.CatalogOptionItem
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.ConnectivityMonitor
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse
import vn.unicom.thi360.core.network.generated.model.AttemptReviewItem
import vn.unicom.thi360.core.network.generated.model.AttemptReviewResponse
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.toLoadFailed

@Immutable
data class AppealSelectableEssayItem(
    val itemId: UUID,
    val displayNo: Int,
    val earnedPoints: BigDecimal?,
    val maxPoints: BigDecimal?,
)

enum class AppealValidationError {
    NO_ITEMS_SELECTED,
    REASON_TOO_SHORT,
    REASON_TOO_LONG,
}

@Immutable
sealed interface AppealSubmitError {
    data object WindowClosed : AppealSubmitError
    data object LimitReached : AppealSubmitError
    data object AlreadyOpen : AppealSubmitError
    data object NotAllowed : AppealSubmitError
    data object ItemInvalid : AppealSubmitError
    data object ReasonInvalid : AppealSubmitError
    data object Offline : AppealSubmitError
    data object Generic : AppealSubmitError
}

@Immutable
data class AppealSheetState(
    val visible: Boolean = false,
    val idempotencyKey: String = "",
    val itemsState: LoadState<List<AppealSelectableEssayItem>> = LoadState.Loading,
    val selectedItemIds: Set<UUID> = emptySet(),
    val reason: String = "",
    val isSubmitting: Boolean = false,
    val validationError: AppealValidationError? = null,
    val submitError: AppealSubmitError? = null,
)

@Immutable
data class ResultUiState(
    val attemptId: String,
    val loadState: LoadState<AttemptResultResponse> = LoadState.Loading,
    val pollPhase: PollPhase = PollPhase.Idle,
    val isReloadingFromTimeout: Boolean = false,
    val isRetrying: Boolean = false,
    val examKinds: Map<String, CatalogOptionItem> = emptyMap(),
    val subjects: Map<String, CatalogOptionItem> = emptyMap(),
    val appealSheet: AppealSheetState = AppealSheetState(),
) {
    val isGradingTimedOut: Boolean
        get() = pollPhase is PollPhase.TimedOut
}

class ResultViewModel(
    private val attemptId: String,
    private val repository: ResultRepository,
    private val connectivityMonitor: ConnectivityMonitor,
    private val scope: CoroutineScope,
    private val poller: GradingPoller = GradingPoller(),
    private val idempotencyKeyGenerator: () -> String = { UUID.randomUUID().toString() },
) : Closeable {
    private val _state = MutableStateFlow(ResultUiState(attemptId = attemptId))
    val state: StateFlow<ResultUiState> = _state.asStateFlow()

    private val fetchMutex = Mutex()
    private var hasStartedInitialLoad: Boolean = false
    private var leftComposition: Boolean = false
    private var catalogsRequested: Boolean = false
    private var fetchInFlight: Boolean = false
    private var appealItemsLoadJob: Job? = null
    private var appealSubmitJob: Job? = null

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
        launch(start = CoroutineStart.UNDISPATCHED) {
            var lastOnline = connectivityMonitor.online.value
            connectivityMonitor.online.collect { isOnline ->
                val becameOnline = !lastOnline && isOnline
                lastOnline = isOnline
                val currentLoad = _state.value.loadState
                if (becameOnline && currentLoad is LoadState.Failed && currentLoad.kind == LoadFailureKind.Offline) {
                    retry()
                }
            }
        }
    }

    fun onEnterComposition() {
        if (!hasStartedInitialLoad) {
            onInitialAppear()
        } else if (leftComposition) {
            leftComposition = false
            onReappearFromSubRoute()
        }
    }

    fun onLeaveComposition() {
        leftComposition = true
        poller.stop()
    }

    fun onInitialAppear() {
        if (hasStartedInitialLoad) return
        hasStartedInitialLoad = true
        leftComposition = false
        ensureCatalogOptionsLoaded()
        scope.launch {
            fetchResult(isRetryButton = false)
        }
    }

    fun onReappearFromSubRoute() {
        ensureCatalogOptionsLoaded()
        scope.launch {
            fetchResult(isRetryButton = false)
        }
    }

    fun onBackground() {
        poller.onBackground()
    }

    fun onForeground() {
        poller.onForegroundResult(scope) {
            fetchResult(isRetryButton = false)
        }
    }

    fun retry() {
        if (fetchInFlight) return
        ensureCatalogOptionsLoaded()
        scope.launch {
            fetchResult(isRetryButton = true)
        }
    }

    fun reloadFromGradingTimeout() {
        poller.reloadResultFromTimeout(scope) {
            fetchResult(isRetryButton = false)
        }
    }

    fun openAppealSheet() {
        val freshKey = idempotencyKeyGenerator()
        _state.update { current ->
            current.copy(
                appealSheet = AppealSheetState(
                    visible = true,
                    idempotencyKey = freshKey,
                    itemsState = LoadState.Loading,
                ),
            )
        }
        loadAppealItems()
    }

    fun dismissAppealSheet() {
        if (_state.value.appealSheet.isSubmitting) return
        appealItemsLoadJob?.cancel()
        appealItemsLoadJob = null
        _state.update { current ->
            current.copy(appealSheet = current.appealSheet.copy(visible = false))
        }
    }

    fun retryLoadAppealItems() {
        if (!_state.value.appealSheet.visible) return
        _state.update { current ->
            current.copy(
                appealSheet = current.appealSheet.copy(
                    itemsState = LoadState.Loading,
                    submitError = null,
                ),
            )
        }
        loadAppealItems()
    }

    fun toggleAppealItem(itemId: UUID) {
        _state.update { current ->
            val sheet = current.appealSheet
            val updated = if (itemId in sheet.selectedItemIds) {
                sheet.selectedItemIds - itemId
            } else {
                sheet.selectedItemIds + itemId
            }
            current.copy(
                appealSheet = sheet.copy(
                    selectedItemIds = updated,
                    validationError = null,
                    submitError = null,
                ),
            )
        }
    }

    fun updateAppealReason(reason: String) {
        _state.update { current ->
            current.copy(
                appealSheet = current.appealSheet.copy(
                    reason = reason,
                    validationError = null,
                    submitError = null,
                ),
            )
        }
    }

    fun submitAppeal() {
        val sheet = _state.value.appealSheet
        if (!sheet.visible || sheet.isSubmitting) return

        val trimmedReason = sheet.reason.trim()
        val validation = when {
            sheet.selectedItemIds.isEmpty() -> AppealValidationError.NO_ITEMS_SELECTED
            trimmedReason.length < APPEAL_REASON_MIN_LENGTH -> AppealValidationError.REASON_TOO_SHORT
            trimmedReason.length > APPEAL_REASON_MAX_LENGTH -> AppealValidationError.REASON_TOO_LONG
            else -> null
        }
        if (validation != null) {
            _state.update { current ->
                current.copy(
                    appealSheet = current.appealSheet.copy(
                        validationError = validation,
                        submitError = null,
                    ),
                )
            }
            return
        }

        if (!connectivityMonitor.online.value) {
            _state.update { current ->
                current.copy(
                    appealSheet = current.appealSheet.copy(
                        validationError = null,
                        submitError = AppealSubmitError.Offline,
                    ),
                )
            }
            return
        }

        val keyToSend = sheet.idempotencyKey
        val itemIdsToSend = sheet.selectedItemIds.toList()
        _state.update { current ->
            current.copy(
                appealSheet = current.appealSheet.copy(
                    isSubmitting = true,
                    validationError = null,
                    submitError = null,
                ),
            )
        }

        appealSubmitJob = scope.launch {
            try {
                when (
                    val outcome = repository.submitAppeal(
                        attemptId = attemptId,
                        idempotencyKey = keyToSend,
                        itemIds = itemIdsToSend,
                        reason = trimmedReason,
                    )
                ) {
                    is ApiResult.Success -> {
                        _state.update { current ->
                            current.copy(
                                appealSheet = current.appealSheet.copy(
                                    visible = false,
                                    isSubmitting = false,
                                    submitError = null,
                                ),
                            )
                        }
                        fetchResult(isRetryButton = false)
                    }

                    is ApiResult.HttpFailure -> {
                        _state.update { current ->
                            current.copy(
                                appealSheet = current.appealSheet.copy(
                                    isSubmitting = false,
                                    submitError = mapAppealHttpError(outcome.error?.code),
                                ),
                            )
                        }
                    }

                    is ApiResult.NetworkFailure -> {
                        val error = if (!connectivityMonitor.online.value) {
                            AppealSubmitError.Offline
                        } else {
                            AppealSubmitError.Generic
                        }
                        _state.update { current ->
                            current.copy(
                                appealSheet = current.appealSheet.copy(
                                    isSubmitting = false,
                                    submitError = error,
                                ),
                            )
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
        }
    }

    private fun loadAppealItems() {
        appealItemsLoadJob?.cancel()
        appealItemsLoadJob = scope.launch {
            if (!connectivityMonitor.online.value) {
                _state.update { current ->
                    current.copy(
                        appealSheet = current.appealSheet.copy(
                            itemsState = LoadState.Failed(kind = LoadFailureKind.Offline, canRetry = true),
                        ),
                    )
                }
                return@launch
            }
            when (val outcome = repository.review(attemptId)) {
                is ApiResult.Success -> {
                    val eligible = extractEligibleEssayItems(outcome.data)
                    _state.update { current ->
                        current.copy(
                            appealSheet = current.appealSheet.copy(
                                itemsState = if (eligible.isEmpty()) {
                                    LoadState.Empty
                                } else {
                                    LoadState.Loaded(eligible)
                                },
                            ),
                        )
                    }
                }

                is ApiResult.HttpFailure -> {
                    _state.update { current ->
                        current.copy(
                            appealSheet = current.appealSheet.copy(
                                itemsState = outcome.toLoadFailed(),
                            ),
                        )
                    }
                }

                is ApiResult.NetworkFailure -> {
                    _state.update { current ->
                        current.copy(
                            appealSheet = current.appealSheet.copy(
                                itemsState = outcome.toLoadFailed(isOnline = connectivityMonitor.online.value),
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun ensureCatalogOptionsLoaded() {
        if (catalogsRequested) return
        catalogsRequested = true
        scope.launch {
            val examDeferred = async { repository.loadExamKinds() }
            val subjectDeferred = async { repository.loadSubjects() }
            val exams = examDeferred.await()
            val subjects = subjectDeferred.await()
            _state.update { current ->
                current.copy(
                    examKinds = if (exams.isNotEmpty()) exams else current.examKinds,
                    subjects = if (subjects.isNotEmpty()) subjects else current.subjects,
                )
            }
        }
    }

    private suspend fun fetchResult(isRetryButton: Boolean): AttemptResultResponse? {
        return fetchMutex.withLock {
            fetchInFlight = true
            val priorLoaded = (_state.value.loadState as? LoadState.Loaded)?.value
            if (isRetryButton) {
                _state.update { current ->
                    current.copy(
                        isRetrying = true,
                        loadState = if (priorLoaded == null) LoadState.Loading else current.loadState,
                    )
                }
            } else if (priorLoaded == null) {
                _state.update { it.copy(loadState = LoadState.Loading) }
            }

            try {
                if (!connectivityMonitor.online.value) {
                    applyFailure(
                        failed = LoadState.Failed(kind = LoadFailureKind.Offline, canRetry = true),
                        priorLoaded = priorLoaded,
                    )
                    return@withLock null
                }

                when (val outcome = repository.result(attemptId)) {
                    is ApiResult.Success -> {
                        val response = outcome.data
                        _state.update { current ->
                            current.copy(
                                loadState = LoadState.Loaded(value = response, stale = false),
                                isRetrying = false,
                            )
                        }
                        poller.onResult(response, scope) {
                            fetchResult(isRetryButton = false)
                        }
                        response
                    }

                    is ApiResult.HttpFailure -> {
                        val failed = outcome.toLoadFailed()
                        applyFailure(failed = failed, priorLoaded = priorLoaded)
                        null
                    }

                    is ApiResult.NetworkFailure -> {
                        val failed = outcome.toLoadFailed(isOnline = connectivityMonitor.online.value)
                        applyFailure(failed = failed, priorLoaded = priorLoaded)
                        null
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                fetchInFlight = false
                _state.update { it.copy(isRetrying = false) }
            }
        }
    }

    private fun applyFailure(
        failed: LoadState.Failed,
        priorLoaded: AttemptResultResponse?,
    ) {
        val isTerminalRouteError = failed.kind is LoadFailureKind.NotFound ||
            (failed.kind is LoadFailureKind.Conflict && failed.kind.code == ATTEMPT_NOT_FINISHED_CODE)
        if (priorLoaded != null && !isTerminalRouteError) {
            _state.update { current ->
                current.copy(
                    loadState = LoadState.Loaded(value = priorLoaded, stale = true),
                    isRetrying = false,
                )
            }
        } else {
            poller.stop()
            _state.update { current ->
                current.copy(
                    loadState = failed,
                    isRetrying = false,
                )
            }
        }
    }

    override fun close() {
        poller.stop()
        appealItemsLoadJob?.cancel()
        appealSubmitJob?.cancel()
        observersJob.cancel()
    }

    companion object {
        const val ATTEMPT_NOT_FINISHED_CODE: String = "ATTEMPT_NOT_FINISHED"
        const val APPEAL_REASON_MIN_LENGTH: Int = 20
        const val APPEAL_REASON_MAX_LENGTH: Int = 1000

        internal fun extractEligibleEssayItems(response: AttemptReviewResponse): List<AppealSelectableEssayItem> =
            response.items.orEmpty()
                .filter { item ->
                    item.itemId != null &&
                        item.questionType == AttemptReviewItem.QuestionType.ESSAY &&
                        item.outcome != null &&
                        item.outcome != AttemptReviewItem.Outcome.BLANK &&
                        item.outcome != AttemptReviewItem.Outcome.PENDING_REVIEW
                }
                .sortedWith(compareBy({ it.ord ?: Int.MAX_VALUE }, { it.displayNo ?: Int.MAX_VALUE }))
                .mapIndexed { index, item ->
                    AppealSelectableEssayItem(
                        itemId = checkNotNull(item.itemId),
                        displayNo = item.displayNo ?: (index + 1),
                        earnedPoints = item.earnedPoints,
                        maxPoints = item.pointsMax,
                    )
                }

        internal fun mapAppealHttpError(code: String?): AppealSubmitError = when (code) {
            "APPEAL_WINDOW_CLOSED" -> AppealSubmitError.WindowClosed
            "APPEAL_LIMIT_REACHED" -> AppealSubmitError.LimitReached
            "REGRADE_ALREADY_OPEN" -> AppealSubmitError.AlreadyOpen
            "REGRADE_NOT_ALLOWED" -> AppealSubmitError.NotAllowed
            "APPEAL_ITEM_INVALID" -> AppealSubmitError.ItemInvalid
            "APPEAL_REASON_INVALID" -> AppealSubmitError.ReasonInvalid
            else -> AppealSubmitError.Generic
        }
    }
}
