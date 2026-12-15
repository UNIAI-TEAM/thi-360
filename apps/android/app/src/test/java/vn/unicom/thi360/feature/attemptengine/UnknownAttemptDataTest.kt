package vn.unicom.thi360.feature.attemptengine

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.SingleChoiceAnswer
import vn.unicom.thi360.core.storage.AccountScopedStore

@OptIn(ExperimentalCoroutinesApi::class)
class UnknownAttemptDataTest {

    private lateinit var storeRoot: File

    @Before
    fun setUp() {
        storeRoot = createTempStoreRoot("thi360-unknown-attempt-")
    }

    @After
    fun tearDown() {
        storeRoot.deleteRecursively()
    }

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
        assertEquals(AttemptStateResponse.State.UNKNOWN_DEFAULT_OPEN_API, decoded.getOrThrow().state)
    }

    @Test
    fun unknownAttemptStatePreservesDraftAndSendsNoWrites() = runTest {
        val server = FakeAttemptServer()
        val attempt = server.loadStateFixture("in-progress-shared") {
            it.withFutureDeadlines().copy(state = AttemptStateResponse.State.UNKNOWN_DEFAULT_OPEN_API)
        }
        val firstItemId = PartSelection.leafItems(attempt.firstOpenPart()).first().itemId!!

        val store = AccountScopedStore(storeRoot, "account-A")
        val draftStore = DraftStore(store)
        val savedDraft = DraftRecord(seq = 5L, answer = SingleChoiceAnswer("opt-1"), flagged = true)
        draftStore.writeDraft(attempt.attemptId, firstItemId, savedDraft)

        val (engine, _) = newEngineHarness(server = server, storeRoot = storeRoot)
        runCurrent()

        try {
            assertNotNull(
                "Local draft must be preserved when attempt state is unknown",
                draftStore.readDraft(attempt.attemptId, firstItemId),
            )
            assertNull(
                "Engine must not auto-close/submit when attempt state is unknown",
                engine.state.value.closed,
            )
            assertEquals(
                EditSessionState.ReadOnly(ReadOnlyReason.UnsupportedAttemptState),
                engine.state.value.session,
            )
            assertEquals(0, server.callCount(AttemptOperation.CLAIM_SESSION))
            assertEquals(0, server.callCount(AttemptOperation.HEARTBEAT))
            assertEquals(0, server.callCount(AttemptOperation.SAVE_ANSWERS))
            assertEquals(0, server.callCount(AttemptOperation.FINISH_PART))
            assertEquals(0, server.callCount(AttemptOperation.SUBMIT))
        } finally {
            engine.close()
        }
    }
}
