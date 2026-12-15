package vn.unicom.thi360.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.AiBlockStateDto
import vn.unicom.thi360.core.network.generated.model.AnswerValue
import vn.unicom.thi360.core.network.generated.model.AttemptQuestionBody
import vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView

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

        val decoded = runCatching {
            Serializer.kotlinxSerializationJson.decodeFromString(
                PageResponseStudentNotificationView.serializer(),
                rawJson,
            )
        }
        assertTrue(
            "Expected notification list with unknown kind to decode without error, got: ${decoded.exceptionOrNull()}",
            decoded.isSuccess,
        )
        assertEquals(2, decoded.getOrThrow().items.size)
    }

    @Test
    fun aiBlockStateAnswerValueAndAttemptQuestionBodyDecodeUnknownDiscriminator() {
        val unknownAi = runCatching {
            Serializer.kotlinxSerializationJson.decodeFromString(
                AiBlockStateDto.serializer(),
                """{"kind":"FutureVideoHint","videoUrl":"https://thi360.example.test/v.mp4"}""",
            )
        }
        assertTrue(
            "Expected AiBlockStateDto with unknown kind to decode, got: ${unknownAi.exceptionOrNull()}",
            unknownAi.isSuccess,
        )

        val unknownAnswer = runCatching {
            Serializer.kotlinxSerializationJson.decodeFromString(
                AnswerValue.serializer(),
                """{"type":"AUDIO_RECORDING","clipId":"c-1"}""",
            )
        }
        assertTrue(
            "Expected AnswerValue with unknown type to decode, got: ${unknownAnswer.exceptionOrNull()}",
            unknownAnswer.isSuccess,
        )

        val unknownBody = runCatching {
            Serializer.kotlinxSerializationJson.decodeFromString(
                AttemptQuestionBody.serializer(),
                """{"type":"AUDIO_SPEAKING","promptSeconds":30}""",
            )
        }
        assertTrue(
            "Expected AttemptQuestionBody with unknown type to decode, got: ${unknownBody.exceptionOrNull()}",
            unknownBody.isSuccess,
        )
    }
}
