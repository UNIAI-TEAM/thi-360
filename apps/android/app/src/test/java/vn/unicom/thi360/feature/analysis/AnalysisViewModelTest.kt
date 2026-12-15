package vn.unicom.thi360.feature.analysis

import androidx.lifecycle.SavedStateHandle
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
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
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.realtime.FakeRealtimeHub
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.realtime.UnhealthyReason
import vn.unicom.thi360.core.network.generated.api.MyAIOutputsApi
import vn.unicom.thi360.core.network.generated.api.PracticeAnalysisApi
import vn.unicom.thi360.core.network.generated.api.PracticeAnalysisCommentaryApi
import vn.unicom.thi360.core.network.generated.infrastructure.ApiClient
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.CommentaryResponse
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisResponse
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.ai.AiBlockState
import vn.unicom.thi360.feature.ai.AiRefreshAction
import vn.unicom.thi360.feature.ai.AiRepository
import vn.unicom.thi360.testing.ContractFakeServer

class AnalysisViewModelTest {

    private lateinit var server: ContractFakeServer
    private lateinit var connectivity: MutableConnectivityMonitor

    @Before
    fun setUp() {
        server = ContractFakeServer(installDefaultMeHandler = false).start()
        connectivity = MutableConnectivityMonitor(initialOnline = true)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun createRepository(): AnalysisRepository {
        val client = ApiClient(baseUrl = server.url("/"))
        return AnalysisRepository(
            gateway = OpenApiAnalysisGateway(
                analysisApi = client.createService(PracticeAnalysisApi::class.java),
                commentaryApi = client.createService(PracticeAnalysisCommentaryApi::class.java),
                outputsApi = client.createService(MyAIOutputsApi::class.java),
            ),
        )
    }

    private suspend fun waitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            delay(20L)
        }
        assertTrue("Condition not satisfied within ${timeoutMs}ms", predicate())
    }

    @Test
    fun p12CreatableSendsSinglePostPerFingerprintAndPollsUntilReady() = runBlocking {
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val creatableJson = """
            {"fingerprint":"fp-creatable-1","locale":"vi","state":{"kind":"Creatable"}}
        """.trimIndent()

        server.respondApiFixture("GET", "/api/v1/me/practice-analysis", 200, "practice-analysis-200-exam.json")
        server.respondSequence(
            "GET",
            "/api/v1/me/practice-analysis/commentary",
            { ContractFakeServer.jsonResponse(200, creatableJson) },
            {
                ContractFakeServer.jsonResponse(
                    200,
                    ContractFixtureLoader.readApiFixture("practice-commentary-200-ready.json"),
                )
            },
            { ContractFakeServer.jsonResponse(200, creatableJson) },
        )
        server.respondApiFixture(
            "POST",
            "/api/v1/me/practice-analysis/commentary",
            200,
            "practice-commentary-200-generating.json",
        )

        val vm = AnalysisViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = createRepository(),
            connectivityMonitor = connectivity,
            scope = vmScope,
            pollIntervalMillis = 60L,
        )
        try {
            vm.onAppear()
            waitUntil { vm.state.value.commentaryState is AiBlockState.Ready }
            assertEquals(1, server.requestCount("POST", "/api/v1/me/practice-analysis/commentary"))

            // Reloading the same scope & fingerprint must NOT fire a second automatic POST.
            vm.retry()
            waitUntil { server.requestCount("GET", "/api/v1/me/practice-analysis/commentary") >= 3 }
            delay(80L)
            assertEquals(1, server.requestCount("POST", "/api/v1/me/practice-analysis/commentary"))
        } finally {
            vm.close()
            vmScope.cancel()
        }
    }

    @Test
    fun p12OutdatedCreatePostsOnceAndOutdatedNoneNeverPosts() = runBlocking {
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        server.respondApiFixture("GET", "/api/v1/me/practice-analysis", 200, "practice-analysis-200-exam.json")
        server.respondApiFixture(
            "GET",
            "/api/v1/me/practice-analysis/commentary",
            200,
            "practice-commentary-200-outdated-create.json",
        )
        server.respondApiFixture(
            "POST",
            "/api/v1/me/practice-analysis/commentary",
            200,
            "practice-commentary-200-updating.json",
        )

        val vmCreate = AnalysisViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = createRepository(),
            connectivityMonitor = connectivity,
            scope = vmScope,
            pollIntervalMillis = 60_000L,
        )
        try {
            vmCreate.onAppear()
            waitUntil {
                val st = vmCreate.state.value.commentaryState
                st is AiBlockState.Generating &&
                    st.previous != null &&
                    server.requestCount("POST", "/api/v1/me/practice-analysis/commentary") == 1
            }
            assertEquals(1, server.requestCount("POST", "/api/v1/me/practice-analysis/commentary"))
        } finally {
            vmCreate.close()
        }

        val postCountBeforeNone = server.requestCount("POST", "/api/v1/me/practice-analysis/commentary")
        server.respondApiFixture(
            "GET",
            "/api/v1/me/practice-analysis/commentary",
            200,
            "practice-commentary-200-outdated-none.json",
        )
        val vmNone = AnalysisViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = createRepository(),
            connectivityMonitor = connectivity,
            scope = vmScope,
            pollIntervalMillis = 60_000L,
        )
        try {
            vmNone.onAppear()
            waitUntil {
                val st = vmNone.state.value.commentaryState
                st is AiBlockState.Outdated && st.refresh == AiRefreshAction.NONE
            }
            delay(80L)
            assertEquals(postCountBeforeNone, server.requestCount("POST", "/api/v1/me/practice-analysis/commentary"))
        } finally {
            vmNone.close()
            vmScope.cancel()
        }
    }

    @Test
    fun noBenefitNeverPostsAndPost403StopsWithoutRetry() = runBlocking {
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        server.respondApiFixture("GET", "/api/v1/me/practice-analysis", 200, "practice-analysis-200-exam.json")
        server.respondApiFixture(
            "GET",
            "/api/v1/me/practice-analysis/commentary",
            200,
            "practice-commentary-200-no-benefit.json",
        )

        val vm = AnalysisViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = createRepository(),
            connectivityMonitor = connectivity,
            scope = vmScope,
        )
        try {
            vm.onAppear()
            waitUntil { vm.state.value.commentaryState is AiBlockState.NoBenefit }
            delay(80L)
            assertEquals(0, server.requestCount("POST", "/api/v1/me/practice-analysis/commentary"))
            assertTrue(vm.state.value.loadState is LoadState.Loaded)
        } finally {
            vm.close()
        }

        // Simulate Creatable followed by POST 403 AI_BENEFIT_NOT_INCLUDED.
        server.respondJson(
            "GET",
            "/api/v1/me/practice-analysis/commentary",
            200,
            """{"fingerprint":"fp-403","locale":"vi","state":{"kind":"Creatable"}}""",
        )
        server.respondApiFixture(
            "POST",
            "/api/v1/me/practice-analysis/commentary",
            403,
            "ai-explanation-post-403-no-benefit.json",
        )
        val vm403 = AnalysisViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = createRepository(),
            connectivityMonitor = connectivity,
            scope = vmScope,
        )
        try {
            vm403.onAppear()
            waitUntil {
                val st = vm403.state.value.commentaryState
                st is AiBlockState.NoBenefit && st.showNotice
            }
            delay(80L)
            assertEquals(1, server.requestCount("POST", "/api/v1/me/practice-analysis/commentary"))
            val state = vm403.state.value.commentaryState as AiBlockState.NoBenefit
            assertEquals(AiRepository.AI_BENEFIT_NOT_INCLUDED, state.errorCode)
            assertTrue(state.showNotice)
        } finally {
            vm403.close()
            vmScope.cancel()
        }
    }

    @Test
    fun readyCommentaryDoesNotPostAndRecordsViewOnce() = runBlocking {
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val outputId = "f7b3712e-02d1-4799-bde1-2ec51858490f"

        server.respondApiFixture("GET", "/api/v1/me/practice-analysis", 200, "practice-analysis-200-exam.json")
        server.respondApiFixture(
            "GET",
            "/api/v1/me/practice-analysis/commentary",
            200,
            "practice-commentary-200-ready.json",
        )
        server.respondEmpty("POST", "/api/v1/me/ai-outputs/$outputId/view", 204)

        val vm = AnalysisViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = createRepository(),
            connectivityMonitor = connectivity,
            scope = vmScope,
        )
        try {
            vm.onAppear()
            waitUntil { vm.state.value.commentaryState is AiBlockState.Ready }
            assertEquals(0, server.requestCount("POST", "/api/v1/me/practice-analysis/commentary"))

            vm.recordOutputView(outputId)
            vm.recordOutputView(outputId)
            waitUntil { server.requestCount("POST", "/api/v1/me/ai-outputs/$outputId/view") == 1 }
            delay(80L)
            assertEquals(1, server.requestCount("POST", "/api/v1/me/ai-outputs/$outputId/view"))
        } finally {
            vm.close()
            vmScope.cancel()
        }
    }

    @Test
    fun savedStatePersistsFiltersAndSubjectCodeResolvesToSubjectScope() = runBlocking {
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val toanId = "00000000-0000-7000-8200-000000000201"
        val analysisCalls = AtomicInteger(0)

        server.respondDynamic("GET", "/api/v1/me/practice-analysis") { req ->
            analysisCalls.incrementAndGet()
            val subjectId = req.requestUrl?.queryParameter("subjectItemId")
            val requestedRange = req.requestUrl?.queryParameter("range") ?: "D90"
            val requestedKind = req.requestUrl?.queryParameter("kind") ?: "HSA"
            val fixture = if (subjectId == toanId) {
                "practice-analysis-200-subject.json"
            } else {
                "practice-analysis-200-exam.json"
            }
            val root = Json.parseToJsonElement(ContractFixtureLoader.readApiFixture(fixture)).jsonObject
            val filters = root.getValue("filters").jsonObject.toMutableMap().apply {
                put("selectedRange", JsonPrimitive(requestedRange))
                put("selectedKindCode", JsonPrimitive(requestedKind))
                if (subjectId == null) {
                    put("selectedSubjectItemId", JsonNull)
                }
            }
            val updated = JsonObject(root.toMutableMap().apply { put("filters", JsonObject(filters)) })
            ContractFakeServer.jsonResponse(200, updated.toString())
        }
        server.respondApiFixture(
            "GET",
            "/api/v1/me/practice-analysis/commentary",
            200,
            "practice-commentary-200-ready.json",
        )

        val handle = SavedStateHandle()
        val vm = AnalysisViewModel(
            savedStateHandle = handle,
            repository = createRepository(),
            connectivityMonitor = connectivity,
            scope = vmScope,
            initialKindCode = "HSA",
            initialSubjectCode = "TOAN",
        )
        try {
            vm.onAppear()
            waitUntil {
                vm.state.value.loadState is LoadState.Loaded &&
                    vm.state.value.filter.subjectItemId == toanId
            }
            assertEquals(2, analysisCalls.get())
            assertEquals(toanId, handle.get<String>(AnalysisViewModel.KEY_SUBJECT_ITEM_ID))

            vm.selectRange(AnalysisRange.D30)
            waitUntil { analysisCalls.get() >= 3 }
            assertEquals(AnalysisRange.D30, vm.state.value.filter.range)
            assertEquals("D30", handle.get<String>(AnalysisViewModel.KEY_RANGE))

            // Changing exam kind resets subject to exam scope while keeping range D30.
            vm.selectKind("QDA")
            waitUntil { analysisCalls.get() >= 4 }
            assertNull(vm.state.value.filter.subjectItemId)
            assertEquals(AnalysisRange.D30, vm.state.value.filter.range)
        } finally {
            vm.close()
            vmScope.cancel()
        }
    }

    @Test
    fun outdatedCreatePost403PreservesPreviousOutputAsOutdatedNone() = runBlocking {
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        server.respondApiFixture("GET", "/api/v1/me/practice-analysis", 200, "practice-analysis-200-exam.json")
        server.respondApiFixture(
            "GET",
            "/api/v1/me/practice-analysis/commentary",
            200,
            "practice-commentary-200-outdated-create.json",
        )
        server.respondApiFixture(
            "POST",
            "/api/v1/me/practice-analysis/commentary",
            403,
            "ai-explanation-post-403-no-benefit.json",
        )

        val vm = AnalysisViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = createRepository(),
            connectivityMonitor = connectivity,
            scope = vmScope,
        )
        try {
            vm.onAppear()
            waitUntil {
                val st = vm.state.value.commentaryState
                st is AiBlockState.Outdated && st.refresh == AiRefreshAction.NONE
            }
            delay(80L)
            assertEquals(1, server.requestCount("POST", "/api/v1/me/practice-analysis/commentary"))
            val outdated = vm.state.value.commentaryState as AiBlockState.Outdated
            assertNotNull(outdated.previous)
            assertEquals(AiRefreshAction.NONE, outdated.refresh)
        } finally {
            vm.close()
            vmScope.cancel()
        }
    }

    @Test
    fun pollingAutoCreatesOnceWhenNewFingerprintBecomesOutdatedCreate() = runBlocking {
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val outdatedNewFp = ContractFixtureLoader.readApiFixture("practice-commentary-200-outdated-create.json")
            .replace(
                "9a16c7aabf974a5dd9aab0051cdc1cef7696cef981dbe0a8e365001fd987d55f",
                "fp-new-after-submit",
            )

        server.respondApiFixture("GET", "/api/v1/me/practice-analysis", 200, "practice-analysis-200-exam.json")
        server.respondSequence(
            "GET",
            "/api/v1/me/practice-analysis/commentary",
            {
                ContractFakeServer.jsonResponse(
                    200,
                    ContractFixtureLoader.readApiFixture("practice-commentary-200-generating.json"),
                )
            },
            { ContractFakeServer.jsonResponse(200, outdatedNewFp) },
            {
                ContractFakeServer.jsonResponse(
                    200,
                    ContractFixtureLoader.readApiFixture("practice-commentary-200-ready.json"),
                )
            },
        )
        server.respondApiFixture(
            "POST",
            "/api/v1/me/practice-analysis/commentary",
            200,
            "practice-commentary-200-updating.json",
        )

        val vm = AnalysisViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = createRepository(),
            connectivityMonitor = connectivity,
            scope = vmScope,
            pollIntervalMillis = 60L,
        )
        try {
            vm.onAppear()
            waitUntil { vm.state.value.commentaryState is AiBlockState.Ready }
            assertEquals(1, server.requestCount("POST", "/api/v1/me/practice-analysis/commentary"))
        } finally {
            vm.close()
            vmScope.cancel()
        }
    }

    @Test
    fun staleGetCannotOverwriteNewerRetryCommentaryAndDoubleTapSendsSinglePost() = runBlocking {
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val examDto = Serializer.kotlinxSerializationJson.decodeFromString(
            PracticeAnalysisResponse.serializer(),
            ContractFixtureLoader.readApiFixture("practice-analysis-200-exam.json"),
        )
        val failedDto = Serializer.kotlinxSerializationJson.decodeFromString(
            CommentaryResponse.serializer(),
            """{"fingerprint":"fp-race","locale":"vi","state":{"kind":"Failed","failure":"PROVIDER_UNAVAILABLE"}}""",
        )
        val readyDto = Serializer.kotlinxSerializationJson.decodeFromString(
            CommentaryResponse.serializer(),
            ContractFixtureLoader.readApiFixture("practice-commentary-200-ready.json"),
        )

        val getCount = AtomicInteger(0)
        val postCount = AtomicInteger(0)
        val secondGetEntered = CompletableDeferred<Unit>()
        val releaseSecondGet = CompletableDeferred<Unit>()
        val postEntered = CompletableDeferred<Unit>()
        val releasePost = CompletableDeferred<Unit>()

        val gateway = object : AnalysisGateway {
            override suspend fun getPracticeAnalysis(
                kind: String?,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<PracticeAnalysisResponse> = ApiResult.Success(examDto)

            override suspend fun getCommentary(
                kind: String,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<CommentaryResponse> {
                val n = getCount.incrementAndGet()
                if (n == 2) {
                    secondGetEntered.complete(Unit)
                    releaseSecondGet.await()
                }
                return ApiResult.Success(failedDto)
            }

            override suspend fun requestCommentary(
                kind: String,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<CommentaryResponse> {
                postCount.incrementAndGet()
                postEntered.complete(Unit)
                releasePost.await()
                return ApiResult.Success(readyDto)
            }

            override suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
        }

        val vm = AnalysisViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = AnalysisRepository(gateway),
            connectivityMonitor = connectivity,
            scope = vmScope,
        )
        try {
            vm.onAppear()
            waitUntil { vm.state.value.commentaryState is AiBlockState.Failed }

            // Start a screen retry whose GET /commentary stays in flight while user triggers commentary retry.
            vm.retry()
            secondGetEntered.await()

            // Double-tap retryCommentary: must send only 1 POST and ignore the stale in-flight GET.
            vm.retryCommentary()
            vm.retryCommentary()
            postEntered.await()
            assertEquals(1, postCount.get())

            releaseSecondGet.complete(Unit)
            delay(80L)
            assertTrue(vm.state.value.commentaryState is AiBlockState.Generating)

            releasePost.complete(Unit)
            waitUntil { vm.state.value.commentaryState is AiBlockState.Ready }
            assertEquals(1, postCount.get())
        } finally {
            vm.close()
            vmScope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun commentaryPollingStretchesOnHealthyHubSignalsReadyAndStopsOnError() = runTest {
        val analysisResp = Serializer.kotlinxSerializationJson.decodeFromString(
            PracticeAnalysisResponse.serializer(),
            ContractFixtureLoader.readApiFixture("practice-analysis-200-exam.json"),
        )
        val generatingResp = Serializer.kotlinxSerializationJson.decodeFromString(
            CommentaryResponse.serializer(),
            ContractFixtureLoader.readApiFixture("practice-commentary-200-generating.json"),
        )
        val readyResp = Serializer.kotlinxSerializationJson.decodeFromString(
            CommentaryResponse.serializer(),
            ContractFixtureLoader.readApiFixture("practice-commentary-200-ready.json"),
        )

        val hub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        var commentaryCalls = 0
        var nextCommentary: ApiResult<CommentaryResponse> = ApiResult.Success(generatingResp)

        val gateway = object : AnalysisGateway {
            override suspend fun getPracticeAnalysis(
                kind: String?,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<PracticeAnalysisResponse> = ApiResult.Success(analysisResp)

            override suspend fun getCommentary(
                kind: String,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<CommentaryResponse> {
                commentaryCalls += 1
                return nextCommentary
            }

            override suspend fun requestCommentary(
                kind: String,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<CommentaryResponse> = ApiResult.Success(generatingResp)

            override suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
        }

        val vm = AnalysisViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = AnalysisRepository(gateway),
            connectivityMonitor = connectivity,
            scope = this,
            pollIntervalMillis = 2_000L,
            realtimeHub = hub,
        )
        vm.onAppear()
        runCurrent()
        assertEquals(1, commentaryCalls)
        assertTrue(vm.state.value.commentaryState is AiBlockState.Generating)

        advanceTimeBy(59_999L)
        runCurrent()
        assertEquals(1, commentaryCalls)

        nextCommentary = ApiResult.Success(readyResp)
        hub.emitSignal(RealtimeTopic.PRACTICE_COMMENTARY)
        runCurrent()
        assertEquals(2, commentaryCalls)
        assertTrue(vm.state.value.commentaryState is AiBlockState.Ready)
        hub.emitSignal(RealtimeTopic.PRACTICE_COMMENTARY)
        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(2, commentaryCalls)
        vm.close()

        val errHub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        var errCalls = 0
        nextCommentary = ApiResult.Success(generatingResp)
        val errGateway = object : AnalysisGateway {
            override suspend fun getPracticeAnalysis(
                kind: String?,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<PracticeAnalysisResponse> = ApiResult.Success(analysisResp)

            override suspend fun getCommentary(
                kind: String,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<CommentaryResponse> {
                errCalls += 1
                return nextCommentary
            }

            override suspend fun requestCommentary(
                kind: String,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<CommentaryResponse> = ApiResult.Success(generatingResp)

            override suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
        }
        val errVm = AnalysisViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = AnalysisRepository(errGateway),
            connectivityMonitor = connectivity,
            scope = this,
            pollIntervalMillis = 2_000L,
            realtimeHub = errHub,
        )
        errVm.onAppear()
        runCurrent()
        assertEquals(1, errCalls)

        nextCommentary = ApiResult.HttpFailure(503, null)
        errHub.emitSignal(RealtimeTopic.PRACTICE_COMMENTARY)
        runCurrent()
        assertEquals(2, errCalls)
        assertTrue(errVm.state.value.commentaryState is AiBlockState.Failed)

        errHub.emitSignal(RealtimeTopic.PRACTICE_COMMENTARY)
        errHub.setHealth(Health.Unhealthy(UnhealthyReason.ERROR))
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals("#15 must stay stopped after error even on late signals or unhealthy fallback", 2, errCalls)
        errVm.close()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun healthyToIdleToConnectingToUnhealthyFallsBackTo2sWithoutDisturbingNextReconnect() = runTest {
        val analysisResp = Serializer.kotlinxSerializationJson.decodeFromString(
            PracticeAnalysisResponse.serializer(),
            ContractFixtureLoader.readApiFixture("practice-analysis-200-exam.json"),
        )
        val generatingResp = Serializer.kotlinxSerializationJson.decodeFromString(
            CommentaryResponse.serializer(),
            ContractFixtureLoader.readApiFixture("practice-commentary-200-generating.json"),
        )
        val hub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        var commentaryCalls = 0
        val gateway = object : AnalysisGateway {
            override suspend fun getPracticeAnalysis(
                kind: String?,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<PracticeAnalysisResponse> = ApiResult.Success(analysisResp)

            override suspend fun getCommentary(
                kind: String,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<CommentaryResponse> {
                commentaryCalls += 1
                return ApiResult.Success(generatingResp)
            }

            override suspend fun requestCommentary(
                kind: String,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<CommentaryResponse> = ApiResult.Success(generatingResp)

            override suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
        }

        val vm = AnalysisViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = AnalysisRepository(gateway),
            connectivityMonitor = connectivity,
            scope = this,
            pollIntervalMillis = 2_000L,
            realtimeHub = hub,
        )
        vm.onAppear()
        runCurrent()
        assertEquals(1, commentaryCalls)

        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(1, commentaryCalls)

        hub.setHealth(Health.Idle)
        runCurrent()
        hub.setHealth(Health.Connecting)
        runCurrent()
        hub.setHealth(Health.Unhealthy(UnhealthyReason.ERROR))
        runCurrent()
        assertEquals("Fallback from Healthy->Idle->Connecting->Unhealthy must trigger immediate sync", 2, commentaryCalls)

        advanceTimeBy(1_999L)
        runCurrent()
        assertEquals(2, commentaryCalls)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals("Next fallback poll must run after 2s (not 60s)", 3, commentaryCalls)

        advanceTimeBy(1_000L)
        runCurrent()
        hub.setHealth(Health.Connecting)
        runCurrent()
        hub.setHealth(Health.Unhealthy(UnhealthyReason.ERROR))
        runCurrent()
        assertEquals("Subsequent Connecting->Unhealthy must not trigger extra GET", 3, commentaryCalls)

        advanceTimeBy(999L)
        runCurrent()
        assertEquals(3, commentaryCalls)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals("Subsequent reconnect must not shift the 2s poll schedule", 4, commentaryCalls)

        vm.close()
    }
}
