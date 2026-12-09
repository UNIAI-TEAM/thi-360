package vn.unicom.thi360.feature.ai

import androidx.compose.runtime.staticCompositionLocalOf
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.Thi360SessionStack
import vn.unicom.thi360.core.network.generated.api.AttemptAIExplanationsApi
import vn.unicom.thi360.core.network.generated.api.MyAIOutputsApi
import vn.unicom.thi360.core.network.generated.model.AiBlockStateDto
import vn.unicom.thi360.core.network.generated.model.AttemptExplanationsResponse
import vn.unicom.thi360.core.network.safeApiCall
import vn.unicom.thi360.core.network.safeEmptyApiCall

interface AiGateway {
    suspend fun listAttemptExplanations(attemptId: UUID): ApiResult<AttemptExplanationsResponse>
    suspend fun requestAttemptItemExplanation(attemptId: UUID, itemId: UUID): ApiResult<AiBlockStateDto>
    suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit>
}

class OpenApiAiGateway(
    private val explanationsApi: AttemptAIExplanationsApi,
    private val outputsApi: MyAIOutputsApi,
) : AiGateway {
    override suspend fun listAttemptExplanations(attemptId: UUID): ApiResult<AttemptExplanationsResponse> =
        safeApiCall { explanationsApi.listAttemptAiExplanations(attemptId) }

    override suspend fun requestAttemptItemExplanation(
        attemptId: UUID,
        itemId: UUID,
    ): ApiResult<AiBlockStateDto> =
        safeApiCall { explanationsApi.requestAttemptItemAiExplanation(attemptId, itemId) }

    override suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit> =
        safeEmptyApiCall { outputsApi.recordAiOutputView(outputId) }
}

data class AttemptExplanationsResult(
    val attemptId: String,
    val locale: String,
    val statesByItemId: Map<String, AiBlockState<ExplanationContentData?>>,
)

class AiRepository(
    private val gateway: AiGateway,
) {
    private val viewedOutputIds = ConcurrentHashMap.newKeySet<String>()

    suspend fun loadAttemptExplanations(attemptId: String): ApiResult<AttemptExplanationsResult> {
        val uuid = parseUuidOrNull(attemptId)
            ?: return ApiResult.HttpFailure(statusCode = 404, error = null)
        return when (val outcome = gateway.listAttemptExplanations(uuid)) {
            is ApiResult.Success -> {
                val mapped = LinkedHashMap<String, AiBlockState<ExplanationContentData?>>(outcome.data.items.size)
                for (entry in outcome.data.items) {
                    mapped[entry.itemId.toString()] = entry.state
                        .toAiBlockState(::parseExplanationContent)
                        .withoutPreviousForExplanation()
                }
                ApiResult.Success(
                    AttemptExplanationsResult(
                        attemptId = outcome.data.attemptId.toString(),
                        locale = outcome.data.locale,
                        statesByItemId = mapped,
                    ),
                )
            }
            is ApiResult.HttpFailure -> outcome
            is ApiResult.NetworkFailure -> outcome
        }
    }

    suspend fun requestAttemptItemExplanation(
        attemptId: String,
        itemId: String,
    ): AiBlockState<ExplanationContentData?> {
        val attemptUuid = parseUuidOrNull(attemptId)
            ?: return AiBlockState.Failed(failure = AiFailureReason.PROVIDER_UNAVAILABLE)
        val itemUuid = parseUuidOrNull(itemId)
            ?: return AiBlockState.Failed(failure = AiFailureReason.PROVIDER_UNAVAILABLE)

        return when (val outcome = gateway.requestAttemptItemExplanation(attemptUuid, itemUuid)) {
            is ApiResult.Success -> outcome.data
                .toAiBlockState(::parseExplanationContent)
                .withoutPreviousForExplanation()
            is ApiResult.HttpFailure -> {
                val code = outcome.error?.code
                when {
                    outcome.statusCode == 403 && code == AI_BENEFIT_NOT_INCLUDED ->
                        AiBlockState.NoBenefit(errorCode = code, showNotice = true)
                    outcome.statusCode == 409 && code == AI_MEDIA_NOT_SUPPORTED ->
                        AiBlockState.MediaUnsupported
                    else -> AiBlockState.Failed(
                        failure = AiFailureReason.PROVIDER_UNAVAILABLE,
                        previous = null,
                        errorCode = code,
                    )
                }
            }
            is ApiResult.NetworkFailure -> AiBlockState.Failed(
                failure = AiFailureReason.PROVIDER_UNAVAILABLE,
                previous = null,
            )
        }
    }

    suspend fun recordOutputView(outputId: String): Boolean {
        val uuid = parseUuidOrNull(outputId) ?: return false
        val normalized = uuid.toString()
        if (!viewedOutputIds.add(normalized)) return false
        return gateway.recordAiOutputView(uuid) is ApiResult.Success
    }

    private fun AiBlockState<ExplanationContentData?>.withoutPreviousForExplanation():
        AiBlockState<ExplanationContentData?> = when (this) {
        is AiBlockState.Generating -> if (previous == null) this else AiBlockState.Generating(previous = null)
        is AiBlockState.Failed -> if (previous == null) this else copy(previous = null)
        is AiBlockState.Outdated -> if (refresh == AiRefreshAction.CREATE) AiBlockState.Creatable else AiBlockState.Hidden
        else -> this
    }

    private fun parseUuidOrNull(raw: String): UUID? =
        runCatching { UUID.fromString(raw.trim()) }.getOrNull()

    companion object {
        const val AI_BENEFIT_NOT_INCLUDED: String = "AI_BENEFIT_NOT_INCLUDED"
        const val AI_MEDIA_NOT_SUPPORTED: String = "AI_MEDIA_NOT_SUPPORTED"

        fun fromSessionStack(sessionStack: Thi360SessionStack): AiRepository = AiRepository(
            gateway = OpenApiAiGateway(
                explanationsApi = sessionStack.authenticatedService(AttemptAIExplanationsApi::class.java),
                outputsApi = sessionStack.authenticatedService(MyAIOutputsApi::class.java),
            ),
        )
    }
}

val LocalAiRepositoryOverride = staticCompositionLocalOf<AiRepository?> { null }
