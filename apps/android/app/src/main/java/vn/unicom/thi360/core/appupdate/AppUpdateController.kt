package vn.unicom.thi360.core.appupdate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import vn.unicom.thi360.core.network.ApiErrorCodes
import vn.unicom.thi360.core.network.ApiResult

class AppUpdateController(
    private val currentBuild: Long,
    private val isDebugBuild: Boolean,
    private val policyGateway: AppUpdatePolicyGateway,
    private val snoozeStore: UpdateReminderSnoozeStore,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val errorCodes: Flow<String> = emptyFlow(),
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val stateLock = Any()
    private var externalMutationEpoch: Long = 0L
    private var nextCheckSeq: Long = 0L
    private var lastAppliedCheckSeq: Long = 0L
    private var inAttemptScreen: Boolean = false
    private var blockingPromptActive: Boolean = false

    private val _state = MutableStateFlow<UpdateState>(UpdateState.None)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _visibleState = MutableStateFlow<UpdateState>(UpdateState.None)
    val visibleState: StateFlow<UpdateState> = _visibleState.asStateFlow()

    init {
        scope.launch {
            errorCodes.collect { code ->
                onApiErrorCode(code)
            }
        }
    }

    fun setInAttemptScreen(active: Boolean) {
        synchronized(stateLock) {
            if (inAttemptScreen == active) return
            inAttemptScreen = active
            recomputeVisibleStateLocked()
        }
    }

    fun setBlockingPromptActive(active: Boolean) {
        synchronized(stateLock) {
            if (blockingPromptActive == active) return
            blockingPromptActive = active
            recomputeVisibleStateLocked()
        }
    }

    suspend fun checkForUpdates(): UpdateState {
        if (isDebugBuild) {
            return _state.value
        }
        val startedExternalEpoch: Long
        val checkSeq: Long
        synchronized(stateLock) {
            startedExternalEpoch = externalMutationEpoch
            nextCheckSeq += 1L
            checkSeq = nextCheckSeq
        }
        val result = try {
            withTimeoutOrNull(timeoutMillis) {
                policyGateway.fetchPolicy()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } ?: return _state.value

        if (result !is ApiResult.Success) {
            return _state.value
        }

        val next = evaluatePolicy(result.data) ?: return _state.value
        synchronized(stateLock) {
            if (startedExternalEpoch != externalMutationEpoch || checkSeq <= lastAppliedCheckSeq) {
                return _state.value
            }
            lastAppliedCheckSeq = checkSeq
            _state.value = next
            recomputeVisibleStateLocked()
            return next
        }
    }

    fun onApiErrorCode(code: String) {
        if (code.trim() != ApiErrorCodes.APP_UPDATE_REQUIRED) {
            return
        }
        synchronized(stateLock) {
            externalMutationEpoch += 1L
            _state.value = UpdateState.Required
            recomputeVisibleStateLocked()
        }
    }

    suspend fun dismissRecommended() {
        val current = _state.value as? UpdateState.Recommended ?: return
        try {
            snoozeStore.save(
                UpdateReminderSnooze(
                    recommendedBuild = current.build,
                    snoozedAtMillis = clockMillis(),
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Disk/DataStore I/O errors must not crash the app when dismissing a reminder.
        }
        synchronized(stateLock) {
            externalMutationEpoch += 1L
            if (_state.value == current) {
                _state.value = UpdateState.None
                recomputeVisibleStateLocked()
            }
        }
    }

    private suspend fun evaluatePolicy(policy: AppUpdatePolicy): UpdateState? {
        val min = policy.minimumBuild
        val rec = policy.recommendedBuild
        if (min == null && rec == null) {
            return UpdateState.None
        }
        if (min == null || rec == null || min <= 0L || rec <= 0L || min > rec) {
            return null
        }
        return when {
            currentBuild < min -> UpdateState.Required
            currentBuild < rec -> {
                val snooze = runCatching { snoozeStore.read() }.getOrNull()
                if (isSnoozedFor(snooze, rec, clockMillis())) {
                    UpdateState.None
                } else {
                    UpdateState.Recommended(rec)
                }
            }
            else -> UpdateState.None
        }
    }

    private fun isSnoozedFor(
        snooze: UpdateReminderSnooze?,
        recommendedBuild: Long,
        nowMillis: Long,
    ): Boolean {
        if (snooze == null) return false
        if (recommendedBuild > snooze.recommendedBuild) return false
        val elapsed = nowMillis - snooze.snoozedAtMillis
        return elapsed in 0L until SNOOZE_DURATION_MILLIS
    }

    private fun recomputeVisibleStateLocked() {
        val raw = _state.value
        _visibleState.value = when {
            inAttemptScreen -> UpdateState.None
            raw == UpdateState.Required -> UpdateState.Required
            raw is UpdateState.Recommended && blockingPromptActive -> UpdateState.None
            else -> raw
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 5_000L
        const val SNOOZE_DURATION_MILLIS = 3L * 24L * 60L * 60L * 1000L
    }
}
