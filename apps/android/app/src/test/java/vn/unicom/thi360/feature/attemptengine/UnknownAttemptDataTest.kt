package vn.unicom.thi360.feature.attemptengine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse

class UnknownAttemptDataTest {

    @Test
    fun unknownAttemptStateDecodesWithoutFailing() {
        val baseFixture = ContractFixtureLoader.readApiFixture("attempts-detail-200-in-progress-shared.json")
        val root = Json.parseToJsonElement(baseFixture).jsonObject
        val mutated = JsonObject(root + ("state" to JsonPrimitive("FUTURE_SUSPENDED"))).toString()

        val decoded = runCatching {
            Serializer.kotlinxSerializationJson.decodeFromString(AttemptStateResponse.serializer(), mutated)
        }
        assertTrue(
            "Expected AttemptStateResponse with unknown state to decode without error, got: ${decoded.exceptionOrNull()}",
            decoded.isSuccess,
        )
    }
}
