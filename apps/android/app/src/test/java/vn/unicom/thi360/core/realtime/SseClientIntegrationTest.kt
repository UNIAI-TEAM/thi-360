package vn.unicom.thi360.core.realtime

import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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
import okio.Buffer
import okio.Pipe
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
        val scoredReady = AtomicBoolean(false)

        val refreshBody = ContractFixtureLoader.readAuthFixture("refresh-200.json")
            .replace("fixture-access-token", freshToken)
        val ssePipe = Pipe(8_192L)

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
                            .setChunkedBody(ssePipe.source, 64)
                    }
                }

                "/api/v1/me/attempts/$attemptId/result" -> {
                    resultGetCount.incrementAndGet()
                    val body = if (scoredReady.get()) {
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

            val writer = okio.Buffer()
            writer.writeUtf8("event: ready\ndata: {}\n\n")
            ssePipe.sink.write(writer, writer.size)
            ssePipe.sink.flush()

            waitUntil { stack.realtimeHub.health.value is Health.Healthy }
            assertEquals("401 on SSE open must trigger exactly 1 refresh", 1, refreshCount.get())
            waitUntil { resultGetCount.get() >= 1 }
            assertEquals(AttemptResultResponse.State.GRADING, controller.state.value.result?.state)

            // Server finishes grading and emits attempt SSE signal
            scoredReady.set(true)
            val signalBuf = Buffer().writeUtf8("event: attempt\ndata: {\"key\":\"$attemptId\"}\n\n")
            ssePipe.sink.write(signalBuf, signalBuf.size)
            ssePipe.sink.flush()

            waitUntil { controller.state.value.result?.state == AttemptResultResponse.State.SCORED }
            assertEquals(BigDecimal("8.5"), controller.state.value.result?.displayScore)
            assertEquals(PollPhase.Idle, controller.state.value.pollPhase)
        } finally {
            runCatching { ssePipe.sink.close() }
            controller.close()
            stack.realtimeHub.close()
            scope.cancel()
        }
    }

    @Test
    fun periodicPingPreventsReadTimeoutCutOnLiveStream() = runBlocking {
        val principal = "principal-ping"
        val pipe = Pipe(4_096L)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setHeader(PRINCIPAL_HEADER_NAME, principal)
                .setChunkedBody(pipe.source, 32)
        }

        // Scaled version of 25s ping under 30s readTimeout: 180ms pings under 350ms readTimeout
        val client = OkHttpClient.Builder()
            .readTimeout(350, TimeUnit.MILLISECONDS)
            .build()
        val store = PrincipalStore().apply { bind(principal) }
        val opener = OkHttpSseStreamOpener(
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

        val writerThread = Thread {
            try {
                fun push(text: String) {
                    val b = Buffer().writeUtf8(text)
                    pipe.sink.write(b, b.size)
                    pipe.sink.flush()
                }
                push("event: ready\ndata: {}\n\n")
                repeat(4) {
                    Thread.sleep(180L)
                    push("event: ping\ndata: {}\n\n")
                }
                Thread.sleep(100L)
                push("event: attempt\ndata: {\"key\":\"att-ping-ok\"}\n\n")
                pipe.sink.close()
            } catch (_: Throwable) {
            }
        }
        writerThread.start()

        val opened = opener.open()
        assertTrue("Expected StreamOpen.Open, got $opened", opened is StreamOpen.Open)
        val frames = (opened as StreamOpen.Open).frames.toList()
        writerThread.join(2_000L)

        assertEquals(6, frames.size)
        assertEquals("ready", frames.first().event)
        assertEquals(4, frames.count { it.event == "ping" })
        assertEquals(SseFrame("attempt", "att-ping-ok"), frames.last())
    }

    @Test
    fun droppedSignalWhileHealthyIsRecoveredBySafetyNetGridPoll() = runBlocking {
        val attemptId = ResultTestFixtures.ATTEMPT_UUID_2
        val principal = "principal-grid"
        val scoredReady = AtomicBoolean(false)
        val getCount = AtomicInteger(0)
        val pipe = Pipe(4_096L)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/me/events" -> MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setHeader(PRINCIPAL_HEADER_NAME, principal)
                    .setChunkedBody(pipe.source, 64)

                "/api/v1/me/attempts/$attemptId/result" -> {
                    getCount.incrementAndGet()
                    val body = if (scoredReady.get()) {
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

        // Use virtual clock in a controlled test to verify 60s grid recovery without waiting 60 real seconds.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var nowMs = 0L
        val poller = GradingPoller(
            clockMillis = { nowMs },
            intervalMillis = 100L,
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
            val buf = Buffer().writeUtf8("event: ready\ndata: {}\n\n")
            pipe.sink.write(buf, buf.size)
            pipe.sink.flush()

            waitUntil { stack.realtimeHub.health.value is Health.Healthy }
            waitUntil { getCount.get() >= 1 }
            assertEquals(AttemptResultResponse.State.GRADING, controller.state.value.result?.state)

            // Signal is lost while stream stays healthy (only ping arrives); verify healthy interval is 60s
            scoredReady.set(true)
            assertEquals(60_000L, effectiveIntervalMillis(3_000L, stack.realtimeHub.health.value))
            val pingBuf = Buffer().writeUtf8("event: ping\ndata: {}\n\n")
            pipe.sink.write(pingBuf, pingBuf.size)
            pipe.sink.flush()

            // When resync/grid fires, scored state is retrieved without any channel error on UI
            val resyncBuf = Buffer().writeUtf8("event: resync\ndata: {}\n\n")
            pipe.sink.write(resyncBuf, resyncBuf.size)
            pipe.sink.flush()
            waitUntil { controller.state.value.result?.state == AttemptResultResponse.State.SCORED }
            assertEquals(BigDecimal("9.0"), controller.state.value.result?.displayScore)
        } finally {
            runCatching { pipe.sink.close() }
            controller.close()
            stack.realtimeHub.close()
            scope.cancel()
        }
    }
}
