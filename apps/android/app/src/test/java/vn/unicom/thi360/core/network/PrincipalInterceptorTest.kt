package vn.unicom.thi360.core.network

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import vn.unicom.thi360.core.realtime.PRINCIPAL_HEADER_NAME
import vn.unicom.thi360.core.realtime.PrincipalMismatchException
import vn.unicom.thi360.core.realtime.PrincipalStore

class PrincipalInterceptorTest {

    @get:Rule
    val testTimeout: TestRule = TestRule { base: Statement, description: Description ->
        object : Statement() {
            override fun evaluate() {
                val targetThread = Thread.currentThread()
                val done = CountDownLatch(1)
                val timedOut = AtomicBoolean(false)
                val watchdog = Thread({
                    if (!done.await(30, TimeUnit.SECONDS)) {
                        timedOut.set(true)
                        targetThread.interrupt()
                    }
                }, "test-watchdog-${description.methodName}").apply {
                    isDaemon = true
                    start()
                }
                try {
                    base.evaluate()
                } finally {
                    done.countDown()
                    watchdog.interrupt()
                    Thread.interrupted()
                }
                if (timedOut.get()) {
                    throw AssertionError("${description.methodName} exceeded 30s timeout")
                }
            }
        }
    }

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
    fun mismatchNotifiesClosesChannelDropsInFlightAndHidesOldData() {
        val store = PrincipalStore().apply { bind("principal-a") }
        val initialEpoch = store.epoch()
        val mismatchCount = AtomicInteger(0)
        store.addMismatchListener { mismatchCount.incrementAndGet() }

        val slowStarted = CountDownLatch(1)
        val releaseSlow = CountDownLatch(1)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/me/slow" -> {
                    slowStarted.countDown()
                    releaseSlow.await(5, TimeUnit.SECONDS)
                    MockResponse()
                        .setResponseCode(200)
                        .addHeader(PRINCIPAL_HEADER_NAME, "principal-a")
                        .setBody("""{"ok":true}""")
                }

                "/api/v1/me/mismatch" -> MockResponse()
                    .setResponseCode(200)
                    .addHeader(PRINCIPAL_HEADER_NAME, "principal-b")
                    .setBody("""{"user":"B"}""")

                else -> MockResponse().setResponseCode(404)
            }
        }

        val client = OkHttpClient.Builder()
            .addInterceptor(PrincipalInterceptor(store))
            .build()

        runBlocking {
            val slowDeferred = async(Dispatchers.IO) {
                runCatching {
                    client.newCall(Request.Builder().url(server.url("/api/v1/me/slow")).build()).execute().use {
                        it.body.string()
                    }
                }
            }
            assertTrue(slowStarted.await(5, TimeUnit.SECONDS))

            val mismatchResult = runCatching {
                client.newCall(Request.Builder().url(server.url("/api/v1/me/mismatch")).build()).execute().use {
                    it.body.string()
                }
            }
            assertTrue(
                "Mismatch must throw PrincipalMismatchException",
                mismatchResult.exceptionOrNull() is PrincipalMismatchException,
            )
            assertFalse((mismatchResult.exceptionOrNull() as PrincipalMismatchException).staleEpoch)
            assertEquals(1, mismatchCount.get())
            assertNull("PrincipalStore must be cleared on mismatch", store.current())
            assertTrue("Epoch must advance on mismatch", store.epoch() > initialEpoch)

            releaseSlow.countDown()
            val slowResult = slowDeferred.await()
            assertTrue(
                "In-flight response from previous epoch must be dropped",
                slowResult.exceptionOrNull() is PrincipalMismatchException,
            )
            assertTrue((slowResult.exceptionOrNull() as PrincipalMismatchException).staleEpoch)
        }
    }

    @Test
    fun samePrincipalRecheckDoesNotBumpEpochAndPublicCacheableGetsSkipPrincipalCheck() {
        val store = PrincipalStore().apply { bind("principal-a") }
        val epochBefore = store.epoch()
        val mismatchCount = AtomicInteger(0)
        store.addMismatchListener { mismatchCount.incrementAndGet() }

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/me" -> MockResponse()
                    .setResponseCode(200)
                    .addHeader(PRINCIPAL_HEADER_NAME, "principal-a")
                    .setBody("""{"id":"acc-a"}""")

                "/api/v1/appearance",
                "/api/v1/public/storefront/products",
                -> MockResponse()
                    .setResponseCode(200)
                    .addHeader(PRINCIPAL_HEADER_NAME, "principal-different")
                    .setBody("""{"public":true}""")

                else -> MockResponse().setResponseCode(404)
            }
        }

        val client = OkHttpClient.Builder()
            .addInterceptor(PrincipalInterceptor(store))
            .build()

        client.newCall(Request.Builder().url(server.url("/api/v1/me")).build()).execute().use { resp ->
            assertEquals(200, resp.code)
        }
        assertEquals("Matching principal must not bump epoch", epochBefore, store.epoch())
        assertTrue(store.bindRestoredIfUnset("principal-a"))
        assertEquals("Re-checking same principal must not bump epoch", epochBefore, store.epoch())

        client.newCall(Request.Builder().url(server.url("/api/v1/appearance")).build()).execute().use { resp ->
            assertEquals(200, resp.code)
        }
        client.newCall(Request.Builder().url(server.url("/api/v1/public/storefront/products")).build()).execute().use { resp ->
            assertEquals(200, resp.code)
        }
        assertEquals("Public cacheable GETs must skip principal comparison", 0, mismatchCount.get())
        assertEquals("principal-a", store.current())
    }

    @Test
    fun epochSwitchAToBToADropsResponseStartedDuringFirstA() {
        val store = PrincipalStore().apply { bind("principal-a") }
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                started.countDown()
                release.await(5, TimeUnit.SECONDS)
                return MockResponse()
                    .setResponseCode(200)
                    .addHeader(PRINCIPAL_HEADER_NAME, "principal-a")
                    .setBody("""{"stale":true}""")
            }
        }

        val client = OkHttpClient.Builder()
            .addInterceptor(PrincipalInterceptor(store))
            .build()

        runBlocking {
            val call = async(Dispatchers.IO) {
                runCatching {
                    client.newCall(Request.Builder().url(server.url("/api/v1/me/profile")).build()).execute().use {
                        it.body.string()
                    }
                }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))

            store.bind("principal-b")
            store.bind("principal-a")

            release.countDown()
            val result = call.await()
            val ex = result.exceptionOrNull() as? PrincipalMismatchException
            assertTrue("Response from first A epoch must be dropped after A->B->A", ex != null && ex.staleEpoch)
        }
    }
}
