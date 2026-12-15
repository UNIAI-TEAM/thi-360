package vn.unicom.thi360.core.realtime

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

const val PRINCIPAL_HEADER_NAME: String = "Thi360-Principal"

class PrincipalMismatchException(
    val staleEpoch: Boolean = false,
) : IOException(if (staleEpoch) "Stale session epoch" else "Principal mismatch")

internal enum class BindRestoredResult {
    BOUND,
    ALREADY_MATCHED,
    MISMATCH,
    STALE_EPOCH,
}

class PrincipalStore {
    private val lock = Any()
    private var boundPrincipal: String? = null
    private var currentEpoch: Long = 0L
    private val epochListeners = CopyOnWriteArrayList<(Long) -> Unit>()
    private val principalReadyListeners = CopyOnWriteArrayList<(String) -> Unit>()
    private val mismatchListeners = CopyOnWriteArrayList<() -> Unit>()
    private val sessionMismatchHandler = AtomicReference<((Long) -> Unit)?>(null)

    fun current(): String? = synchronized(lock) { boundPrincipal }

    fun epoch(): Long = synchronized(lock) { currentEpoch }

    fun bind(value: String) {
        val trimmed = value.trim()
        require(trimmed.isNotEmpty()) { "Principal value must be non-empty" }
        val nextEpoch = synchronized(lock) {
            boundPrincipal = trimmed
            currentEpoch += 1L
            currentEpoch
        }
        notifyEpochListeners(nextEpoch)
        notifyPrincipalReadyListeners(trimmed)
    }

    internal fun setSessionMismatchHandler(handler: ((resetEpoch: Long) -> Unit)?) {
        sessionMismatchHandler.set(handler)
    }

    internal fun resetState(): Long = synchronized(lock) {
        boundPrincipal = null
        currentEpoch += 1L
        currentEpoch
    }

    internal fun notifyEpochChanged(epoch: Long) {
        notifyEpochListeners(epoch)
    }

    internal fun bindRestoredState(value: String, expectedEpoch: Long?): BindRestoredResult {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return BindRestoredResult.STALE_EPOCH
        return synchronized(lock) {
            if (expectedEpoch != null && currentEpoch != expectedEpoch) {
                return@synchronized BindRestoredResult.STALE_EPOCH
            }
            val existing = boundPrincipal
            when {
                existing == null -> {
                    boundPrincipal = trimmed
                    BindRestoredResult.BOUND
                }
                existing == trimmed -> BindRestoredResult.ALREADY_MATCHED
                else -> BindRestoredResult.MISMATCH
            }
        }
    }

    internal fun notifyPrincipalReady(principal: String) {
        notifyPrincipalReadyListeners(principal)
    }

    internal fun notifyExternalMismatchListeners() {
        for (listener in mismatchListeners) {
            listener()
        }
    }

    fun bindRestoredIfUnset(value: String, expectedEpoch: Long? = null): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return false
        return when (bindRestoredState(trimmed, expectedEpoch)) {
            BindRestoredResult.BOUND -> {
                notifyPrincipalReadyListeners(trimmed)
                true
            }
            BindRestoredResult.ALREADY_MATCHED -> true
            BindRestoredResult.MISMATCH -> {
                reportMismatch(expectedEpoch = expectedEpoch)
                false
            }
            BindRestoredResult.STALE_EPOCH -> false
        }
    }

    fun reset() {
        val nextEpoch = resetState()
        notifyEpochListeners(nextEpoch)
    }

    fun reportMismatch(expectedEpoch: Long? = null): Boolean {
        val nextEpoch = synchronized(lock) {
            if (expectedEpoch != null && currentEpoch != expectedEpoch) {
                return false
            }
            boundPrincipal = null
            currentEpoch += 1L
            currentEpoch
        }
        notifyEpochListeners(nextEpoch)
        sessionMismatchHandler.get()?.invoke(nextEpoch)
        notifyExternalMismatchListeners()
        return true
    }

    fun addEpochListener(listener: (Long) -> Unit): Closeable {
        epochListeners.add(listener)
        return Closeable { epochListeners.remove(listener) }
    }

    fun addPrincipalReadyListener(listener: (String) -> Unit): Closeable {
        principalReadyListeners.add(listener)
        return Closeable { principalReadyListeners.remove(listener) }
    }

    fun addMismatchListener(listener: () -> Unit): Closeable {
        mismatchListeners.add(listener)
        return Closeable { mismatchListeners.remove(listener) }
    }

    private fun notifyEpochListeners(epoch: Long) {
        for (listener in epochListeners) {
            listener(epoch)
        }
    }

    private fun notifyPrincipalReadyListeners(principal: String) {
        for (listener in principalReadyListeners) {
            listener(principal)
        }
    }
}
