package vn.unicom.thi360.core.realtime

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UnknownRealtimeEventTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun unknownEventAndExtraFieldsAreIgnoredWithoutClosingStream() = runBlocking {
        val ssePayload = buildString {
            append("event: ready\n")
            append("data: {}\n\n")
            append("event: future.unknown.topic\n")
            append("data: {\"key\":\"x-1\",\"futureField\":true}\n\n")
            append("event: attempt\n")
            append("data: not-valid-json\n\n")
            append("event: learner.bell\n")
            append("data: {\"key\":\"n-1\",\"extraField\":123}\n\n")
        }

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setHeader(PRINCIPAL_HEADER_NAME, "principal-a")
                .setBody(Buffer().writeUtf8(ssePayload)),
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val principalStore = PrincipalStore().apply { bind("principal-a") }
        val client = OkHttpClient()
        val opener = OkHttpSseStreamOpener(
            callFactory = {
                client.newCall(
                    Request.Builder()
                        .url(server.url("/api/v1/me/events"))
                        .get()
                        .build(),
                )
            },
            principalStore = principalStore,
        )
        val hub = DefaultRealtimeHub(
            scope = scope,
            streamOpener = opener,
            principalStore = principalStore,
            ensurePrincipal = { "principal-a" },
            isSessionActive = { true },
            initiallyForeground = true,
        )

        val bellSignals = CopyOnWriteArrayList<List<SyncReason>>()
        val sub = hub.subscribe(RealtimeTopic.LEARNER_BELL, null) { bellSignals += it }
        try {
            val deadline = System.currentTimeMillis() + 5_000L
            while (bellSignals.flatten().none { it == SyncReason.SIGNAL } && System.currentTimeMillis() < deadline) {
                delay(20L)
            }
            assertTrue(
                "Valid learner.bell signal after unknown SSE event must still be delivered, got $bellSignals",
                bellSignals.flatten().any { it == SyncReason.SIGNAL },
            )
            assertEquals("Only one SSE connection should be needed without closing on unknown events", 1, server.requestCount)
        } finally {
            sub.close()
            hub.close()
            scope.cancel()
        }
    }
}
