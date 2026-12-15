package vn.unicom.thi360.core.realtime

import java.io.Closeable

enum class RealtimeSessionStatus {
    ACTIVE,
    LOCKED,
    SIGNED_OUT,
}

data class RealtimeSessionSnapshot(
    val status: RealtimeSessionStatus,
    val generation: Long,
    val isOffline: Boolean = false,
)

interface SessionLifecycleSource {
    val current: RealtimeSessionSnapshot
    fun addListener(listener: (RealtimeSessionSnapshot) -> Unit): Closeable
}

sealed interface PrincipalResolution {
    data class Resolved(val principal: String) : PrincipalResolution
    data object Unsupported : PrincipalResolution
    data object TransientFailure : PrincipalResolution
}

enum class RealtimeTopic(val wireName: String) {
    ATTEMPT("attempt"),
    PRACTICE_COMMENTARY("practice.commentary"),
    LEARNER_BELL("learner.bell"),
    SUPPORT_THREAD("support.thread"),
    SUPPORT_UPLOAD("support.upload"),
    ORDER_STATUS("order.status");

    companion object {
        fun fromWire(value: String): RealtimeTopic? = entries.firstOrNull { it.wireName == value }
    }
}

enum class UnhealthyReason {
    ERROR,
    EOF,
    CLOSED,
    SILENT,
    READY_TIMEOUT,
    EVICTED,
    FORBIDDEN,
}

sealed interface Health {
    data object Idle : Health
    data object Connecting : Health
    data class Healthy(val lastFrameAtMillis: Long) : Health
    data class Unhealthy(val reason: UnhealthyReason) : Health
}

enum class SyncReason {
    SIGNAL,
    READY,
    RESYNC,
    FOREGROUND,
    PUSH,
}

data class SseFrame(
    val event: String,
    val key: String?,
)

const val SAFETY_NET_INTERVAL_MILLIS: Long = 60_000L

fun effectiveIntervalMillis(base: Long, health: Health): Long =
    if (health is Health.Healthy) maxOf(base, SAFETY_NET_INTERVAL_MILLIS) else base
