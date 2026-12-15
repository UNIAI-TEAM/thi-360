package vn.unicom.thi360.feature.result

import androidx.compose.runtime.Immutable
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.RealtimeHub
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.realtime.SyncGate
import vn.unicom.thi360.core.realtime.SyncReason
import vn.unicom.thi360.core.realtime.effectiveIntervalMillis
import vn.unicom.thi360.core.session.AppSessionContainer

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
    private val realtimeHub: RealtimeHub? = AppSessionContainer.currentRealtimeHubOrNull(),
    private val defaultAttemptId: String? = null,
) {
    private val _phase = MutableStateFlow<PollPhase>(PollPhase.Idle)
    val phase: StateFlow<PollPhase> = _phase.asStateFlow()

    private val _isReloading = MutableStateFlow(false)
    val isReloading: StateFlow<Boolean> = _isReloading.asStateFlow()

    private val pollMutex = Mutex()
    private var pollJob: Job? = null
    private var reloadJob: Job? = null
    private var hubObserverJob: Job? = null
    private var hubSubscription: Closeable? = null
    private var syncGate: SyncGate? = null
    private var wakeChannel: Channel<Unit>? = null
    private var isForeground: Boolean = true
    private var activePolicy: ResultPollPolicy = ResultPollPolicy.NONE
    private var aiDraftWindowExhausted: Boolean = false
    private var boundAttemptId: String? = defaultAttemptId
    private var currentDeadlineMillis: Long = Long.MAX_VALUE
    private var wasStretchedInWindow: Boolean = false
    private var currentlyStretched: Boolean = false
    private var postDeadlineFetchCompleted: Boolean = false

    fun bindAttemptId(attemptId: String?) {
        if (!attemptId.isNullOrBlank()) {
            boundAttemptId = attemptId
        }
    }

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
        response.attemptId?.toString()?.let { boundAttemptId = it }
        onPolicy(resolveResultPollPolicy(response), scope) {
            pollAction()?.let(::resolveResultPollPolicy)
        }
    }

    fun onBackground() {
        isForeground = false
        val current = _phase.value
        if (current is PollPhase.Polling) {
            _phase.value = PollPhase.Paused(current.deadlineMillis)
        }
        cancelPollJobAndHub()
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
        cancelPollJobAndHub()
        reloadJob?.cancel()
        reloadJob = null
        _isReloading.value = false
        activePolicy = ResultPollPolicy.NONE
        aiDraftWindowExhausted = false
        currentDeadlineMillis = Long.MAX_VALUE
        wasStretchedInWindow = false
        currentlyStretched = false
        postDeadlineFetchCompleted = false
        _phase.value = PollPhase.Idle
    }

    private fun onPolicy(
        rawPolicy: ResultPollPolicy,
        scope: CoroutineScope,
        pollAction: suspend () -> ResultPollPolicy?,
    ) {
        if (realtimeHub?.sessionStopped?.value == true) {
            stop()
            return
        }
        val policy = normalizePolicy(rawPolicy)
        if (policy == ResultPollPolicy.NONE) {
            completeTerminal()
            return
        }

        val policyChanged = activePolicy != policy
        activePolicy = policy

        when (val current = _phase.value) {
            PollPhase.Idle -> {
                val deadline = deadlineFor(policy)
                resetWindowDebt(deadline)
                if (isForeground) {
                    _phase.value = PollPhase.Polling(deadline)
                    startLoop(policy, deadline, scope, pollAction, triggerCachedAttachSync = true)
                } else {
                    _phase.value = PollPhase.Paused(deadline)
                }
            }

            is PollPhase.Polling -> {
                if (policyChanged) {
                    val deadline = deadlineFor(policy)
                    resetWindowDebt(deadline)
                    if (isForeground) {
                        _phase.value = PollPhase.Polling(deadline)
                        startLoop(policy, deadline, scope, pollAction, triggerCachedAttachSync = false)
                    } else {
                        cancelPollJobAndHub()
                        _phase.value = PollPhase.Paused(deadline)
                    }
                } else if (pollJob?.isActive != true && isForeground) {
                    startLoop(policy, current.deadlineMillis, scope, pollAction, triggerCachedAttachSync = false)
                }
            }

            is PollPhase.Paused -> {
                if (policyChanged) {
                    val deadline = deadlineFor(policy)
                    resetWindowDebt(deadline)
                    _phase.value = PollPhase.Paused(deadline)
                }
            }

            PollPhase.TimedOut -> {
                if (policyChanged && policy != ResultPollPolicy.GRADING_FAST) {
                    val deadline = deadlineFor(policy)
                    resetWindowDebt(deadline)
                    if (isForeground) {
                        _phase.value = PollPhase.Polling(deadline)
                        startLoop(policy, deadline, scope, pollAction, triggerCachedAttachSync = false)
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
        if (realtimeHub?.sessionStopped?.value == true) {
            stop()
            return
        }
        val current = _phase.value
        if (current !is PollPhase.Paused) return

        val policy = normalizePolicy(activePolicy)
        if (policy == ResultPollPolicy.NONE) {
            completeTerminal()
            return
        }

        val now = clockMillis()
        var effectivePolicy = policy
        var effectiveDeadline = current.deadlineMillis
        currentDeadlineMillis = effectiveDeadline

        if (policy == ResultPollPolicy.GRADING_FAST && now >= effectiveDeadline) {
            if (!wasStretchedInWindow || postDeadlineFetchCompleted) {
                cancelPollJobAndHub()
                _phase.value = PollPhase.TimedOut
                return
            }
            cancelPollJobAndHub()
            _phase.value = PollPhase.Polling(effectiveDeadline)
            launchPollJob(scope) {
                try {
                    val updated = executeSerializedPoll(pollAction)
                    if (!isCurrentPollJob() || _phase.value !is PollPhase.Polling) return@launchPollJob
                    if (updated == ResultPollPolicy.NONE) {
                        completeTerminal()
                        return@launchPollJob
                    }
                    if (updated != null && updated != ResultPollPolicy.GRADING_FAST) {
                        activePolicy = updated
                        val nextDeadline = deadlineFor(updated)
                        resetWindowDebt(nextDeadline)
                        _phase.value = PollPhase.Polling(nextDeadline)
                        attachHubAndRunLoop(updated, nextDeadline, scope, pollAction, triggerCachedAttachSync = false)
                        return@launchPollJob
                    }
                    postDeadlineFetchCompleted = true
                    cancelPollJobAndHub()
                    _phase.value = PollPhase.TimedOut
                } catch (cancelled: CancellationException) {
                    throw cancelled
                }
            }
            return
        }

        if (policy == ResultPollPolicy.AI_DRAFT_PENDING && now >= effectiveDeadline) {
            effectivePolicy = exhaustAiDraftWindow()
            effectiveDeadline = Long.MAX_VALUE
        } else {
            _phase.value = PollPhase.Polling(effectiveDeadline)
        }

        cancelPollJobAndHub()
        launchPollJob(scope) {
            try {
                val updated = executeSerializedPoll(pollAction)
                if (!isCurrentPollJob() || _phase.value !is PollPhase.Polling) return@launchPollJob
                val nextPolicy = updated ?: effectivePolicy
                if (nextPolicy == ResultPollPolicy.NONE) {
                    completeTerminal()
                    return@launchPollJob
                }
                val nextDeadline = if (nextPolicy != effectivePolicy) {
                    activePolicy = nextPolicy
                    deadlineFor(nextPolicy).also { resetWindowDebt(it) }
                } else {
                    effectiveDeadline
                }
                if (isCurrentPollJob() && _phase.value is PollPhase.Polling) {
                    _phase.value = PollPhase.Polling(nextDeadline)
                    attachHubAndRunLoop(nextPolicy, nextDeadline, scope, pollAction, triggerCachedAttachSync = false)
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
        if (realtimeHub?.sessionStopped?.value == true) {
            stop()
            return false
        }
        _isReloading.value = true
        cancelPollJobAndHub()
        reloadJob = scope.launch {
            try {
                val updated = pollAction()?.let(::normalizePolicy)
                if (updated != null) {
                    activePolicy = updated
                }
                if (updated != null && updated != ResultPollPolicy.NONE) {
                    val freshDeadline = deadlineFor(updated)
                    resetWindowDebt(freshDeadline)
                    if (isForeground) {
                        _phase.value = PollPhase.Polling(freshDeadline)
                        startLoop(updated, freshDeadline, scope, pollAction, triggerCachedAttachSync = false)
                    } else {
                        _phase.value = PollPhase.Paused(freshDeadline)
                    }
                } else if (updated == ResultPollPolicy.NONE) {
                    completeTerminal()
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
        triggerCachedAttachSync: Boolean,
    ) {
        cancelPollJobAndHub()
        launchPollJob(scope) {
            attachHubAndRunLoop(policy, deadlineMillis, scope, pollAction, triggerCachedAttachSync)
        }
    }

    private fun launchPollJob(
        scope: CoroutineScope,
        block: suspend CoroutineScope.() -> Unit,
    ) {
        val job = scope.launch(start = CoroutineStart.LAZY, block = block)
        pollJob = job
        job.start()
    }

    private suspend fun isCurrentPollJob(): Boolean {
        val job = currentCoroutineContext()[Job]
        return currentCoroutineContext().isActive && job != null && pollJob === job
    }

    private suspend fun attachHubAndRunLoop(
        initialPolicy: ResultPollPolicy,
        initialDeadlineMillis: Long,
        scope: CoroutineScope,
        pollAction: suspend () -> ResultPollPolicy?,
        triggerCachedAttachSync: Boolean,
    ) {
        if (!isCurrentPollJob() || _phase.value !is PollPhase.Polling) return
        teardownHubOnly()

        val wake = Channel<Unit>(Channel.CONFLATED)
        wakeChannel = wake
        currentDeadlineMillis = initialDeadlineMillis

        val hub = realtimeHub
        if (hub != null) {
            lateinit var gate: SyncGate
            gate = SyncGate(
                scope = scope,
                isActive = { syncGate === gate && _phase.value is PollPhase.Polling && isForeground },
                onLoad = { _, _ ->
                    val updated = executeSerializedPoll(pollAction)
                    if (syncGate !== gate || _phase.value !is PollPhase.Polling) return@SyncGate
                    if (updated == ResultPollPolicy.NONE) {
                        completeTerminal()
                    } else if (updated != null && updated != activePolicy) {
                        activePolicy = updated
                        val nextDeadline = deadlineFor(updated)
                        resetWindowDebt(nextDeadline)
                        _phase.value = PollPhase.Polling(nextDeadline)
                        wake.trySend(Unit)
                    } else if (
                        currentDeadlineMillis != Long.MAX_VALUE &&
                        clockMillis() >= currentDeadlineMillis
                    ) {
                        wake.trySend(Unit)
                    }
                },
            )
            syncGate = gate

            val initialHealth = hub.health.value
            updateStretchFlags(initialPolicy, initialHealth)

            hubSubscription = hub.subscribe(
                topic = RealtimeTopic.ATTEMPT,
                key = boundAttemptId,
            ) { reasons ->
                if (syncGate === gate && _phase.value is PollPhase.Polling && isForeground) {
                    gate.request(reasons)
                }
            }

            if (triggerCachedAttachSync && initialHealth is Health.Healthy) {
                gate.attachToHealthy(alreadyReadFromCache = true)
            }

            hubObserverJob = scope.launch {
                launch {
                    hub.sessionStopped.collect { stopped ->
                        if (stopped) {
                            stop()
                        }
                    }
                }
                launch {
                    var lastHealth = hub.health.value
                    hub.health.collect { nextHealth ->
                        if (_phase.value !is PollPhase.Polling || !isForeground) return@collect
                        if (nextHealth == lastHealth) return@collect
                        val previous = lastHealth
                        lastHealth = nextHealth
                        when (nextHealth) {
                            is Health.Healthy -> {
                                updateStretchFlags(activePolicy, nextHealth)
                                wake.trySend(Unit)
                            }

                            is Health.Unhealthy -> {
                                val shouldFallback = currentlyStretched
                                currentlyStretched = false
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

        runPollLoop(scope, pollAction, wake)
    }

    private suspend fun runPollLoop(
        scope: CoroutineScope,
        pollAction: suspend () -> ResultPollPolicy?,
        wake: Channel<Unit>,
    ) {
        while (isCurrentPollJob() && _phase.value is PollPhase.Polling && isForeground) {
            val policy = activePolicy
            val deadlineMillis = currentDeadlineMillis
            val health = realtimeHub?.health?.value ?: Health.Idle
            val baseInterval = intervalFor(policy)
            val interval = effectiveIntervalMillis(baseInterval, health)
            updateStretchFlags(policy, health)

            val sleepMs = if (deadlineMillis == Long.MAX_VALUE) {
                interval
            } else {
                val remaining = deadlineMillis - clockMillis()
                if (remaining <= 0L) {
                    if (handleDeadlineReached(policy, pollAction)) {
                        return
                    }
                    continue
                }
                minOf(interval, remaining)
            }

            val woke = awaitDelayOrWake(scope, sleepMs, wake) ?: return
            if (!isCurrentPollJob() || _phase.value !is PollPhase.Polling || !isForeground) {
                return
            }

            if (currentDeadlineMillis != Long.MAX_VALUE && clockMillis() >= currentDeadlineMillis) {
                if (handleDeadlineReached(activePolicy, pollAction)) {
                    return
                }
                continue
            }

            if (woke) {
                continue
            }

            val updated = executeSerializedPoll(pollAction)
            if (!isCurrentPollJob() || _phase.value !is PollPhase.Polling) {
                return
            }

            if (updated != null) {
                if (updated == ResultPollPolicy.NONE) {
                    completeTerminal()
                    return
                }
                if (updated != activePolicy) {
                    activePolicy = updated
                    val nextDeadline = deadlineFor(updated)
                    resetWindowDebt(nextDeadline)
                    _phase.value = PollPhase.Polling(nextDeadline)
                }
            }

            if (currentDeadlineMillis != Long.MAX_VALUE && clockMillis() >= currentDeadlineMillis) {
                if (handleDeadlineReached(activePolicy, pollAction)) {
                    return
                }
            }
        }
    }

    private suspend fun handleDeadlineReached(
        policy: ResultPollPolicy,
        pollAction: suspend () -> ResultPollPolicy?,
    ): Boolean {
        if (policy == ResultPollPolicy.AI_DRAFT_PENDING) {
            exhaustAiDraftWindow()
            return false
        }
        if (wasStretchedInWindow && !postDeadlineFetchCompleted) {
            val updated = executeSerializedPoll(pollAction)
            if (!isCurrentPollJob() || _phase.value !is PollPhase.Polling) {
                return true
            }
            if (updated == ResultPollPolicy.NONE) {
                completeTerminal()
                return true
            }
            if (updated != null && updated != ResultPollPolicy.GRADING_FAST) {
                activePolicy = updated
                val nextDeadline = deadlineFor(updated)
                resetWindowDebt(nextDeadline)
                _phase.value = PollPhase.Polling(nextDeadline)
                return false
            }
            postDeadlineFetchCompleted = true
        }
        if (_phase.value is PollPhase.Polling) {
            _phase.value = PollPhase.TimedOut
            teardownHubOnly()
        }
        return true
    }

    private suspend fun executeSerializedPoll(
        pollAction: suspend () -> ResultPollPolicy?,
    ): ResultPollPolicy? = pollMutex.withLock {
        if (_phase.value !is PollPhase.Polling) return@withLock null
        val startedAt = clockMillis()
        val updated = pollAction()?.let(::normalizePolicy)
        if (_phase.value !is PollPhase.Polling) return@withLock updated
        if (currentDeadlineMillis != Long.MAX_VALUE && startedAt >= currentDeadlineMillis) {
            postDeadlineFetchCompleted = true
        }
        updated
    }

    private fun updateStretchFlags(policy: ResultPollPolicy, health: Health) {
        val base = intervalFor(policy)
        val stretchedNow = health is Health.Healthy && effectiveIntervalMillis(base, health) > base
        currentlyStretched = stretchedNow
        if (stretchedNow) {
            wasStretchedInWindow = true
        }
    }

    private fun resetWindowDebt(deadlineMillis: Long) {
        currentDeadlineMillis = deadlineMillis
        wasStretchedInWindow = false
        currentlyStretched = false
        postDeadlineFetchCompleted = false
    }

    private fun completeTerminal() {
        activePolicy = ResultPollPolicy.NONE
        currentDeadlineMillis = Long.MAX_VALUE
        wasStretchedInWindow = false
        currentlyStretched = false
        postDeadlineFetchCompleted = false
        _phase.value = PollPhase.Idle
        cancelPollJobAndHub()
    }

    private suspend fun awaitDelayOrWake(
        scope: CoroutineScope,
        delayMs: Long,
        wake: Channel<Unit>,
    ): Boolean? {
        if (realtimeHub == null) {
            delay(delayMs)
            return false
        }
        val timer = scope.launch { delay(delayMs) }
        return try {
            select {
                wake.onReceiveCatching { result -> if (result.isClosed) null else true }
                timer.onJoin { false }
            }
        } finally {
            timer.cancel()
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
        currentDeadlineMillis = Long.MAX_VALUE
        wasStretchedInWindow = false
        currentlyStretched = false
        postDeadlineFetchCompleted = false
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

    private fun teardownHubOnly() {
        syncGate?.close()
        syncGate = null
        hubSubscription?.close()
        hubSubscription = null
        hubObserverJob?.cancel()
        hubObserverJob = null
        wakeChannel?.close()
        wakeChannel = null
    }

    private fun cancelPollJobAndHub() {
        val job = pollJob
        pollJob = null
        job?.cancel()
        teardownHubOnly()
    }

    companion object {
        const val DEFAULT_INTERVAL_MILLIS: Long = 3_000L
        const val DEFAULT_WINDOW_MILLIS: Long = 120_000L
        const val DEFAULT_AI_DRAFT_INTERVAL_MILLIS: Long = 5_000L
        const val DEFAULT_AI_DRAFT_WINDOW_MILLIS: Long = 120_000L
        const val DEFAULT_SLOW_INTERVAL_MILLIS: Long = 60_000L
    }
}
