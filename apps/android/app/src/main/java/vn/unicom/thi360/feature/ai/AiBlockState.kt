package vn.unicom.thi360.feature.ai

import androidx.compose.runtime.Immutable
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import vn.unicom.thi360.core.network.generated.model.AiBlockStateCreatable
import vn.unicom.thi360.core.network.generated.model.AiBlockStateDto
import vn.unicom.thi360.core.network.generated.model.AiBlockStateFailed
import vn.unicom.thi360.core.network.generated.model.AiBlockStateGenerating
import vn.unicom.thi360.core.network.generated.model.AiBlockStateHidden
import vn.unicom.thi360.core.network.generated.model.AiBlockStateMediaUnsupported
import vn.unicom.thi360.core.network.generated.model.AiBlockStateNoBenefit
import vn.unicom.thi360.core.network.generated.model.AiBlockStateNotEnoughData
import vn.unicom.thi360.core.network.generated.model.AiBlockStateOutdated
import vn.unicom.thi360.core.network.generated.model.AiBlockStatePaused
import vn.unicom.thi360.core.network.generated.model.AiBlockStateReady
import vn.unicom.thi360.core.network.generated.model.AiOutputDto
import vn.unicom.thi360.core.network.generated.model.CommentaryBlockState
import vn.unicom.thi360.core.network.generated.model.CommentaryOutput
import vn.unicom.thi360.core.network.generated.model.CommentaryOutputDto
import vn.unicom.thi360.core.network.generated.model.UnknownAiBlockStateDto

enum class AiFailureReason {
    TIMEOUT,
    PROVIDER_UNAVAILABLE,
    INVALID_RESULT,
    SOURCE_UNAVAILABLE,
}

enum class AiRefreshAction {
    CREATE,
    NONE,
}

@Immutable
data class AiOutput<out T>(
    val id: String,
    val createdAt: OffsetDateTime,
    val content: T,
    val underReview: Boolean,
)

@Immutable
sealed interface AiBlockState<out T> {
    data object Hidden : AiBlockState<Nothing>
    data object Creatable : AiBlockState<Nothing>

    @Immutable
    data class Generating<out T>(
        val previous: AiOutput<T>? = null,
    ) : AiBlockState<T>

    @Immutable
    data class Failed<out T>(
        val failure: AiFailureReason,
        val previous: AiOutput<T>? = null,
        val errorCode: String? = null,
    ) : AiBlockState<T>

    @Immutable
    data class Ready<out T>(
        val output: AiOutput<T>,
    ) : AiBlockState<T>

    @Immutable
    data class Outdated<out T>(
        val previous: AiOutput<T>,
        val refresh: AiRefreshAction,
    ) : AiBlockState<T>

    data object Paused : AiBlockState<Nothing>

    @Immutable
    data class NoBenefit(
        val errorCode: String? = null,
        val showNotice: Boolean = false,
    ) : AiBlockState<Nothing>

    data object MediaUnsupported : AiBlockState<Nothing>

    @Immutable
    data class NotEnoughData(
        val reasons: List<String>,
    ) : AiBlockState<Nothing>

    data object Grading : AiBlockState<Nothing>

    @Immutable
    data class Analyzing(
        val detail: String? = null,
    ) : AiBlockState<Nothing>

    data object Unknown : AiBlockState<Nothing>
}

fun <T> AiBlockState<T>.displayedOutput(): AiOutput<T>? = when (this) {
    is AiBlockState.Ready -> output
    is AiBlockState.Generating -> previous
    is AiBlockState.Failed -> previous
    is AiBlockState.Outdated -> previous
    AiBlockState.Hidden,
    AiBlockState.Creatable,
    AiBlockState.Paused,
    is AiBlockState.NoBenefit,
    AiBlockState.MediaUnsupported,
    is AiBlockState.NotEnoughData,
    AiBlockState.Grading,
    is AiBlockState.Analyzing,
    AiBlockState.Unknown,
    -> null
}

enum class ExplanationOutcome {
    WRONG,
    PARTIAL,
    CORRECT,
    BLANK,
}

enum class ExplanationPartStatus {
    CORRECT,
    WRONG,
    MISSING,
}

@Immutable
data class ExplanationPartItem(
    val label: String,
    val status: ExplanationPartStatus,
    val note: String,
)

@Immutable
data class ExplanationContentData(
    val outcome: ExplanationOutcome,
    val whyCorrect: String? = null,
    val whyChosenWrong: String? = null,
    val basis: String? = null,
    val howToStart: String? = null,
    val howToSolve: String? = null,
    val parts: List<ExplanationPartItem> = emptyList(),
)

private val AI_TIME_ZONE: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
private val AI_TIMESTAMP_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm", Locale.US)

fun formatAiTimestamp(timestamp: OffsetDateTime): String =
    AI_TIMESTAMP_FORMATTER.format(timestamp.toInstant().atZone(AI_TIME_ZONE))

fun <T> AiOutputDto.toAiOutput(parseContent: (Map<String, JsonElement>) -> T): AiOutput<T> = AiOutput(
    id = id.toString(),
    createdAt = createdAt,
    content = parseContent(content),
    underReview = underReview,
)

fun <T> AiBlockStateDto.toAiBlockState(
    parseContent: (Map<String, JsonElement>) -> T,
): AiBlockState<T> = when (this) {
    is AiBlockStateHidden -> AiBlockState.Hidden
    is AiBlockStateCreatable -> AiBlockState.Creatable
    is AiBlockStateGenerating -> AiBlockState.Generating(
        previous = previous?.toAiOutput(parseContent),
    )
    is AiBlockStateFailed -> AiBlockState.Failed(
        failure = failure.toDomain(),
        previous = previous?.toAiOutput(parseContent),
    )
    is AiBlockStateReady -> AiBlockState.Ready(
        output = output.toAiOutput(parseContent),
    )
    is AiBlockStateOutdated -> AiBlockState.Outdated(
        previous = previous.toAiOutput(parseContent),
        refresh = refresh.toDomain(),
    )
    is AiBlockStatePaused -> AiBlockState.Paused
    is AiBlockStateNoBenefit -> AiBlockState.NoBenefit()
    is AiBlockStateMediaUnsupported -> AiBlockState.MediaUnsupported
    is AiBlockStateNotEnoughData -> AiBlockState.NotEnoughData(reasons = reasons)
    is UnknownAiBlockStateDto -> AiBlockState.Unknown
}

fun CommentaryOutputDto.toAiOutput(): AiOutput<CommentaryOutput>? {
    val outputId = id ?: return null
    val timestamp = createdAt ?: return null
    val body = content ?: return null
    return AiOutput(
        id = outputId.toString(),
        createdAt = timestamp,
        content = body,
        underReview = underReview ?: false,
    )
}

fun CommentaryBlockState.toAiBlockState(): AiBlockState<CommentaryOutput> = when (kind) {
    CommentaryBlockState.Kind.HIDDEN, null -> AiBlockState.Hidden
    CommentaryBlockState.Kind.CREATABLE -> AiBlockState.Creatable
    CommentaryBlockState.Kind.GENERATING -> AiBlockState.Generating(previous = previous?.toAiOutput())
    CommentaryBlockState.Kind.FAILED -> AiBlockState.Failed(
        failure = failure?.toDomain() ?: AiFailureReason.PROVIDER_UNAVAILABLE,
        previous = previous?.toAiOutput(),
    )
    CommentaryBlockState.Kind.READY -> output?.toAiOutput()?.let { AiBlockState.Ready(it) } ?: AiBlockState.Hidden
    CommentaryBlockState.Kind.OUTDATED -> {
        val prev = previous?.toAiOutput()
        if (prev != null) {
            AiBlockState.Outdated(
                previous = prev,
                refresh = refresh?.toDomain() ?: AiRefreshAction.NONE,
            )
        } else {
            AiBlockState.Hidden
        }
    }
    CommentaryBlockState.Kind.PAUSED -> AiBlockState.Paused
    CommentaryBlockState.Kind.NO_BENEFIT -> AiBlockState.NoBenefit()
    CommentaryBlockState.Kind.MEDIA_UNSUPPORTED -> AiBlockState.MediaUnsupported
    CommentaryBlockState.Kind.NOT_ENOUGH_DATA -> AiBlockState.NotEnoughData(reasons = reasons.orEmpty())
    CommentaryBlockState.Kind.UNKNOWN_DEFAULT_OPEN_API -> AiBlockState.Unknown
}

fun parseExplanationContent(raw: Map<String, JsonElement>): ExplanationContentData? {
    val outcome = readTrimmedString(raw["outcome"])?.let { name ->
        ExplanationOutcome.entries.firstOrNull { it.name == name }
    } ?: return null

    return ExplanationContentData(
        outcome = outcome,
        whyCorrect = readTrimmedString(raw["whyCorrect"]),
        whyChosenWrong = readTrimmedString(raw["whyChosenWrong"]),
        basis = readTrimmedString(raw["basis"]),
        howToStart = readTrimmedString(raw["howToStart"]),
        howToSolve = readTrimmedString(raw["howToSolve"]),
        parts = parseExplanationParts(raw["parts"]),
    )
}

private fun readTrimmedString(element: JsonElement?): String? {
    val primitive = element as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    return primitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}

private fun parseExplanationParts(element: JsonElement?): List<ExplanationPartItem> {
    val array = element as? JsonArray ?: return emptyList()
    val result = mutableListOf<ExplanationPartItem>()
    for (entry in array) {
        val obj = entry as? JsonObject ?: continue
        val label = readTrimmedString(obj["label"]) ?: continue
        val statusName = readTrimmedString(obj["status"]) ?: continue
        val status = ExplanationPartStatus.entries.firstOrNull { it.name == statusName } ?: continue
        val note = readTrimmedString(obj["note"]) ?: continue
        result.add(ExplanationPartItem(label = label, status = status, note = note))
    }
    return result
}

private fun AiBlockStateFailed.Failure.toDomain(): AiFailureReason = when (this) {
    AiBlockStateFailed.Failure.TIMEOUT -> AiFailureReason.TIMEOUT
    AiBlockStateFailed.Failure.PROVIDER_UNAVAILABLE -> AiFailureReason.PROVIDER_UNAVAILABLE
    AiBlockStateFailed.Failure.INVALID_RESULT -> AiFailureReason.INVALID_RESULT
    AiBlockStateFailed.Failure.SOURCE_UNAVAILABLE -> AiFailureReason.SOURCE_UNAVAILABLE
    AiBlockStateFailed.Failure.UNKNOWN_DEFAULT_OPEN_API -> AiFailureReason.PROVIDER_UNAVAILABLE
}

private fun CommentaryBlockState.Failure.toDomain(): AiFailureReason = when (this) {
    CommentaryBlockState.Failure.TIMEOUT -> AiFailureReason.TIMEOUT
    CommentaryBlockState.Failure.PROVIDER_UNAVAILABLE -> AiFailureReason.PROVIDER_UNAVAILABLE
    CommentaryBlockState.Failure.INVALID_RESULT -> AiFailureReason.INVALID_RESULT
    CommentaryBlockState.Failure.SOURCE_UNAVAILABLE -> AiFailureReason.SOURCE_UNAVAILABLE
    CommentaryBlockState.Failure.UNKNOWN_DEFAULT_OPEN_API -> AiFailureReason.PROVIDER_UNAVAILABLE
}

private fun AiBlockStateOutdated.Refresh.toDomain(): AiRefreshAction = when (this) {
    AiBlockStateOutdated.Refresh.CREATE -> AiRefreshAction.CREATE
    AiBlockStateOutdated.Refresh.NONE -> AiRefreshAction.NONE
    AiBlockStateOutdated.Refresh.UNKNOWN_DEFAULT_OPEN_API -> AiRefreshAction.NONE
}

private fun CommentaryBlockState.Refresh.toDomain(): AiRefreshAction = when (this) {
    CommentaryBlockState.Refresh.CREATE -> AiRefreshAction.CREATE
    CommentaryBlockState.Refresh.NONE -> AiRefreshAction.NONE
    CommentaryBlockState.Refresh.UNKNOWN_DEFAULT_OPEN_API -> AiRefreshAction.NONE
}
