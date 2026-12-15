package vn.unicom.thi360.feature.appupdate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.generated.api.MyExamsApi
import vn.unicom.thi360.core.network.generated.model.MyExamCard
import vn.unicom.thi360.core.network.safeApiCall
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.feature.myexams.pickExamKindName

data class ResumableAttemptItem(
    val attemptId: String,
    val examCode: String,
    val examName: String,
    val examKindName: String,
    val isStarting: Boolean,
)

sealed interface ResumeFlowStep {
    data object Auth : ResumeFlowStep
    data object List : ResumeFlowStep
    data class Player(val attemptId: String) : ResumeFlowStep
}

sealed interface ResumeListState {
    data object Loading : ResumeListState
    data object Empty : ResumeListState
    data object Error : ResumeListState
    data class Loaded(val items: List<ResumableAttemptItem>) : ResumeListState
}

fun interface ResumableAttemptsGateway {
    suspend fun fetchMyExams(): ApiResult<List<MyExamCard>>
}

class OpenApiResumableAttemptsGateway(
    private val myExamsApi: MyExamsApi,
) : ResumableAttemptsGateway {
    override suspend fun fetchMyExams(): ApiResult<List<MyExamCard>> =
        when (val result = safeApiCall { myExamsApi.listMyExams() }) {
            is ApiResult.Success -> ApiResult.Success(result.data.items)
            is ApiResult.HttpFailure -> result
            is ApiResult.NetworkFailure -> result
        }
}

fun extractResumableAttempts(
    cards: List<MyExamCard>,
    locale: AppLocale,
): List<ResumableAttemptItem> {
    val seen = LinkedHashSet<String>()
    val result = ArrayList<ResumableAttemptItem>()
    for (card in cards) {
        val attemptId = card.activeAttemptId?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: continue
        if (!seen.add(attemptId)) continue
        result += ResumableAttemptItem(
            attemptId = attemptId,
            examCode = card.code,
            examName = card.name,
            examKindName = pickExamKindName(card.examKind, locale),
            isStarting = card.activeAttemptState == MyExamCard.ActiveAttemptState.STARTING,
        )
    }
    return result
}

class ResumeFlowController(
    private val gateway: ResumableAttemptsGateway,
    private val localeProvider: () -> AppLocale,
    private val scope: CoroutineScope,
    initialSessionState: SessionState,
    initialSessionGeneration: Long,
    initialAttemptId: String? = null,
) {
    private val lock = Any()
    private var currentSessionState: SessionState = initialSessionState
    private var currentSessionGeneration: Long = initialSessionGeneration
    private var lastLoadedSessionGeneration: Long? = null
    private var loadEpoch: Long = 0L
    private var inFlightJob: Job? = null

    private val sanitizedInitialAttemptId = initialAttemptId?.takeIf {
        it.isNotBlank() && (initialSessionState is SessionState.Active || initialSessionState is SessionState.Locked)
    }

    private val _activeAttemptId = MutableStateFlow<String?>(sanitizedInitialAttemptId)
    val activeAttemptId: StateFlow<String?> = _activeAttemptId.asStateFlow()

    private val _step = MutableStateFlow<ResumeFlowStep>(
        when {
            initialSessionState is SessionState.Active && sanitizedInitialAttemptId != null ->
                ResumeFlowStep.Player(sanitizedInitialAttemptId)
            initialSessionState is SessionState.Active -> ResumeFlowStep.List
            else -> ResumeFlowStep.Auth
        },
    )
    val step: StateFlow<ResumeFlowStep> = _step.asStateFlow()

    private val _listState = MutableStateFlow<ResumeListState>(ResumeListState.Loading)
    val listState: StateFlow<ResumeListState> = _listState.asStateFlow()

    private val _closedAttemptNotice = MutableStateFlow(false)
    val closedAttemptNotice: StateFlow<Boolean> = _closedAttemptNotice.asStateFlow()

    init {
        if (initialSessionState is SessionState.Active && sanitizedInitialAttemptId == null) {
            triggerLoad(sessionGeneration = initialSessionGeneration, allowAutoEnter = true)
        }
    }

    fun onSessionChanged(sessionState: SessionState, sessionGeneration: Long) {
        val shouldLoad: Boolean
        synchronized(lock) {
            val generationChanged = sessionGeneration != currentSessionGeneration
            currentSessionState = sessionState
            currentSessionGeneration = sessionGeneration

            if (sessionState !is SessionState.Active) {
                if (generationChanged || sessionState is SessionState.SignedOut) {
                    inFlightJob?.cancel()
                    inFlightJob = null
                    loadEpoch += 1L
                    lastLoadedSessionGeneration = null
                    _activeAttemptId.value = null
                    _listState.value = ResumeListState.Loading
                    _closedAttemptNotice.value = false
                }
                _step.value = ResumeFlowStep.Auth
                shouldLoad = false
            } else {
                if (generationChanged) {
                    _activeAttemptId.value = null
                    _closedAttemptNotice.value = false
                    _step.value = ResumeFlowStep.List
                    shouldLoad = true
                } else {
                    val resumeAttempt = _activeAttemptId.value
                    if (resumeAttempt != null) {
                        _step.value = ResumeFlowStep.Player(resumeAttempt)
                        shouldLoad = false
                    } else {
                        val needsReload = lastLoadedSessionGeneration != sessionGeneration ||
                            _step.value == ResumeFlowStep.Auth
                        if (needsReload) {
                            _step.value = ResumeFlowStep.List
                            shouldLoad = true
                        } else {
                            shouldLoad = false
                        }
                    }
                }
            }
        }
        if (shouldLoad) {
            triggerLoad(sessionGeneration = sessionGeneration, allowAutoEnter = true)
        }
    }

    fun retry() {
        val generation = synchronized(lock) {
            if (currentSessionState !is SessionState.Active) return
            currentSessionGeneration
        }
        triggerLoad(sessionGeneration = generation, allowAutoEnter = true)
    }

    fun selectAttempt(attemptId: String) {
        synchronized(lock) {
            if (currentSessionState !is SessionState.Active) return
            _closedAttemptNotice.value = false
            _activeAttemptId.value = attemptId
            _step.value = ResumeFlowStep.Player(attemptId)
        }
    }

    fun onAttemptAlreadyClosed() {
        val generation = synchronized(lock) {
            _activeAttemptId.value = null
            if (currentSessionState !is SessionState.Active) {
                _step.value = ResumeFlowStep.Auth
                return
            }
            _closedAttemptNotice.value = true
            _step.value = ResumeFlowStep.List
            currentSessionGeneration
        }
        triggerLoad(sessionGeneration = generation, allowAutoEnter = false)
    }

    fun close() {
        synchronized(lock) {
            loadEpoch += 1L
            inFlightJob?.cancel()
            inFlightJob = null
        }
    }

    private fun triggerLoad(sessionGeneration: Long, allowAutoEnter: Boolean) {
        val myEpoch: Long
        synchronized(lock) {
            loadEpoch += 1L
            myEpoch = loadEpoch
            inFlightJob?.cancel()
            _listState.value = ResumeListState.Loading
            lastLoadedSessionGeneration = sessionGeneration
            inFlightJob = scope.launch {
                val result = try {
                    gateway.fetchMyExams()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (other: Throwable) {
                    ApiResult.NetworkFailure(other)
                }
                synchronized(lock) {
                    if (myEpoch != loadEpoch ||
                        currentSessionGeneration != sessionGeneration ||
                        currentSessionState !is SessionState.Active
                    ) {
                        return@launch
                    }
                    when (result) {
                        is ApiResult.Success -> {
                            val items = extractResumableAttempts(result.data, localeProvider())
                            if (items.isEmpty()) {
                                _activeAttemptId.value = null
                                _listState.value = ResumeListState.Empty
                                _step.value = ResumeFlowStep.List
                            } else if (items.size == 1 && allowAutoEnter) {
                                val singleId = items.single().attemptId
                                _activeAttemptId.value = singleId
                                _listState.value = ResumeListState.Loaded(items)
                                _step.value = ResumeFlowStep.Player(singleId)
                            } else {
                                _activeAttemptId.value = null
                                _listState.value = ResumeListState.Loaded(items)
                                _step.value = ResumeFlowStep.List
                            }
                        }

                        is ApiResult.HttpFailure, is ApiResult.NetworkFailure -> {
                            _listState.value = ResumeListState.Error
                            _step.value = ResumeFlowStep.List
                        }
                    }
                }
            }
        }
    }
}
