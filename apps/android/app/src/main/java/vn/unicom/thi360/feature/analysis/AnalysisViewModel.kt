package vn.unicom.thi360.feature.analysis

import androidx.lifecycle.SavedStateHandle
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.ConnectivityMonitor
import vn.unicom.thi360.core.network.generated.model.CommentaryOutput
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.RealtimeHub
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.realtime.SyncGate
import vn.unicom.thi360.core.realtime.SyncReason
import vn.unicom.thi360.core.realtime.effectiveIntervalMillis
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.toLoadFailed
import vn.unicom.thi360.feature.ai.AiBlockState
import vn.unicom.thi360.feature.ai.AiFailureReason
import vn.unicom.thi360.feature.ai.AiRefreshAction
import vn.unicom.thi360.feature.ai.displayedOutput

class AnalysisViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val repository: AnalysisRepository,
    private val connectivityMonitor: ConnectivityMonitor,
    private val scope: CoroutineScope,
    initialKindCode: String? = null,
    initialSubjectItemId: String? = null,
    initialSubjectCode: String? = null,
    initialRange: AnalysisRange? = null,
    private val localeProvider: () -> String = { "vi" },
    private val pollIntervalMillis: Long = DEFAULT_COMMENTARY_POLL_INTERVAL_MILLIS,
    private val realtimeHub: RealtimeHub? = AppSessionContainer.currentRealtimeHubOrNull(),
) : Closeable {

    private val hasSavedState = savedStateHandle.contains(KEY_RANGE) ||
        savedStateHandle.contains(KEY_KIND) ||
        savedStateHandle.contains(KEY_SUBJECT_ITEM_ID)

    private var pendingSubjectCode: String? = if (!hasSavedState && initialSubjectItemId.isNullOrBlank()) {
        initialSubjectCode?.trim()?.takeIf { it.isNotEmpty() }
    } else {
        null
    }

    private val initialFilter = if (hasSavedState) {
        AnalysisFilter(
            kindCode = savedStateHandle.get<String>(KEY_KIND)?.takeIf { it.isNotBlank() },
            subjectItemId = savedStateHandle.get<String>(KEY_SUBJECT_ITEM_ID)?.takeIf { it.isNotBlank() },
            range = AnalysisRange.fromWire(savedStateHandle.get<String>(KEY_RANGE)),
        )
    } else {
        AnalysisFilter(
            kindCode = initialKindCode?.trim()?.takeIf { it.isNotEmpty() },
            subjectItemId = initialSubjectItemId?.trim()?.takeIf { it.isNotEmpty() },
            range = initialRange ?: AnalysisRange.D90,
        )
    }

    private val _state = MutableStateFlow(
        AnalysisUiState(
            filter = initialFilter,
            selectedProgressTopicId = savedStateHandle.get<String>(KEY_PROGRESS_TOPIC_ID)?.takeIf { it.isNotBlank() },
        ),
    )
    val state: StateFlow<AnalysisUiState> = _state.asStateFlow()

    private val loadGeneration = AtomicLong(0L)
    private val commentaryGeneration = AtomicLong(0L)
    private val commentaryFetchMutex = Mutex()
    private val postedFingerprintKeys = ConcurrentHashMap.newKeySet<String>()
    private var hasLoadedOnce = false
    private var activeLoadJob: Job? = null
    private var commentaryJob: Job? = null
    private var commentaryPollJob: Job? = null
    private var commentaryHubObserverJob: Job? = null
    private var commentaryHubSubscription: Closeable? = null
    private var commentarySyncGate: SyncGate? = null
    private var commentaryWakeChannel: Channel<Unit>? = null
    private var commentaryWasStretched = false
    private var commentaryRetryInFlight = false
    private var lastLoadedLocale: String? = null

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

    init {
        persistFilter(initialFilter)
    }

    fun onAppear() {
        val currentLocale = localeProvider()
        if (!hasLoadedOnce) {
            hasLoadedOnce = true
            lastLoadedLocale = currentLocale
            triggerLoad(filter = _state.value.filter, isFilterSwitch = false, isRetry = false)
            return
        }
        if (lastLoadedLocale != null && lastLoadedLocale != currentLocale) {
            lastLoadedLocale = currentLocale
            triggerLoad(filter = _state.value.filter, isFilterSwitch = true, isRetry = false)
        }
    }

    fun onLocaleChanged(localeTag: String) {
        if (!hasLoadedOnce) return
        if (lastLoadedLocale == localeTag) return
        lastLoadedLocale = localeTag
        triggerLoad(filter = _state.value.filter, isFilterSwitch = true, isRetry = false)
    }

    fun selectKind(kindCode: String) {
        val normalized = kindCode.trim().takeIf { it.isNotEmpty() } ?: return
        val current = _state.value.filter
        if (current.kindCode.equals(normalized, ignoreCase = true) && current.subjectItemId == null) return
        pendingSubjectCode = null
        val next = current.copy(kindCode = normalized, subjectItemId = null)
        applyFilterChange(next)
    }

    fun selectSubject(subjectItemId: String?) {
        val normalized = subjectItemId?.trim()?.takeIf { it.isNotEmpty() }
        val current = _state.value.filter
        if (current.subjectItemId == normalized) return
        pendingSubjectCode = null
        val next = current.copy(subjectItemId = normalized)
        applyFilterChange(next)
    }

    fun selectRange(range: AnalysisRange) {
        val current = _state.value.filter
        if (current.range == range) return
        val next = current.copy(range = range)
        applyFilterChange(next)
    }

    fun selectProgressTopic(topicItemId: String?) {
        val normalized = topicItemId?.trim()?.takeIf { it.isNotEmpty() }
        savedStateHandle[KEY_PROGRESS_TOPIC_ID] = normalized
        _state.update { it.copy(selectedProgressTopicId = normalized) }
    }

    fun retry() {
        triggerLoad(filter = _state.value.filter, isFilterSwitch = false, isRetry = true)
    }

    fun retryCommentary() {
        if (commentaryRetryInFlight) return
        val loaded = (_state.value.loadState as? LoadState.Loaded)?.value ?: return
        val kindCode = loaded.selectedKindCode ?: return
        val generation = loadGeneration.get()
        val commentaryGen = commentaryGeneration.incrementAndGet()
        val previous = _state.value.commentaryState.displayedOutput()
        stopCommentaryWork()
        commentaryRetryInFlight = true
        _state.update { it.copy(commentaryState = AiBlockState.Generating(previous = previous)) }
        commentaryJob = scope.launch {
            try {
                val result = repository.requestCommentary(
                    kind = kindCode,
                    subjectItemId = loaded.selectedSubjectItemId,
                    range = loaded.selectedRange,
                    previousOutput = previous,
                )
                if (!isCurrentCommentary(generation, commentaryGen)) return@launch
                _state.update { current ->
                    current.copy(
                        commentaryState = result.state,
                        commentaryFingerprint = result.fingerprint ?: current.commentaryFingerprint,
                    )
                }
                if (result.state is AiBlockState.Generating) {
                    startPolling(
                        generation = generation,
                        commentaryGen = commentaryGen,
                        kindCode = kindCode,
                        subjectItemId = loaded.selectedSubjectItemId,
                        range = loaded.selectedRange,
                    )
                }
            } finally {
                if (commentaryGeneration.get() == commentaryGen) {
                    commentaryRetryInFlight = false
                }
            }
        }
    }

    fun recordOutputView(outputId: String) {
        scope.launch {
            repository.recordOutputView(outputId)
        }
    }

    private fun applyFilterChange(next: AnalysisFilter) {
        persistFilter(next)
        savedStateHandle[KEY_PROGRESS_TOPIC_ID] = null
        _state.update { current ->
            current.copy(
                filter = next,
                selectedProgressTopicId = null,
            )
        }
        triggerLoad(filter = next, isFilterSwitch = true, isRetry = false)
    }

    private fun persistFilter(filter: AnalysisFilter) {
        savedStateHandle[KEY_KIND] = filter.kindCode
        savedStateHandle[KEY_SUBJECT_ITEM_ID] = filter.subjectItemId
        savedStateHandle[KEY_RANGE] = filter.range.wireValue
    }

    private fun triggerLoad(
        filter: AnalysisFilter,
        isFilterSwitch: Boolean,
        isRetry: Boolean,
    ) {
        val generation = loadGeneration.incrementAndGet()
        commentaryGeneration.incrementAndGet()
        activeLoadJob?.cancel()
        stopCommentaryWork()
        commentaryRetryInFlight = false

        val priorLoaded = (_state.value.loadState as? LoadState.Loaded)?.value
        _state.update { current ->
            current.copy(
                loadState = if (priorLoaded != null && (isFilterSwitch || isRetry)) {
                    current.loadState
                } else {
                    LoadState.Loading
                },
                isFilterRefreshing = priorLoaded != null && isFilterSwitch,
                isRetrying = isRetry,
                commentaryState = if (isFilterSwitch) AiBlockState.Hidden else current.commentaryState,
            )
        }

        activeLoadJob = scope.launch {
            try {
                if (!connectivityMonitor.online.value) {
                    applyLoadFailure(
                        generation = generation,
                        failed = LoadState.Failed(kind = LoadFailureKind.Offline, canRetry = true),
                        priorLoaded = priorLoaded,
                    )
                    return@launch
                }

                when (val outcome = repository.loadAnalysis(filter.kindCode, filter.subjectItemId, filter.range)) {
                    is ApiResult.Success -> {
                        if (loadGeneration.get() != generation) return@launch
                        val model = outcome.data

                        val unresolvedCode = pendingSubjectCode
                        if (unresolvedCode != null && model.selectedSubjectItemId == null) {
                            val matchedSubject = model.availableSubjects.firstOrNull {
                                it.code.equals(unresolvedCode, ignoreCase = true)
                            }
                            pendingSubjectCode = null
                            if (matchedSubject != null) {
                                val resolvedFilter = AnalysisFilter(
                                    kindCode = model.selectedKindCode ?: filter.kindCode,
                                    subjectItemId = matchedSubject.subjectItemId,
                                    range = model.selectedRange,
                                )
                                persistFilter(resolvedFilter)
                                _state.update { it.copy(filter = resolvedFilter) }
                                triggerLoad(filter = resolvedFilter, isFilterSwitch = false, isRetry = false)
                                return@launch
                            }
                        }

                        val resolvedFilter = AnalysisFilter(
                            kindCode = model.selectedKindCode ?: filter.kindCode,
                            subjectItemId = model.selectedSubjectItemId,
                            range = model.selectedRange,
                        )
                        persistFilter(resolvedFilter)

                        val validTopicId = _state.value.selectedProgressTopicId?.takeIf { selectedId ->
                            !model.isExamScope && model.topicStats.any { it.topicItemId == selectedId }
                        }
                        if (validTopicId != _state.value.selectedProgressTopicId) {
                            savedStateHandle[KEY_PROGRESS_TOPIC_ID] = validTopicId
                        }

                        val nextLoadState = if (model.isEmptyNoAttempts) {
                            LoadState.Empty
                        } else {
                            LoadState.Loaded(value = model, stale = false)
                        }
                        _state.update { current ->
                            current.copy(
                                filter = resolvedFilter,
                                loadState = nextLoadState,
                                isFilterRefreshing = false,
                                isRetrying = false,
                                selectedProgressTopicId = validTopicId,
                                commentaryState = if (model.isEmptyNoAttempts) AiBlockState.Hidden else current.commentaryState,
                            )
                        }

                        val kindCode = model.selectedKindCode
                        if (!model.isEmptyNoAttempts && kindCode != null) {
                            startCommentaryLoad(
                                generation = generation,
                                kindCode = kindCode,
                                subjectItemId = model.selectedSubjectItemId,
                                range = model.selectedRange,
                            )
                        }
                    }

                    is ApiResult.HttpFailure -> {
                        applyLoadFailure(
                            generation = generation,
                            failed = outcome.toLoadFailed(),
                            priorLoaded = priorLoaded,
                        )
                    }

                    is ApiResult.NetworkFailure -> {
                        applyLoadFailure(
                            generation = generation,
                            failed = outcome.toLoadFailed(isOnline = connectivityMonitor.online.value),
                            priorLoaded = priorLoaded,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
        }
    }

    private fun startCommentaryLoad(
        generation: Long,
        kindCode: String,
        subjectItemId: String?,
        range: AnalysisRange,
    ) {
        val commentaryGen = commentaryGeneration.incrementAndGet()
        stopCommentaryWork()
        commentaryRetryInFlight = false
        commentaryJob = scope.launch {
            when (val outcome = repository.loadCommentary(kindCode, subjectItemId, range)) {
                is ApiResult.Success -> {
                    val shouldPoll = handleFetchedCommentary(
                        generation = generation,
                        commentaryGen = commentaryGen,
                        kindCode = kindCode,
                        subjectItemId = subjectItemId,
                        range = range,
                        fetched = outcome.data,
                    )
                    if (shouldPoll) {
                        startPolling(generation, commentaryGen, kindCode, subjectItemId, range)
                    }
                }
                is ApiResult.HttpFailure,
                is ApiResult.NetworkFailure,
                -> {
                    if (!isCurrentCommentary(generation, commentaryGen)) return@launch
                    val previous = _state.value.commentaryState.displayedOutput()
                    _state.update { current ->
                        current.copy(
                            commentaryState = AiBlockState.Failed(
                                failure = AiFailureReason.PROVIDER_UNAVAILABLE,
                                previous = previous,
                            ),
                        )
                    }
                }
            }
        }
    }

    private suspend fun handleFetchedCommentary(
        generation: Long,
        commentaryGen: Long,
        kindCode: String,
        subjectItemId: String?,
        range: AnalysisRange,
        fetched: CommentaryFetchResult,
    ): Boolean {
        if (!isCurrentCommentary(generation, commentaryGen)) return false
        val state = fetched.state
        _state.update { current ->
            current.copy(
                commentaryState = state,
                commentaryFingerprint = fetched.fingerprint ?: current.commentaryFingerprint,
            )
        }

        // P-12: send POST at most once per (scope, locale, fingerprint) only for Creatable or Outdated{CREATE}.
        val shouldAutoCreate = state is AiBlockState.Creatable ||
            (state is AiBlockState.Outdated && state.refresh == AiRefreshAction.CREATE)

        if (shouldAutoCreate) {
            val fingerprint = fetched.fingerprint
            val localeTag = fetched.locale ?: localeProvider()
            val postKey = buildPostKey(kindCode, subjectItemId, range, localeTag, fingerprint)
            if (fingerprint != null && postedFingerprintKeys.add(postKey)) {
                val previous = state.displayedOutput()
                _state.update { it.copy(commentaryState = AiBlockState.Generating(previous = previous)) }
                val postResult = repository.requestCommentary(
                    kind = kindCode,
                    subjectItemId = subjectItemId,
                    range = range,
                    previousOutput = previous,
                )
                if (!isCurrentCommentary(generation, commentaryGen)) return false
                _state.update { current ->
                    current.copy(
                        commentaryState = postResult.state,
                        commentaryFingerprint = postResult.fingerprint ?: current.commentaryFingerprint,
                    )
                }
                return postResult.state is AiBlockState.Generating
            }
            return false
        }
        return state is AiBlockState.Generating
    }

    private fun startPolling(
        generation: Long,
        commentaryGen: Long,
        kindCode: String,
        subjectItemId: String?,
        range: AnalysisRange,
    ) {
        if (commentaryPollJob?.isActive == true) return
        if (realtimeHub?.sessionStopped?.value == true) {
            stopCommentaryPollingOnly()
            return
        }

        val wake = Channel<Unit>(Channel.CONFLATED)
        commentaryWakeChannel = wake

        val hub = realtimeHub
        if (hub != null) {
            val gate = SyncGate(
                scope = scope,
                isActive = { isCurrentCommentary(generation, commentaryGen) && _state.value.commentaryState is AiBlockState.Generating },
                onLoad = { _, _ ->
                    val shouldContinue = pollCommentaryOnce(generation, commentaryGen, kindCode, subjectItemId, range)
                    if (!shouldContinue) {
                        stopCommentaryPollingOnly()
                    }
                },
            )
            commentarySyncGate = gate
            val initialHealth = hub.health.value
            if (initialHealth is Health.Healthy &&
                effectiveIntervalMillis(pollIntervalMillis, initialHealth) > pollIntervalMillis
            ) {
                commentaryWasStretched = true
            }
            commentaryHubSubscription = hub.subscribe(
                topic = RealtimeTopic.PRACTICE_COMMENTARY,
                key = null,
            ) { reasons ->
                if (isCurrentCommentary(generation, commentaryGen) &&
                    _state.value.commentaryState is AiBlockState.Generating
                ) {
                    gate.request(reasons)
                }
            }
            commentaryHubObserverJob = scope.launch {
                launch {
                    hub.sessionStopped.collect { stopped ->
                        if (stopped) {
                            stopCommentaryPollingOnly()
                        }
                    }
                }
                launch {
                    var lastHealth = hub.health.value
                    hub.health.collect { nextHealth ->
                        if (!isCurrentCommentary(generation, commentaryGen) ||
                            _state.value.commentaryState !is AiBlockState.Generating
                        ) {
                            return@collect
                        }
                        if (nextHealth == lastHealth) return@collect
                        val previous = lastHealth
                        lastHealth = nextHealth
                        when (nextHealth) {
                            is Health.Healthy -> {
                                if (effectiveIntervalMillis(pollIntervalMillis, nextHealth) > pollIntervalMillis) {
                                    commentaryWasStretched = true
                                }
                                wake.trySend(Unit)
                            }
                            is Health.Unhealthy -> {
                                val shouldFallback = commentaryWasStretched
                                commentaryWasStretched = false
                                if (shouldFallback) {
                                    gate.request(SyncReason.FOREGROUND)
                                }
                                if (shouldFallback || previous is Health.Healthy) {
                                    wake.trySend(Unit)
                                }
                            }
                            Health.Idle, Health.Connecting -> Unit
                        }
                    }
                }
            }
        }

        commentaryPollJob = scope.launch {
            while (isActive && isCurrentCommentary(generation, commentaryGen)) {
                val health = realtimeHub?.health?.value ?: Health.Idle
                val interval = effectiveIntervalMillis(pollIntervalMillis, health)
                if (health is Health.Healthy && interval > pollIntervalMillis) {
                    commentaryWasStretched = true
                }
                val woke = awaitCommentaryDelayOrWake(interval, wake)
                if (!isActive || !isCurrentCommentary(generation, commentaryGen)) break
                if (woke) continue
                val shouldContinue = pollCommentaryOnce(generation, commentaryGen, kindCode, subjectItemId, range)
                if (!shouldContinue) {
                    stopCommentaryPollingOnly()
                    break
                }
            }
        }
    }

    private suspend fun pollCommentaryOnce(
        generation: Long,
        commentaryGen: Long,
        kindCode: String,
        subjectItemId: String?,
        range: AnalysisRange,
    ): Boolean = commentaryFetchMutex.withLock {
        if (!isCurrentCommentary(generation, commentaryGen)) return@withLock false
        if (_state.value.commentaryState !is AiBlockState.Generating) return@withLock false
        when (val outcome = repository.loadCommentary(kindCode, subjectItemId, range)) {
            is ApiResult.Success -> {
                handleFetchedCommentary(
                    generation = generation,
                    commentaryGen = commentaryGen,
                    kindCode = kindCode,
                    subjectItemId = subjectItemId,
                    range = range,
                    fetched = outcome.data,
                )
            }
            is ApiResult.HttpFailure,
            is ApiResult.NetworkFailure,
            -> {
                if (!isCurrentCommentary(generation, commentaryGen)) return@withLock false
                val previous = _state.value.commentaryState.displayedOutput()
                _state.update { current ->
                    current.copy(
                        commentaryState = AiBlockState.Failed(
                            failure = AiFailureReason.PROVIDER_UNAVAILABLE,
                            previous = previous,
                        ),
                    )
                }
                false
            }
        }
    }

    private suspend fun awaitCommentaryDelayOrWake(delayMs: Long, wake: Channel<Unit>): Boolean {
        if (realtimeHub == null) {
            delay(delayMs)
            return false
        }
        val timer = scope.launch { delay(delayMs) }
        return try {
            select {
                wake.onReceiveCatching { true }
                timer.onJoin { false }
            }
        } finally {
            timer.cancel()
        }
    }

    private fun stopCommentaryPollingOnly() {
        commentaryWasStretched = false
        commentarySyncGate?.close()
        commentarySyncGate = null
        commentaryHubSubscription?.close()
        commentaryHubSubscription = null
        commentaryHubObserverJob?.cancel()
        commentaryHubObserverJob = null
        commentaryPollJob?.cancel()
        commentaryPollJob = null
        commentaryWakeChannel?.close()
        commentaryWakeChannel = null
    }

    private fun isCurrentCommentary(generation: Long, commentaryGen: Long): Boolean =
        loadGeneration.get() == generation && commentaryGeneration.get() == commentaryGen

    private fun applyLoadFailure(
        generation: Long,
        failed: LoadState.Failed,
        priorLoaded: AnalysisModel?,
    ) {
        if (loadGeneration.get() != generation) return
        _state.update { current ->
            current.copy(
                loadState = if (priorLoaded != null) {
                    LoadState.Loaded(value = priorLoaded, stale = true)
                } else {
                    failed
                },
                isFilterRefreshing = false,
                isRetrying = false,
            )
        }
    }

    private fun stopCommentaryWork() {
        commentaryJob?.cancel()
        commentaryJob = null
        stopCommentaryPollingOnly()
    }

    private fun buildPostKey(
        kindCode: String,
        subjectItemId: String?,
        range: AnalysisRange,
        locale: String,
        fingerprint: String?,
    ): String = "$kindCode|${subjectItemId ?: "ALL"}|${range.wireValue}|$locale|${fingerprint.orEmpty()}"

    override fun close() {
        stopCommentaryWork()
        activeLoadJob?.cancel()
        connectivityJob.cancel()
    }

    companion object {
        const val KEY_KIND: String = "analysis_kind"
        const val KEY_SUBJECT_ITEM_ID: String = "analysis_subject_item_id"
        const val KEY_RANGE: String = "analysis_range"
        const val KEY_PROGRESS_TOPIC_ID: String = "analysis_progress_topic_id"
        const val DEFAULT_COMMENTARY_POLL_INTERVAL_MILLIS: Long = 2_000L
    }
}
