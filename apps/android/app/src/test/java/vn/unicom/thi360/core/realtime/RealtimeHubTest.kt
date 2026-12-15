package vn.unicom.thi360.core.realtime

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

@OptIn(ExperimentalCoroutinesApi::class)
class RealtimeHubTest {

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

    private class FakeStreamHandle(
        val principal: String = "principal-a",
    ) {
        val channel = Channel<SseFrame>(Channel.UNLIMITED)
        var closed = false
            private set

        fun toStreamOpen(): StreamOpen.Open = StreamOpen.Open(
            principal = principal,
            frames = channel.consumeAsFlow(),
            close = {
                closed = true
                channel.close()
            },
        )

        fun send(event: String, key: String? = null) {
            channel.trySend(SseFrame(event = event, key = key))
        }

        fun sendEof() {
            channel.close()
        }
    }

    private fun TestScope.createHub(
        principalStore: PrincipalStore = PrincipalStore().apply { bind("principal-a") },
        initiallyForeground: Boolean = true,
        isSessionActive: () -> Boolean = { true },
        opener: suspend () -> StreamOpen,
    ): DefaultRealtimeHub = DefaultRealtimeHub(
        scope = backgroundScope,
        streamOpener = SseStreamOpener { opener() },
        principalStore = principalStore,
        ensurePrincipal = { principalStore.current() },
        isSessionActive = isSessionActive,
        clockMillis = { testScheduler.currentTime },
        initiallyForeground = initiallyForeground,
    )

    @Test
    fun opensOnlyWhenForegroundWithSubscriberClosesImmediatelyOnBackgroundAndBecomesHealthyOnReady() = runTest {
        var openCount = 0
        val streams = mutableListOf<FakeStreamHandle>()
        val hub = createHub(initiallyForeground = false) {
            openCount += 1
            FakeStreamHandle().also { streams += it }.toStreamOpen()
        }

        val received = mutableListOf<List<SyncReason>>()
        val sub = hub.subscribe(RealtimeTopic.ATTEMPT, "att-1") { received += it }
        runCurrent()
        assertEquals("Background must not open stream", 0, openCount)
        assertEquals(Health.Idle, hub.health.value)

        hub.onForeground()
        runCurrent()
        assertEquals(1, openCount)
        assertEquals(Health.Connecting, hub.health.value)
        assertEquals(3_000L, effectiveIntervalMillis(3_000L, hub.health.value))

        streams[0].send("ready")
        runCurrent()
        assertTrue(hub.health.value is Health.Healthy)
        assertEquals(60_000L, effectiveIntervalMillis(3_000L, hub.health.value))
        assertEquals(listOf(listOf(SyncReason.READY)), received)

        hub.onBackground()
        runCurrent()
        assertTrue("onStop/background must close stream immediately", streams[0].closed)
        assertEquals(Health.Idle, hub.health.value)

        hub.onForeground()
        runCurrent()
        assertEquals(2, openCount)
        streams[1].send("ready")
        runCurrent()
        assertTrue(hub.health.value is Health.Healthy)

        sub.close()
        runCurrent()
        assertTrue("Unsubscribing last listener closes stream", streams[1].closed)
        assertEquals(Health.Idle, hub.health.value)
        hub.close()
    }

    @Test
    fun readyTimeoutSilenceTimeoutAndBackoffSequence5s10s30s60sDeferredInBackground() = runTest {
        val openTimes = mutableListOf<Long>()
        val streams = mutableListOf<FakeStreamHandle>()
        var failWithError = false
        val hub = createHub {
            openTimes += testScheduler.currentTime
            if (failWithError) {
                throw IOException("network down")
            }
            FakeStreamHandle().also { streams += it }.toStreamOpen()
        }

        val sub = hub.subscribe(RealtimeTopic.ATTEMPT, "att-1") {}
        runCurrent()
        assertEquals(listOf(0L), openTimes)

        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(Health.Unhealthy(UnhealthyReason.READY_TIMEOUT), hub.health.value)
        assertTrue(streams[0].closed)

        failWithError = true
        advanceTimeBy(4_999L)
        runCurrent()
        assertEquals(1, openTimes.size)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(2, openTimes.size)
        assertEquals(15_000L, openTimes[1])

        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(3, openTimes.size)
        assertEquals(25_000L, openTimes[2])

        advanceTimeBy(30_000L)
        runCurrent()
        assertEquals(4, openTimes.size)
        assertEquals(55_000L, openTimes[3])

        hub.onBackground()
        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals("Background must defer reconnect", 4, openTimes.size)

        failWithError = false
        hub.onForeground()
        runCurrent()
        assertEquals(5, openTimes.size)
        streams.last().send("ready")
        runCurrent()
        assertTrue(hub.health.value is Health.Healthy)

        advanceTimeBy(50_000L)
        runCurrent()
        streams.last().send("ping")
        runCurrent()
        assertTrue(hub.health.value is Health.Healthy)

        advanceTimeBy(59_999L)
        runCurrent()
        assertTrue(hub.health.value is Health.Healthy)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(Health.Unhealthy(UnhealthyReason.SILENT), hub.health.value)

        sub.close()
        hub.close()
    }

    @Test
    fun evictedWaitsForBackgroundToForegroundAfterEventAnd403WaitsForSessionChange() = runTest {
        var openCount = 0
        val streams = mutableListOf<FakeStreamHandle>()
        var nextRejectedStatus: Int? = null
        val store = PrincipalStore().apply { bind("principal-a") }

        val hub = createHub(principalStore = store) {
            openCount += 1
            val rejected = nextRejectedStatus
            if (rejected != null) {
                StreamOpen.Rejected(rejected, "FORBIDDEN")
            } else {
                FakeStreamHandle(store.current()!!).also { streams += it }.toStreamOpen()
            }
        }

        val sub = hub.subscribe(RealtimeTopic.ATTEMPT, "att-1") {}
        runCurrent()
        streams[0].send("ready")
        runCurrent()

        streams[0].send("evicted")
        runCurrent()
        assertEquals(Health.Unhealthy(UnhealthyReason.EVICTED), hub.health.value)
        assertEquals(1, openCount)

        advanceTimeBy(180_000L)
        runCurrent()
        assertEquals("Evicted must not reconnect on backoff while staying foreground", 1, openCount)

        hub.onForeground()
        runCurrent()
        assertEquals(1, openCount)

        hub.onBackground()
        runCurrent()
        nextRejectedStatus = 403
        hub.onForeground()
        runCurrent()
        assertEquals(2, openCount)
        assertEquals(Health.Unhealthy(UnhealthyReason.FORBIDDEN), hub.health.value)

        advanceTimeBy(180_000L)
        runCurrent()
        hub.onBackground()
        hub.onForeground()
        runCurrent()
        assertEquals("403 must not reconnect until session epoch changes", 2, openCount)

        nextRejectedStatus = null
        store.bind("principal-b")
        runCurrent()
        assertEquals(3, openCount)
        streams.last().send("ready")
        runCurrent()
        assertTrue(hub.health.value is Health.Healthy)

        sub.close()
        hub.close()
    }

    @Test
    fun resyncMatchingKeysWrongKeysStoppedSubscriberAndSyncGateCoalescing() = runTest {
        val stream = FakeStreamHandle()
        val hub = createHub { stream.toStreamOpen() }

        val reasonsA = mutableListOf<List<SyncReason>>()
        val reasonsB = mutableListOf<List<SyncReason>>()
        val subA = hub.subscribe(RealtimeTopic.ATTEMPT, "att-A") { reasonsA += it }
        val subB = hub.subscribe(RealtimeTopic.ATTEMPT, "att-B") { reasonsB += it }
        runCurrent()

        stream.send("ready")
        runCurrent()
        assertEquals(1, reasonsA.size)
        assertEquals(1, reasonsB.size)

        stream.send("attempt", key = "att-A")
        runCurrent()
        assertEquals(2, reasonsA.size)
        assertEquals(1, reasonsB.size)

        stream.send("resync")
        runCurrent()
        assertEquals(3, reasonsA.size)
        assertEquals(2, reasonsB.size)
        assertEquals(listOf(SyncReason.RESYNC), reasonsA.last())
        assertEquals(listOf(SyncReason.RESYNC), reasonsB.last())

        subB.close()
        stream.send("attempt", key = "att-B")
        stream.send("resync")
        runCurrent()
        assertEquals(2, reasonsB.size)

        val firstGetGate = CompletableDeferred<Unit>()
        val getCalls = AtomicInteger(0)
        val syncGate = SyncGate(
            scope = this,
            onLoad = { _, _ ->
                val n = getCalls.incrementAndGet()
                if (n == 1) {
                    firstGetGate.await()
                }
            },
        )
        val subGate = hub.subscribe(RealtimeTopic.LEARNER_BELL, null) { syncGate.request(it) }

        stream.send("learner.bell")
        runCurrent()
        assertEquals(1, getCalls.get())

        stream.send("learner.bell")
        hub.notifyPush()
        stream.send("resync")
        runCurrent()
        assertEquals("Still only 1 GET in flight", 1, getCalls.get())

        firstGetGate.complete(Unit)
        runCurrent()
        assertEquals("Multiple in-flight reasons must coalesce into exactly 1 catch-up GET", 2, getCalls.get())

        syncGate.close()
        subGate.close()
        subA.close()
        hub.close()
    }

    @Test
    fun accessExpiryEofReconnectsAnd401SessionLossStopsHub() = runTest {
        var openCount = 0
        val streams = mutableListOf<FakeStreamHandle>()
        var reject401 = false
        val hub = createHub {
            openCount += 1
            if (reject401) {
                StreamOpen.Rejected(401, "UNAUTHORIZED")
            } else {
                FakeStreamHandle().also { streams += it }.toStreamOpen()
            }
        }

        val sub = hub.subscribe(RealtimeTopic.ATTEMPT, "att-1") {}
        runCurrent()
        streams[0].send("ready")
        runCurrent()
        assertTrue(hub.health.value is Health.Healthy)

        streams[0].sendEof()
        runCurrent()
        assertEquals(Health.Unhealthy(UnhealthyReason.EOF), hub.health.value)

        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(2, openCount)
        streams[1].send("ready")
        runCurrent()
        assertTrue(hub.health.value is Health.Healthy)

        reject401 = true
        streams[1].sendEof()
        runCurrent()
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(3, openCount)
        assertTrue(hub.sessionStopped.value)

        advanceTimeBy(300_000L)
        runCurrent()
        assertEquals("Real 401 must stop reconnects", 3, openCount)

        sub.close()
        hub.close()
    }

    @Test
    fun transientMeFailureRetriesWithBackoffWhileOldServer200WithoutPrincipalStaysIdle() = runTest {
        // Case 1: Transient /me 503 retries on backoff schedule (5s) then opens healthy stream.
        val store1 = PrincipalStore()
        var resolveCalls1 = 0
        var openCalls1 = 0
        val streams1 = mutableListOf<FakeStreamHandle>()
        val hub1 = DefaultRealtimeHub(
            scope = backgroundScope,
            streamOpener = SseStreamOpener {
                openCalls1 += 1
                FakeStreamHandle().also { streams1 += it }.toStreamOpen()
            },
            principalStore = store1,
            resolvePrincipal = {
                resolveCalls1 += 1
                if (resolveCalls1 == 1) {
                    PrincipalResolution.TransientFailure
                } else {
                    store1.bindRestoredIfUnset("p-recovered")
                    PrincipalResolution.Resolved("p-recovered")
                }
            },
            clockMillis = { testScheduler.currentTime },
        )
        val sub1 = hub1.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        runCurrent()
        assertEquals(1, resolveCalls1)
        assertEquals(0, openCalls1)

        advanceTimeBy(4_999L)
        runCurrent()
        assertEquals(1, resolveCalls1)
        assertEquals(0, openCalls1)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(2, resolveCalls1)
        assertEquals(1, openCalls1)
        streams1[0].send("ready")
        runCurrent()
        assertTrue(hub1.health.value is Health.Healthy)
        sub1.close()
        hub1.close()

        // Case 2: Old server returning 200 without Thi360-Principal stays Idle without /me spam.
        val store2 = PrincipalStore()
        var resolveCalls2 = 0
        var openCalls2 = 0
        val hub2 = DefaultRealtimeHub(
            scope = backgroundScope,
            streamOpener = SseStreamOpener {
                openCalls2 += 1
                FakeStreamHandle().toStreamOpen()
            },
            principalStore = store2,
            resolvePrincipal = {
                resolveCalls2 += 1
                PrincipalResolution.Unsupported
            },
            clockMillis = { testScheduler.currentTime },
        )
        val sub2 = hub2.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        runCurrent()
        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals("Old server without SSE must not spam /me", 1, resolveCalls2)
        assertEquals(0, openCalls2)
        assertEquals(Health.Idle, hub2.health.value)
        sub2.close()
        hub2.close()
    }

    @Test
    fun outOfOrderSessionLifecycleDeliveryNeverRevertsStoppedOrClosesHealthyStream() = runTest {
        val listeners = CopyOnWriteArrayList<(RealtimeSessionSnapshot) -> Unit>()
        var currentSnapshot = RealtimeSessionSnapshot(RealtimeSessionStatus.ACTIVE, generation = 1L)
        val source = object : SessionLifecycleSource {
            override val current: RealtimeSessionSnapshot
                get() = currentSnapshot

            override fun addListener(listener: (RealtimeSessionSnapshot) -> Unit): Closeable {
                listeners.add(listener)
                return Closeable { listeners.remove(listener) }
            }
        }

        val store = PrincipalStore().apply { bind("principal-a") }
        var openCount = 0
        val streams = mutableListOf<FakeStreamHandle>()
        val hub = DefaultRealtimeHub(
            scope = backgroundScope,
            streamOpener = SseStreamOpener {
                openCount += 1
                FakeStreamHandle().also { streams += it }.toStreamOpen()
            },
            principalStore = store,
            sessionLifecycle = source,
            clockMillis = { testScheduler.currentTime },
        )
        val sub = hub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        try {
            runCurrent()
            assertEquals(1, openCount)
            streams[0].send("ready")
            runCurrent()
            assertTrue(hub.health.value is Health.Healthy)

            // 1. Out-of-order SIGNED_OUT(gen=2) followed by stale ACTIVE(gen=1).
            val signedOut = RealtimeSessionSnapshot(RealtimeSessionStatus.SIGNED_OUT, generation = 2L)
            currentSnapshot = signedOut
            listeners.forEach { it(signedOut) }
            runCurrent()
            assertTrue(hub.sessionStopped.value)
            assertTrue(streams[0].closed)

            val staleActive = RealtimeSessionSnapshot(RealtimeSessionStatus.ACTIVE, generation = 1L)
            listeners.forEach { it(staleActive) }
            runCurrent()
            assertTrue(
                "Stale ACTIVE(gen=1) after SIGNED_OUT(gen=2) must never clear sessionStopped",
                hub.sessionStopped.value,
            )
            assertEquals("Stale ACTIVE(gen=1) must not reopen stream", 1, openCount)

            // 2. Active gen=3 healthy, followed by stale LOCKED(gen=3) while current is ACTIVE(gen=3).
            val activeGen3 = RealtimeSessionSnapshot(RealtimeSessionStatus.ACTIVE, generation = 3L)
            currentSnapshot = activeGen3
            listeners.forEach { it(activeGen3) }
            runCurrent()
            assertEquals(2, openCount)
            streams[1].send("ready")
            runCurrent()
            assertTrue(hub.health.value is Health.Healthy)

            val staleLocked = RealtimeSessionSnapshot(RealtimeSessionStatus.LOCKED, generation = 3L)
            listeners.forEach { it(staleLocked) }
            runCurrent()
            assertTrue(
                "Stale LOCKED(gen=3) while current is ACTIVE(gen=3) must not close healthy stream, was ${hub.health.value}",
                hub.health.value is Health.Healthy,
            )
            assertFalse("Healthy stream must remain open after stale LOCKED callback", streams[1].closed)
        } finally {
            sub.close()
            hub.close()
        }
    }
}
