package vn.unicom.thi360.feature.ai

import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.generated.api.AttemptAIExplanationsApi
import vn.unicom.thi360.core.network.generated.api.MyAIOutputsApi
import vn.unicom.thi360.core.network.generated.infrastructure.ApiClient
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.AiBlockStateDto
import vn.unicom.thi360.core.network.generated.model.AiBlockStateFailed
import vn.unicom.thi360.core.network.generated.model.AiBlockStateGenerating
import vn.unicom.thi360.core.network.generated.model.AiOutputDto
import vn.unicom.thi360.core.network.generated.model.AttemptExplanationsResponse
import vn.unicom.thi360.core.network.generated.model.CommentaryResponse
import vn.unicom.thi360.core.network.generated.model.ItemExplanationResponse
import vn.unicom.thi360.testing.ContractFakeServer

class AiRepositoryTest {

    private fun createRepository(server: ContractFakeServer): AiRepository {
        val client = ApiClient(baseUrl = server.url("/"))
        return AiRepository(
            gateway = OpenApiAiGateway(
                explanationsApi = client.createService(AttemptAIExplanationsApi::class.java),
                outputsApi = client.createService(MyAIOutputsApi::class.java),
            ),
        )
    }

    @Test
    fun readyExplanationFromWebLoadsWithoutPostAndRecordsViewOnce() = runTest {
        val server = ContractFakeServer(installDefaultMeHandler = false).start()
        try {
            val attemptId = "01a25c92-1831-732c-aade-b613509c1d8a"
            val readyItemId = "01a25c92-1882-774f-b2de-c031ce8a7bfb"
            val creatableItemId = "01a25c92-1888-734f-a44a-babb3ee70055"
            val hiddenItemId = "01a25c92-1889-7e0f-b3f0-16346210f7c9"
            val outputId = "f4dba1ba-850f-48e6-9a04-0565dd1e6c6f"

            server.respondApiFixture(
                "GET",
                "/api/v1/me/attempts/$attemptId/ai-explanations",
                200,
                "ai-explanations-200-ready.json",
            )
            server.respondEmpty("POST", "/api/v1/me/ai-outputs/$outputId/view", 204)

            val repo = createRepository(server)
            val result = repo.loadAttemptExplanations(attemptId)
            assertTrue(result is ApiResult.Success)
            val data = (result as ApiResult.Success).data
            assertEquals("vi", data.locale)

            val readyState = data.statesByItemId[readyItemId]
            assertTrue(readyState is AiBlockState.Ready)
            val output = (readyState as AiBlockState.Ready).output
            assertEquals(outputId, output.id)
            assertFalse(output.underReview)
            assertNotNull(output.content)
            assertEquals(ExplanationOutcome.WRONG, output.content?.outcome)
            assertTrue(output.content?.whyCorrect.orEmpty().contains("\\frac{n(n+1)}{2}"))
            assertTrue(output.content?.whyChosenWrong.orEmpty().contains("45"))

            assertEquals(AiBlockState.Creatable, data.statesByItemId[creatableItemId])
            assertEquals(AiBlockState.Hidden, data.statesByItemId[hiddenItemId])
            assertEquals(0, server.requestCount("POST", "/api/v1/me/attempts/$attemptId/ai-explanations/$readyItemId"))

            assertTrue(repo.recordOutputView(outputId))
            assertFalse(repo.recordOutputView(outputId))
            assertEquals(1, server.requestCount("POST", "/api/v1/me/ai-outputs/$outputId/view"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun post403NoBenefitReturnsNoBenefitKeepingErrorCodeWithoutRetry() = runTest {
        val server = ContractFakeServer(installDefaultMeHandler = false).start()
        try {
            val attemptId = "01a25c92-1ebf-76e5-be30-29ec777b93c0"
            val itemId = "01a25c92-1ee5-7c95-849c-f128ad21ccdd"
            val postPath = "/api/v1/me/attempts/$attemptId/ai-explanations/$itemId"

            server.respondApiFixture("POST", postPath, 403, "ai-explanation-post-403-no-benefit.json")

            val repo = createRepository(server)
            val state = repo.requestAttemptItemExplanation(attemptId, itemId)

            assertTrue(state is AiBlockState.NoBenefit)
            val noBenefit = state as AiBlockState.NoBenefit
            assertEquals(AiRepository.AI_BENEFIT_NOT_INCLUDED, noBenefit.errorCode)
            assertTrue(noBenefit.showNotice)
            assertEquals(1, server.requestCount("POST", postPath))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun post409MediaNotSupportedReturnsMediaUnsupportedWithoutRetry() = runTest {
        val server = ContractFakeServer(installDefaultMeHandler = false).start()
        try {
            val attemptId = "01a25c92-1f80-7b19-aced-6dfd198e9187"
            val itemId = "01a25c92-1fac-7943-81a4-de2b823af7f5"
            val postPath = "/api/v1/me/attempts/$attemptId/ai-explanations/$itemId"

            server.respondApiFixture("POST", postPath, 409, "ai-explanation-post-409-media.json")

            val repo = createRepository(server)
            val state = repo.requestAttemptItemExplanation(attemptId, itemId)

            assertEquals(AiBlockState.MediaUnsupported, state)
            assertEquals(1, server.requestCount("POST", postPath))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun post200GeneratingMapsWithoutPreviousOutput() = runTest {
        val server = ContractFakeServer(installDefaultMeHandler = false).start()
        try {
            val attemptId = "01a25c92-1831-732c-aade-b613509c1d8a"
            val itemId = "01a25c92-1882-774f-b2de-c031ce8a7bfb"
            val postPath = "/api/v1/me/attempts/$attemptId/ai-explanations/$itemId"

            server.respondApiFixture("POST", postPath, 200, "ai-explanation-post-200.json")

            val repo = createRepository(server)
            val state = repo.requestAttemptItemExplanation(attemptId, itemId)

            assertTrue(state is AiBlockState.Generating)
            assertNull((state as AiBlockState.Generating).previous)
            assertEquals(1, server.requestCount("POST", postPath))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun allExplanationContractFixturesDecodeIntoExpectedDomainStates() = runTest {
        val server = ContractFakeServer(installDefaultMeHandler = false).start()
        try {
            val repo = createRepository(server)
            val cases = listOf(
                Triple("01a25c92-1831-732c-aade-b613509c1d8a", "ai-explanations-200-creatable.json", AiBlockState.Creatable::class.java),
                Triple("01a25c92-1831-732c-aade-b613509c1d8a", "ai-explanations-200-generating.json", AiBlockState.Generating::class.java),
                Triple("01a25c92-1cd2-79bb-8bdc-8db1b4946feb", "ai-explanations-200-failed.json", AiBlockState.Failed::class.java),
                Triple("01a25c92-1c5a-7118-bfef-bf32264243c9", "ai-explanations-200-paused.json", AiBlockState.Paused::class.java),
                Triple("01a25c92-1ebf-76e5-be30-29ec777b93c0", "ai-explanations-200-no-benefit.json", AiBlockState.NoBenefit::class.java),
                Triple("01a25c92-1f80-7b19-aced-6dfd198e9187", "ai-explanations-200-media-unsupported.json", AiBlockState.MediaUnsupported::class.java),
                Triple("01a25c92-1db6-7a46-8398-a6f8fc3988c1", "ai-explanations-200-under-review.json", AiBlockState.Ready::class.java),
            )

            for ((attemptId, fixture, expectedClass) in cases) {
                server.respondApiFixture("GET", "/api/v1/me/attempts/$attemptId/ai-explanations", 200, fixture)
                val outcome = repo.loadAttemptExplanations(attemptId)
                assertTrue("Failed to load $fixture", outcome is ApiResult.Success)
                val firstState = (outcome as ApiResult.Success).data.statesByItemId.values.first()
                assertTrue("Fixture $fixture mapped to $firstState", expectedClass.isInstance(firstState))
                if (fixture == "ai-explanations-200-under-review.json") {
                    assertTrue((firstState as AiBlockState.Ready).output.underReview)
                }
                if (fixture == "ai-explanations-200-no-benefit.json") {
                    assertFalse((firstState as AiBlockState.NoBenefit).showNotice)
                }
            }

            val pausedWithOutputAttempt = "01a25c92-1831-732c-aade-b613509c1d8a"
            server.respondApiFixture(
                "GET",
                "/api/v1/me/attempts/$pausedWithOutputAttempt/ai-explanations",
                200,
                "ai-explanations-200-paused-with-output.json",
            )
            val pausedWithOutput = (repo.loadAttemptExplanations(pausedWithOutputAttempt) as ApiResult.Success).data
            assertTrue(pausedWithOutput.statesByItemId["01a25c92-1882-774f-b2de-c031ce8a7bfb"] is AiBlockState.Ready)
            assertEquals(AiBlockState.Paused, pausedWithOutput.statesByItemId["01a25c92-1888-734f-a44a-babb3ee70055"])
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun commentaryFixturesMapToSharedAiBlockStateForT25Reuse() {
        val json = Serializer.kotlinxSerializationJson
        val updating = json.decodeFromString(
            CommentaryResponse.serializer(),
            ContractFixtureLoader.readApiFixture("practice-commentary-200-updating.json"),
        ).state!!.toAiBlockState()
        assertTrue(updating is AiBlockState.Generating && updating.previous != null)

        val failedPrev = json.decodeFromString(
            CommentaryResponse.serializer(),
            ContractFixtureLoader.readApiFixture("practice-commentary-200-failed-with-previous.json"),
        ).state!!.toAiBlockState()
        assertTrue(failedPrev is AiBlockState.Failed && failedPrev.previous != null)

        val outdatedCreate = json.decodeFromString(
            CommentaryResponse.serializer(),
            ContractFixtureLoader.readApiFixture("practice-commentary-200-outdated-create.json"),
        ).state!!.toAiBlockState()
        assertTrue(outdatedCreate is AiBlockState.Outdated && outdatedCreate.refresh == AiRefreshAction.CREATE)

        val outdatedNone = json.decodeFromString(
            CommentaryResponse.serializer(),
            ContractFixtureLoader.readApiFixture("practice-commentary-200-outdated-none.json"),
        ).state!!.toAiBlockState()
        assertTrue(outdatedNone is AiBlockState.Outdated && outdatedNone.refresh == AiRefreshAction.NONE)
    }

    @Test
    fun explanationStatesNeverCarryPreviousOutput() = runTest {
        val attemptId = UUID.randomUUID()
        val generatingItemId = UUID.randomUUID()
        val failedItemId = UUID.randomUUID()
        val stalePrevious = AiOutputDto(
            id = UUID.randomUUID(),
            createdAt = OffsetDateTime.parse("2026-12-09T08:00:00Z"),
            content = mapOf("outcome" to JsonPrimitive("WRONG")),
            underReview = false,
        )

        val repo = AiRepository(
            gateway = object : AiGateway {
                override suspend fun listAttemptExplanations(attemptId: UUID): ApiResult<AttemptExplanationsResponse> =
                    ApiResult.Success(
                        AttemptExplanationsResponse(
                            attemptId = attemptId,
                            locale = "vi",
                            items = listOf(
                                ItemExplanationResponse(
                                    itemId = generatingItemId,
                                    state = AiBlockStateGenerating(
                                        previous = stalePrevious,
                                    ),
                                ),
                                ItemExplanationResponse(
                                    itemId = failedItemId,
                                    state = AiBlockStateFailed(
                                        failure = AiBlockStateFailed.Failure.TIMEOUT,
                                        previous = stalePrevious,
                                    ),
                                ),
                            ),
                        ),
                    )

                override suspend fun requestAttemptItemExplanation(
                    attemptId: UUID,
                    itemId: UUID,
                ): ApiResult<AiBlockStateDto> = ApiResult.Success(
                    AiBlockStateGenerating(
                        previous = stalePrevious,
                    ),
                )

                override suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
            },
        )

        val loaded = (repo.loadAttemptExplanations(attemptId.toString()) as ApiResult.Success).data
        val generating = loaded.statesByItemId[generatingItemId.toString()] as AiBlockState.Generating
        assertNull(generating.previous)
        val failed = loaded.statesByItemId[failedItemId.toString()] as AiBlockState.Failed
        assertNull(failed.previous)

        val requested = repo.requestAttemptItemExplanation(attemptId.toString(), generatingItemId.toString())
        assertTrue(requested is AiBlockState.Generating)
        assertNull((requested as AiBlockState.Generating).previous)
    }
}
