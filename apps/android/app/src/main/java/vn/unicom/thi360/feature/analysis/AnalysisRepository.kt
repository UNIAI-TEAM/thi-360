package vn.unicom.thi360.feature.analysis

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.Thi360SessionStack
import vn.unicom.thi360.core.network.generated.api.MyAIOutputsApi
import vn.unicom.thi360.core.network.generated.api.PracticeAnalysisApi
import vn.unicom.thi360.core.network.generated.api.PracticeAnalysisCommentaryApi
import vn.unicom.thi360.core.network.generated.model.CommentaryOutput
import vn.unicom.thi360.core.network.generated.model.CommentaryResponse
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisResponse
import vn.unicom.thi360.core.network.safeApiCall
import vn.unicom.thi360.core.network.safeEmptyApiCall
import vn.unicom.thi360.feature.ai.AiBlockState
import vn.unicom.thi360.feature.ai.AiFailureReason
import vn.unicom.thi360.feature.ai.AiOutput
import vn.unicom.thi360.feature.ai.AiRefreshAction
import vn.unicom.thi360.feature.ai.AiRepository
import vn.unicom.thi360.feature.ai.toAiBlockState

interface AnalysisGateway {
    suspend fun getPracticeAnalysis(
        kind: String?,
        subjectItemId: UUID?,
        range: String?,
    ): ApiResult<PracticeAnalysisResponse>

    suspend fun getCommentary(
        kind: String,
        subjectItemId: UUID?,
        range: String?,
    ): ApiResult<CommentaryResponse>

    suspend fun requestCommentary(
        kind: String,
        subjectItemId: UUID?,
        range: String?,
    ): ApiResult<CommentaryResponse>

    suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit>
}

class OpenApiAnalysisGateway(
    private val analysisApi: PracticeAnalysisApi,
    private val commentaryApi: PracticeAnalysisCommentaryApi,
    private val outputsApi: MyAIOutputsApi,
) : AnalysisGateway {
    override suspend fun getPracticeAnalysis(
        kind: String?,
        subjectItemId: UUID?,
        range: String?,
    ): ApiResult<PracticeAnalysisResponse> =
        safeApiCall { analysisApi.getPracticeAnalysis(kind = kind, subjectItemId = subjectItemId, range = range) }

    override suspend fun getCommentary(
        kind: String,
        subjectItemId: UUID?,
        range: String?,
    ): ApiResult<CommentaryResponse> =
        safeApiCall { commentaryApi.getCommentary(kind = kind, subjectItemId = subjectItemId, range = range) }

    override suspend fun requestCommentary(
        kind: String,
        subjectItemId: UUID?,
        range: String?,
    ): ApiResult<CommentaryResponse> =
        safeApiCall { commentaryApi.requestCommentary(kind = kind, subjectItemId = subjectItemId, range = range) }

    override suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit> =
        safeEmptyApiCall { outputsApi.recordAiOutputView(outputId) }
}

data class CommentaryFetchResult(
    val fingerprint: String?,
    val locale: String?,
    val state: AiBlockState<CommentaryOutput>,
)

class AnalysisRepository(
    private val gateway: AnalysisGateway,
) {
    private val viewedOutputIds = ConcurrentHashMap.newKeySet<String>()

    suspend fun loadAnalysis(
        kind: String?,
        subjectItemId: String?,
        range: AnalysisRange,
    ): ApiResult<AnalysisModel> {
        val subjectUuid = subjectItemId?.let(::parseUuidOrNull)
        return when (val outcome = gateway.getPracticeAnalysis(kind, subjectUuid, range.wireValue)) {
            is ApiResult.Success -> ApiResult.Success(AnalysisMapper.map(outcome.data))
            is ApiResult.HttpFailure -> outcome
            is ApiResult.NetworkFailure -> outcome
        }
    }

    suspend fun loadCommentary(
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange,
    ): ApiResult<CommentaryFetchResult> {
        val subjectUuid = subjectItemId?.let(::parseUuidOrNull)
        return when (val outcome = gateway.getCommentary(kind, subjectUuid, range.wireValue)) {
            is ApiResult.Success -> ApiResult.Success(
                CommentaryFetchResult(
                    fingerprint = outcome.data.fingerprint?.trim()?.takeIf { it.isNotEmpty() },
                    locale = outcome.data.locale?.trim()?.takeIf { it.isNotEmpty() },
                    state = outcome.data.state?.toAiBlockState() ?: AiBlockState.Hidden,
                ),
            )
            is ApiResult.HttpFailure -> outcome
            is ApiResult.NetworkFailure -> outcome
        }
    }

    suspend fun requestCommentary(
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange,
        previousOutput: AiOutput<CommentaryOutput>?,
    ): CommentaryFetchResult {
        val subjectUuid = subjectItemId?.let(::parseUuidOrNull)
        return when (val outcome = gateway.requestCommentary(kind, subjectUuid, range.wireValue)) {
            is ApiResult.Success -> CommentaryFetchResult(
                fingerprint = outcome.data.fingerprint?.trim()?.takeIf { it.isNotEmpty() },
                locale = outcome.data.locale?.trim()?.takeIf { it.isNotEmpty() },
                state = outcome.data.state?.toAiBlockState() ?: AiBlockState.Hidden,
            )
            is ApiResult.HttpFailure -> {
                val code = outcome.error?.code
                val state = if (outcome.statusCode == 403 && code == AiRepository.AI_BENEFIT_NOT_INCLUDED) {
                    if (previousOutput != null) {
                        AiBlockState.Outdated(previous = previousOutput, refresh = AiRefreshAction.NONE)
                    } else {
                        AiBlockState.NoBenefit(errorCode = code, showNotice = true)
                    }
                } else {
                    AiBlockState.Failed(
                        failure = AiFailureReason.PROVIDER_UNAVAILABLE,
                        previous = previousOutput,
                        errorCode = code,
                    )
                }
                CommentaryFetchResult(fingerprint = null, locale = null, state = state)
            }
            is ApiResult.NetworkFailure -> CommentaryFetchResult(
                fingerprint = null,
                locale = null,
                state = AiBlockState.Failed(
                    failure = AiFailureReason.PROVIDER_UNAVAILABLE,
                    previous = previousOutput,
                ),
            )
        }
    }

    suspend fun recordOutputView(outputId: String): Boolean {
        val uuid = parseUuidOrNull(outputId) ?: return false
        val normalized = uuid.toString()
        if (!viewedOutputIds.add(normalized)) return false
        return gateway.recordAiOutputView(uuid) is ApiResult.Success
    }

    private fun parseUuidOrNull(raw: String): UUID? =
        runCatching { UUID.fromString(raw.trim()) }.getOrNull()

    companion object {
        fun fromSessionStack(sessionStack: Thi360SessionStack): AnalysisRepository = AnalysisRepository(
            gateway = OpenApiAnalysisGateway(
                analysisApi = sessionStack.authenticatedService(PracticeAnalysisApi::class.java),
                commentaryApi = sessionStack.authenticatedService(PracticeAnalysisCommentaryApi::class.java),
                outputsApi = sessionStack.authenticatedService(MyAIOutputsApi::class.java),
            ),
        )
    }
}
