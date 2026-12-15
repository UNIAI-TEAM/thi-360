package vn.unicom.thi360.feature.attemptengine

import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import vn.unicom.thi360.core.network.generated.model.AttemptPartStateView
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.RealtimeHub
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.realtime.SyncGate
import vn.unicom.thi360.core.realtime.SyncReason
import vn.unicom.thi360.core.realtime.effectiveIntervalMillis
import vn.unicom.thi360.core.session.AppSessionContainer

internal class PartPolling(
    private val scope: CoroutineScope,
    private val serverClock: ServerClock,
    private val onReloadRequested: suspend () -> Unit,
    private val onChoiceDeadlineExpired: () -> Unit,
    private val realtimeHub: RealtimeHub? = AppSessionContainer.currentRealtimeHubOrNull(),
) {
    private val reloadMutex = Mutex()
    private var activeKey: String? = null
    private var pollJob: Job? = null
    private var hubObserverJob: Job? = null
    private var hubSubscription: Closeable? = null
    private var syncGate: SyncGate? = null
    private var wakeChannel: Channel<Unit>? = null
    private var wasStretched: Boolean = false
    private var stopped: Boolean = false

    fun sync(
        attempt: AttemptStateResponse?,
        activePart: AttemptPartStateView?,
        isForeground: Boolean,
        isStopped: Boolean,
    ) {
        if (isStopped ||
            !isForeground ||
            attempt == null ||
            attempt.state != AttemptStateResponse.State.IN_PROGRESS ||
            realtimeHub?.sessionStopped?.value == true
        ) {
            stop()
            return
        }
        val attemptId = attempt.attemptId.toString()
        val partId = activePart?.partId
        when (activePart?.state) {
            AttemptPartStateView.State.GENERATING -> {
                val key = "GENERATING:$attemptId:$partId"
                if (activeKey == key && pollJob?.isActive == true) return
                stop()
                stopped = false
                activeKey = key
                val wake = Channel<Unit>(Channel.CONFLATED)
                wakeChannel = wake
                attachHub(attemptId = attemptId, baseIntervalMs = GENERATING_POLL_INTERVAL_MS, wake = wake)
                pollJob = scope.launch {
                    try {
                        while (isActive && !stopped) {
                            val interval = currentEffectiveInterval(GENERATING_POLL_INTERVAL_MS)
                            val woke = awaitDelayOrWake(interval, wake)
                            if (!isActive || stopped) break
                            if (woke) continue
                            performReload()
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    }
                }
            }

            AttemptPartStateView.State.AWAITING_CHOICE -> {
                val deadline = activePart.choiceDeadlineAt
                if (deadline == null || !serverClock.isAnchored) {
                    stop()
                    return
                }
                val key = "AWAITING_CHOICE:$attemptId:$partId:$deadline"
                if (activeKey == key && pollJob?.isActive == true) return
                stop()
                stopped = false
                activeKey = key
                val wake = Channel<Unit>(Channel.CONFLATED)
                wakeChannel = wake
                pollJob = scope.launch {
                    try {
                        while (isActive && !stopped) {
                            val remaining = serverClock.remainingMs(deadline) ?: break
                            if (remaining > 0L) {
                                delay(remaining.coerceAtMost(CLOCK_TICK_INTERVAL_MS))
                                continue
                            }
                            onChoiceDeadlineExpired()
                            delay(CHOICE_EXPIRED_INITIAL_POLL_MS)
                            if (!isActive || stopped) break
                            attachHub(
                                attemptId = attemptId,
                                baseIntervalMs = CHOICE_EXPIRED_REPEAT_POLL_MS,
                                wake = wake,
                            )
                            performReload()
                            while (isActive && !stopped) {
                                val interval = currentEffectiveInterval(CHOICE_EXPIRED_REPEAT_POLL_MS)
                                val woke = awaitDelayOrWake(interval, wake)
                                if (!isActive || stopped) break
                                if (woke) continue
                                performReload()
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    }
                }
            }

            else -> stop()
        }
    }

    fun stop() {
        stopped = true
        activeKey = null
        wasStretched = false
        syncGate?.close()
        syncGate = null
        hubSubscription?.close()
        hubSubscription = null
        hubObserverJob?.cancel()
        hubObserverJob = null
        pollJob?.cancel()
        pollJob = null
        wakeChannel?.close()
        wakeChannel = null
    }

    private fun currentEffectiveInterval(baseMs: Long): Long {
        val health = realtimeHub?.health?.value ?: Health.Idle
        val effective = effectiveIntervalMillis(baseMs, health)
        if (health is Health.Healthy && effective > baseMs) {
            wasStretched = true
        }
        return effective
    }

    private fun attachHub(attemptId: String, baseIntervalMs: Long, wake: Channel<Unit>) {
        val hub = realtimeHub ?: return
        if (hub.sessionStopped.value) {
            stop()
            return
        }
        val gate = SyncGate(
            scope = scope,
            isActive = { !stopped },
            onLoad = { _, _ -> performReload() },
        )
        syncGate = gate

        val initialHealth = hub.health.value
        if (initialHealth is Health.Healthy &&
            effectiveIntervalMillis(baseIntervalMs, initialHealth) > baseIntervalMs
        ) {
            wasStretched = true
        }

        hubSubscription = hub.subscribe(
            topic = RealtimeTopic.ATTEMPT,
            key = attemptId,
        ) { reasons ->
            if (!stopped) {
                gate.request(reasons)
            }
        }

        hubObserverJob = scope.launch {
            launch {
                hub.sessionStopped.collect { sessionLost ->
                    if (sessionLost) {
                        stop()
                    }
                }
            }
            launch {
                var lastHealth = hub.health.value
                hub.health.collect { nextHealth ->
                    if (stopped) return@collect
                    if (nextHealth == lastHealth) return@collect
                    val previous = lastHealth
                    lastHealth = nextHealth
                    when (nextHealth) {
                        is Health.Healthy -> {
                            if (effectiveIntervalMillis(baseIntervalMs, nextHealth) > baseIntervalMs) {
                                wasStretched = true
                            }
                            wake.trySend(Unit)
                        }
                        is Health.Unhealthy -> {
                            val shouldFallback = wasStretched
                            wasStretched = false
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

    private suspend fun performReload() {
        reloadMutex.withLock {
            if (stopped) return
            onReloadRequested()
        }
    }

    private suspend fun awaitDelayOrWake(delayMs: Long, wake: Channel<Unit>): Boolean {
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
}
