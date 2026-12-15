package vn.unicom.thi360.core.realtime

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

const val PRINCIPAL_HEADER_NAME: String = "Thi360-Principal"

class PrincipalMismatchException(
    val staleEpoch: Boolean = false,
) : IOException(if (staleEpoch) "Stale session epoch" else "Principal mismatch")

class PrincipalStore {
    private val lock = Any()
    private var boundPrincipal: String? = null
    private var currentEpoch: Long = 0L
    private val epochListeners = CopyOnWriteArrayList<(Long) -> Unit>()
    private val principalReadyListeners = CopyOnWriteArrayList<(String) -> Unit>()
    private val mismatchListeners = CopyOnWriteArrayList<() -> Unit>()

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

    /**
     * Binds principal discovered from `/me` during cold-start session restoration without
     * bumping [epoch] so concurrent requests of the same restored session are not aborted.
     * Re-checking `/me` with the same principal is a no-op (QC-3); a different value reports mismatch.
     */
    fun bindRestoredIfUnset(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return false
        var mismatch = false
        var becameBound = false
        synchronized(lock) {
            val existing = boundPrincipal
            when {
                existing == null -> {
                    boundPrincipal = trimmed
                    becameBound = true
                }
                existing != trimmed -> {
                    mismatch = true
                }
            }
        }
        if (mismatch) {
            reportMismatch()
            return false
        }
        if (becameBound) {
            notifyPrincipalReadyListeners(trimmed)
        }
        return true
    }

    fun reset() {
        val nextEpoch = synchronized(lock) {
            boundPrincipal = null
            currentEpoch += 1L
            currentEpoch
        }
        notifyEpochListeners(nextEpoch)
    }

    fun reportMismatch() {
        val nextEpoch = synchronized(lock) {
            boundPrincipal = null
            currentEpoch += 1L
            currentEpoch
        }
        notifyEpochListeners(nextEpoch)
        for (listener in mismatchListeners) {
            listener()
        }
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
