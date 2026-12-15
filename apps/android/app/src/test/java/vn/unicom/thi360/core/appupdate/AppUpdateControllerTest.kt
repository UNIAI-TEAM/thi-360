package vn.unicom.thi360.core.appupdate

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiErrorCodes
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.AppLogger
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.DataStoreAppPreferencesRepository
import vn.unicom.thi360.testing.ContractFakeServer

class AppUpdateControllerTest {

    private lateinit var server: ContractFakeServer
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        server = ContractFakeServer().start()
        tempDir = Files.createTempDirectory("thi360-app-update-").toFile()
    }

    @After
    fun tearDown() {
        server.shutdown()
        tempDir.deleteRecursively()
    }

    private fun inMemorySnoozeStore(): UpdateReminderSnoozeStore = object : UpdateReminderSnoozeStore {
        private var stored: UpdateReminderSnooze? = null
        override suspend fun read(): UpdateReminderSnooze? = stored
        override suspend fun save(snooze: UpdateReminderSnooze) {
            stored = snooze
        }
        override suspend fun clear() {
            stored = null
        }
    }

    private fun openApiGateway(): AppUpdatePolicyGateway {
        val noOpLogger = object : AppLogger {
            override fun debug(tag: String, message: String) = Unit
            override fun warn(tag: String, message: String) = Unit
        }
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        return OpenApiAppUpdatePolicyGateway.fromSessionStack(stack)
    }

    @Test
    fun belowMinimumBuildBecomesRequiredUsing64BitComparison() = runBlocking {
        // Fixture app-versions-200-configured.json: minimumBuild = 202612141332, recommendedBuild = 202612151500
        server.respondApiFixture("GET", "/api/v1/public/app-versions/ANDROID", 200, "app-versions-200-configured.json")

        val controller = AppUpdateController(
            currentBuild = 202612141331L,
            isDebugBuild = false,
            policyGateway = openApiGateway(),
            snoozeStore = inMemorySnoozeStore(),
        )

        val state = controller.checkForUpdates()
        assertEquals(1, server.requestCount("GET", "/api/v1/public/app-versions/ANDROID"))
        assertEquals(UpdateState.Required, state)
        assertEquals(UpdateState.Required, controller.visibleState.value)
    }

    @Test
    fun atOrAboveRecommendedEmptyPolicyAndDebugBuildShowNothing() = runBlocking {
        server.respondApiFixture("GET", "/api/v1/public/app-versions/ANDROID", 200, "app-versions-200-configured.json")

        val atRecommended = AppUpdateController(
            currentBuild = 202612151500L,
            isDebugBuild = false,
            policyGateway = openApiGateway(),
            snoozeStore = inMemorySnoozeStore(),
        )
        assertEquals(UpdateState.None, atRecommended.checkForUpdates())
        assertEquals(UpdateState.None, atRecommended.visibleState.value)

        val aboveRecommended = AppUpdateController(
            currentBuild = 202612151501L,
            isDebugBuild = false,
            policyGateway = openApiGateway(),
            snoozeStore = inMemorySnoozeStore(),
        )
        assertEquals(UpdateState.None, aboveRecommended.checkForUpdates())

        server.respondApiFixture("GET", "/api/v1/public/app-versions/ANDROID", 200, "app-versions-200-empty.json")
        val emptyPolicy = AppUpdateController(
            currentBuild = 1L,
            isDebugBuild = false,
            policyGateway = openApiGateway(),
            snoozeStore = inMemorySnoozeStore(),
        )
        assertEquals(UpdateState.None, emptyPolicy.checkForUpdates())

        val fetchCalls = AtomicInteger(0)
        val debugController = AppUpdateController(
            currentBuild = 1L,
            isDebugBuild = true,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> {
                    fetchCalls.incrementAndGet()
                    return ApiResult.Success(AppUpdatePolicy(minimumBuild = 999L, recommendedBuild = 1000L))
                }
            },
            snoozeStore = inMemorySnoozeStore(),
        )
        assertEquals(UpdateState.None, debugController.checkForUpdates())
        assertEquals("Debug builds must skip update policy check", 0, fetchCalls.get())
    }

    @Test
    fun recommendedSnoozesForThreeDaysPersistsInAppPreferencesAndReappearsWhenRecommendedIncreases() = runBlocking {
        val prefsFile = File(tempDir, "update-snooze.preferences_pb")
        val nowMillis = AtomicLong(1_700_000_000_000L)
        var currentPolicy = AppUpdatePolicy(minimumBuild = 202612141332L, recommendedBuild = 202612151500L)
        val gateway = object : AppUpdatePolicyGateway {
            override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> = ApiResult.Success(currentPolicy)
        }

        val job1 = SupervisorJob()
        val scope1 = CoroutineScope(job1 + Dispatchers.IO)
        try {
            val dataStore1 = PreferenceDataStoreFactory.create(scope = scope1) { prefsFile }
            val snoozeStore1 = AppPreferencesUpdateSnoozeStore(DataStoreAppPreferencesRepository(dataStore1))
            val controller1 = AppUpdateController(
                currentBuild = 202612141332L,
                isDebugBuild = false,
                policyGateway = gateway,
                snoozeStore = snoozeStore1,
                clockMillis = { nowMillis.get() },
            )

            assertEquals(UpdateState.Recommended(202612151500L), controller1.checkForUpdates())
            controller1.dismissRecommended()
            assertEquals(UpdateState.None, controller1.state.value)
            assertEquals(UpdateState.None, controller1.visibleState.value)

            nowMillis.addAndGet(AppUpdateController.SNOOZE_DURATION_MILLIS - 1L)
            assertEquals(
                "Reminder must stay snoozed before 3 full days elapse",
                UpdateState.None,
                controller1.checkForUpdates(),
            )
        } finally {
            withContext(NonCancellable) { job1.cancelAndJoin() }
        }

        // Reopen DataStore to verify snooze persists across app restarts.
        val job2 = SupervisorJob()
        val scope2 = CoroutineScope(job2 + Dispatchers.IO)
        try {
            val dataStore2 = PreferenceDataStoreFactory.create(scope = scope2) { prefsFile }
            val snoozeStore2 = AppPreferencesUpdateSnoozeStore(DataStoreAppPreferencesRepository(dataStore2))
            val controller2 = AppUpdateController(
                currentBuild = 202612141332L,
                isDebugBuild = false,
                policyGateway = gateway,
                snoozeStore = snoozeStore2,
                clockMillis = { nowMillis.get() },
            )

            assertEquals(UpdateState.None, controller2.checkForUpdates())

            nowMillis.addAndGet(1L)
            assertEquals(
                "Reminder must reappear once 3 full days have passed",
                UpdateState.Recommended(202612151500L),
                controller2.checkForUpdates(),
            )

            controller2.dismissRecommended()
            nowMillis.addAndGet(60_000L)
            currentPolicy = AppUpdatePolicy(minimumBuild = 202612141332L, recommendedBuild = 202612160000L)
            assertEquals(
                "Reminder must reappear immediately when recommendedBuild increases",
                UpdateState.Recommended(202612160000L),
                controller2.checkForUpdates(),
            )
        } finally {
            withContext(NonCancellable) { job2.cancelAndJoin() }
        }
    }

    @Test
    fun recommendedHiddenDuringAttemptAndWaitsBehindPushPrimeWhileRequiredStandsAbove() = runBlocking {
        val controller = AppUpdateController(
            currentBuild = 200L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = 150L, recommendedBuild = 250L))
            },
            snoozeStore = inMemorySnoozeStore(),
        )

        controller.setBlockingPromptActive(true)
        assertEquals(UpdateState.Recommended(250L), controller.checkForUpdates())
        assertEquals(
            "Recommended dialog must wait while PushPrime prompt is active",
            UpdateState.None,
            controller.visibleState.value,
        )

        controller.setBlockingPromptActive(false)
        assertEquals(UpdateState.Recommended(250L), controller.visibleState.value)

        controller.setInAttemptScreen(true)
        assertEquals(
            "Recommended dialog must not show during an active attempt",
            UpdateState.None,
            controller.visibleState.value,
        )
        controller.setInAttemptScreen(false)
        assertEquals(UpdateState.Recommended(250L), controller.visibleState.value)

        controller.setBlockingPromptActive(true)
        controller.onApiErrorCode(ApiErrorCodes.APP_UPDATE_REQUIRED)
        assertEquals(
            "Required update screen must stand above PushPrime prompt",
            UpdateState.Required,
            controller.visibleState.value,
        )
    }

    @Test
    fun networkErrors5xxMalformedBodyAndTimeoutKeepPreviousStateAndLaterPassClosesRequired() = runTest {
        var nextResult: suspend () -> ApiResult<AppUpdatePolicy> = {
            ApiResult.NetworkFailure(IOException("offline"))
        }
        val controller = AppUpdateController(
            currentBuild = 200L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> = nextResult()
            },
            snoozeStore = inMemorySnoozeStore(),
            timeoutMillis = AppUpdateController.DEFAULT_TIMEOUT_MILLIS,
            scope = backgroundScope,
        )

        assertEquals(UpdateState.None, controller.checkForUpdates())

        nextResult = { ApiResult.HttpFailure(statusCode = 503, error = null) }
        assertEquals(UpdateState.None, controller.checkForUpdates())

        // Timeout > 5s must not block and must keep None.
        nextResult = {
            delay(10_000L)
            ApiResult.Success(AppUpdatePolicy(minimumBuild = 999L, recommendedBuild = 1000L))
        }
        assertEquals(UpdateState.None, controller.checkForUpdates())

        // Trigger Required via APP_UPDATE_REQUIRED error code.
        controller.onApiErrorCode(ApiErrorCodes.APP_UPDATE_REQUIRED)
        assertEquals(UpdateState.Required, controller.visibleState.value)

        // Subsequent errors and invalid/partial policies keep Required open.
        nextResult = { ApiResult.HttpFailure(statusCode = 500, error = null) }
        assertEquals(UpdateState.Required, controller.checkForUpdates())

        nextResult = { ApiResult.Success(AppUpdatePolicy(minimumBuild = 300L, recommendedBuild = 100L)) }
        assertEquals(UpdateState.Required, controller.checkForUpdates())

        nextResult = { ApiResult.Success(AppUpdatePolicy(minimumBuild = 300L, recommendedBuild = null)) }
        assertEquals(UpdateState.Required, controller.checkForUpdates())

        // Passing policy on the same build closes Required (even when opened via APP_UPDATE_REQUIRED).
        nextResult = { ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 200L)) }
        assertEquals(UpdateState.None, controller.checkForUpdates())
        assertEquals(UpdateState.None, controller.visibleState.value)

        // Re-trigger via APP_UPDATE_REQUIRED and verify empty (null, null) policy also closes it.
        controller.onApiErrorCode(ApiErrorCodes.APP_UPDATE_REQUIRED)
        assertEquals(UpdateState.Required, controller.visibleState.value)
        nextResult = { ApiResult.Success(AppUpdatePolicy(minimumBuild = null, recommendedBuild = null)) }
        assertEquals(UpdateState.None, controller.checkForUpdates())
        assertEquals(UpdateState.None, controller.visibleState.value)
    }

    @Test
    fun malformedJsonFromServerKeepsAppUsable() = runBlocking {
        server.respondJson("GET", "/api/v1/public/app-versions/ANDROID", 200, "{not-valid-json")

        val controller = AppUpdateController(
            currentBuild = 100L,
            isDebugBuild = false,
            policyGateway = openApiGateway(),
            snoozeStore = inMemorySnoozeStore(),
        )
        assertEquals(UpdateState.None, controller.checkForUpdates())
        assertTrue(controller.visibleState.value == UpdateState.None)
    }
}
