package vn.unicom.thi360.feature.prepare.waiting

import kotlin.math.roundToLong
import kotlin.random.Random
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse

val GENERATION_BUSY_ABORT_REASON: String = AttemptStateResponse.AbortReason.GENERATION_BUSY.value

/**
 * Counts the automatic restarts issued since the student last tapped start or retry. It belongs to
 * the chain, not to an attempt: every restart produces a new attempt id and the count must follow.
 * [waitedMs] is how long the student has already waited in this chain, so the waiting screen of the
 * next attempt keeps the body it was showing (polling or busy).
 */
data class AutoRetryChain(val used: Int = 0, val waitedMs: Long = 0L) {
    init {
        require(used >= 0) { "Auto retry count must not be negative" }
        require(waitedMs >= 0L) { "Waited time must not be negative" }
    }
}

/** Hand-off to the next attempt's route. [chain] is null once the chain has stopped. */
data class AttemptRestart(val attemptId: String, val chain: AutoRetryChain?)

sealed interface AutoRetryDecision {
    data class Retry(val delayMs: Long, val chain: AutoRetryChain) : AutoRetryDecision
    data object GiveUp : AutoRetryDecision
    data object NotEligible : AutoRetryDecision
}

data class AutoRetryPolicy(
    val maxAttempts: Int = 3,
    val delaysMs: List<Long> = listOf(2_000L, 4_000L, 8_000L),
    val jitter: Double = 0.2,
) {
    init {
        require(delaysMs.size == maxAttempts) { "One delay per automatic attempt" }
        require(jitter in 0.0..1.0) { "Jitter is a fraction of the delay" }
    }

    fun next(chain: AutoRetryChain, abortReason: String?, random: Random): AutoRetryDecision {
        if (abortReason != GENERATION_BUSY_ABORT_REASON) return AutoRetryDecision.NotEligible
        if (chain.used >= maxAttempts) return AutoRetryDecision.GiveUp
        val base = delaysMs[chain.used]
        val factor = 1.0 + jitter * (2.0 * random.nextDouble() - 1.0)
        return AutoRetryDecision.Retry(
            delayMs = (base * factor).roundToLong(),
            chain = chain.copy(used = chain.used + 1),
        )
    }
}
