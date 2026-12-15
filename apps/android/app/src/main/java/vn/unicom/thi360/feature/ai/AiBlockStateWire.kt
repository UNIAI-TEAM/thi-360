package vn.unicom.thi360.core.network.generated.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable(with = AiBlockStateDtoSerializer::class)
sealed interface AiBlockStateDto

class AiBlockStateCreatable : AiBlockStateDto {
    override fun equals(other: Any?): Boolean = other is AiBlockStateCreatable
    override fun hashCode(): Int = javaClass.hashCode()
    override fun toString(): String = "AiBlockStateCreatable()"
}

class AiBlockStateHidden : AiBlockStateDto {
    override fun equals(other: Any?): Boolean = other is AiBlockStateHidden
    override fun hashCode(): Int = javaClass.hashCode()
    override fun toString(): String = "AiBlockStateHidden()"
}

class AiBlockStateMediaUnsupported : AiBlockStateDto {
    override fun equals(other: Any?): Boolean = other is AiBlockStateMediaUnsupported
    override fun hashCode(): Int = javaClass.hashCode()
    override fun toString(): String = "AiBlockStateMediaUnsupported()"
}

class AiBlockStateNoBenefit : AiBlockStateDto {
    override fun equals(other: Any?): Boolean = other is AiBlockStateNoBenefit
    override fun hashCode(): Int = javaClass.hashCode()
    override fun toString(): String = "AiBlockStateNoBenefit()"
}

class AiBlockStatePaused : AiBlockStateDto {
    override fun equals(other: Any?): Boolean = other is AiBlockStatePaused
    override fun hashCode(): Int = javaClass.hashCode()
    override fun toString(): String = "AiBlockStatePaused()"
}

data class AiBlockStateGenerating(
    val previous: AiOutputDto? = null,
) : AiBlockStateDto

data class AiBlockStateFailed(
    val failure: Failure,
    val previous: AiOutputDto? = null,
) : AiBlockStateDto {
    @Serializable(with = FailureSerializer::class)
    enum class Failure(val value: String) {
        TIMEOUT("TIMEOUT"),
        PROVIDER_UNAVAILABLE("PROVIDER_UNAVAILABLE"),
        INVALID_RESULT("INVALID_RESULT"),
        SOURCE_UNAVAILABLE("SOURCE_UNAVAILABLE"),
        UNKNOWN_DEFAULT_OPEN_API("unknown_default_open_api");

        companion object {
            fun fromWire(raw: String?): Failure =
                entries.firstOrNull { it != UNKNOWN_DEFAULT_OPEN_API && it.value == raw }
                    ?: UNKNOWN_DEFAULT_OPEN_API
        }
    }

    object FailureSerializer : KSerializer<Failure> {
        override val descriptor: SerialDescriptor =
            PrimitiveSerialDescriptor("AiBlockStateFailed.Failure", PrimitiveKind.STRING)

        override fun deserialize(decoder: Decoder): Failure =
            Failure.fromWire(decoder.decodeString())

        override fun serialize(encoder: Encoder, value: Failure) {
            if (value == Failure.UNKNOWN_DEFAULT_OPEN_API) {
                throw SerializationException("Refusing to serialize unknown AiBlockStateFailed.Failure")
            }
            encoder.encodeString(value.value)
        }
    }
}

data class AiBlockStateNotEnoughData(
    val reasons: List<String>,
) : AiBlockStateDto

data class AiBlockStateOutdated(
    val previous: AiOutputDto,
    val refresh: Refresh,
) : AiBlockStateDto {
    @Serializable(with = RefreshSerializer::class)
    enum class Refresh(val value: String) {
        CREATE("CREATE"),
        NONE("NONE"),
        UNKNOWN_DEFAULT_OPEN_API("unknown_default_open_api");

        companion object {
            fun fromWire(raw: String?): Refresh =
                entries.firstOrNull { it != UNKNOWN_DEFAULT_OPEN_API && it.value == raw }
                    ?: UNKNOWN_DEFAULT_OPEN_API
        }
    }

    object RefreshSerializer : KSerializer<Refresh> {
        override val descriptor: SerialDescriptor =
            PrimitiveSerialDescriptor("AiBlockStateOutdated.Refresh", PrimitiveKind.STRING)

        override fun deserialize(decoder: Decoder): Refresh =
            Refresh.fromWire(decoder.decodeString())

        override fun serialize(encoder: Encoder, value: Refresh) {
            if (value == Refresh.UNKNOWN_DEFAULT_OPEN_API) {
                throw SerializationException("Refusing to serialize unknown AiBlockStateOutdated.Refresh")
            }
            encoder.encodeString(value.value)
        }
    }
}

data class AiBlockStateReady(
    val output: AiOutputDto,
) : AiBlockStateDto

data class UnknownAiBlockStateDto(
    val rawKind: String? = null,
) : AiBlockStateDto

object AiBlockStateDtoSerializer : KSerializer<AiBlockStateDto> {
    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("vn.unicom.thi360.core.network.generated.model.AiBlockStateDto")

    override fun deserialize(decoder: Decoder): AiBlockStateDto {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("AiBlockStateDtoSerializer requires JsonDecoder")
        val obj = jsonDecoder.decodeJsonElement().jsonObject
        val kind = (obj["kind"] as? JsonPrimitive)?.contentOrNull
        return when (kind) {
            "Creatable" -> AiBlockStateCreatable()
            "Hidden" -> AiBlockStateHidden()
            "MediaUnsupported" -> AiBlockStateMediaUnsupported()
            "NoBenefit" -> AiBlockStateNoBenefit()
            "Paused" -> AiBlockStatePaused()
            "Generating" -> AiBlockStateGenerating(
                previous = obj.optionalAiOutput(jsonDecoder, "previous"),
            )
            "Failed" -> AiBlockStateFailed(
                failure = AiBlockStateFailed.Failure.fromWire((obj["failure"] as? JsonPrimitive)?.contentOrNull),
                previous = obj.optionalAiOutput(jsonDecoder, "previous"),
            )
            "NotEnoughData" -> AiBlockStateNotEnoughData(
                reasons = obj["reasons"]?.takeUnless { it is JsonNull }?.jsonArray
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .orEmpty(),
            )
            "Outdated" -> {
                val previous = obj.optionalAiOutput(jsonDecoder, "previous")
                    ?: return UnknownAiBlockStateDto(rawKind = kind)
                AiBlockStateOutdated(
                    previous = previous,
                    refresh = AiBlockStateOutdated.Refresh.fromWire((obj["refresh"] as? JsonPrimitive)?.contentOrNull),
                )
            }
            "Ready" -> {
                val output = obj.optionalAiOutput(jsonDecoder, "output")
                    ?: return UnknownAiBlockStateDto(rawKind = kind)
                AiBlockStateReady(output = output)
            }
            else -> UnknownAiBlockStateDto(rawKind = kind)
        }
    }

    override fun serialize(encoder: Encoder, value: AiBlockStateDto) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("AiBlockStateDtoSerializer requires JsonEncoder")
        val jsonObject = when (value) {
            is AiBlockStateCreatable -> buildJsonObject { put("kind", JsonPrimitive("Creatable")) }
            is AiBlockStateHidden -> buildJsonObject { put("kind", JsonPrimitive("Hidden")) }
            is AiBlockStateMediaUnsupported -> buildJsonObject { put("kind", JsonPrimitive("MediaUnsupported")) }
            is AiBlockStateNoBenefit -> buildJsonObject { put("kind", JsonPrimitive("NoBenefit")) }
            is AiBlockStatePaused -> buildJsonObject { put("kind", JsonPrimitive("Paused")) }
            is AiBlockStateGenerating -> buildJsonObject {
                put("kind", JsonPrimitive("Generating"))
                value.previous?.let {
                    put("previous", jsonEncoder.json.encodeToJsonElement(AiOutputDto.serializer(), it))
                }
            }
            is AiBlockStateFailed -> {
                if (value.failure == AiBlockStateFailed.Failure.UNKNOWN_DEFAULT_OPEN_API) {
                    throw SerializationException("Refusing to serialize unknown AiBlockStateFailed.Failure")
                }
                buildJsonObject {
                    put("kind", JsonPrimitive("Failed"))
                    put("failure", JsonPrimitive(value.failure.value))
                    value.previous?.let {
                        put("previous", jsonEncoder.json.encodeToJsonElement(AiOutputDto.serializer(), it))
                    }
                }
            }
            is AiBlockStateNotEnoughData -> buildJsonObject {
                put("kind", JsonPrimitive("NotEnoughData"))
                put("reasons", JsonArray(value.reasons.map(::JsonPrimitive)))
            }
            is AiBlockStateOutdated -> {
                if (value.refresh == AiBlockStateOutdated.Refresh.UNKNOWN_DEFAULT_OPEN_API) {
                    throw SerializationException("Refusing to serialize unknown AiBlockStateOutdated.Refresh")
                }
                buildJsonObject {
                    put("kind", JsonPrimitive("Outdated"))
                    put("previous", jsonEncoder.json.encodeToJsonElement(AiOutputDto.serializer(), value.previous))
                    put("refresh", JsonPrimitive(value.refresh.value))
                }
            }
            is AiBlockStateReady -> buildJsonObject {
                put("kind", JsonPrimitive("Ready"))
                put("output", jsonEncoder.json.encodeToJsonElement(AiOutputDto.serializer(), value.output))
            }
            is UnknownAiBlockStateDto ->
                throw SerializationException("Refusing to serialize unknown AiBlockStateDto (${value.rawKind})")
        }
        jsonEncoder.encodeJsonElement(jsonObject)
    }

    private fun JsonObject.optionalAiOutput(decoder: JsonDecoder, key: String): AiOutputDto? =
        this[key]?.takeUnless { it is JsonNull }?.let {
            decoder.json.decodeFromJsonElement(AiOutputDto.serializer(), it)
        }
}
