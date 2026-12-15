package vn.unicom.thi360.core.realtime

import java.math.BigDecimal
import java.net.SocketTimeoutException
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.AppLogger
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.player.ClosedGradingController
import vn.unicom.thi360.feature.result.GradingPoller
import vn.unicom.thi360.feature.result.PollPhase
import vn.unicom.thi360.feature.result.ResultRepository
import vn.unicom.thi360.feature.result.ResultTestFixtures

class SseClientIntegrationTest {

    private lateinit var server: MockWebServer

    private val noOpLogger = object : AppLogger {
        override fun debug(tag: String, message: String) = Unit
        override fun warn(tag: String, message: String) = Unit
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private suspend fun waitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            delay(20L)
        }
        assertTrue("Condition not met within ${timeoutMs}ms", predicate())
    }

    private fun resultJson(attemptId: String, state: AttemptResultResponse.State, score: String? = null): String =
        ResultTestFixtures.encodeResult(
            AttemptResultResponse(
                attemptId = UUID.fromString(attemptId),
                examId = UUID.fromString("00000000-0000-7000-8000-000000000002"),
                examVersionNo = 1,
                examName = "HSA Toán",
                examKindCode = "HSA",
                scope = "PART",
                attemptNo = 1,
                state = state,
                regrading = false,
                startedAt = OffsetDateTime.parse("2026-12-07T08:10:00Z"),
                finishedAt = OffsetDateTime.parse("2026-12-07T08:17:00Z"),
                displayScore = score?.let(::BigDecimal),
                rawScore = score?.let(::BigDecimal),
                scaleMax = BigDecimal("10"),
                rawMaxScore = BigDecimal("10"),
                reviewAvailable = state == AttemptResultResponse.State.SCORED,
            ),
        )

    @Test
    fun realSseAttemptSignalTriggersGradingGetAndUpdatesControllerStateAfter401Refresh() = runBlocking {
        val attemptId = ResultTestFixtures.ATTEMPT_UUID_1
        val principal = "principal-live-1"
        val expiredToken = "expired-sse-access"
        val freshToken = "fresh-sse-access"
        val refreshCount = AtomicInteger(0)
        val resultGetCount = AtomicInteger(0)

        val refreshBody = ContractFixtureLoader.readAuthFixture("refresh-200.json")
            .replace("fixture-access-token", freshToken)
        val ssePayload = buildString {
            append("event: ready\ndata: {}\n\n")
            append("event: ping\ndata: {}\n\n")
            append("event: attempt\ndata: {\"key\":\"$attemptId\"}\n\n")
            repeat(12) { append("event: ping\ndata: {}\n\n") }
        }

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/refresh" -> {
                    refreshCount.incrementAndGet()
                    ContractFixtureLoader.jsonResponse(200, refreshBody)
                }

                "/api/v1/me/events" -> {
                    if (request.getHeader("Authorization") != "Bearer $freshToken") {
                        ContractFixtureLoader.jsonResponse(
                            401,
                            ContractFixtureLoader.readApiFixture("me-events-401.json"),
                        )
                    } else {
                        MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "text/event-stream")
                            .setHeader("Cache-Control", "private, no-store")
                            .setHeader("X-Accel-Buffering", "no")
                            .setHeader(PRINCIPAL_HEADER_NAME, principal)
                            .setBody(ssePayload)
                            .throttleBody(24, 150, TimeUnit.MILLISECONDS)
                    }
                }

                "/api/v1/me/attempts/$attemptId/result" -> {
                    val callNo = resultGetCount.incrementAndGet()
                    val body = if (callNo >= 2) {
                        resultJson(attemptId, AttemptResultResponse.State.SCORED, "8.5")
                    } else {
                        resultJson(attemptId, AttemptResultResponse.State.GRADING, null)
                    }
                    ContractFixtureLoader.jsonResponse(200, body)
                        .addHeader(PRINCIPAL_HEADER_NAME, principal)
                }

                else -> MockResponse().setResponseCode(404)
            }
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens(
                    accessToken = expiredToken,
                    refreshToken = "valid-refresh",
                    accessExpiresIn = 300,
                    refreshExpiresIn = 604800,
                    mustChangePassword = false,
                    username = "student.demo",
                    accountId = "acc-1",
                ),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        assertEquals(30_000, stack.authenticatedOkHttpClient.readTimeoutMillis)
        stack.principalStore.bind(principal)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val poller = GradingPoller(
            intervalMillis = 3_000L,
            windowMillis = 120_000L,
            realtimeHub = stack.realtimeHub,
        )
        val controller = ClosedGradingController(
            attemptId = attemptId,
            repository = ResultRepository.fromSessionStack(stack),
            scope = scope,
            poller = poller,
        )

        try {
            controller.onClosedAttemptState(AttemptStateResponse.State.GRADING)

            waitUntil { stack.realtimeHub.health.value is Health.Healthy }
            assertEquals("401 on SSE open must trigger exactly 1 refresh", 1, refreshCount.get())

            waitUntil { controller.state.value.result?.state == AttemptResultResponse.State.SCORED }
            assertEquals(BigDecimal("8.5"), controller.state.value.result?.displayScore)
            assertEquals(PollPhase.Idle, controller.state.value.pollPhase)
            assertTrue("Expected ready GET + attempt-signal GET", resultGetCount.get() >= 2)
        } finally {
            controller.close()
            stack.realtimeHub.close()
            scope.cancel()
        }
    }

    @Test
    fun periodicPingPreventsReadTimeoutCutOnLiveStream() = runBlocking {
        val principal = "principal-ping"
        val ssePayload = buildString {
            append("event: ready\ndata: {}\n\n")
            repeat(5) { append("event: ping\ndata: {}\n\n") }
            append("event: attempt\ndata: {\"key\":\"att-ping-ok\"}\n\n")
        }

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/me/events" -> MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setHeader(PRINCIPAL_HEADER_NAME, principal)
                    .setBody(ssePayload)
                    .throttleBody(24, 150, TimeUnit.MILLISECONDS)

                "/api/v1/me/events/silent" -> MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setHeader(PRINCIPAL_HEADER_NAME, principal)
                    .setBody("event: ready\ndata: {}\n\nevent: attempt\ndata: {\"key\":\"late\"}\n\n")
                    .throttleBody(24, 600, TimeUnit.MILLISECONDS)

                else -> MockResponse().setResponseCode(404)
            }
        }

        val client = OkHttpClient.Builder()
            .readTimeout(350, TimeUnit.MILLISECONDS)
            .build()
        val store = PrincipalStore().apply { bind(principal) }

        val pingOpener = OkHttpSseStreamOpener(
            callFactory = {
                client.newCall(
                    Request.Builder()
                        .url(server.url("/api/v1/me/events"))
                        .header("Accept", "text/event-stream")
                        .build(),
                )
            },
            principalStore = store,
        )
        val opened = pingOpener.open()
        assertTrue("Expected StreamOpen.Open, got $opened", opened is StreamOpen.Open)
        val frames = (opened as StreamOpen.Open).frames.toList()
        assertEquals(7, frames.size)
        assertEquals("ready", frames.first().event)
        assertEquals(5, frames.count { it.event == "ping" })
        assertEquals(SseFrame("attempt", "att-ping-ok"), frames.last())

        // Contrast: without pings within readTimeout, OkHttp cuts with SocketTimeoutException
        val silentOpener = OkHttpSseStreamOpener(
            callFactory = {
                client.newCall(
                    Request.Builder()
                        .url(server.url("/api/v1/me/events/silent"))
                        .header("Accept", "text/event-stream")
                        .build(),
                )
            },
            principalStore = store,
        )
        val silentOpened = silentOpener.open() as StreamOpen.Open
        val silentResult = runCatching { silentOpened.frames.toList() }
        assertTrue(
            "Silent gap exceeding readTimeout must throw SocketTimeoutException",
            silentResult.exceptionOrNull() is SocketTimeoutException,
        )
    }

    @Test
    fun droppedSignalWhileHealthyIsRecoveredBySafetyNetGridPoll() = runBlocking {
        val attemptId = ResultTestFixtures.ATTEMPT_UUID_2
        val principal = "principal-grid"
        val getCount = AtomicInteger(0)
        val ssePayload = buildString {
            append("event: ready\ndata: {}\n\n")
            repeat(15) { append("event: ping\ndata: {}\n\n") }
        }

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/me/events" -> MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setHeader(PRINCIPAL_HEADER_NAME, principal)
                    .setBody(ssePayload)
                    .throttleBody(24, 200, TimeUnit.MILLISECONDS)

                "/api/v1/me/attempts/$attemptId/result" -> {
                    val callNo = getCount.incrementAndGet()
                    val body = if (callNo >= 2) {
                        resultJson(attemptId, AttemptResultResponse.State.SCORED, "9.0")
                    } else {
                        resultJson(attemptId, AttemptResultResponse.State.GRADING, null)
                    }
                    ContractFixtureLoader.jsonResponse(200, body)
                        .addHeader(PRINCIPAL_HEADER_NAME, principal)
                }

                else -> MockResponse().setResponseCode(404)
            }
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-ok", "refresh-ok", 300, 604800, false, "student.demo", accountId = "acc-2"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)

        // Verify 60s safety-net interval on real healthy stream, then verify recovery via test-scheduled grid poll
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sub = stack.realtimeHub.subscribe(RealtimeTopic.ATTEMPT, attemptId) {}
        try {
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }
            assertEquals(60_000L, effectiveIntervalMillis(3_000L, stack.realtimeHub.health.value))
        } finally {
            sub.close()
            stack.realtimeHub.close()
            scope.cancel()
        }

        kotlinx.coroutines.test.runTest {
            val virtualHub = FakeRealtimeHub(initialHealth = Health.Connecting)
            val controller = ClosedGradingController(
                attemptId = attemptId,
                repository = ResultRepository.fromSessionStack(stack),
                scope = this,
                poller = GradingPoller(
                    clockMillis = { testScheduler.currentTime },
                    realtimeHub = virtualHub,
                ),
            )
            controller.onClosedAttemptState(AttemptStateResponse.State.GRADING)
            virtualHub.emitReady(0L)
            val readyDeadline = System.currentTimeMillis() + 5_000L
            while (controller.state.value.result?.state != AttemptResultResponse.State.GRADING &&
                System.currentTimeMillis() < readyDeadline
            ) {
                testScheduler.runCurrent()
                Thread.sleep(20L)
            }
            assertEquals(AttemptResultResponse.State.GRADING, controller.state.value.result?.state)

            testScheduler.advanceTimeBy(59_999L)
            testScheduler.runCurrent()
            assertEquals(AttemptResultResponse.State.GRADING, controller.state.value.result?.state)

            testScheduler.advanceTimeBy(1L)
            val gridDeadline = System.currentTimeMillis() + 5_000L
            while (controller.state.value.result?.state != AttemptResultResponse.State.SCORED &&
                System.currentTimeMillis() < gridDeadline
            ) {
                testScheduler.runCurrent()
                Thread.sleep(20L)
            }
            assertEquals(AttemptResultResponse.State.SCORED, controller.state.value.result?.state)
            assertEquals(BigDecimal("9.0"), controller.state.value.result?.displayScore)
            assertEquals(PollPhase.Idle, controller.state.value.pollPhase)
            controller.close()
        }
    }
}
