package vn.unicom.thi360.feature.result

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse

@Immutable
sealed interface PollPhase {
    data object Idle : PollPhase
    data class Polling(val deadlineMillis: Long) : PollPhase
    data class Paused(val deadlineMillis: Long) : PollPhase
    data object TimedOut : PollPhase
}

enum class ResultPollPolicy {
    NONE,
    GRADING_FAST,
    AI_DRAFT_PENDING,
    SLOW_WATCH,
}

fun resolveResultPollPolicy(response: AttemptResultResponse): ResultPollPolicy {
    if (response.state == AttemptResultResponse.State.GRADING) {
        return ResultPollPolicy.GRADING_FAST
    }
    if (response.state == AttemptResultResponse.State.PENDING_REVIEW) {
        return if (response.regrading != true && response.essayAiPending == true) {
            ResultPollPolicy.AI_DRAFT_PENDING
        } else {
            ResultPollPolicy.SLOW_WATCH
        }
    }
    if (response.state == AttemptResultResponse.State.SCORED && response.appeal?.openCase != null) {
        return ResultPollPolicy.SLOW_WATCH
    }
    return ResultPollPolicy.NONE
}

class GradingPoller(
    private val clockMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val intervalMillis: Long = DEFAULT_INTERVAL_MILLIS,
    private val windowMillis: Long = DEFAULT_WINDOW_MILLIS,
    private val aiDraftIntervalMillis: Long = DEFAULT_AI_DRAFT_INTERVAL_MILLIS,
    private val aiDraftWindowMillis: Long = DEFAULT_AI_DRAFT_WINDOW_MILLIS,
    private val slowIntervalMillis: Long = DEFAULT_SLOW_INTERVAL_MILLIS,
) {
    private val _phase = MutableStateFlow<PollPhase>(PollPhase.Idle)
    val phase: StateFlow<PollPhase> = _phase.asStateFlow()

    private val _isReloading = MutableStateFlow(false)
    val isReloading: StateFlow<Boolean> = _isReloading.asStateFlow()

    private var pollJob: Job? = null
    private var reloadJob: Job? = null
    private var isForeground: Boolean = true
    private var activePolicy: ResultPollPolicy = ResultPollPolicy.NONE
    private var aiDraftWindowExhausted: Boolean = false

    fun onResultState(
        state: AttemptResultResponse.State?,
        scope: CoroutineScope,
        pollAction: suspend () -> AttemptResultResponse.State?,
    ) {
        onPolicy(gradingOnlyPolicy(state), scope) {
            pollAction()?.let(::gradingOnlyPolicy)
        }
    }

    fun onResult(
        response: AttemptResultResponse,
        scope: CoroutineScope,
        pollAction: suspend () -> AttemptResultResponse?,
    ) {
        onPolicy(resolveResultPollPolicy(response), scope) {
            pollAction()?.let(::resolveResultPollPolicy)
        }
    }

    fun onBackground() {
        isForeground = false
        cancelPollJob()
        val current = _phase.value
        if (current is PollPhase.Polling) {
            _phase.value = PollPhase.Paused(current.deadlineMillis)
        }
    }

    fun onForeground(
        scope: CoroutineScope,
        pollAction: suspend () -> AttemptResultResponse.State?,
    ) {
        onForegroundPolicy(scope) {
            pollAction()?.let(::gradingOnlyPolicy)
        }
    }

    fun onForegroundResult(
        scope: CoroutineScope,
        pollAction: suspend () -> AttemptResultResponse?,
    ) {
        onForegroundPolicy(scope) {
            pollAction()?.let(::resolveResultPollPolicy)
        }
    }

    fun reloadFromTimeout(
        scope: CoroutineScope,
        pollAction: suspend () -> AttemptResultResponse.State?,
    ): Boolean = reloadPolicyFromTimeout(scope) {
        pollAction()?.let(::gradingOnlyPolicy)
    }

    fun reloadResultFromTimeout(
        scope: CoroutineScope,
        pollAction: suspend () -> AttemptResultResponse?,
    ): Boolean = reloadPolicyFromTimeout(scope) {
        pollAction()?.let(::resolveResultPollPolicy)
    }

    fun stop() {
        cancelPollJob()
        reloadJob?.cancel()
        reloadJob = null
        _isReloading.value = false
        activePolicy = ResultPollPolicy.NONE
        aiDraftWindowExhausted = false
        _phase.value = PollPhase.Idle
    }

    private fun onPolicy(
        rawPolicy: ResultPollPolicy,
        scope: CoroutineScope,
        pollAction: suspend () -> ResultPollPolicy?,
    ) {
        val policy = normalizePolicy(rawPolicy)
        if (policy == ResultPollPolicy.NONE) {
            activePolicy = ResultPollPolicy.NONE
            cancelPollJob()
            _phase.value = PollPhase.Idle
            return
        }

        val policyChanged = activePolicy != policy
        activePolicy = policy

        when (val current = _phase.value) {
            PollPhase.Idle -> {
                val deadline = deadlineFor(policy)
                if (isForeground) {
                    _phase.value = PollPhase.Polling(deadline)
                    startLoop(policy, deadline, scope, pollAction)
                } else {
                    _phase.value = PollPhase.Paused(deadline)
                }
            }

            is PollPhase.Polling -> {
                if (policyChanged) {
                    val deadline = deadlineFor(policy)
                    if (isForeground) {
                        _phase.value = PollPhase.Polling(deadline)
                        startLoop(policy, deadline, scope, pollAction)
                    } else {
                        cancelPollJob()
                        _phase.value = PollPhase.Paused(deadline)
                    }
                } else if (pollJob?.isActive != true && isForeground) {
                    startLoop(policy, current.deadlineMillis, scope, pollAction)
                }
            }

            is PollPhase.Paused -> {
                if (policyChanged) {
                    _phase.value = PollPhase.Paused(deadlineFor(policy))
                }
            }

            PollPhase.TimedOut -> {
                if (policyChanged && policy != ResultPollPolicy.GRADING_FAST) {
                    val deadline = deadlineFor(policy)
                    if (isForeground) {
                        _phase.value = PollPhase.Polling(deadline)
                        startLoop(policy, deadline, scope, pollAction)
                    } else {
                        _phase.value = PollPhase.Paused(deadline)
                    }
                }
            }
        }
    }

    private fun onForegroundPolicy(
        scope: CoroutineScope,
        pollAction: suspend () -> ResultPollPolicy?,
    ) {
        isForeground = true
        val current = _phase.value
        if (current !is PollPhase.Paused) return

        val policy = normalizePolicy(activePolicy)
        if (policy == ResultPollPolicy.NONE) {
            activePolicy = ResultPollPolicy.NONE
            _phase.value = PollPhase.Idle
            return
        }

        val now = clockMillis()
        var effectivePolicy = policy
        var effectiveDeadline = current.deadlineMillis

        if (policy == ResultPollPolicy.GRADING_FAST && now >= effectiveDeadline) {
            _phase.value = PollPhase.TimedOut
            return
        }
        if (policy == ResultPollPolicy.AI_DRAFT_PENDING && now >= effectiveDeadline) {
            aiDraftWindowExhausted = true
            effectivePolicy = ResultPollPolicy.SLOW_WATCH
            activePolicy = effectivePolicy
            effectiveDeadline = Long.MAX_VALUE
        }

        _phase.value = PollPhase.Polling(effectiveDeadline)
        cancelPollJob()
        pollJob = scope.launch {
            try {
                val updated = pollAction()?.let(::normalizePolicy)
                val nextPolicy = updated ?: effectivePolicy
                if (nextPolicy == ResultPollPolicy.NONE) {
                    activePolicy = ResultPollPolicy.NONE
                    _phase.value = PollPhase.Idle
                    return@launch
                }
                val nextDeadline = if (nextPolicy != effectivePolicy) {
                    activePolicy = nextPolicy
                    deadlineFor(nextPolicy)
                } else {
                    effectiveDeadline
                }
                if (_phase.value is PollPhase.Polling) {
                    _phase.value = PollPhase.Polling(nextDeadline)
                    runPollLoop(nextPolicy, nextDeadline, pollAction)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
        }
    }

    private fun reloadPolicyFromTimeout(
        scope: CoroutineScope,
        pollAction: suspend () -> ResultPollPolicy?,
    ): Boolean {
        if (_isReloading.value) return false
        _isReloading.value = true
        cancelPollJob()
        reloadJob = scope.launch {
            try {
                val updated = pollAction()?.let(::normalizePolicy)
                if (updated != null) {
                    activePolicy = updated
                }
                if (updated != null && updated != ResultPollPolicy.NONE) {
                    val freshDeadline = deadlineFor(updated)
                    if (isForeground) {
                        _phase.value = PollPhase.Polling(freshDeadline)
                        startLoop(updated, freshDeadline, scope, pollAction)
                    } else {
                        _phase.value = PollPhase.Paused(freshDeadline)
                    }
                } else if (updated == ResultPollPolicy.NONE) {
                    _phase.value = PollPhase.Idle
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                _isReloading.value = false
            }
        }
        return true
    }

    private fun startLoop(
        policy: ResultPollPolicy,
        deadlineMillis: Long,
        scope: CoroutineScope,
        pollAction: suspend () -> ResultPollPolicy?,
    ) {
        cancelPollJob()
        pollJob = scope.launch {
            runPollLoop(policy, deadlineMillis, pollAction)
        }
    }

    private suspend fun runPollLoop(
        initialPolicy: ResultPollPolicy,
        initialDeadlineMillis: Long,
        pollAction: suspend () -> ResultPollPolicy?,
    ) {
        var policy = initialPolicy
        var deadlineMillis = initialDeadlineMillis

        while (true) {
            val interval = intervalFor(policy)
            val sleepMs = if (deadlineMillis == Long.MAX_VALUE) {
                interval
            } else {
                val remaining = deadlineMillis - clockMillis()
                if (remaining <= 0L) {
                    if (policy == ResultPollPolicy.AI_DRAFT_PENDING) {
                        policy = exhaustAiDraftWindow()
                        deadlineMillis = Long.MAX_VALUE
                        continue
                    }
                    if (_phase.value is PollPhase.Polling) {
                        _phase.value = PollPhase.TimedOut
                    }
                    return
                }
                minOf(interval, remaining)
            }

            delay(sleepMs)
            if (_phase.value !is PollPhase.Polling) {
                return
            }

            if (deadlineMillis != Long.MAX_VALUE && clockMillis() >= deadlineMillis) {
                if (policy == ResultPollPolicy.AI_DRAFT_PENDING) {
                    policy = exhaustAiDraftWindow()
                    deadlineMillis = Long.MAX_VALUE
                    continue
                }
                _phase.value = PollPhase.TimedOut
                return
            }

            val updated = pollAction()?.let(::normalizePolicy)
            if (_phase.value !is PollPhase.Polling) {
                return
            }

            if (updated != null) {
                if (updated == ResultPollPolicy.NONE) {
                    activePolicy = ResultPollPolicy.NONE
                    _phase.value = PollPhase.Idle
                    return
                }
                if (updated != policy) {
                    policy = updated
                    activePolicy = updated
                    deadlineMillis = deadlineFor(updated)
                    _phase.value = PollPhase.Polling(deadlineMillis)
                }
            }

            if (deadlineMillis != Long.MAX_VALUE && clockMillis() >= deadlineMillis) {
                if (policy == ResultPollPolicy.AI_DRAFT_PENDING) {
                    policy = exhaustAiDraftWindow()
                    deadlineMillis = Long.MAX_VALUE
                } else {
                    _phase.value = PollPhase.TimedOut
                    return
                }
            }
        }
    }

    private fun gradingOnlyPolicy(state: AttemptResultResponse.State?): ResultPollPolicy =
        if (state == AttemptResultResponse.State.GRADING) {
            ResultPollPolicy.GRADING_FAST
        } else {
            ResultPollPolicy.NONE
        }

    private fun normalizePolicy(policy: ResultPollPolicy): ResultPollPolicy {
        if (policy == ResultPollPolicy.NONE || policy == ResultPollPolicy.GRADING_FAST) {
            aiDraftWindowExhausted = false
            return policy
        }
        if (policy == ResultPollPolicy.AI_DRAFT_PENDING && aiDraftWindowExhausted) {
            return ResultPollPolicy.SLOW_WATCH
        }
        return policy
    }

    private fun exhaustAiDraftWindow(): ResultPollPolicy {
        aiDraftWindowExhausted = true
        activePolicy = ResultPollPolicy.SLOW_WATCH
        _phase.value = PollPhase.Polling(Long.MAX_VALUE)
        return ResultPollPolicy.SLOW_WATCH
    }

    private fun intervalFor(policy: ResultPollPolicy): Long = when (policy) {
        ResultPollPolicy.GRADING_FAST -> intervalMillis
        ResultPollPolicy.AI_DRAFT_PENDING -> aiDraftIntervalMillis
        ResultPollPolicy.SLOW_WATCH -> slowIntervalMillis
        ResultPollPolicy.NONE -> slowIntervalMillis
    }

    private fun deadlineFor(policy: ResultPollPolicy): Long = when (policy) {
        ResultPollPolicy.GRADING_FAST -> clockMillis() + windowMillis
        ResultPollPolicy.AI_DRAFT_PENDING -> clockMillis() + aiDraftWindowMillis
        ResultPollPolicy.SLOW_WATCH,
        ResultPollPolicy.NONE,
        -> Long.MAX_VALUE
    }

    private fun cancelPollJob() {
        pollJob?.cancel()
        pollJob = null
    }

    companion object {
        const val DEFAULT_INTERVAL_MILLIS: Long = 3_000L
        const val DEFAULT_WINDOW_MILLIS: Long = 120_000L
        const val DEFAULT_AI_DRAFT_INTERVAL_MILLIS: Long = 5_000L
        const val DEFAULT_AI_DRAFT_WINDOW_MILLIS: Long = 120_000L
        const val DEFAULT_SLOW_INTERVAL_MILLIS: Long = 60_000L
    }
}
