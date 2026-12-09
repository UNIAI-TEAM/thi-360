package vn.unicom.thi360.feature.result.review

import androidx.compose.runtime.Immutable
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.ConnectivityMonitor
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.toLoadFailed
import vn.unicom.thi360.feature.ai.AiBlockState
import vn.unicom.thi360.feature.ai.AiRepository
import vn.unicom.thi360.feature.ai.ExplanationContentData
import vn.unicom.thi360.feature.result.ResultRepository

@Immutable
data class ReviewUiState(
    val attemptId: String,
    val loadState: LoadState<ReviewModel> = LoadState.Loading,
    val headerResult: AttemptResultResponse? = null,
    val selectedPartIndex: Int = 0,
    val activeGroupIndex: Int = 0,
    val isRetrying: Boolean = false,
    val aiExplanations: Map<String, AiBlockState<ExplanationContentData?>> = emptyMap(),
    val aiOpenItemIds: Set<String> = emptySet(),
) {
    val selectedPart: ReviewPart?
        get() {
            val parts = (loadState as? LoadState.Loaded)?.value?.parts.orEmpty()
            return parts.getOrNull(selectedPartIndex) ?: parts.firstOrNull()
        }

    val activeGroups: List<ReviewGroup>
        get() = selectedPart?.groups.orEmpty()
}

class ReviewViewModel(
    private val attemptId: String,
    private val repository: ResultRepository,
    private val connectivityMonitor: ConnectivityMonitor,
    private val scope: CoroutineScope,
    private val aiRepository: AiRepository? = null,
    private val aiPollIntervalMillis: Long = DEFAULT_AI_POLL_INTERVAL_MILLIS,
) : Closeable {
    private val _state = MutableStateFlow(ReviewUiState(attemptId = attemptId))
    val state: StateFlow<ReviewUiState> = _state.asStateFlow()

    private val loadMutex = Mutex()
    private val aiInFlightIds = ConcurrentHashMap.newKeySet<String>()
    private var hasLoadedOnce: Boolean = false
    private var fetchInFlight: Boolean = false
    private var aiPollJob: Job? = null

    private val connectivityJob: Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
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

    fun onAppear() {
        if (hasLoadedOnce) return
        hasLoadedOnce = true
        scope.launch {
            fetchReview()
        }
    }

    fun retry() {
        if (fetchInFlight) return
        scope.launch {
            fetchReview()
        }
    }

    fun selectPart(index: Int) {
        val parts = (_state.value.loadState as? LoadState.Loaded)?.value?.parts.orEmpty()
        if (index !in parts.indices) return
        _state.update { current ->
            current.copy(
                selectedPartIndex = index,
                activeGroupIndex = 0,
            )
        }
    }

    fun selectGroup(index: Int) {
        val groups = _state.value.activeGroups
        if (index !in groups.indices) return
        _state.update { it.copy(activeGroupIndex = index) }
    }

    fun previousGroup(): Int? {
        val current = _state.value.activeGroupIndex
        if (current <= 0) return null
        val target = current - 1
        _state.update { it.copy(activeGroupIndex = target) }
        return target
    }

    fun nextGroup(): Int? {
        val groups = _state.value.activeGroups
        val current = _state.value.activeGroupIndex
        if (current < 0 || current >= groups.lastIndex) return null
        val target = current + 1
        _state.update { it.copy(activeGroupIndex = target) }
        return target
    }

    fun toggleAiExplanation(itemId: String) {
        val currentOpen = itemId in _state.value.aiOpenItemIds
        if (currentOpen) {
            collapseAiExplanation(itemId)
            return
        }
        val itemState = _state.value.aiExplanations[itemId]
        _state.update { it.copy(aiOpenItemIds = it.aiOpenItemIds + itemId) }
        if (itemState is AiBlockState.Creatable) {
            requestAiExplanation(itemId)
        }
    }

    fun collapseAiExplanation(itemId: String) {
        _state.update { it.copy(aiOpenItemIds = it.aiOpenItemIds - itemId) }
    }

    fun requestAiExplanation(itemId: String) {
        val repo = aiRepository ?: return
        if (!aiInFlightIds.add(itemId)) return
        _state.update { current ->
            current.copy(
                aiExplanations = current.aiExplanations + (itemId to AiBlockState.Generating(previous = null)),
                aiOpenItemIds = current.aiOpenItemIds + itemId,
            )
        }
        scope.launch {
            try {
                val nextState = repo.requestAttemptItemExplanation(attemptId, itemId)
                _state.update { current ->
                    current.copy(aiExplanations = current.aiExplanations + (itemId to nextState))
                }
                if (nextState is AiBlockState.Generating) {
                    ensureAiPolling()
                }
            } finally {
                aiInFlightIds.remove(itemId)
            }
        }
    }

    fun recordAiOutputView(outputId: String) {
        val repo = aiRepository ?: return
        scope.launch {
            repo.recordOutputView(outputId)
        }
    }

    private suspend fun fetchReview() {
        loadMutex.withLock {
            fetchInFlight = true
            _state.update { it.copy(loadState = LoadState.Loading, isRetrying = true) }
            try {
                if (!connectivityMonitor.online.value) {
                    _state.update {
                        it.copy(
                            loadState = LoadState.Failed(
                                kind = LoadFailureKind.Offline,
                                canRetry = true,
                            ),
                            isRetrying = false,
                        )
                    }
                    return@withLock
                }

                when (val outcome = repository.review(attemptId)) {
                    is ApiResult.Success -> {
                        val model = ReviewMapper.map(outcome.data)
                        val cachedHeader = repository.cachedResultIfFresh(attemptId)
                        _state.update {
                            it.copy(
                                loadState = LoadState.Loaded(value = model, stale = false),
                                headerResult = cachedHeader,
                                selectedPartIndex = 0,
                                activeGroupIndex = 0,
                                isRetrying = false,
                            )
                        }
                        if (cachedHeader == null) {
                            fetchHeaderResult()
                        }
                        if (aiRepository != null) {
                            scope.launch { loadAiExplanations() }
                        }
                    }

                    is ApiResult.HttpFailure -> {
                        val failed = if (outcome.statusCode == 403) {
                            LoadState.Failed(kind = LoadFailureKind.Server, canRetry = true)
                        } else {
                            outcome.toLoadFailed()
                        }
                        _state.update {
                            it.copy(loadState = failed, isRetrying = false)
                        }
                    }

                    is ApiResult.NetworkFailure -> {
                        val failed = outcome.toLoadFailed(isOnline = connectivityMonitor.online.value)
                        _state.update {
                            it.copy(loadState = failed, isRetrying = false)
                        }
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

    private suspend fun fetchHeaderResult() {
        when (val resultOutcome = repository.result(attemptId)) {
            is ApiResult.Success -> {
                _state.update { it.copy(headerResult = resultOutcome.data) }
            }
            else -> Unit
        }
    }

    private suspend fun loadAiExplanations() {
        val repo = aiRepository ?: return
        when (val outcome = repo.loadAttemptExplanations(attemptId)) {
            is ApiResult.Success -> {
                _state.update { current ->
                    val merged = LinkedHashMap<String, AiBlockState<ExplanationContentData?>>(
                        outcome.data.statesByItemId.size,
                    )
                    for ((itemId, incoming) in outcome.data.statesByItemId) {
                        val existing = current.aiExplanations[itemId]
                        val resolved = when {
                            itemId in aiInFlightIds -> AiBlockState.Generating(previous = null)
                            existing is AiBlockState.NoBenefit && existing.showNotice && incoming is AiBlockState.NoBenefit ->
                                existing
                            else -> incoming
                        }
                        merged[itemId] = resolved
                    }
                    for ((itemId, existing) in current.aiExplanations) {
                        if (itemId !in merged && (itemId in aiInFlightIds || (existing is AiBlockState.NoBenefit && existing.showNotice))) {
                            merged[itemId] = existing
                        }
                    }
                    current.copy(aiExplanations = merged)
                }
                if (_state.value.aiExplanations.values.any { it is AiBlockState.Generating }) {
                    ensureAiPolling()
                } else {
                    aiPollJob?.cancel()
                    aiPollJob = null
                }
            }
            else -> Unit
        }
    }

    private fun ensureAiPolling() {
        if (aiRepository == null || aiPollJob?.isActive == true) return
        aiPollJob = scope.launch {
            while (isActive) {
                delay(aiPollIntervalMillis)
                loadAiExplanations()
                if (_state.value.aiExplanations.values.none { it is AiBlockState.Generating }) {
                    break
                }
            }
        }
    }

    override fun close() {
        connectivityJob.cancel()
        aiPollJob?.cancel()
    }

    companion object {
        const val REVIEW_NOT_AVAILABLE_CODE: String = "REVIEW_NOT_AVAILABLE"
        const val DEFAULT_AI_POLL_INTERVAL_MILLIS: Long = 2_000L
    }
}
