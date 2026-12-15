package vn.unicom.thi360.core.realtime

import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class SyncGate(
    private val scope: CoroutineScope,
    private val isActive: () -> Boolean = { true },
    private val onLoad: suspend (generation: Long, reasons: Set<SyncReason>) -> Unit,
) : Closeable {

    private val lock = Any()
    private val pendingReasons = LinkedHashSet<SyncReason>()
    private var inFlight = false
    private var stopped = false
    private var attachedSynced = false
    private var currentGeneration = 0L
    private var runJob: Job? = null

    fun request(reason: SyncReason) {
        request(listOf(reason))
    }

    fun request(reasons: Collection<SyncReason>) {
        if (reasons.isEmpty()) return
        val shouldStart = synchronized(lock) {
            if (stopped || !isActive()) return
            pendingReasons.addAll(reasons)
            if (!inFlight) {
                inFlight = true
                true
            } else {
                false
            }
        }
        if (shouldStart) {
            launchDrain()
        }
    }

    fun attachToHealthy(alreadyReadFromCache: Boolean) {
        if (!alreadyReadFromCache) return
        val shouldRequest = synchronized(lock) {
            if (stopped || attachedSynced || !isActive()) {
                false
            } else {
                attachedSynced = true
                true
            }
        }
        if (shouldRequest) {
            request(SyncReason.READY)
        }
    }

    fun isCurrent(generation: Long): Boolean = synchronized(lock) {
        !stopped && generation == currentGeneration
    }

    fun generation(): Long = synchronized(lock) { currentGeneration }

    fun stop() {
        val jobToCancel = synchronized(lock) {
            stopped = true
            pendingReasons.clear()
            currentGeneration += 1L
            val j = runJob
            runJob = null
            inFlight = false
            j
        }
        jobToCancel?.cancel()
    }

    override fun close() {
        stop()
    }

    private fun launchDrain() {
        val job = scope.launch {
            try {
                while (true) {
                    val next = synchronized(lock) {
                        if (stopped || !isActive() || pendingReasons.isEmpty()) {
                            inFlight = false
                            null
                        } else {
                            val snapshot = LinkedHashSet(pendingReasons)
                            pendingReasons.clear()
                            currentGeneration += 1L
                            currentGeneration to snapshot
                        }
                    } ?: break

                    try {
                        onLoad(next.first, next.second)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        // Callers surface domain errors themselves; channel sync never crashes the hub.
                    }
                }
            } finally {
                synchronized(lock) {
                    inFlight = false
                }
            }
        }
        synchronized(lock) {
            if (stopped) {
                job.cancel()
            } else {
                runJob = job
            }
        }
    }
}
