package vn.unicom.thi360.core.realtime

import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

interface RealtimeHub : Closeable {
    val health: StateFlow<Health>
    val sessionStopped: StateFlow<Boolean>

    fun subscribe(
        topic: RealtimeTopic,
        key: String? = null,
        onSync: (List<SyncReason>) -> Unit,
    ): Closeable

    fun onForeground()

    fun onBackground()

    fun notifyPush()

    fun notifySessionLost()
}

class DefaultRealtimeHub(
    private val scope: CoroutineScope,
    private val streamOpener: SseStreamOpener,
    private val principalStore: PrincipalStore,
    private val ensurePrincipal: suspend () -> String? = { principalStore.current() },
    private val resolvePrincipal: (suspend () -> PrincipalResolution)? = null,
    private val isSessionActive: () -> Boolean = { true },
    private val sessionLifecycle: SessionLifecycleSource? = null,
    private val clockMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    initiallyForeground: Boolean = true,
    private val readyTimeoutMillis: Long = READY_TIMEOUT_MILLIS,
    private val silenceTimeoutMillis: Long = SILENCE_TIMEOUT_MILLIS,
    private val backoffDelaysMillis: List<Long> = DEFAULT_BACKOFF_DELAYS_MILLIS,
) : RealtimeHub {

    private class Subscriber(
        val topic: RealtimeTopic,
        val key: String?,
        val onSync: (List<SyncReason>) -> Unit,
    ) {
        val active = AtomicBoolean(true)
    }

    private val lock = Any()
    private val subscribers = CopyOnWriteArrayList<Subscriber>()

    private val initialSessionSnapshot: RealtimeSessionSnapshot? = sessionLifecycle?.current

    private val _health = MutableStateFlow<Health>(Health.Idle)
    override val health: StateFlow<Health> = _health.asStateFlow()

    private val _sessionStopped = MutableStateFlow(
        initialSessionSnapshot?.status == RealtimeSessionStatus.SIGNED_OUT,
    )
    override val sessionStopped: StateFlow<Boolean> = _sessionStopped.asStateFlow()

    private var closed = false
    private var isForeground = initiallyForeground
    private var lastSessionStatus: RealtimeSessionStatus =
        initialSessionSnapshot?.status ?: RealtimeSessionStatus.ACTIVE
    private var lastProcessedSessionSnapshot: RealtimeSessionSnapshot? = initialSessionSnapshot
    private var lastActiveGeneration: Long? =
        if (initialSessionSnapshot?.status == RealtimeSessionStatus.ACTIVE) {
            initialSessionSnapshot.generation
        } else {
            null
        }
    private var lastActiveOffline: Boolean = initialSessionSnapshot?.isOffline ?: false
    private var evicted = false
    private var forbiddenEpoch: Long? = null
    private var sessionLostEpoch: Long? = null
    private var backoffIndex = 0
    private var reconnectDueAtMillis: Long? = null
    private var streamSequence = 0L

    private var streamJob: Job? = null
    private var activeClose: (() -> Unit)? = null
    private var readyTimerJob: Job? = null
    private var silenceTimerJob: Job? = null
    private var reconnectJob: Job? = null
    private var principalResolveJob: Job? = null

    private val epochSubscription: Closeable = principalStore.addEpochListener {
        onPrincipalEpochChanged()
    }
    private val principalReadySubscription: Closeable = principalStore.addPrincipalReadyListener {
        onPrincipalBecameAvailable()
    }
    private val sessionLifecycleSubscription: Closeable? = sessionLifecycle?.addListener { snapshot ->
        onSessionLifecycleChanged(snapshot)
    }

    override fun subscribe(
        topic: RealtimeTopic,
        key: String?,
        onSync: (List<SyncReason>) -> Unit,
    ): Closeable {
        val sub = Subscriber(topic = topic, key = key, onSync = onSync)
        synchronized(lock) {
            if (closed) return Closeable {}
            subscribers.add(sub)
        }
        evaluateConnection()
        return Closeable {
            if (sub.active.compareAndSet(true, false)) {
                val nowEmpty = synchronized(lock) {
                    subscribers.remove(sub)
                    subscribers.isEmpty()
                }
                if (nowEmpty) {
                    teardownStreamAndTimers(nextHealth = Health.Idle, clearReconnect = true)
                }
            }
        }
    }

    override fun onForeground() {
        val shouldEvaluate = synchronized(lock) {
            if (closed || isForeground) return
            isForeground = true
            if (evicted) {
                evicted = false
            }
            true
        }
        if (shouldEvaluate) {
            evaluateConnection()
        }
    }

    override fun onBackground() {
        val jobsToCancel: List<Job?>
        val closeFn: (() -> Unit)?
        synchronized(lock) {
            if (closed || !isForeground) return
            isForeground = false
            streamSequence += 1L
            jobsToCancel = listOf(streamJob, readyTimerJob, silenceTimerJob, reconnectJob, principalResolveJob)
            streamJob = null
            readyTimerJob = null
            silenceTimerJob = null
            reconnectJob = null
            principalResolveJob = null
            closeFn = activeClose
            activeClose = null
            if (_health.value is Health.Healthy || _health.value is Health.Connecting) {
                _health.value = Health.Idle
            }
        }
        closeFn?.let { runCatching { it() } }
        jobsToCancel.forEach { it?.cancel() }
    }

    override fun notifyPush() {
        val allowed = synchronized(lock) {
            !closed && !_sessionStopped.value && isSessionActiveNow()
        }
        if (!allowed) return
        deliverToMatching(topic = RealtimeTopic.LEARNER_BELL, key = null, reason = SyncReason.PUSH)
    }

    override fun notifySessionLost() {
        val jobsToCancel: List<Job?>
        val closeFn: (() -> Unit)?
        synchronized(lock) {
            if (closed) return
            streamSequence += 1L
            sessionLostEpoch = principalStore.epoch()
            backoffIndex = 0
            reconnectDueAtMillis = null
            evicted = false
            jobsToCancel = listOf(streamJob, readyTimerJob, silenceTimerJob, reconnectJob, principalResolveJob)
            streamJob = null
            readyTimerJob = null
            silenceTimerJob = null
            reconnectJob = null
            principalResolveJob = null
            closeFn = activeClose
            activeClose = null
            _sessionStopped.value = true
            _health.value = Health.Unhealthy(UnhealthyReason.CLOSED)
        }
        closeFn?.let { runCatching { it() } }
        jobsToCancel.forEach { it?.cancel() }
    }

    override fun close() {
        val jobsToCancel: List<Job?>
        val closeFn: (() -> Unit)?
        synchronized(lock) {
            if (closed) return
            closed = true
            streamSequence += 1L
            subscribers.forEach { it.active.set(false) }
            subscribers.clear()
            jobsToCancel = listOf(streamJob, readyTimerJob, silenceTimerJob, reconnectJob, principalResolveJob)
            streamJob = null
            readyTimerJob = null
            silenceTimerJob = null
            reconnectJob = null
            principalResolveJob = null
            closeFn = activeClose
            activeClose = null
            _health.value = Health.Idle
        }
        epochSubscription.close()
        principalReadySubscription.close()
        sessionLifecycleSubscription?.close()
        closeFn?.let { runCatching { it() } }
        jobsToCancel.forEach { it?.cancel() }
    }

    private fun onSessionLifecycleChanged(snapshot: RealtimeSessionSnapshot) {
        var jobsToCancel: List<Job?> = emptyList()
        var closeFn: (() -> Unit)? = null
        var shouldEvaluate = false
        synchronized(lock) {
            if (closed) return
            val effective = sessionLifecycle?.current ?: snapshot
            if (effective == lastProcessedSessionSnapshot) {
                return
            }
            lastProcessedSessionSnapshot = effective
            when (effective.status) {
                RealtimeSessionStatus.SIGNED_OUT -> {
                    streamSequence += 1L
                    lastSessionStatus = RealtimeSessionStatus.SIGNED_OUT
                    lastActiveOffline = false
                    sessionLostEpoch = principalStore.epoch()
                    backoffIndex = 0
                    reconnectDueAtMillis = null
                    evicted = false
                    jobsToCancel = listOf(streamJob, readyTimerJob, silenceTimerJob, reconnectJob, principalResolveJob)
                    streamJob = null
                    readyTimerJob = null
                    silenceTimerJob = null
                    reconnectJob = null
                    principalResolveJob = null
                    closeFn = activeClose
                    activeClose = null
                    _sessionStopped.value = true
                    _health.value = Health.Unhealthy(UnhealthyReason.CLOSED)
                }

                RealtimeSessionStatus.LOCKED -> {
                    streamSequence += 1L
                    lastSessionStatus = RealtimeSessionStatus.LOCKED
                    lastActiveOffline = false
                    backoffIndex = 0
                    reconnectDueAtMillis = null
                    jobsToCancel = listOf(streamJob, readyTimerJob, silenceTimerJob, reconnectJob, principalResolveJob)
                    streamJob = null
                    readyTimerJob = null
                    silenceTimerJob = null
                    reconnectJob = null
                    principalResolveJob = null
                    closeFn = activeClose
                    activeClose = null
                    _health.value = Health.Idle
                }

                RealtimeSessionStatus.ACTIVE -> {
                    val previousStatus = lastSessionStatus
                    val generationChanged = effective.generation != lastActiveGeneration
                    val becameActive = previousStatus != RealtimeSessionStatus.ACTIVE
                    val cameBackOnline = previousStatus == RealtimeSessionStatus.ACTIVE &&
                        lastActiveOffline &&
                        !effective.isOffline
                    lastSessionStatus = RealtimeSessionStatus.ACTIVE
                    lastActiveGeneration = effective.generation
                    lastActiveOffline = effective.isOffline
                    when {
                        generationChanged || previousStatus == RealtimeSessionStatus.SIGNED_OUT -> {
                            streamSequence += 1L
                            sessionLostEpoch = null
                            forbiddenEpoch = null
                            evicted = false
                            backoffIndex = 0
                            reconnectDueAtMillis = null
                            jobsToCancel = listOf(streamJob, readyTimerJob, silenceTimerJob, reconnectJob, principalResolveJob)
                            streamJob = null
                            readyTimerJob = null
                            silenceTimerJob = null
                            reconnectJob = null
                            principalResolveJob = null
                            closeFn = activeClose
                            activeClose = null
                            _sessionStopped.value = false
                            _health.value = Health.Idle
                            shouldEvaluate = true
                        }

                        becameActive -> {
                            evicted = false
                            backoffIndex = 0
                            reconnectDueAtMillis = null
                            jobsToCancel = listOf(reconnectJob)
                            reconnectJob = null
                            shouldEvaluate = true
                        }

                        cameBackOnline -> {
                            backoffIndex = 0
                            reconnectDueAtMillis = null
                            jobsToCancel = listOf(reconnectJob)
                            reconnectJob = null
                            shouldEvaluate = true
                        }
                    }
                }
            }
        }
        closeFn?.let { runCatching { it() } }
        jobsToCancel.forEach { it?.cancel() }
        if (shouldEvaluate) {
            evaluateConnection()
        }
    }

    private fun onPrincipalEpochChanged() {
        val jobsToCancel: List<Job?>
        val closeFn: (() -> Unit)?
        val shouldEvaluate: Boolean
        synchronized(lock) {
            if (closed) return
            val currentEpoch = principalStore.epoch()
            streamSequence += 1L
            evicted = false
            forbiddenEpoch = null
            if (sessionLostEpoch != null && sessionLostEpoch != currentEpoch) {
                sessionLostEpoch = null
            }
            backoffIndex = 0
            reconnectDueAtMillis = null
            jobsToCancel = listOf(streamJob, readyTimerJob, silenceTimerJob, reconnectJob, principalResolveJob)
            streamJob = null
            readyTimerJob = null
            silenceTimerJob = null
            reconnectJob = null
            principalResolveJob = null
            closeFn = activeClose
            activeClose = null
            if (principalStore.current() != null && isSessionActiveNow()) {
                sessionLostEpoch = null
                _sessionStopped.value = false
                _health.value = Health.Idle
                shouldEvaluate = true
            } else {
                _health.value = Health.Idle
                shouldEvaluate = false
            }
        }
        closeFn?.let { runCatching { it() } }
        jobsToCancel.forEach { it?.cancel() }
        if (shouldEvaluate) {
            evaluateConnection()
        }
    }

    private fun onPrincipalBecameAvailable() {
        val shouldEvaluate = synchronized(lock) {
            if (closed) return
            if (isSessionActiveNow() && sessionLostEpoch == null) {
                _sessionStopped.value = false
            }
            true
        }
        if (shouldEvaluate) {
            evaluateConnection()
        }
    }

    private fun evaluateConnection() {
        val action = synchronized(lock) {
            if (!canOperateLocked()) return@synchronized EvalAction.NONE
            if (streamJob?.isActive == true || principalResolveJob?.isActive == true) {
                return@synchronized EvalAction.NONE
            }
            val dueAt = reconnectDueAtMillis
            if (dueAt != null) {
                if (reconnectJob?.isActive == true) {
                    return@synchronized EvalAction.NONE
                }
                val remaining = (dueAt - clockMillis()).coerceAtLeast(0L)
                if (remaining > 0L) {
                    return@synchronized EvalAction.SCHEDULE_DELAY(remaining)
                }
                reconnectDueAtMillis = null
            }
            if (principalStore.current() == null) {
                EvalAction.RESOLVE_PRINCIPAL
            } else {
                EvalAction.OPEN_STREAM
            }
        }

        when (action) {
            EvalAction.NONE -> Unit
            EvalAction.RESOLVE_PRINCIPAL -> launchPrincipalResolution()
            EvalAction.OPEN_STREAM -> launchStreamOpen()
            is EvalAction.SCHEDULE_DELAY -> launchReconnectDelay(action.delayMillis)
        }
    }

    private sealed interface EvalAction {
        data object NONE : EvalAction
        data object RESOLVE_PRINCIPAL : EvalAction
        data object OPEN_STREAM : EvalAction
        data class SCHEDULE_DELAY(val delayMillis: Long) : EvalAction
    }

    private fun isSessionActiveNow(): Boolean =
        if (sessionLifecycle != null) {
            sessionLifecycle.current.status == RealtimeSessionStatus.ACTIVE
        } else {
            isSessionActive()
        }

    private fun canOperateLocked(): Boolean {
        if (closed || !isForeground || subscribers.isEmpty()) return false
        if (!isSessionActiveNow() || _sessionStopped.value) return false
        val epoch = principalStore.epoch()
        if (evicted || forbiddenEpoch == epoch || sessionLostEpoch == epoch) return false
        return true
    }

    private fun launchPrincipalResolution() {
        val resolveEpoch = principalStore.epoch()
        val job = scope.launch {
            val outcome = try {
                val resolver = resolvePrincipal
                if (resolver != null) {
                    resolver()
                } else {
                    val value = ensurePrincipal()?.trim()?.takeIf { it.isNotEmpty() }
                    if (value != null) {
                        PrincipalResolution.Resolved(value)
                    } else {
                        PrincipalResolution.Unsupported
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                PrincipalResolution.TransientFailure
            }
            val nextAction = synchronized(lock) {
                principalResolveJob = null
                val stillValid = !closed &&
                    isForeground &&
                    principalStore.epoch() == resolveEpoch &&
                    canOperateLocked()
                when {
                    !stillValid -> EvalAction.NONE
                    outcome is PrincipalResolution.Resolved && principalStore.current() != null -> EvalAction.OPEN_STREAM
                    outcome is PrincipalResolution.TransientFailure -> EvalAction.RESOLVE_PRINCIPAL
                    else -> EvalAction.NONE
                }
            }
            when (nextAction) {
                EvalAction.OPEN_STREAM -> launchStreamOpen()
                EvalAction.RESOLVE_PRINCIPAL -> scheduleNextReconnect()
                else -> Unit
            }
        }
        synchronized(lock) {
            if (closed || !isForeground) {
                job.cancel()
            } else {
                principalResolveJob = job
            }
        }
    }

    private fun launchStreamOpen() {
        val seq: Long
        val attemptEpoch: Long
        synchronized(lock) {
            if (!canOperateLocked() || principalStore.current() == null) return
            if (streamJob?.isActive == true) return
            reconnectJob?.cancel()
            reconnectJob = null
            reconnectDueAtMillis = null
            streamSequence += 1L
            seq = streamSequence
            attemptEpoch = principalStore.epoch()
            _health.value = Health.Connecting
        }

        armReadyTimer(seq, attemptEpoch)

        val job = scope.launch {
            try {
                when (val opened = streamOpener.open()) {
                    StreamOpen.Mismatch -> {
                        handleStreamFailure(
                            seq = seq,
                            attemptEpoch = attemptEpoch,
                            reason = UnhealthyReason.CLOSED,
                            scheduleReconnect = false,
                            cancelStreamJob = false,
                        )
                    }

                    is StreamOpen.Rejected -> {
                        handleStreamRejected(
                            seq = seq,
                            attemptEpoch = attemptEpoch,
                            statusCode = opened.statusCode,
                        )
                    }

                    is StreamOpen.Open -> {
                        val attached = synchronized(lock) {
                            if (closed || streamSequence != seq || !isForeground || principalStore.epoch() != attemptEpoch) {
                                false
                            } else {
                                activeClose = opened.close
                                true
                            }
                        }
                        if (!attached) {
                            runCatching { opened.close() }
                            return@launch
                        }

                        var sawEvicted = false
                        opened.frames.collect { frame ->
                            if (!isStreamCurrent(seq, attemptEpoch)) {
                                runCatching { opened.close() }
                                return@collect
                            }
                            armSilenceTimer(seq, attemptEpoch)
                            if (frame.event == EVENT_EVICTED) {
                                sawEvicted = true
                                handleEvicted(seq, attemptEpoch)
                                return@collect
                            }
                            handleFrame(seq, attemptEpoch, frame)
                        }

                        if (!sawEvicted && isStreamCurrent(seq, attemptEpoch)) {
                            handleStreamFailure(
                                seq = seq,
                                attemptEpoch = attemptEpoch,
                                reason = UnhealthyReason.EOF,
                                scheduleReconnect = true,
                                cancelStreamJob = false,
                            )
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                if (isStreamCurrent(seq, attemptEpoch)) {
                    handleStreamFailure(
                        seq = seq,
                        attemptEpoch = attemptEpoch,
                        reason = UnhealthyReason.ERROR,
                        scheduleReconnect = true,
                        cancelStreamJob = false,
                    )
                }
            }
        }

        synchronized(lock) {
            if (streamSequence != seq || closed || !isForeground) {
                job.cancel()
            } else {
                streamJob = job
            }
        }
    }

    private fun isStreamCurrent(seq: Long, attemptEpoch: Long): Boolean = synchronized(lock) {
        !closed &&
            streamSequence == seq &&
            isForeground &&
            !_sessionStopped.value &&
            isSessionActiveNow() &&
            principalStore.epoch() == attemptEpoch
    }

    private fun armReadyTimer(seq: Long, attemptEpoch: Long) {
        val timer = scope.launch {
            delay(readyTimeoutMillis)
            val shouldFail = synchronized(lock) {
                !closed && streamSequence == seq && isForeground &&
                    principalStore.epoch() == attemptEpoch &&
                    _health.value !is Health.Healthy
            }
            if (shouldFail) {
                handleStreamFailure(
                    seq = seq,
                    attemptEpoch = attemptEpoch,
                    reason = UnhealthyReason.READY_TIMEOUT,
                    scheduleReconnect = true,
                )
            }
        }
        synchronized(lock) {
            readyTimerJob?.cancel()
            if (streamSequence == seq && !closed) {
                readyTimerJob = timer
            } else {
                timer.cancel()
            }
        }
    }

    private fun armSilenceTimer(seq: Long, attemptEpoch: Long) {
        val timer = scope.launch {
            delay(silenceTimeoutMillis)
            if (isStreamCurrent(seq, attemptEpoch)) {
                handleStreamFailure(
                    seq = seq,
                    attemptEpoch = attemptEpoch,
                    reason = UnhealthyReason.SILENT,
                    scheduleReconnect = true,
                )
            }
        }
        synchronized(lock) {
            silenceTimerJob?.cancel()
            if (streamSequence == seq && !closed) {
                silenceTimerJob = timer
            } else {
                timer.cancel()
            }
        }
    }

    private fun handleFrame(seq: Long, attemptEpoch: Long, frame: SseFrame) {
        val now = clockMillis()
        when (frame.event) {
            EVENT_READY -> {
                val readyJobToCancel: Job?
                synchronized(lock) {
                    if (!isStreamCurrent(seq, attemptEpoch)) return
                    readyJobToCancel = readyTimerJob
                    readyTimerJob = null
                    backoffIndex = 0
                    reconnectDueAtMillis = null
                    evicted = false
                    _health.value = Health.Healthy(lastFrameAtMillis = now)
                }
                readyJobToCancel?.cancel()
                deliverAll(SyncReason.READY)
            }

            EVENT_PING -> {
                synchronized(lock) {
                    if (!isStreamCurrent(seq, attemptEpoch)) return
                    if (_health.value is Health.Healthy) {
                        _health.value = Health.Healthy(lastFrameAtMillis = now)
                    }
                }
            }

            EVENT_RESYNC -> {
                synchronized(lock) {
                    if (!isStreamCurrent(seq, attemptEpoch)) return
                    if (_health.value is Health.Healthy) {
                        _health.value = Health.Healthy(lastFrameAtMillis = now)
                    }
                }
                deliverAll(SyncReason.RESYNC)
            }

            else -> {
                val topic = RealtimeTopic.fromWire(frame.event) ?: return
                synchronized(lock) {
                    if (!isStreamCurrent(seq, attemptEpoch)) return
                    if (_health.value is Health.Healthy) {
                        _health.value = Health.Healthy(lastFrameAtMillis = now)
                    }
                }
                deliverToMatching(topic = topic, key = frame.key, reason = SyncReason.SIGNAL)
            }
        }
    }

    private fun handleEvicted(seq: Long, attemptEpoch: Long) {
        val jobsToCancel: List<Job?>
        val closeFn: (() -> Unit)?
        synchronized(lock) {
            if (!isStreamCurrent(seq, attemptEpoch)) return
            streamSequence += 1L
            evicted = true
            backoffIndex = 0
            reconnectDueAtMillis = null
            jobsToCancel = listOf(readyTimerJob, silenceTimerJob, reconnectJob)
            readyTimerJob = null
            silenceTimerJob = null
            reconnectJob = null
            streamJob = null
            closeFn = activeClose
            activeClose = null
            _health.value = Health.Unhealthy(UnhealthyReason.EVICTED)
        }
        closeFn?.let { runCatching { it() } }
        jobsToCancel.forEach { it?.cancel() }
    }

    private fun handleStreamRejected(seq: Long, attemptEpoch: Long, statusCode: Int) {
        val jobsToCancel: List<Job?>
        val closeFn: (() -> Unit)?
        var shouldReconnect = false
        synchronized(lock) {
            if (!isStreamCurrent(seq, attemptEpoch)) return
            streamSequence += 1L
            jobsToCancel = listOf(readyTimerJob, silenceTimerJob)
            readyTimerJob = null
            silenceTimerJob = null
            streamJob = null
            closeFn = activeClose
            activeClose = null
            when (statusCode) {
                HTTP_FORBIDDEN -> {
                    forbiddenEpoch = attemptEpoch
                    backoffIndex = 0
                    reconnectDueAtMillis = null
                    _health.value = Health.Unhealthy(UnhealthyReason.FORBIDDEN)
                }

                HTTP_UNAUTHORIZED -> {
                    sessionLostEpoch = attemptEpoch
                    backoffIndex = 0
                    reconnectDueAtMillis = null
                    _sessionStopped.value = true
                    _health.value = Health.Unhealthy(UnhealthyReason.CLOSED)
                }

                else -> {
                    _health.value = Health.Unhealthy(UnhealthyReason.ERROR)
                    shouldReconnect = true
                }
            }
        }
        closeFn?.let { runCatching { it() } }
        jobsToCancel.forEach { it?.cancel() }
        if (shouldReconnect) {
            scheduleNextReconnect()
        }
    }

    private fun handleStreamFailure(
        seq: Long,
        attemptEpoch: Long,
        reason: UnhealthyReason,
        scheduleReconnect: Boolean,
        cancelStreamJob: Boolean = true,
    ) {
        val jobsToCancel: List<Job?>
        val closeFn: (() -> Unit)?
        synchronized(lock) {
            if (!isStreamCurrent(seq, attemptEpoch)) return
            streamSequence += 1L
            jobsToCancel = if (cancelStreamJob) {
                listOf(streamJob, readyTimerJob, silenceTimerJob)
            } else {
                listOf(readyTimerJob, silenceTimerJob)
            }
            streamJob = null
            readyTimerJob = null
            silenceTimerJob = null
            closeFn = activeClose
            activeClose = null
            _health.value = Health.Unhealthy(reason)
        }
        closeFn?.let { runCatching { it() } }
        jobsToCancel.forEach { it?.cancel() }
        if (scheduleReconnect) {
            scheduleNextReconnect()
        }
    }

    private fun scheduleNextReconnect() {
        val delayMs: Long = synchronized(lock) {
            if (closed || subscribers.isEmpty() || !isSessionActiveNow() || _sessionStopped.value) return
            val epoch = principalStore.epoch()
            if (evicted || forbiddenEpoch == epoch || sessionLostEpoch == epoch) return
            val delayVal = backoffDelaysMillis[backoffIndex.coerceAtMost(backoffDelaysMillis.lastIndex)]
            backoffIndex = (backoffIndex + 1).coerceAtMost(backoffDelaysMillis.lastIndex)
            reconnectDueAtMillis = clockMillis() + delayVal
            if (!isForeground) {
                return
            }
            delayVal
        }
        launchReconnectDelay(delayMs)
    }

    private fun launchReconnectDelay(delayMs: Long) {
        val job = scope.launch {
            delay(delayMs)
            val shouldOpen = synchronized(lock) {
                reconnectJob = null
                reconnectDueAtMillis = null
                canOperateLocked()
            }
            if (shouldOpen) {
                if (principalStore.current() == null) {
                    launchPrincipalResolution()
                } else {
                    launchStreamOpen()
                }
            }
        }
        synchronized(lock) {
            reconnectJob?.cancel()
            if (closed || !isForeground) {
                job.cancel()
            } else {
                reconnectJob = job
            }
        }
    }

    private fun teardownStreamAndTimers(nextHealth: Health, clearReconnect: Boolean) {
        val jobsToCancel: List<Job?>
        val closeFn: (() -> Unit)?
        synchronized(lock) {
            streamSequence += 1L
            jobsToCancel = listOf(streamJob, readyTimerJob, silenceTimerJob, reconnectJob, principalResolveJob)
            streamJob = null
            readyTimerJob = null
            silenceTimerJob = null
            reconnectJob = null
            principalResolveJob = null
            if (clearReconnect) {
                backoffIndex = 0
                reconnectDueAtMillis = null
            }
            closeFn = activeClose
            activeClose = null
            _health.value = nextHealth
        }
        closeFn?.let { runCatching { it() } }
        jobsToCancel.forEach { it?.cancel() }
    }

    private fun deliverAll(reason: SyncReason) {
        val allowed = synchronized(lock) {
            !closed && !_sessionStopped.value && isSessionActiveNow()
        }
        if (!allowed) return
        for (sub in subscribers) {
            if (sub.active.get()) {
                sub.onSync(listOf(reason))
            }
        }
    }

    private fun deliverToMatching(topic: RealtimeTopic, key: String?, reason: SyncReason) {
        val allowed = synchronized(lock) {
            !closed && !_sessionStopped.value && isSessionActiveNow()
        }
        if (!allowed) return
        for (sub in subscribers) {
            if (!sub.active.get() || sub.topic != topic) continue
            if (key == null || sub.key == null || key == sub.key) {
                sub.onSync(listOf(reason))
            }
        }
    }

    companion object {
        const val READY_TIMEOUT_MILLIS: Long = 10_000L
        const val SILENCE_TIMEOUT_MILLIS: Long = 60_000L
        val DEFAULT_BACKOFF_DELAYS_MILLIS: List<Long> = listOf(5_000L, 10_000L, 30_000L, 60_000L)

        private const val EVENT_READY = "ready"
        private const val EVENT_PING = "ping"
        private const val EVENT_RESYNC = "resync"
        private const val EVENT_EVICTED = "evicted"
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
    }
}
