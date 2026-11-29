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
 * Plan A6 exception: until PERF-3B certifies `attempts-detail-200-aborted-generation-busy.json`,
 * the busy variants are derived from the certified `aborted` fixtures by changing only `abortReason`
 * (and `attemptId`, so each restart gets its own attempt).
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
        PrepareTestFixtures.loadAttemptState("aborted").copy(
            attemptId = attemptId,
            abortReason = AttemptStateResponse.AbortReason.GENERATION_BUSY,
        )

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
    private val prepareResponse: AttemptPrepareResponse = PrepareTestFixtures.loadPrepare("per-part"),
) : PrepareApi {
    val startKeys = mutableListOf<String>()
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
