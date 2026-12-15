package vn.unicom.thi360.core.network

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.AiBlockStateDto
import vn.unicom.thi360.core.network.generated.model.AnswerValue
import vn.unicom.thi360.core.network.generated.model.AttemptQuestionBody
import vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView
import vn.unicom.thi360.core.network.generated.model.UnknownAiBlockStateDto
import vn.unicom.thi360.core.network.generated.model.UnsupportedAnswerValue
import vn.unicom.thi360.core.network.generated.model.UnsupportedQuestionBody
import vn.unicom.thi360.feature.ai.AiBlockState
import vn.unicom.thi360.feature.ai.toAiBlockState
import vn.unicom.thi360.feature.notifications.NotificationItem

class UnknownVariantTest {

    @Test
    fun notificationListWithUnknownKindDecodesAllItemsWithoutBreaking() {
        val rawJson = """
            {
              "items": [
                {
                  "id": "11111111-1111-1111-1111-111111111111",
                  "kind": "ANNOUNCEMENT",
                  "title": "Thong bao he thong",
                  "body": "Noi dung hop le",
                  "createdAt": "2026-12-15T09:00:00Z",
                  "readAt": null
                },
                {
                  "id": "22222222-2222-2222-2222-222222222222",
                  "kind": "FUTURE_BADGE_UNLOCKED",
                  "badgeName": "Top 1",
                  "createdAt": "2026-12-15T10:00:00Z",
                  "readAt": null
                }
              ],
              "page": 0,
              "size": 20,
              "totalItems": 2,
              "totalPages": 1
            }
        """.trimIndent()

        val decoded = Serializer.kotlinxSerializationJson.decodeFromString(
            PageResponseStudentNotificationView.serializer(),
            rawJson,
        )
        assertEquals(2, decoded.items.size)
        assertTrue(decoded.items[0] is NotificationItem.Announcement)
        val unknown = decoded.items[1]
        assertTrue("Expected NotificationItem.Unknown, got $unknown", unknown is NotificationItem.Unknown)
        assertEquals("FUTURE_BADGE_UNLOCKED", (unknown as NotificationItem.Unknown).rawKind)
    }

    @Test
    fun aiBlockStateAnswerValueAndAttemptQuestionBodyDecodeUnknownDiscriminator() {
        val unknownAi = Serializer.kotlinxSerializationJson.decodeFromString(
            AiBlockStateDto.serializer(),
            """{"kind":"FutureVideoHint","videoUrl":"https://thi360.example.test/v.mp4"}""",
        )
        assertTrue("Expected UnknownAiBlockStateDto, got $unknownAi", unknownAi is UnknownAiBlockStateDto)
        assertEquals("FutureVideoHint", (unknownAi as UnknownAiBlockStateDto).rawKind)
        assertEquals(AiBlockState.Unknown, unknownAi.toAiBlockState<String> { it.toString() })

        val unknownAnswer = Serializer.kotlinxSerializationJson.decodeFromString(
            AnswerValue.serializer(),
            """{"type":"AUDIO_RECORDING","clipId":"c-1"}""",
        )
        assertTrue("Expected UnsupportedAnswerValue, got $unknownAnswer", unknownAnswer is UnsupportedAnswerValue)
        assertEquals("AUDIO_RECORDING", (unknownAnswer as UnsupportedAnswerValue).rawType)

        val unknownBody = Serializer.kotlinxSerializationJson.decodeFromString(
            AttemptQuestionBody.serializer(),
            """{"type":"AUDIO_SPEAKING","promptSeconds":30}""",
        )
        assertTrue("Expected UnsupportedQuestionBody, got $unknownBody", unknownBody is UnsupportedQuestionBody)
        assertEquals("AUDIO_SPEAKING", (unknownBody as UnsupportedQuestionBody).rawType)
    }

    @Test
    fun unknownPolymorphicVariantsRefuseToSerializeBack() {
        val aiErr = runCatching {
            Serializer.kotlinxSerializationJson.encodeToString(
                AiBlockStateDto.serializer(),
                UnknownAiBlockStateDto("FutureVideoHint"),
            )
        }
        assertTrue(aiErr.exceptionOrNull() is SerializationException)

        val answerErr = runCatching {
            Serializer.kotlinxSerializationJson.encodeToString(
                AnswerValue.serializer(),
                UnsupportedAnswerValue("AUDIO_RECORDING"),
            )
        }
        assertTrue(answerErr.exceptionOrNull() is SerializationException)

        val bodyErr = runCatching {
            Serializer.kotlinxSerializationJson.encodeToString(
                AttemptQuestionBody.serializer(),
                UnsupportedQuestionBody("AUDIO_SPEAKING"),
            )
        }
        assertTrue(bodyErr.exceptionOrNull() is SerializationException)
    }
}
