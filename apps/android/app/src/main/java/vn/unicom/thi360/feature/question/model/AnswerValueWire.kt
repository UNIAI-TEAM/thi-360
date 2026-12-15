package vn.unicom.thi360.core.network.generated.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable(with = AnswerValueSerializer::class)
sealed interface AnswerValue

data class SingleChoiceAnswer(
    val optionId: String? = null,
) : AnswerValue

data class MultipleChoiceAnswer(
    val optionIds: List<String>? = null,
) : AnswerValue

data class ShortAnswerValue(
    val text: String? = null,
) : AnswerValue

data class ClozeAnswer(
    val blanks: Map<String, String>? = null,
) : AnswerValue

data class TrueFalseAnswer(
    val statements: Map<String, Boolean>? = null,
) : AnswerValue

data class MatchingAnswer(
    val pairs: Map<String, String>? = null,
) : AnswerValue

data class EssayAnswer(
    val html: String? = null,
    val wordCount: Int? = null,
) : AnswerValue

data class UnsupportedAnswerValue(
    val rawType: String? = null,
) : AnswerValue

object AnswerValueSerializer : KSerializer<AnswerValue> {
    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("vn.unicom.thi360.core.network.generated.model.AnswerValue")

    override fun deserialize(decoder: Decoder): AnswerValue {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("AnswerValueSerializer requires JsonDecoder")
        val obj = jsonDecoder.decodeJsonElement().jsonObject
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull
        return when (type) {
            "SINGLE_CHOICE" -> SingleChoiceAnswer(
                optionId = obj.optionalString("optionId"),
            )
            "MULTIPLE_CHOICE" -> MultipleChoiceAnswer(
                optionIds = obj["optionIds"]?.takeUnless { it is JsonNull }?.jsonArray
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            )
            "SHORT_ANSWER" -> ShortAnswerValue(
                text = obj.optionalString("text"),
            )
            "CLOZE" -> ClozeAnswer(
                blanks = obj.optionalStringMap("blanks"),
            )
            "TRUE_FALSE" -> TrueFalseAnswer(
                statements = obj["statements"]?.takeUnless { it is JsonNull }?.jsonObject?.let { mapObj ->
                    LinkedHashMap<String, Boolean>(mapObj.size).apply {
                        for ((k, v) in mapObj) {
                            (v as? JsonPrimitive)?.booleanOrNull?.let { put(k, it) }
                        }
                    }
                },
            )
            "MATCHING" -> MatchingAnswer(
                pairs = obj.optionalStringMap("pairs"),
            )
            "ESSAY" -> EssayAnswer(
                html = obj.optionalString("html"),
                wordCount = obj["wordCount"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.intOrNull,
            )
            else -> UnsupportedAnswerValue(rawType = type)
        }
    }

    override fun serialize(encoder: Encoder, value: AnswerValue) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("AnswerValueSerializer requires JsonEncoder")
        val jsonObject = when (value) {
            is SingleChoiceAnswer -> buildJsonObject {
                put("type", JsonPrimitive("SINGLE_CHOICE"))
                value.optionId?.let { put("optionId", JsonPrimitive(it)) }
            }
            is MultipleChoiceAnswer -> buildJsonObject {
                put("type", JsonPrimitive("MULTIPLE_CHOICE"))
                value.optionIds?.let { list ->
                    put("optionIds", JsonArray(list.map(::JsonPrimitive)))
                }
            }
            is ShortAnswerValue -> buildJsonObject {
                put("type", JsonPrimitive("SHORT_ANSWER"))
                value.text?.let { put("text", JsonPrimitive(it)) }
            }
            is ClozeAnswer -> buildJsonObject {
                put("type", JsonPrimitive("CLOZE"))
                value.blanks?.let { map ->
                    put("blanks", buildJsonObject { map.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
                }
            }
            is TrueFalseAnswer -> buildJsonObject {
                put("type", JsonPrimitive("TRUE_FALSE"))
                value.statements?.let { map ->
                    put("statements", buildJsonObject { map.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
                }
            }
            is MatchingAnswer -> buildJsonObject {
                put("type", JsonPrimitive("MATCHING"))
                value.pairs?.let { map ->
                    put("pairs", buildJsonObject { map.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
                }
            }
            is EssayAnswer -> buildJsonObject {
                put("type", JsonPrimitive("ESSAY"))
                value.html?.let { put("html", JsonPrimitive(it)) }
                value.wordCount?.let { put("wordCount", JsonPrimitive(it)) }
            }
            is UnsupportedAnswerValue ->
                throw SerializationException("Refusing to serialize unsupported AnswerValue (${value.rawType})")
        }
        jsonEncoder.encodeJsonElement(jsonObject)
    }

    private fun JsonObject.optionalString(key: String): String? =
        this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.contentOrNull

    private fun JsonObject.optionalStringMap(key: String): Map<String, String>? =
        this[key]?.takeUnless { it is JsonNull }?.jsonObject?.let { mapObj ->
            LinkedHashMap<String, String>(mapObj.size).apply {
                for ((k, v) in mapObj) {
                    (v as? JsonPrimitive)?.contentOrNull?.let { put(k, it) }
                }
            }
        }
}
