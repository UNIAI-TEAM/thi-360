package vn.unicom.thi360.core.network.generated.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable(with = AttemptQuestionBodySerializer::class)
sealed interface AttemptQuestionBody

data class SingleChoice(
    val options: List<OptionView>? = null,
) : AttemptQuestionBody

data class MultipleChoice(
    val options: List<OptionView>? = null,
    val scoringRule: String? = null,
) : AttemptQuestionBody

data class ShortAnswer(
    val answerFormat: String? = null,
    val inputHint: String? = null,
) : AttemptQuestionBody

data class Cloze(
    val blanks: List<ClozeBlankView>? = null,
    val passage: String? = null,
) : AttemptQuestionBody

data class TrueFalse(
    val statements: List<StatementView>? = null,
) : AttemptQuestionBody

data class Matching(
    val left: List<SideView>? = null,
    val reuseRight: Boolean? = null,
    val right: List<SideView>? = null,
) : AttemptQuestionBody

data class Essay(
    val wordLimit: Int? = null,
) : AttemptQuestionBody

data class QuestionSet(
    val passage: String? = null,
) : AttemptQuestionBody

data class UnsupportedQuestionBody(
    val rawType: String? = null,
) : AttemptQuestionBody

object AttemptQuestionBodySerializer : KSerializer<AttemptQuestionBody> {
    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("vn.unicom.thi360.core.network.generated.model.AttemptQuestionBody")

    override fun deserialize(decoder: Decoder): AttemptQuestionBody {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("AttemptQuestionBodySerializer requires JsonDecoder")
        val obj = jsonDecoder.decodeJsonElement().jsonObject
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull
        return when (type) {
            "SINGLE_CHOICE" -> SingleChoice(
                options = obj.optionalList(jsonDecoder, "options", OptionView.serializer()),
            )
            "MULTIPLE_CHOICE" -> MultipleChoice(
                options = obj.optionalList(jsonDecoder, "options", OptionView.serializer()),
                scoringRule = obj.optionalString("scoringRule"),
            )
            "SHORT_ANSWER" -> ShortAnswer(
                answerFormat = obj.optionalString("answerFormat"),
                inputHint = obj.optionalString("inputHint"),
            )
            "CLOZE" -> Cloze(
                blanks = obj.optionalList(jsonDecoder, "blanks", ClozeBlankView.serializer()),
                passage = obj.optionalString("passage"),
            )
            "TRUE_FALSE" -> TrueFalse(
                statements = obj.optionalList(jsonDecoder, "statements", StatementView.serializer()),
            )
            "MATCHING" -> Matching(
                left = obj.optionalList(jsonDecoder, "left", SideView.serializer()),
                reuseRight = obj["reuseRight"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.booleanOrNull,
                right = obj.optionalList(jsonDecoder, "right", SideView.serializer()),
            )
            "ESSAY" -> Essay(
                wordLimit = obj["wordLimit"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.intOrNull,
            )
            "QUESTION_SET" -> QuestionSet(
                passage = obj.optionalString("passage"),
            )
            else -> UnsupportedQuestionBody(rawType = type)
        }
    }

    override fun serialize(encoder: Encoder, value: AttemptQuestionBody) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("AttemptQuestionBodySerializer requires JsonEncoder")
        val jsonObject = when (value) {
            is SingleChoice -> buildJsonObject {
                put("type", JsonPrimitive("SINGLE_CHOICE"))
                value.options?.let {
                    put("options", jsonEncoder.json.encodeToJsonElement(ListSerializer(OptionView.serializer()), it))
                }
            }
            is MultipleChoice -> buildJsonObject {
                put("type", JsonPrimitive("MULTIPLE_CHOICE"))
                value.options?.let {
                    put("options", jsonEncoder.json.encodeToJsonElement(ListSerializer(OptionView.serializer()), it))
                }
                value.scoringRule?.let { put("scoringRule", JsonPrimitive(it)) }
            }
            is ShortAnswer -> buildJsonObject {
                put("type", JsonPrimitive("SHORT_ANSWER"))
                value.answerFormat?.let { put("answerFormat", JsonPrimitive(it)) }
                value.inputHint?.let { put("inputHint", JsonPrimitive(it)) }
            }
            is Cloze -> buildJsonObject {
                put("type", JsonPrimitive("CLOZE"))
                value.blanks?.let {
                    put("blanks", jsonEncoder.json.encodeToJsonElement(ListSerializer(ClozeBlankView.serializer()), it))
                }
                value.passage?.let { put("passage", JsonPrimitive(it)) }
            }
            is TrueFalse -> buildJsonObject {
                put("type", JsonPrimitive("TRUE_FALSE"))
                value.statements?.let {
                    put("statements", jsonEncoder.json.encodeToJsonElement(ListSerializer(StatementView.serializer()), it))
                }
            }
            is Matching -> buildJsonObject {
                put("type", JsonPrimitive("MATCHING"))
                value.left?.let {
                    put("left", jsonEncoder.json.encodeToJsonElement(ListSerializer(SideView.serializer()), it))
                }
                value.reuseRight?.let { put("reuseRight", JsonPrimitive(it)) }
                value.right?.let {
                    put("right", jsonEncoder.json.encodeToJsonElement(ListSerializer(SideView.serializer()), it))
                }
            }
            is Essay -> buildJsonObject {
                put("type", JsonPrimitive("ESSAY"))
                value.wordLimit?.let { put("wordLimit", JsonPrimitive(it)) }
            }
            is QuestionSet -> buildJsonObject {
                put("type", JsonPrimitive("QUESTION_SET"))
                value.passage?.let { put("passage", JsonPrimitive(it)) }
            }
            is UnsupportedQuestionBody ->
                throw SerializationException("Refusing to serialize unsupported AttemptQuestionBody (${value.rawType})")
        }
        jsonEncoder.encodeJsonElement(jsonObject)
    }

    private fun JsonObject.optionalString(key: String): String? =
        this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.contentOrNull

    private fun <T> JsonObject.optionalList(
        decoder: JsonDecoder,
        key: String,
        itemSerializer: KSerializer<T>,
    ): List<T>? = this[key]?.takeUnless { it is JsonNull }?.let {
        decoder.json.decodeFromJsonElement(ListSerializer(itemSerializer), it)
    }
}
