package vn.unicom.thi360.feature.notifications

import androidx.compose.runtime.Immutable
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import vn.unicom.thi360.core.network.generated.model.AnnouncementNotificationLink

@Immutable
@Serializable(with = NotificationItemSerializer::class)
sealed interface NotificationItem {
    val id: UUID
    val createdAt: OffsetDateTime
    val readAt: OffsetDateTime?

    fun withReadAt(readAt: OffsetDateTime?): NotificationItem

    enum class SystemKind(val wireValue: String) {
        ESSAY_GRADED("ESSAY_GRADED"),
        ESSAY_REGRADED("ESSAY_REGRADED"),
        APPEAL_APPROVED("APPEAL_APPROVED"),
        APPEAL_REJECTED("APPEAL_REJECTED");

        companion object {
            fun fromWireValue(raw: String): SystemKind? =
                entries.firstOrNull { it.wireValue == raw }
        }
    }

    @Immutable
    data class System(
        override val id: UUID,
        val kind: SystemKind,
        val attemptId: UUID,
        val payload: Map<String, JsonElement> = emptyMap(),
        override val createdAt: OffsetDateTime,
        override val readAt: OffsetDateTime? = null,
    ) : NotificationItem {
        override fun withReadAt(readAt: OffsetDateTime?): System = copy(readAt = readAt)
    }

    @Immutable
    data class Announcement(
        override val id: UUID,
        val title: String,
        val body: String,
        val link: AnnouncementNotificationLink? = null,
        override val createdAt: OffsetDateTime,
        override val readAt: OffsetDateTime? = null,
    ) : NotificationItem {
        override fun withReadAt(readAt: OffsetDateTime?): Announcement = copy(readAt = readAt)
    }

    @Immutable
    data class Unknown(
        override val id: UUID,
        override val createdAt: OffsetDateTime,
        override val readAt: OffsetDateTime? = null,
        val rawKind: String? = null,
    ) : NotificationItem {
        override fun withReadAt(readAt: OffsetDateTime?): Unknown = copy(readAt = readAt)
    }
}

object NotificationItemSerializer : KSerializer<NotificationItem> {
    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("vn.unicom.thi360.feature.notifications.NotificationItem")

    override fun deserialize(decoder: Decoder): NotificationItem {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("NotificationItemSerializer requires JsonDecoder")
        val obj = jsonDecoder.decodeJsonElement().jsonObject
        val kind = obj.optionalString("kind")
        val id = UUID.fromString(obj.requiredString("id"))
        val createdAt = OffsetDateTime.parse(obj.requiredString("createdAt"))
        val readAt = obj.optionalString("readAt")?.let(OffsetDateTime::parse)

        return if (kind == KIND_ANNOUNCEMENT) {
            val title = obj.requiredString("title")
            val body = obj.requiredString("body")
            val link = obj["link"]
                ?.takeUnless { it is JsonNull }
                ?.let { jsonDecoder.json.decodeFromJsonElement(AnnouncementNotificationLink.serializer(), it) }
            NotificationItem.Announcement(
                id = id,
                title = title,
                body = body,
                link = link,
                createdAt = createdAt,
                readAt = readAt,
            )
        } else {
            val systemKind = kind?.let(NotificationItem.SystemKind::fromWireValue)
                ?: return NotificationItem.Unknown(
                    id = id,
                    createdAt = createdAt,
                    readAt = readAt,
                    rawKind = kind,
                )
            val attemptId = UUID.fromString(obj.requiredString("attemptId"))
            val payload = obj["payload"]
                ?.takeUnless { it is JsonNull }
                ?.jsonObject
                ?.toMap()
                .orEmpty()
            NotificationItem.System(
                id = id,
                kind = systemKind,
                attemptId = attemptId,
                payload = payload,
                createdAt = createdAt,
                readAt = readAt,
            )
        }
    }

    override fun serialize(encoder: Encoder, value: NotificationItem) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("NotificationItemSerializer requires JsonEncoder")
        val jsonObject = when (value) {
            is NotificationItem.System -> buildJsonObject {
                put("id", JsonPrimitive(value.id.toString()))
                put("kind", JsonPrimitive(value.kind.wireValue))
                put("attemptId", JsonPrimitive(value.attemptId.toString()))
                put("payload", JsonObject(value.payload))
                put("createdAt", JsonPrimitive(value.createdAt.toString()))
                value.readAt?.let { put("readAt", JsonPrimitive(it.toString())) }
            }

            is NotificationItem.Announcement -> buildJsonObject {
                put("id", JsonPrimitive(value.id.toString()))
                put("kind", JsonPrimitive(KIND_ANNOUNCEMENT))
                put("title", JsonPrimitive(value.title))
                put("body", JsonPrimitive(value.body))
                value.link?.let {
                    put("link", jsonEncoder.json.encodeToJsonElement(AnnouncementNotificationLink.serializer(), it))
                }
                put("createdAt", JsonPrimitive(value.createdAt.toString()))
                value.readAt?.let { put("readAt", JsonPrimitive(it.toString())) }
            }

            is NotificationItem.Unknown ->
                throw SerializationException("Refusing to serialize unknown NotificationItem (${value.rawKind})")
        }
        jsonEncoder.encodeJsonElement(jsonObject)
    }

    private fun JsonObject.requiredString(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull
            ?: throw SerializationException("Missing required string field '$key' in StudentNotificationView")

    private fun JsonObject.optionalString(key: String): String? =
        this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.contentOrNull

    private const val KIND_ANNOUNCEMENT = "ANNOUNCEMENT"
}
