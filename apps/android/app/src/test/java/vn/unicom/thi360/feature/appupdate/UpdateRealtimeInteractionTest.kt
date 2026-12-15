package vn.unicom.thi360.feature.appupdate

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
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
import vn.unicom.thi360.core.appupdate.AppUpdateController
import vn.unicom.thi360.core.appupdate.AppUpdatePolicy
import vn.unicom.thi360.core.appupdate.AppUpdatePolicyGateway
import vn.unicom.thi360.core.appupdate.UpdateReminderSnooze
import vn.unicom.thi360.core.appupdate.UpdateReminderSnoozeStore
import vn.unicom.thi360.core.appupdate.UpdateState
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiErrorCodes
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.AppLogger
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.model.SingleChoiceAnswer
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.PRINCIPAL_HEADER_NAME
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.attemptengine.DraftRecord
import vn.unicom.thi360.feature.attemptengine.DraftStore
import vn.unicom.thi360.feature.myexams.MyExamsSessionMemory
import vn.unicom.thi360.feature.notifications.NotificationSessionMemory

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h844dp")
class UpdateRealtimeInteractionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Thi360Application
    private lateinit var server: MockWebServer
    private lateinit var storeRoot: File

    private val noOpLogger = object : AppLogger {
        override fun debug(tag: String, message: String) = Unit
        override fun warn(tag: String, message: String) = Unit
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = MockWebServer()
        server.start()
        storeRoot = Files.createTempDirectory("thi360-update-realtime-").toFile()
    }

    @After
    fun tearDown() {
        NotificationSessionMemory.clearAllForTesting()
        MyExamsSessionMemory.clearAllForTesting()
        AppSessionContainer.setTestStack(app, null)
        app.setTestOverrides()
        runCatching { server.shutdown() }
        storeRoot.deleteRecursively()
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

    private fun inMemorySnoozeStore(): UpdateReminderSnoozeStore = object : UpdateReminderSnoozeStore {
        private var stored: UpdateReminderSnooze? = null
        override suspend fun read(): UpdateReminderSnooze? = stored
        override suspend fun save(snooze: UpdateReminderSnooze) {
            stored = snooze
        }
    }

    private fun drainMainLooper() {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
    }

    private fun waitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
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
    fun requiredUpdateStopsActiveSseStreamAndPreventsReopenAcrossLifecycleUntilPolicyClears() {
        val principal = "principal-update-stop"
        val sseOpenAttempts = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/refresh" -> ContractFixtureLoader.jsonResponse(
                    200,
                    ContractFixtureLoader.readAuthFixture("refresh-200.json"),
                )

                "/api/v1/me/exams" -> ContractFixtureLoader.jsonResponse(200, """{"items":[]}""")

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
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.sse", accountId = "acc-sse"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)

        val currentPolicy = AtomicReference<ApiResult<AppUpdatePolicy>>(
            ApiResult.Success(AppUpdatePolicy(minimumBuild = null, recommendedBuild = null)),
        )
        val updateController = AppUpdateController(
            currentBuild = 100L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> = currentPolicy.get()
            },
            snoozeStore = inMemorySnoozeStore(),
            errorCodes = stack.apiErrorCodes.events,
        )

        app.setTestOverrides(
            appearanceRepository = createAppearanceRepo(),
            appUpdateController = updateController,
        )
        AppSessionContainer.setTestStack(app, stack)

        val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        val activityController = Robolectric.buildActivity(MainActivity::class.java).setup()
        var destroyed = false
        try {
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }
            val opensWhenHealthy = sseOpenAttempts.get()
            assertTrue(opensWhenHealthy >= 1)

            currentPolicy.set(ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L)))
            runBlocking { updateController.checkForUpdates() }

            waitUntil {
                updateController.visibleState.value == UpdateState.Required &&
                    stack.realtimeHub.health.value == Health.Idle
            }
            val opensWhenBlocked = sseOpenAttempts.get()

            activityController.pause().stop()
            drainMainLooper()
            activityController.start().resume()
            drainMainLooper()
            Thread.sleep(200L)
            drainMainLooper()

            assertEquals(
                "Returning to foreground while update is required must not reopen SSE",
                opensWhenBlocked,
                sseOpenAttempts.get(),
            )
            assertEquals(Health.Idle, stack.realtimeHub.health.value)

            activityController.recreate()
            drainMainLooper()
            Thread.sleep(200L)
            drainMainLooper()

            assertEquals(
                "Activity recreation while update is required must not reopen SSE",
                opensWhenBlocked,
                sseOpenAttempts.get(),
            )
            assertEquals(Health.Idle, stack.realtimeHub.health.value)

            currentPolicy.set(ApiResult.Success(AppUpdatePolicy(minimumBuild = null, recommendedBuild = null)))
            runBlocking { updateController.checkForUpdates() }

            waitUntil {
                updateController.visibleState.value == UpdateState.None &&
                    stack.realtimeHub.health.value is Health.Healthy
            }
            assertTrue(
                "Clearing required update policy must allow SSE to resume",
                sseOpenAttempts.get() > opensWhenBlocked,
            )

            activityController.pause().stop().destroy()
            destroyed = true
        } finally {
            if (!destroyed) runCatching { activityController.pause().stop().destroy() }
            sub.close()
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }

    @Test
    fun sse410AppUpdateRequiredViaV3ApiErrorCodesStopsReconnectAndPreservesDraft() {
        val principal = "principal-sse-410"
        val sseOpenAttempts = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/refresh" -> ContractFixtureLoader.jsonResponse(
                    200,
                    ContractFixtureLoader.readAuthFixture("refresh-200.json"),
                )

                "/api/v1/me/exams" -> ContractFixtureLoader.jsonResponse(200, """{"items":[]}""")

                "/api/v1/me/events" -> {
                    sseOpenAttempts.incrementAndGet()
                    MockResponse()
                        .setResponseCode(410)
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"code":"${ApiErrorCodes.APP_UPDATE_REQUIRED}","message":"Update required"}""")
                }

                else -> MockResponse().setResponseCode(404)
            }
        }

        val attemptId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val accountStore = AccountScopedStore(storeRoot, "acc-sse-410")
        val draftStore = DraftStore(accountStore)
        val expectedDraft = DraftRecord(
            seq = 3L,
            answer = SingleChoiceAnswer("opt-2"),
            flagged = true,
        )
        assertTrue(draftStore.writeDraft(attemptId, itemId, expectedDraft))

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-410", "refresh-410", 300, 604800, false, "student.410", accountId = "acc-sse-410"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)

        val updateController = AppUpdateController(
            currentBuild = 200L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                    ApiResult.NetworkFailure(RuntimeException("offline"))
            },
            snoozeStore = inMemorySnoozeStore(),
            errorCodes = stack.apiErrorCodes.events,
        )

        app.setTestOverrides(
            appearanceRepository = createAppearanceRepo(),
            appUpdateController = updateController,
        )
        AppSessionContainer.setTestStack(app, stack)

        val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        val activityController = Robolectric.buildActivity(MainActivity::class.java).setup()
        var destroyed = false
        try {
            waitUntil {
                sseOpenAttempts.get() >= 1 &&
                    updateController.visibleState.value == UpdateState.Required
            }
            val opensAfter410 = sseOpenAttempts.get()

            activityController.pause().stop()
            drainMainLooper()
            activityController.start().resume()
            drainMainLooper()
            Thread.sleep(250L)
            drainMainLooper()

            assertEquals(
                "SSE rejected with 410 APP_UPDATE_REQUIRED must not reopen after Required update takes over",
                opensAfter410,
                sseOpenAttempts.get(),
            )
            val savedDraft = DraftStore(AccountScopedStore(storeRoot, "acc-sse-410")).readDraft(attemptId, itemId)
            assertNotNull("Attempt draft must remain intact after 410 APP_UPDATE_REQUIRED", savedDraft)
            assertEquals(expectedDraft, savedDraft)

            activityController.pause().stop().destroy()
            destroyed = true
        } finally {
            if (!destroyed) runCatching { activityController.pause().stop().destroy() }
            sub.close()
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }

    @Test
    fun coldStartWithRequiredUpdateAlreadyActiveNeverOpensSseAndPreservesDraft() {
        val principal = "principal-cold-required"
        val sseOpenAttempts = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/refresh" -> ContractFixtureLoader.jsonResponse(
                    200,
                    ContractFixtureLoader.readAuthFixture("refresh-200.json"),
                )

                "/api/v1/me/exams" -> ContractFixtureLoader.jsonResponse(200, """{"items":[]}""")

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

        val attemptId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val draftStore = DraftStore(AccountScopedStore(storeRoot, "acc-cold-req"))
        val expectedDraft = DraftRecord(
            seq = 7L,
            answer = SingleChoiceAnswer("opt-3"),
            flagged = false,
        )
        assertTrue(draftStore.writeDraft(attemptId, itemId, expectedDraft))

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-cold", "refresh-cold", 300, 604800, false, "student.cold", accountId = "acc-cold-req"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)

        val updateController = AppUpdateController(
            currentBuild = 100L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L))
            },
            snoozeStore = inMemorySnoozeStore(),
            errorCodes = stack.apiErrorCodes.events,
        )
        runBlocking { updateController.checkForUpdates() }
        assertEquals(UpdateState.Required, updateController.visibleState.value)

        app.setTestOverrides(
            appearanceRepository = createAppearanceRepo(),
            appUpdateController = updateController,
        )
        AppSessionContainer.setTestStack(app, stack)

        val activityController = Robolectric.buildActivity(MainActivity::class.java).setup()
        val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        var destroyed = false
        try {
            drainMainLooper()
            Thread.sleep(200L)
            drainMainLooper()
            assertEquals("Cold start while update is required must not open SSE", 0, sseOpenAttempts.get())
            assertEquals(Health.Idle, stack.realtimeHub.health.value)

            activityController.pause().stop()
            drainMainLooper()
            activityController.start().resume()
            drainMainLooper()
            Thread.sleep(200L)
            drainMainLooper()

            assertEquals("Foreground return while update is required must not open SSE", 0, sseOpenAttempts.get())
            assertEquals(Health.Idle, stack.realtimeHub.health.value)
            assertEquals(
                expectedDraft,
                DraftStore(AccountScopedStore(storeRoot, "acc-cold-req")).readDraft(attemptId, itemId),
            )

            activityController.pause().stop().destroy()
            destroyed = true
        } finally {
            if (!destroyed) runCatching { activityController.pause().stop().destroy() }
            sub.close()
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }

    @Test
    fun requiredToNoneTransitionWithOverlappingForegroundOwnerAndRapidTwoWayFlipsResumesAndStopsSse() {
        val principal = "principal-overlap-flip"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/refresh" -> ContractFixtureLoader.jsonResponse(
                    200,
                    ContractFixtureLoader.readAuthFixture("refresh-200.json"),
                )

                "/api/v1/me/exams" -> ContractFixtureLoader.jsonResponse(200, """{"items":[]}""")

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
                Tokens("access-flip", "refresh-flip", 300, 604800, false, "student.flip", accountId = "acc-flip"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)

        val currentPolicy = AtomicReference<ApiResult<AppUpdatePolicy>>(
            ApiResult.Success(AppUpdatePolicy(minimumBuild = null, recommendedBuild = null)),
        )
        val updateController = AppUpdateController(
            currentBuild = 100L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> = currentPolicy.get()
            },
            snoozeStore = inMemorySnoozeStore(),
            errorCodes = stack.apiErrorCodes.events,
        )
        fun setRequired(required: Boolean) {
            currentPolicy.set(
                if (required) {
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L))
                } else {
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = null, recommendedBuild = null))
                },
            )
            runBlocking { updateController.checkForUpdates() }
        }

        app.setTestOverrides(
            appearanceRepository = createAppearanceRepo(),
            appUpdateController = updateController,
        )
        AppSessionContainer.setTestStack(app, stack)

        val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        val activity1 = Robolectric.buildActivity(MainActivity::class.java).setup()
        var activity1Destroyed = false
        var activity2: org.robolectric.android.controller.ActivityController<MainActivity>? = null
        var activity2Destroyed = false
        val overlappingOwner = Any()
        try {
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }

            AppSessionContainer.onActivityAttached(overlappingOwner, stack.realtimeHub)
            AppSessionContainer.onActivityStarted(overlappingOwner, stack.realtimeHub)

            setRequired(true)
            drainMainLooper()
            assertEquals(UpdateState.Required, updateController.visibleState.value)

            setRequired(false)
            drainMainLooper()
            assertEquals(UpdateState.None, updateController.visibleState.value)
            val resumeDeadline = System.currentTimeMillis() + 2_000L
            while (stack.realtimeHub.health.value !is Health.Healthy && System.currentTimeMillis() < resumeDeadline) {
                drainMainLooper()
                Thread.sleep(20L)
            }
            assertTrue(
                "RealtimeHub must remain/resume Healthy after None -> Required -> None with overlapping owner, was ${stack.realtimeHub.health.value}",
                stack.realtimeHub.health.value is Health.Healthy,
            )

            AppSessionContainer.onActivityDetached(overlappingOwner, notifyBackground = true)
            drainMainLooper()

            activity2 = Robolectric.buildActivity(MainActivity::class.java).setup()
            drainMainLooper()
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }

            setRequired(true)
            waitUntil { stack.realtimeHub.health.value == Health.Idle }

            setRequired(false)
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }

            setRequired(true)
            setRequired(false)
            drainMainLooper()
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }

            setRequired(true)
            waitUntil { stack.realtimeHub.health.value == Health.Idle }

            setRequired(false)
            setRequired(true)
            drainMainLooper()
            waitUntil { stack.realtimeHub.health.value == Health.Idle }

            activity1.pause().stop().destroy()
            activity1Destroyed = true
            activity2.pause().stop().destroy()
            activity2Destroyed = true
        } finally {
            runCatching { AppSessionContainer.onActivityDetached(overlappingOwner, notifyBackground = true) }
            if (!activity1Destroyed) runCatching { activity1.pause().stop().destroy() }
            if (!activity2Destroyed) runCatching { activity2?.pause()?.stop()?.destroy() }
            sub.close()
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }

    @Test
    fun recommendedUpdateKeepsRealtimeHubHealthyAndLaterDoesNotReopenSse() {
        val principal = "principal-recommended-sse"
        val sseOpenAttempts = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/refresh" -> ContractFixtureLoader.jsonResponse(
                    200,
                    ContractFixtureLoader.readAuthFixture("refresh-200.json"),
                )

                "/api/v1/me/exams" -> ContractFixtureLoader.jsonResponse(200, """{"items":[]}""")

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
                Tokens("access-rec", "refresh-rec", 300, 604800, false, "student.rec", accountId = "acc-rec"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)

        val updateController = AppUpdateController(
            currentBuild = 200L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = 100L, recommendedBuild = 300L))
            },
            snoozeStore = inMemorySnoozeStore(),
            errorCodes = stack.apiErrorCodes.events,
        )
        runBlocking { updateController.checkForUpdates() }
        assertEquals(UpdateState.Recommended(300L), updateController.visibleState.value)

        app.setTestOverrides(
            appearanceRepository = createAppearanceRepo(),
            appUpdateController = updateController,
        )
        AppSessionContainer.setTestStack(app, stack)

        val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        val activityController = Robolectric.buildActivity(MainActivity::class.java).setup()
        var destroyed = false
        try {
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }
            composeRule.waitUntil(5_000L) {
                drainMainLooper()
                composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.RECOMMENDED_DIALOG))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(AppUpdateTestTags.RECOMMENDED_DIALOG).assertIsDisplayed()
            assertTrue(
                "Recommended update dialog must keep RealtimeHub Healthy, was ${stack.realtimeHub.health.value}",
                stack.realtimeHub.health.value is Health.Healthy,
            )
            val opensBeforeLater = sseOpenAttempts.get()
            assertTrue(opensBeforeLater >= 1)

            composeRule.onNodeWithTag(AppUpdateTestTags.RECOMMENDED_LATER_BUTTON).performClick()
            composeRule.waitForIdle()
            waitUntil { updateController.visibleState.value == UpdateState.None }
            Thread.sleep(200L)
            drainMainLooper()

            assertTrue(
                "Dismissing recommended update dialog must keep RealtimeHub Healthy, was ${stack.realtimeHub.health.value}",
                stack.realtimeHub.health.value is Health.Healthy,
            )
            assertEquals(
                "Dismissing recommended update dialog must not trigger redundant SSE reopen",
                opensBeforeLater,
                sseOpenAttempts.get(),
            )

            activityController.pause().stop().destroy()
            destroyed = true
        } finally {
            if (!destroyed) runCatching { activityController.pause().stop().destroy() }
            sub.close()
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }

    @Test
    fun topMainActivityRotationDuringNoneToRequiredWithStoppedBackstackActivityBackgroundsRealtimeHub() {
        val principal = "principal-rotate-backstack"
        val sseOpenAttempts = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/refresh" -> ContractFixtureLoader.jsonResponse(
                    200,
                    ContractFixtureLoader.readAuthFixture("refresh-200.json"),
                )

                "/api/v1/me/exams" -> ContractFixtureLoader.jsonResponse(200, """{"items":[]}""")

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
                Tokens("access-rot", "refresh-rot", 300, 604800, false, "student.rot", accountId = "acc-rot"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)

        val currentPolicy = AtomicReference<ApiResult<AppUpdatePolicy>>(
            ApiResult.Success(AppUpdatePolicy(minimumBuild = null, recommendedBuild = null)),
        )
        val updateController = AppUpdateController(
            currentBuild = 100L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> = currentPolicy.get()
            },
            snoozeStore = inMemorySnoozeStore(),
            errorCodes = stack.apiErrorCodes.events,
        )

        app.setTestOverrides(
            appearanceRepository = createAppearanceRepo(),
            appUpdateController = updateController,
        )
        AppSessionContainer.setTestStack(app, stack)

        val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        val backController = Robolectric.buildActivity(MainActivity::class.java).setup()
        var backDestroyed = false
        var topController: org.robolectric.android.controller.ActivityController<MainActivity>? = null
        var topDestroyed = false
        var registeredCallback: Application.ActivityLifecycleCallbacks? = null
        try {
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }

            backController.pause().stop()
            drainMainLooper()
            assertEquals(Health.Idle, stack.realtimeHub.health.value)

            topController = Robolectric.buildActivity(MainActivity::class.java).setup()
            drainMainLooper()
            waitUntil { stack.realtimeHub.health.value is Health.Healthy }

            val originalTop = topController.get()
            val opensBeforeRotation = sseOpenAttempts.get()
            val flippedDuringRotation = AtomicBoolean(false)
            val destroyedWithChangingConfig = AtomicBoolean(false)
            val hubHealthyAtConfigChangeDestroy = AtomicBoolean(false)

            val callback = object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) {
                    if (activity === originalTop) {
                        destroyedWithChangingConfig.set(activity.isChangingConfigurations)
                        hubHealthyAtConfigChangeDestroy.set(stack.realtimeHub.health.value is Health.Healthy)
                        currentPolicy.set(
                            ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L)),
                        )
                        runBlocking { updateController.checkForUpdates() }
                        flippedDuringRotation.set(true)
                    }
                }
            }
            registeredCallback = callback
            app.registerActivityLifecycleCallbacks(callback)

            topController.recreate()
            drainMainLooper()
            Thread.sleep(200L)
            drainMainLooper()

            assertTrue("Rotation destroy callback must run for original top MainActivity", flippedDuringRotation.get())
            assertTrue(
                "Original top MainActivity must report isChangingConfigurations=true during rotation",
                destroyedWithChangingConfig.get(),
            )
            assertTrue(
                "RealtimeHub must stay Healthy right after config-change detach while policy is still None",
                hubHealthyAtConfigChangeDestroy.get(),
            )
            assertEquals(UpdateState.Required, updateController.visibleState.value)
            assertEquals(
                "RealtimeHub must transition to Idle when top MainActivity rotates into Required while another MainActivity is stopped in backstack",
                Health.Idle,
                stack.realtimeHub.health.value,
            )
            assertEquals(
                "No new SSE stream must open after rotating into Required",
                opensBeforeRotation,
                sseOpenAttempts.get(),
            )

            currentPolicy.set(ApiResult.Success(AppUpdatePolicy(minimumBuild = null, recommendedBuild = null)))
            runBlocking { updateController.checkForUpdates() }
            waitUntil {
                updateController.visibleState.value == UpdateState.None &&
                    stack.realtimeHub.health.value is Health.Healthy
            }

            topController.pause().stop().destroy()
            topDestroyed = true
            backController.destroy()
            backDestroyed = true
        } finally {
            registeredCallback?.let { app.unregisterActivityLifecycleCallbacks(it) }
            if (!topDestroyed) runCatching { topController?.pause()?.stop()?.destroy() }
            if (!backDestroyed) runCatching { backController.destroy() }
            sub.close()
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }

    @Test
    fun twoMainActivitiesCreatedBeforeStartWhileRequiredKeepRealtimeHubIdle() {
        val principal = "principal-two-created-req"
        val sseOpenAttempts = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/refresh" -> ContractFixtureLoader.jsonResponse(
                    200,
                    ContractFixtureLoader.readAuthFixture("refresh-200.json"),
                )

                "/api/v1/me/exams" -> ContractFixtureLoader.jsonResponse(200, """{"items":[]}""")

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
                Tokens("access-two", "refresh-two", 300, 604800, false, "student.two", accountId = "acc-two"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)

        val updateController = AppUpdateController(
            currentBuild = 100L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L))
            },
            snoozeStore = inMemorySnoozeStore(),
            errorCodes = stack.apiErrorCodes.events,
        )
        runBlocking { updateController.checkForUpdates() }
        assertEquals(UpdateState.Required, updateController.visibleState.value)

        app.setTestOverrides(
            appearanceRepository = createAppearanceRepo(),
            appUpdateController = updateController,
        )
        AppSessionContainer.setTestStack(app, stack)

        val firstController = Robolectric.buildActivity(MainActivity::class.java).create()
        val secondController = Robolectric.buildActivity(MainActivity::class.java).create()
        var firstDestroyed = false
        var secondDestroyed = false
        var sub: java.io.Closeable? = null
        try {
            secondController.start().resume()
            drainMainLooper()

            sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
            drainMainLooper()
            Thread.sleep(200L)
            drainMainLooper()

            assertEquals("Starting second Activity while Required with another created Activity must not open SSE", 0, sseOpenAttempts.get())
            assertEquals(Health.Idle, stack.realtimeHub.health.value)

            secondController.pause().stop().destroy()
            secondDestroyed = true
            firstController.destroy()
            firstDestroyed = true
        } finally {
            sub?.close()
            if (!secondDestroyed) runCatching { secondController.pause().stop().destroy() }
            if (!firstDestroyed) runCatching { firstController.destroy() }
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }
}
