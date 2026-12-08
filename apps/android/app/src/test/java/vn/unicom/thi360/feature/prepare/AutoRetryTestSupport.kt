package vn.unicom.thi360.feature.prepare

import kotlinx.coroutines.CompletableDeferred
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.random.Random
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.generated.model.AttemptPrepareResponse
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.StartAttemptRequest
import vn.unicom.thi360.core.network.generated.model.StartAttemptResponse
import vn.unicom.thi360.core.storage.AccountScopedStoreProvider

/**
 * Busy attempt states come from the certified `attempts-detail-200-aborted-generation-busy.json`
 * (PERF-3B), with only `attemptId` changed so each restart gets its own attempt. The contract has no
 * busy start response, so `busyStart` stays derived from the certified `aborted` start fixture by
 * changing only `abortReason` (plan A6 exception).
 */
internal object AutoRetryFixtures {
    fun attemptId(n: Int): UUID = UUID.fromString("00000000-0000-7000-8000-%012d".format(900 + n))

    fun busyStart(attemptId: UUID): StartAttemptResponse =
        PrepareTestFixtures.loadStart(200, "aborted").copy(
            attemptId = attemptId,
            abortReason = StartAttemptResponse.AbortReason.GENERATION_BUSY,
        )

    fun abortedStart(attemptId: UUID, reason: StartAttemptResponse.AbortReason): StartAttemptResponse =
        PrepareTestFixtures.loadStart(200, "aborted").copy(attemptId = attemptId, abortReason = reason)

    fun startingStart(attemptId: UUID): StartAttemptResponse =
        PrepareTestFixtures.loadStart(202, "starting").copy(attemptId = attemptId)

    fun busyState(attemptId: UUID): AttemptStateResponse =
        PrepareTestFixtures.loadAttemptState("aborted-generation-busy").copy(attemptId = attemptId)

    fun startingState(attemptId: UUID): AttemptStateResponse =
        PrepareTestFixtures.loadAttemptState("starting").copy(attemptId = attemptId)

    fun fixedRandom(value: Double): Random = object : Random() {
        override fun nextBits(bitCount: Int): Int = 0
        override fun nextDouble(): Double = value
    }

    fun tempStore(prefix: String): Pair<File, StartContextStore> {
        val root = Files.createTempDirectory(prefix).toFile()
        return root to StartContextStore(AccountScopedStoreProvider(root) { "acc-auto-retry" })
    }
}

internal class ScriptedPrepareApi(
    var prepareResponse: AttemptPrepareResponse = PrepareTestFixtures.loadPrepare("per-part"),
) : PrepareApi {
    val startKeys = mutableListOf<String>()
    val startRequests = mutableListOf<StartAttemptRequest>()
    val stateCalls = mutableListOf<UUID>()
    private val startResults = ArrayDeque<ApiResult<StartAttemptResponse>>()
    /** When set, the next start call suspends here until the test completes it. */
    var startGate: CompletableDeferred<Unit>? = null
    var stateFor: (UUID) -> ApiResult<AttemptStateResponse> = { id ->
        ApiResult.Success(AutoRetryFixtures.startingState(id))
    }

    fun enqueueStart(vararg results: ApiResult<StartAttemptResponse>) {
        startResults.addAll(results)
    }

    override suspend fun prepare(entitlementId: UUID): ApiResult<AttemptPrepareResponse> =
        ApiResult.Success(prepareResponse)

    override suspend fun start(
        idempotencyKey: String,
        request: StartAttemptRequest,
    ): ApiResult<StartAttemptResponse> {
        startKeys += idempotencyKey
        startRequests += request
        startGate?.let { gate ->
            startGate = null
            gate.await()
        }
        return startResults.removeFirstOrNull() ?: error("Unexpected start call #${startKeys.size}")
    }

    override suspend fun getAttemptState(attemptId: UUID): ApiResult<AttemptStateResponse> {
        stateCalls += attemptId
        return stateFor(attemptId)
    }
}
