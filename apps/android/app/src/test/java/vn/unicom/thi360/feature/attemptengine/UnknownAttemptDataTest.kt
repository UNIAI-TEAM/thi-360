package vn.unicom.thi360.feature.attemptengine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.AttemptItemView
import vn.unicom.thi360.core.network.generated.model.AttemptPartStateView
import vn.unicom.thi360.core.network.generated.model.AttemptReviewItem
import vn.unicom.thi360.core.network.generated.model.AttemptReviewOption
import vn.unicom.thi360.core.network.generated.model.AttemptReviewQuestionBody
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.FinalAnswerResult
import vn.unicom.thi360.core.network.generated.model.HeartbeatResponse
import vn.unicom.thi360.core.network.generated.model.OptionView
import vn.unicom.thi360.core.network.generated.model.SaveAnswersRequest
import vn.unicom.thi360.core.network.generated.model.SaveAnswersResponse
import vn.unicom.thi360.core.network.generated.model.SingleChoice
import vn.unicom.thi360.core.network.generated.model.SingleChoiceAnswer
import vn.unicom.thi360.core.network.generated.model.UnsupportedAnswerValue
import vn.unicom.thi360.core.network.generated.model.UnsupportedQuestionBody
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.player.PlayerLocalUi
import vn.unicom.thi360.feature.player.PlayerScreen
import vn.unicom.thi360.feature.player.PlayerTestTags
import vn.unicom.thi360.feature.question.mapper.QuestionItemMapper
import vn.unicom.thi360.feature.question.model.QuestionItem
import vn.unicom.thi360.feature.question.model.QuestionMode
import vn.unicom.thi360.feature.question.ui.QuestionView

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class UnknownAttemptDataTest {

    @get:Rule
    val composeRule = createComposeRule()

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

        val decoded = Serializer.kotlinxSerializationJson.decodeFromString(
            AttemptStateResponse.serializer(),
            mutated,
        )
        assertEquals(AttemptStateResponse.State.UNKNOWN_DEFAULT_OPEN_API, decoded.state)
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

    @Test
    fun unsupportedQuestionAllowsAnsweringSavingAndSubmittingOtherQuestionsWithoutTouchingUnsupportedAnswer() = runTest {
        val server = FakeAttemptServer()
        val base = server.loadStateFixture("in-progress-shared") { it.withFutureDeadlines() }
        val openPart = base.firstOpenPart()
        val normalItem = PartSelection.leafItems(openPart).first {
            it.questionType == AttemptItemView.QuestionType.SINGLE_CHOICE
        }.copy(answer = null, answerSeq = 0L)
        val unsupportedItemId = UUID.fromString("99999999-0000-4000-8000-000000000001")
        val unsupportedItem = normalItem.copy(
            itemId = unsupportedItemId,
            displayNo = 99,
            questionType = AttemptItemView.QuestionType.UNKNOWN_DEFAULT_OPEN_API,
            questionBody = UnsupportedQuestionBody("AUDIO_SPEAKING"),
            answer = UnsupportedAnswerValue("AUDIO_RECORDING"),
            answerSeq = 3L,
            flagged = false,
        )
        val updatedPart = openPart.copy(items = listOf(normalItem, unsupportedItem))
        val updatedAttempt = base.copy(
            parts = base.parts.orEmpty().map { if (it.partId == openPart.partId) updatedPart else it },
        )
        // Keep FakeAttemptServer on known items so its wire serializer never tries to encode
        // UnsupportedQuestionBody/UnsupportedAnswerValue, while getState delivers the real wire-decoded
        // AttemptStateResponse containing both the normal and unsupported questions.
        val serverOnlyNormalPart = openPart.copy(items = listOf(normalItem))
        server.setAttemptState(
            base.copy(parts = base.parts.orEmpty().map { if (it.partId == openPart.partId) serverOnlyNormalPart else it }),
        )

        val mapped = QuestionItemMapper.mapAttemptItems(updatedPart.items.orEmpty())
        assertTrue(mapped.any { it is QuestionItem.SingleChoice && it.id == normalItem.itemId.toString() })
        assertTrue(mapped.any { it is QuestionItem.Unsupported && it.id == unsupportedItemId.toString() })

        val delegateApi = server.virtualTimeApi()
        val apiWithUnsupported = object : AttemptApi by delegateApi {
            override suspend fun getState(attemptId: UUID): ApiResult<AttemptStateResponse> =
                ApiResult.Success(updatedAttempt)
        }
        val engine = AttemptEngine(
            attemptId = updatedAttempt.attemptId,
            accountId = "account-A",
            api = apiWithUnsupported,
            store = AccountScopedStore(storeRoot, "account-A"),
            clock = VirtualEngineClock(this),
            connectivity = MutableConnectivityMonitor(true),
            scope = backgroundScope,
            startImmediately = true,
        )
        runCurrent()

        try {
            // Attempting to mutate the unsupported question must be ignored.
            engine.answer(unsupportedItemId, SingleChoiceAnswer("opt-bad"))
            engine.answer(unsupportedItemId, UnsupportedAnswerValue("AUDIO_RECORDING"))
            engine.flag(unsupportedItemId, true)
            runCurrent()
            assertEquals(0, server.callCount(AttemptOperation.SAVE_ANSWERS))

            // Answering the normal question saves normally and never includes the unsupported item.
            engine.answer(normalItem.itemId!!, SingleChoiceAnswer("a"))
            advanceTimeBy(SAVE_DEBOUNCE_ESSAY_MS)
            runCurrent()
            val saveCalls = server.calls(AttemptOperation.SAVE_ANSWERS)
            assertTrue("Normal question answer must be saved", saveCalls.isNotEmpty())
            val savedIds = saveCalls.flatMap { call ->
                Serializer.kotlinxSerializationJson.parseToJsonElement(call.body!!)
                    .jsonObject["changes"]!!.jsonArray
                    .map { it.jsonObject["itemId"]!!.jsonPrimitive.content }
            }
            assertTrue(savedIds.contains(normalItem.itemId.toString()))
            assertFalse(
                "Unsupported question must never be included in saveAnswers",
                savedIds.contains(unsupportedItemId.toString()),
            )

            // Submitting sends only known answers and leaves the unsupported item untouched.
            engine.submit()
            runCurrent()
            val submitCalls = server.calls(AttemptOperation.SUBMIT)
            assertEquals(1, submitCalls.size)
            val finalIds = Serializer.kotlinxSerializationJson.parseToJsonElement(submitCalls.single().body!!)
                .jsonObject["finalAnswers"]!!.jsonArray
                .map { it.jsonObject["itemId"]!!.jsonPrimitive.content }
            assertFalse(
                "Unsupported question must never be included in submit finalAnswers",
                finalIds.contains(unsupportedItemId.toString()),
            )
            assertNotNull("Attempt must finish submitting normally", engine.state.value.closed)
        } finally {
            engine.close()
        }
    }

    @Test
    fun unsupportedQuestionCardRendersFriendlyMessageInViAndEn() {
        val unsupported = QuestionItem.Unsupported(
            id = "99999999-0000-4000-8000-000000000002",
            displayNo = 7,
            stem = "",
            optionOrder = emptyList(),
            points = null,
            rawType = "AUDIO_SPEAKING",
        )
        var locale by mutableStateOf(AppLocale.VI)
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale, themeMode = ThemeMode.LIGHT)) {
                QuestionView(
                    item = unsupported,
                    answer = UnsupportedAnswerValue("AUDIO_RECORDING"),
                    mode = QuestionMode.Answering,
                )
            }
        }
        composeRule.onNodeWithText(
            "Bạn cần cập nhật app để xem câu này. Bạn cũng có thể làm câu này trên web nhé.",
        ).assertIsDisplayed()

        composeRule.runOnIdle { locale = AppLocale.EN }
        composeRule.onNodeWithText(
            "Update the app to see this question. You can also answer it on the web.",
        ).assertIsDisplayed()
    }

    @Test
    fun playerScreenWithUnknownAttemptStateShowsReloadActionAndTriggersReload() {
        val base = ContractFixtureLoader.readApiFixture("attempts-detail-200-in-progress-shared.json")
        val unknownAttempt = Serializer.kotlinxSerializationJson.decodeFromString(
            AttemptStateResponse.serializer(),
            base,
        ).copy(state = AttemptStateResponse.State.UNKNOWN_DEFAULT_OPEN_API)
        val reloadClicks = AtomicInteger(0)

        val state = EngineState(
            load = LoadState.Loaded(Unit),
            attempt = unknownAttempt,
            session = EditSessionState.ReadOnly(ReadOnlyReason.UnsupportedAttemptState),
            network = NetworkStatus.Online,
            save = SaveStatus.Saved,
            command = CommandState.Idle,
            closed = null,
        )

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                PlayerScreen(
                    attemptId = unknownAttempt.attemptId.toString(),
                    engineState = state,
                    localUi = PlayerLocalUi(),
                    onRetryLoad = { reloadClicks.incrementAndGet() },
                )
            }
        }

        composeRule.onNodeWithTag(PlayerTestTags.UNSUPPORTED_STATE_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithText("Cập nhật app để xem").assertIsDisplayed()
        composeRule.onNodeWithTag(PlayerTestTags.UNSUPPORTED_STATE_RELOAD).performClick()
        assertEquals(1, reloadClicks.get())
    }

    @Test
    fun unknownFinalAnswerResultStatusDoesNotLoopSaveAnswersAndPreservesDraft() = runTest {
        val server = FakeAttemptServer()
        val attempt = server.loadStateFixture("in-progress-shared") { it.withFutureDeadlines() }
        val itemId = attempt.firstLeafItem().itemId!!
        val store = AccountScopedStore(storeRoot, "account-A")
        val draftStore = DraftStore(store)
        val saveCalls = AtomicInteger(0)
        val delegateApi = server.virtualTimeApi()
        val unknownStatusApi = object : AttemptApi by delegateApi {
            override suspend fun saveAnswers(
                attemptId: UUID,
                sessionId: UUID,
                request: SaveAnswersRequest,
            ): ApiResult<SaveAnswersResponse> {
                saveCalls.incrementAndGet()
                delay(100L)
                val results = request.changes.orEmpty().map { change ->
                    FinalAnswerResult(
                        itemId = change.itemId,
                        seq = change.seq,
                        status = FinalAnswerResult.Status.UNKNOWN_DEFAULT_OPEN_API,
                    )
                }
                return ApiResult.Success(
                    SaveAnswersResponse(
                        results = results,
                        serverNow = attempt.serverNow,
                    ),
                )
            }
        }
        val engine = AttemptEngine(
            attemptId = attempt.attemptId,
            accountId = "account-A",
            api = unknownStatusApi,
            store = store,
            clock = VirtualEngineClock(this),
            connectivity = MutableConnectivityMonitor(true),
            scope = backgroundScope,
            startImmediately = true,
        )
        runCurrent()

        try {
            engine.answer(itemId, SingleChoiceAnswer("a"))
            advanceTimeBy(1_000L)
            runCurrent()

            assertEquals(
                "SAVE_ANSWERS must only be called once when server returns UNKNOWN_DEFAULT_OPEN_API status",
                1,
                saveCalls.get(),
            )
            assertNotNull(
                "Local draft must be preserved when SAVE_ANSWERS result status is unknown",
                draftStore.readDraft(attempt.attemptId, itemId),
            )
        } finally {
            engine.close()
        }
    }

    @Test
    fun reconcileAfterUnconfirmedSubmitWithUnknownAttemptStatePreservesDraftAndDoesNotClose() = runTest {
        val server = FakeAttemptServer()
        val attempt = server.loadStateFixture("in-progress-shared") { it.withFutureDeadlines() }
        val itemId = attempt.firstLeafItem().itemId!!
        val store = AccountScopedStore(storeRoot, "account-A")
        val draftStore = DraftStore(store)
        val delegateApi = server.virtualTimeApi()
        val stateOverride = AtomicReference<AttemptStateResponse?>(null)
        val api = object : AttemptApi by delegateApi {
            override suspend fun getState(attemptId: UUID): ApiResult<AttemptStateResponse> =
                stateOverride.get()?.let { ApiResult.Success(it) } ?: delegateApi.getState(attemptId)
        }
        val engine = AttemptEngine(
            attemptId = attempt.attemptId,
            accountId = "account-A",
            api = api,
            store = store,
            clock = VirtualEngineClock(this),
            connectivity = MutableConnectivityMonitor(true),
            scope = backgroundScope,
            startImmediately = true,
        )
        runCurrent()

        try {
            val connectivityOfflineDraft = DraftRecord(seq = 2L, answer = SingleChoiceAnswer("a"), flagged = false)
            draftStore.writeDraft(attempt.attemptId, itemId, connectivityOfflineDraft)
            server.enqueueServerError(AttemptOperation.SUBMIT, 503)
            engine.submit()
            runCurrent()
            assertEquals(CommandState.Unconfirmed(UnconfirmedCommandKind.Submit), engine.state.value.command)

            stateOverride.set(attempt.copy(state = AttemptStateResponse.State.UNKNOWN_DEFAULT_OPEN_API))
            engine.reconcile()
            runCurrent()

            assertNotNull(
                "Local draft must be preserved when reconcile receives unknown attempt state",
                draftStore.readDraft(attempt.attemptId, itemId),
            )
            assertNull(
                "Attempt must not be marked closed when reconcile receives unknown attempt state",
                engine.state.value.closed,
            )
            assertEquals(
                EditSessionState.ReadOnly(ReadOnlyReason.UnsupportedAttemptState),
                engine.state.value.session,
            )
            assertEquals(CommandState.Idle, engine.state.value.command)
        } finally {
            engine.close()
        }
    }

    @Test
    fun reconcileAfterUnconfirmedFinishPartWithUnknownPartStatePreservesDraftAndDoesNotClosePart() = runTest {
        val server = FakeAttemptServer()
        val attempt = server.loadStateFixture("in-progress-per-part") { it.withFutureDeadlines() }
        val openPart = attempt.firstOpenPart()
        val partId = openPart.partId!!
        val itemId = PartSelection.leafItems(openPart).first().itemId!!
        val store = AccountScopedStore(storeRoot, "account-A")
        val draftStore = DraftStore(store)
        val delegateApi = server.virtualTimeApi()
        val stateOverride = AtomicReference<AttemptStateResponse?>(null)
        val api = object : AttemptApi by delegateApi {
            override suspend fun getState(attemptId: UUID): ApiResult<AttemptStateResponse> =
                stateOverride.get()?.let { ApiResult.Success(it) } ?: delegateApi.getState(attemptId)
        }
        val engine = AttemptEngine(
            attemptId = attempt.attemptId,
            accountId = "account-A",
            api = api,
            store = store,
            clock = VirtualEngineClock(this),
            connectivity = MutableConnectivityMonitor(true),
            scope = backgroundScope,
            startImmediately = true,
        )
        runCurrent()

        val events = mutableListOf<EngineEvent>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            engine.events.collect { events.add(it) }
        }

        try {
            draftStore.writeDraft(attempt.attemptId, itemId, DraftRecord(seq = 3L, answer = SingleChoiceAnswer("b")))
            server.enqueueServerError(AttemptOperation.FINISH_PART, 503)
            engine.finishPart(partId)
            runCurrent()
            assertEquals(CommandState.Unconfirmed(UnconfirmedCommandKind.FinishPart), engine.state.value.command)

            val attemptWithUnknownPart = attempt.copy(
                parts = attempt.parts.orEmpty().map { part ->
                    if (part.partId == partId) {
                        part.copy(state = AttemptPartStateView.State.UNKNOWN_DEFAULT_OPEN_API)
                    } else {
                        part
                    }
                },
            )
            stateOverride.set(attemptWithUnknownPart)
            engine.reconcile()
            runCurrent()

            assertNotNull(
                "Local draft must be preserved when finishPart reconcile sees unknown part state",
                draftStore.readDraft(attempt.attemptId, itemId),
            )
            assertFalse(
                "PartClosed event must not be emitted for unknown part state",
                events.any { it is EngineEvent.PartClosed && it.partId == partId },
            )
            assertEquals(CommandState.Idle, engine.state.value.command)
        } finally {
            collector.cancel()
            engine.close()
        }
    }

    @Test
    fun unknownHeartbeatStateWithFailedReloadPreservesDraftAndDoesNotClose() = runTest {
        val server = FakeAttemptServer()
        val attempt = server.loadStateFixture("in-progress-shared") { it.withFutureDeadlines() }
        val itemId = attempt.firstLeafItem().itemId!!
        val store = AccountScopedStore(storeRoot, "account-A")
        val draftStore = DraftStore(store)
        val delegateApi = server.virtualTimeApi()
        val failNextGetState = AtomicInteger(0)
        val api = object : AttemptApi by delegateApi {
            override suspend fun getState(attemptId: UUID): ApiResult<AttemptStateResponse> =
                if (failNextGetState.get() > 0) {
                    ApiResult.NetworkFailure(IOException("transient reload error"))
                } else {
                    delegateApi.getState(attemptId)
                }

            override suspend fun heartbeat(
                attemptId: UUID,
                sessionId: UUID,
            ): ApiResult<HeartbeatResponse> = ApiResult.Success(
                HeartbeatResponse(
                    state = HeartbeatResponse.State.UNKNOWN_DEFAULT_OPEN_API,
                    serverNow = attempt.serverNow,
                ),
            )
        }
        val engine = AttemptEngine(
            attemptId = attempt.attemptId,
            accountId = "account-A",
            api = api,
            store = store,
            clock = VirtualEngineClock(this),
            connectivity = MutableConnectivityMonitor(true),
            scope = backgroundScope,
            startImmediately = true,
        )
        runCurrent()

        try {
            draftStore.writeDraft(attempt.attemptId, itemId, DraftRecord(seq = 4L, answer = SingleChoiceAnswer("a")))
            failNextGetState.set(1)
            advanceTimeBy(HEARTBEAT_INTERVAL_MS + 1_000L)
            runCurrent()

            assertNotNull(
                "Local draft must be preserved when heartbeat returns unknown state and reload fails",
                draftStore.readDraft(attempt.attemptId, itemId),
            )
            assertNull(
                "Attempt must not be closed when heartbeat returns unknown state and reload fails",
                engine.state.value.closed,
            )
        } finally {
            engine.close()
        }
    }

    @Test
    fun unknownPartStateInOpenAttemptPreservesDraftAndSendsNoWritesForThatPart() = runTest {
        val server = FakeAttemptServer()
        val attempt = server.loadStateFixture("in-progress-per-part") { it.withFutureDeadlines() }
        val openPart = attempt.firstOpenPart()
        val partId = openPart.partId!!
        val itemId = PartSelection.leafItems(openPart).first().itemId!!
        val mutatedAttempt = attempt.copy(
            parts = attempt.parts.orEmpty().map { part ->
                if (part.partId == partId) {
                    part.copy(state = AttemptPartStateView.State.UNKNOWN_DEFAULT_OPEN_API)
                } else {
                    part
                }
            },
        )
        val store = AccountScopedStore(storeRoot, "account-A")
        val draftStore = DraftStore(store)
        draftStore.writeDraft(
            attempt.attemptId,
            itemId,
            DraftRecord(seq = 5L, answer = SingleChoiceAnswer("a"), flagged = true),
        )
        val delegateApi = server.virtualTimeApi()
        val api = object : AttemptApi by delegateApi {
            override suspend fun getState(attemptId: UUID): ApiResult<AttemptStateResponse> =
                ApiResult.Success(mutatedAttempt)
        }
        val engine = AttemptEngine(
            attemptId = attempt.attemptId,
            accountId = "account-A",
            api = api,
            store = store,
            clock = VirtualEngineClock(this),
            connectivity = MutableConnectivityMonitor(true),
            scope = backgroundScope,
            startImmediately = true,
        )
        runCurrent()

        try {
            assertNotNull(
                "Local draft must be preserved when part state is UNKNOWN_DEFAULT_OPEN_API",
                draftStore.readDraft(attempt.attemptId, itemId),
            )
            assertEquals(
                "No SAVE_ANSWERS write may be sent for a part with UNKNOWN_DEFAULT_OPEN_API state",
                0,
                server.callCount(AttemptOperation.SAVE_ANSWERS),
            )
            assertEquals(AnswerSyncStatus.Locked, engine.state.value.answers[itemId]?.sync)
        } finally {
            engine.close()
        }
    }

    @Test
    fun knownQuestionBodyWithUnsupportedAnswerOrUnknownQuestionTypeMapsToUnsupportedCard() {
        val itemId = UUID.fromString("99999999-0000-4000-8000-000000000010")
        val knownBody = SingleChoice(options = listOf(OptionView(id = "a", content = "A")))

        val unsupportedAnswerItem = AttemptItemView(
            itemId = itemId,
            displayNo = 3,
            questionType = AttemptItemView.QuestionType.SINGLE_CHOICE,
            content = "<p>Câu hỏi</p>",
            questionBody = knownBody,
            answer = UnsupportedAnswerValue("NEW_ANS"),
        )
        val mappedFromUnsupportedAnswer = QuestionItemMapper.mapAttemptItem(unsupportedAnswerItem)
        assertTrue(
            "Known body with UnsupportedAnswerValue must map to QuestionItem.Unsupported, got $mappedFromUnsupportedAnswer",
            mappedFromUnsupportedAnswer is QuestionItem.Unsupported,
        )

        val unknownTypeWithKnownBodyItem = AttemptItemView(
            itemId = itemId,
            displayNo = 4,
            questionType = AttemptItemView.QuestionType.UNKNOWN_DEFAULT_OPEN_API,
            content = "<p>Câu hỏi</p>",
            questionBody = knownBody,
            answer = null,
        )
        val mappedFromUnknownType = QuestionItemMapper.mapAttemptItem(unknownTypeWithKnownBodyItem)
        assertTrue(
            "Known body with UNKNOWN_DEFAULT_OPEN_API questionType must map to QuestionItem.Unsupported, got $mappedFromUnknownType",
            mappedFromUnknownType is QuestionItem.Unsupported,
        )

        val reviewItemWithUnsupportedAnswer = AttemptReviewItem(
            itemId = itemId,
            displayNo = 5,
            questionType = AttemptReviewItem.QuestionType.SINGLE_CHOICE,
            content = "<p>Câu hỏi xem lại</p>",
            body = AttemptReviewQuestionBody(options = listOf(AttemptReviewOption(id = "a", content = "A"))),
            studentAnswer = UnsupportedAnswerValue("NEW_ANS"),
        )
        val mappedReview = QuestionItemMapper.mapReviewItem(reviewItemWithUnsupportedAnswer)
        assertTrue(
            "Review item with UnsupportedAnswerValue must map to QuestionItem.Unsupported, got $mappedReview",
            mappedReview is QuestionItem.Unsupported,
        )

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                QuestionView(
                    item = mappedFromUnsupportedAnswer!!,
                    answer = unsupportedAnswerItem.answer,
                    mode = QuestionMode.Answering,
                )
            }
        }
        composeRule.onNodeWithText(
            "Bạn cần cập nhật app để xem câu này. Bạn cũng có thể làm câu này trên web nhé.",
        ).assertIsDisplayed()
    }
}
