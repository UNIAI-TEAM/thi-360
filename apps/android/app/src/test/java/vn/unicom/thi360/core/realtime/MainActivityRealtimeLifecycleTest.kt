package vn.unicom.thi360.core.realtime

import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import vn.unicom.thi360.MainActivity
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.appearance.AppearanceCache
import vn.unicom.thi360.core.appearance.AppearanceFetchResponse
import vn.unicom.thi360.core.appearance.AppearanceRemoteSource
import vn.unicom.thi360.core.appearance.AppearanceRepository
import vn.unicom.thi360.core.appearance.CachedAppearance
import vn.unicom.thi360.core.appearance.PaletteApplicationTest
import vn.unicom.thi360.core.biometric.BiometricAvailability
import vn.unicom.thi360.core.biometric.BiometricController
import vn.unicom.thi360.core.biometric.FakeBiometricAvailabilityChecker
import vn.unicom.thi360.core.biometric.FakeBiometricVault
import vn.unicom.thi360.core.biometric.InMemoryBiometricPromptMemoryStore
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.AppLogger
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView
import vn.unicom.thi360.core.network.generated.model.UnreadNotificationCountResponse
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.notifications.NotificationBellViewModel
import vn.unicom.thi360.feature.notifications.NotificationGateway
import vn.unicom.thi360.feature.notifications.NotificationItem
import vn.unicom.thi360.feature.notifications.NotificationRepository

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h844dp")
class MainActivityRealtimeLifecycleTest {

    @get:Rule
    val mainThreadTimeout: TestRule = TestRule { base: Statement, description: Description ->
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

    private lateinit var app: Thi360Application
    private lateinit var server: MockWebServer

    private val noOpLogger = object : AppLogger {
        override fun debug(tag: String, message: String) = Unit
        override fun warn(tag: String, message: String) = Unit
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        AppSessionContainer.setTestStack(app, null)
        app.setTestOverrides(appearanceRepository = null, biometricController = null)
        server.shutdown()
    }

    private fun createAppearanceRepo(): AppearanceRepository = AppearanceRepository(
        remoteSource = object : AppearanceRemoteSource {
            override suspend fun fetch(ifNoneMatch: String?): AppearanceFetchResponse =
                AppearanceFetchResponse.Ok(PaletteApplicationTest.NAVY_TEAL_JSON, "\"1\"")
        },
        cache = object : AppearanceCache {
            private var stored: CachedAppearance? = null
            override fun read(): CachedAppearance? = stored
            override fun write(snapshot: CachedAppearance) {
                stored = snapshot
            }
        },
        clockMillis = SystemClock::elapsedRealtime,
    )

    private fun drainMainLooper() {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
    }

    private fun waitUntil(timeoutMs: Long = 4_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            drainMainLooper()
            Thread.sleep(20L)
        }
        assertTrue("Condition not met within ${timeoutMs}ms", predicate())
    }

    private fun ssePayload(): String = buildString {
        append("event: ready\ndata: {}\n\n")
        repeat(40) { append("event: ping\ndata: {}\n\n") }
    }

    @Test
    fun overlappingMainActivitiesKeepHubForegroundUntilLastStopsAndDestroys() {
        val principal = "principal-overlap"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/refresh" -> ContractFixtureLoader.jsonResponse(
                    200,
                    ContractFixtureLoader.readAuthFixture("refresh-200.json"),
                )

                "/api/v1/me/events" -> MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setHeader(PRINCIPAL_HEADER_NAME, principal)
                    .setBody(ssePayload())
                    .throttleBody(24, 150, TimeUnit.MILLISECONDS)

                else -> MockResponse().setResponseCode(404)
            }
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.overlap", accountId = "acc-1"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)
        app.setTestOverrides(appearanceRepository = createAppearanceRepo())
        AppSessionContainer.setTestStack(app, stack)

        val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        val controller1 = Robolectric.buildActivity(MainActivity::class.java).setup()
        var controller1Destroyed = false
        var controller2: org.robolectric.android.controller.ActivityController<MainActivity>? = null
        var controller2Destroyed = false
        try {
            drainMainLooper()
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }

            controller2 = Robolectric.buildActivity(MainActivity::class.java).setup()
            drainMainLooper()

            controller1.pause().stop().destroy()
            controller1Destroyed = true
            drainMainLooper()

            assertTrue(
                "Stopping Activity #1 while Activity #2 is foreground must keep realtimeHub Healthy, was ${stack.realtimeHub.health.value}",
                stack.realtimeHub.health.value is Health.Healthy,
            )

            // Newly constructed screen after Activity #1 destroys must still attach to live hub.
            val unreadGets = AtomicInteger(0)
            val bellScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val bellVm = NotificationBellViewModel(
                repository = NotificationRepository(
                    object : NotificationGateway {
                        override suspend fun getUnreadCount(): ApiResult<UnreadNotificationCountResponse> {
                            unreadGets.incrementAndGet()
                            return ApiResult.Success(UnreadNotificationCountResponse(count = 1L))
                        }

                        override suspend fun list(page: Int, size: Int): ApiResult<PageResponseStudentNotificationView> =
                            ApiResult.Success(PageResponseStudentNotificationView(emptyList(), page, size, 0L, 1))

                        override suspend fun getById(id: UUID): ApiResult<NotificationItem> = error("unused")
                        override suspend fun markRead(id: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
                        override suspend fun markAllRead(): ApiResult<Unit> = ApiResult.Success(Unit)
                    },
                ),
                connectivityMonitor = MutableConnectivityMonitor(initialOnline = true),
                scope = bellScope,
                pollIntervalMillis = 60_000L,
            )
            try {
                bellVm.startUnreadPolling()
                waitUntil { unreadGets.get() >= 1 }
                val countAfterStart = unreadGets.get()
                stack.realtimeHub.notifyPush()
                waitUntil { unreadGets.get() > countAfterStart }
            } finally {
                bellVm.close()
                bellScope.cancel()
            }

            controller2.pause().stop().destroy()
            controller2Destroyed = true
            drainMainLooper()
            assertEquals(Health.Idle, stack.realtimeHub.health.value)
        } finally {
            if (!controller1Destroyed) runCatching { controller1.pause().stop().destroy() }
            if (!controller2Destroyed) runCatching { controller2?.pause()?.stop()?.destroy() }
            sub.close()
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }

    @Test
    fun foregroundBiometricLockOnStartDoesNotOpenSseStream() {
        val principal = "principal-biometric"
        val sseOpenAttempts = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/refresh" -> ContractFixtureLoader.jsonResponse(
                    200,
                    ContractFixtureLoader.readAuthFixture("refresh-200.json"),
                )

                "/api/v1/me/events" -> {
                    sseOpenAttempts.incrementAndGet()
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "text/event-stream")
                        .setHeader(PRINCIPAL_HEADER_NAME, principal)
                        .setBody(ssePayload())
                        .throttleBody(24, 50, TimeUnit.MILLISECONDS)
                }

                else -> MockResponse().setResponseCode(404)
            }
        }

        val biometricController = BiometricController(
            availabilityChecker = FakeBiometricAvailabilityChecker(BiometricAvailability.Available),
            vault = FakeBiometricVault(initialWrappedToken = "refresh-bio"),
            promptMemoryStore = InMemoryBiometricPromptMemoryStore(),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-bio", "refresh-bio", 300, 604800, false, "student.bio", accountId = "acc-bio"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            onSessionCleared = { biometricController.clearForSessionEnd() },
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)
        app.setTestOverrides(
            appearanceRepository = createAppearanceRepo(),
            biometricController = biometricController,
        )
        AppSessionContainer.setTestStack(app, stack)

        val sub = stack.realtimeHub.subscribe(RealtimeTopic.PRACTICE_COMMENTARY, null) {}
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        var destroyed = false
        try {
            drainMainLooper()
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }

            controller.pause().stop()
            drainMainLooper()
            assertEquals(Health.Idle, stack.realtimeHub.health.value)

            biometricController.onAppBackgrounded(SystemClock.elapsedRealtime() - 6L * 60_000L)
            val opensBeforeForeground = sseOpenAttempts.get()

            controller.start()
            Thread.sleep(200L)

            assertTrue(stack.sessionManager.state.value is SessionState.Locked)
            assertEquals(
                "MainActivity.onStart must lock session BEFORE foregrounding realtimeHub so no SSE opens",
                opensBeforeForeground,
                sseOpenAttempts.get(),
            )
            controller.stop().destroy()
            destroyed = true
        } finally {
            if (!destroyed) runCatching { controller.stop().destroy() }
            sub.close()
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }

    @Test
    fun configChangeRecreatedActivityDestroyedBeforeOnStartBackgroundsHub() {
        val principal = "principal-cfg-destroy"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/me/events" -> MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setHeader(PRINCIPAL_HEADER_NAME, principal)
                    .setBody(ssePayload())
                    .throttleBody(24, 150, TimeUnit.MILLISECONDS)

                else -> MockResponse().setResponseCode(404)
            }
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-cfg", "refresh-cfg", 300, 604800, false, "student.cfg", accountId = "acc-cfg"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)
        AppSessionContainer.setTestStack(app, stack)

        val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        val owner1 = Any()
        val owner2 = Any()
        try {
            AppSessionContainer.onActivityAttached(owner1, stack.realtimeHub)
            AppSessionContainer.onActivityStarted(owner1, stack.realtimeHub)
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }

            // Activity #1 detaches for configuration change without backgrounding hub.
            AppSessionContainer.onActivityDetached(owner1, notifyBackground = false)
            assertTrue(stack.realtimeHub.health.value is Health.Healthy)

            // Activity #2 attaches in onCreate() then is destroyed before reaching onStart().
            AppSessionContainer.onActivityAttached(owner2, stack.realtimeHub)
            AppSessionContainer.onActivityDetached(owner2, notifyBackground = true)

            assertEquals(
                "Destroying recreated Activity #2 before onStart() must background hub to Idle",
                Health.Idle,
                stack.realtimeHub.health.value,
            )
            assertNull(AppSessionContainer.currentRealtimeHubOrNull())
        } finally {
            sub.close()
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }

    @Test
    fun configChangeRecreatedActivityDestroyedBeforeOnStartWithStoppedBackstackActivityBackgroundsHub() {
        val principal = "principal-cfg-backstack"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/me/events" -> MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setHeader(PRINCIPAL_HEADER_NAME, principal)
                    .setBody(ssePayload())
                    .throttleBody(24, 150, TimeUnit.MILLISECONDS)

                else -> MockResponse().setResponseCode(404)
            }
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-cfg2", "refresh-cfg2", 300, 604800, false, "student.cfg2", accountId = "acc-cfg2"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)
        AppSessionContainer.setTestStack(app, stack)

        val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        val backOwner = Any()
        val topOwner = Any()
        val recreatedOwner = Any()
        try {
            AppSessionContainer.onActivityAttached(backOwner, stack.realtimeHub)
            AppSessionContainer.onActivityStarted(backOwner, stack.realtimeHub)
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }
            AppSessionContainer.onActivityStopped(backOwner)
            assertEquals(Health.Idle, stack.realtimeHub.health.value)

            AppSessionContainer.onActivityAttached(topOwner, stack.realtimeHub)
            AppSessionContainer.onActivityStarted(topOwner, stack.realtimeHub)
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }

            AppSessionContainer.onActivityDetached(topOwner, notifyBackground = false)
            assertTrue(stack.realtimeHub.health.value is Health.Healthy)

            AppSessionContainer.onActivityAttached(recreatedOwner, stack.realtimeHub)
            AppSessionContainer.onActivityDetached(recreatedOwner, notifyBackground = true)

            assertEquals(
                "Destroying recreated Activity before onStart() must background hub even with a stopped backstack Activity",
                Health.Idle,
                stack.realtimeHub.health.value,
            )
            assertSame(stack.realtimeHub, AppSessionContainer.currentRealtimeHubOrNull())
        } finally {
            AppSessionContainer.onActivityDetached(backOwner, notifyBackground = true)
            sub.close()
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }

    @Test
    fun backgroundInitializedSessionStackStaysIdleUntilActivityStarts() {
        val principal = "principal-bg-init"
        val sseOpenAttempts = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/me/events" -> {
                    sseOpenAttempts.incrementAndGet()
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "text/event-stream")
                        .setHeader(PRINCIPAL_HEADER_NAME, principal)
                        .setBody(ssePayload())
                        .throttleBody(24, 150, TimeUnit.MILLISECONDS)
                }

                else -> MockResponse().setResponseCode(404)
            }
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-bg", "refresh-bg", 300, 604800, false, "student.bg", accountId = "acc-bg"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
            realtimeInitiallyForeground = false,
        )
        stack.principalStore.bind(principal)
        AppSessionContainer.setTestStack(app, stack)

        val owner = Any()
        val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        try {
            AppSessionContainer.onActivityAttached(owner, stack.realtimeHub)
            Thread.sleep(150L)
            assertEquals("Hub initialized in background must not open SSE before onActivityStarted", 0, sseOpenAttempts.get())
            assertEquals(Health.Idle, stack.realtimeHub.health.value)

            AppSessionContainer.onActivityStarted(owner, stack.realtimeHub)
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }
            assertTrue(sseOpenAttempts.get() >= 1)

            AppSessionContainer.onActivityStopped(owner)
            assertEquals(Health.Idle, stack.realtimeHub.health.value)
        } finally {
            AppSessionContainer.onActivityDetached(owner, notifyBackground = true)
            sub.close()
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }

    @Test
    fun garbageCollectedOwnerWithoutOnDestroyIsPrunedAndReturnsNullHub() {
        val principal = "principal-gc"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/me/events" -> MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setHeader(PRINCIPAL_HEADER_NAME, principal)
                    .setBody(ssePayload())
                    .throttleBody(24, 150, TimeUnit.MILLISECONDS)

                else -> MockResponse().setResponseCode(404)
            }
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-gc", "refresh-gc", 300, 604800, false, "student.gc", accountId = "acc-gc"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)
        AppSessionContainer.setTestStack(app, stack)

        val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        try {
            var transientOwner: Any? = Any()
            val weakProbe = java.lang.ref.WeakReference(transientOwner)
            AppSessionContainer.onActivityAttached(transientOwner!!, stack.realtimeHub)
            AppSessionContainer.onActivityStarted(transientOwner, stack.realtimeHub)
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }
            assertSame(stack.realtimeHub, AppSessionContainer.currentRealtimeHubOrNull())

            transientOwner = null
            val gcDeadline = System.currentTimeMillis() + 5_000L
            while (weakProbe.get() != null && System.currentTimeMillis() < gcDeadline) {
                System.gc()
                System.runFinalization()
            }
            assertNull("WeakReference probe must be collected after dropping owner", weakProbe.get())
            assertNull(
                "GC'd owner without onDestroy() must be pruned so currentRealtimeHubOrNull() returns null",
                AppSessionContainer.currentRealtimeHubOrNull(),
            )
            assertEquals(
                "Pruning the last GC'd foreground owner must background hub to Idle",
                Health.Idle,
                stack.realtimeHub.health.value,
            )
        } finally {
            sub.close()
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }
}
