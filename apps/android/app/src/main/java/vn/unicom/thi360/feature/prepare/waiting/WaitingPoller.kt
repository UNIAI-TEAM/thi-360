package vn.unicom.thi360.feature.prepare.waiting

import java.io.Closeable
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.RealtimeHub
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.realtime.SyncGate
import vn.unicom.thi360.core.realtime.SyncReason
import vn.unicom.thi360.core.realtime.effectiveIntervalMillis
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.feature.prepare.PrepareApi
import vn.unicom.thi360.feature.prepare.WaitingPhase

const val WAITING_FAST_POLL_MS: Long = 1_000L
const val WAITING_SLOW_POLL_MS: Long = 5_000L
const val WAITING_BUSY_THRESHOLD_MS: Long = 90_000L

class WaitingPoller(
    val attemptId: UUID,
    private val clockMillis: () -> Long,
    private val api: PrepareApi,
    private val initialElapsedMs: Long = 0L,
    private val onReady: (UUID) -> Unit = {},
    private val onAborted: (String?) -> Unit = {},
    private val onPhaseChanged: (WaitingPhase) -> Unit = {},
    private val realtimeHub: RealtimeHub? = AppSessionContainer.currentRealtimeHubOrNull(),
) {
    private val _phase = MutableStateFlow<WaitingPhase>(
        if (initialElapsedMs >= WAITING_BUSY_THRESHOLD_MS) {
            WaitingPhase.Busy
        } else {
            WaitingPhase.Polling(initialElapsedMs.coerceAtLeast(0L))
        },
    )
    val phase: StateFlow<WaitingPhase> = _phase.asStateFlow()

    private val fetchMutex = Mutex()
    private val requestSeq = AtomicLong(0L)
    private var scope: CoroutineScope? = null
    private var pollJob: Job? = null
    private var busyJob: Job? = null
    private var hubObserverJob: Job? = null
    private var hubSubscription: Closeable? = null
    private var syncGate: SyncGate? = null
    private var wakeChannel: Channel<Unit>? = null
    private var startedAtMs: Long = 0L
    private var started: Boolean = false
    private var foreground: Boolean = true
    private var terminated: Boolean = false
    private var wasStretched: Boolean = false

    fun currentElapsedMs(): Long {
        if (!started) return initialElapsedMs.coerceAtLeast(0L)
        return (initialElapsedMs + (clockMillis() - startedAtMs)).coerceAtLeast(0L)
    }

    fun start(
        coroutineScope: CoroutineScope,
        initiallyForeground: Boolean = true,
    ) {
        if (started || terminated) return
        started = true
        scope = coroutineScope
        startedAtMs = clockMillis()
        foreground = initiallyForeground
        emitPhase(_phase.value)
        if (foreground) {
            launchLoops(immediateFirstPoll = false)
        }
    }

    fun setForeground(isForeground: Boolean) {
        if (terminated || !started) {
            foreground = isForeground
            return
        }
        if (foreground == isForeground) return
        foreground = isForeground
        if (isForeground) {
            launchLoops(immediateFirstPoll = true)
        } else {
            cancelLoops()
        }
    }

    fun stop() {
        terminated = true
        cancelLoops()
    }

    private fun cancelLoops() {
        requestSeq.incrementAndGet()
        syncGate?.close()
        syncGate = null
        hubSubscription?.close()
        hubSubscription = null
        hubObserverJob?.cancel()
        hubObserverJob = null
        pollJob?.cancel()
        pollJob = null
        busyJob?.cancel()
        busyJob = null
        wakeChannel?.close()
        wakeChannel = null
        wasStretched = false
    }

    private fun currentBaseIntervalMs(): Long =
        if (currentElapsedMs() >= WAITING_BUSY_THRESHOLD_MS) WAITING_SLOW_POLL_MS else WAITING_FAST_POLL_MS

    private fun currentEffectiveIntervalMs(): Long {
        val base = currentBaseIntervalMs()
        val health = realtimeHub?.health?.value ?: Health.Idle
        val effective = effectiveIntervalMillis(base, health)
        if (health is Health.Healthy && effective > base) {
            wasStretched = true
        }
        return effective
    }

    private fun launchLoops(immediateFirstPoll: Boolean) {
        val activeScope = scope ?: return
        cancelLoops()
        if (realtimeHub?.sessionStopped?.value == true) {
            stop()
            return
        }

        val wake = Channel<Unit>(Channel.CONFLATED)
        wakeChannel = wake

        val gate = SyncGate(
            scope = activeScope,
            isActive = { !terminated && foreground },
            onLoad = { _, _ -> performPollOnce() },
        )
        syncGate = gate

        val hub = realtimeHub
        if (hub != null) {
            val initialHealth = hub.health.value
            if (initialHealth is Health.Healthy &&
                effectiveIntervalMillis(currentBaseIntervalMs(), initialHealth) > currentBaseIntervalMs()
            ) {
                wasStretched = true
            }
            hubSubscription = hub.subscribe(
                topic = RealtimeTopic.ATTEMPT,
                key = attemptId.toString(),
            ) { reasons ->
                if (!terminated && foreground) {
                    gate.request(reasons)
                }
            }
            hubObserverJob = activeScope.launch {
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
                        if (terminated || !foreground) return@collect
                        if (nextHealth == lastHealth) return@collect
                        val previous = lastHealth
                        lastHealth = nextHealth
                        val base = currentBaseIntervalMs()
                        when (nextHealth) {
                            is Health.Healthy -> {
                                if (effectiveIntervalMillis(base, nextHealth) > base) {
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

        val elapsedNow = currentElapsedMs()
        if (elapsedNow >= WAITING_BUSY_THRESHOLD_MS) {
            emitPhase(WaitingPhase.Busy)
        } else {
            val remaining = (WAITING_BUSY_THRESHOLD_MS - elapsedNow).coerceAtLeast(0L)
            busyJob = activeScope.launch {
                delay(remaining)
                if (!terminated && foreground) {
                    emitPhase(WaitingPhase.Busy)
                }
            }
        }

        pollJob = activeScope.launch {
            var nextDelayMs = if (immediateFirstPoll) 0L else currentEffectiveIntervalMs()
            var nextDueAt = clockMillis() + nextDelayMs

            while (isActive && !terminated && foreground) {
                val remainingMs = (nextDueAt - clockMillis()).coerceAtLeast(0L)
                if (remainingMs > 0L) {
                    val woke = awaitDelayOrWake(remainingMs, wake)
                    if (!isActive || terminated || !foreground) break
                    if (woke) {
                        nextDueAt = clockMillis() + currentEffectiveIntervalMs()
                        continue
                    }
                }
                if (!isActive || terminated || !foreground) break

                performPollOnce()
                if (!isActive || terminated || !foreground) break

                nextDelayMs = currentEffectiveIntervalMs()
                nextDueAt = clockMillis() + nextDelayMs
            }
        }
    }

    private suspend fun awaitDelayOrWake(delayMs: Long, wake: Channel<Unit>): Boolean {
        if (realtimeHub == null) {
            delay(delayMs)
            return false
        }
        val activeScope = scope ?: return false
        val timer = activeScope.launch { delay(delayMs) }
        return try {
            select {
                wake.onReceiveCatching { true }
                timer.onJoin { false }
            }
        } finally {
            timer.cancel()
        }
    }

    private suspend fun performPollOnce() {
        fetchMutex.withLock {
            if (terminated || !foreground) return
            val mySeq = requestSeq.incrementAndGet()
            val result = try {
                api.getAttemptState(attemptId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }

            if (terminated || !foreground || mySeq != requestSeq.get()) return

            if (result is ApiResult.Success) {
                val state = result.data.state
                when {
                    state == AttemptStateResponse.State.ABORTED -> {
                        val reason = result.data.abortReason
                            ?.takeUnless { it == AttemptStateResponse.AbortReason.UNKNOWN_DEFAULT_OPEN_API }
                            ?.value
                        stop()
                        emitPhase(WaitingPhase.Failed(reason))
                        onAborted(reason)
                        return
                    }

                    state != AttemptStateResponse.State.STARTING -> {
                        stop()
                        onReady(attemptId)
                        return
                    }
                }
            }

            val elapsed = currentElapsedMs()
            if (elapsed >= WAITING_BUSY_THRESHOLD_MS) {
                emitPhase(WaitingPhase.Busy)
            } else {
                emitPhase(WaitingPhase.Polling(elapsed))
            }
        }
    }

    private fun emitPhase(next: WaitingPhase) {
        _phase.value = next
        onPhaseChanged(next)
    }
}
