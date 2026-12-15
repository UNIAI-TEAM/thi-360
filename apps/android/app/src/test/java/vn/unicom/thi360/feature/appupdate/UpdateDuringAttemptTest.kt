package vn.unicom.thi360.feature.appupdate

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.appupdate.AppUpdateController
import vn.unicom.thi360.core.appupdate.AppUpdatePolicy
import vn.unicom.thi360.core.appupdate.AppUpdatePolicyGateway
import vn.unicom.thi360.core.appupdate.OpenApiAppUpdatePolicyGateway
import vn.unicom.thi360.core.appupdate.UpdateReminderSnooze
import vn.unicom.thi360.core.appupdate.UpdateReminderSnoozeStore
import vn.unicom.thi360.core.appupdate.UpdateState
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.image.Thi360ImageLoader
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.api.MyExamsApi
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.myexams.MyExamsTestFixtures
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h844dp")
class UpdateDuringAttemptTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Thi360Application
    private lateinit var server: ContractFakeServer
    private lateinit var storeRoot: File

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = ContractFakeServer().start()
        storeRoot = Files.createTempDirectory("thi360-update-attempt-").toFile()
        server.respondJson("GET", "/api/v1/me/exams", 200, MyExamsTestFixtures.encodeResponse(emptyList()))
        server.respondAuthFixture("POST", "/api/v1/auth/mobile/refresh", 200, "refresh-200.json")
    }

    @After
    fun tearDown() {
        AppSessionContainer.setTestStack(app, null)
        app.setTestOverrides()
        server.shutdown()
        storeRoot.deleteRecursively()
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

    @Test
    fun requiredUpdateDoesNotInterruptActiveAttempt() {
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.active"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)

        val controller = AppUpdateController(
            currentBuild = 100L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L))
            },
            snoozeStore = inMemorySnoozeStore(),
        )
        controller.setInAttemptScreen(true)

        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                appUpdateController = controller,
            )
        }
        composeRule.waitForIdle()

        runBlocking {
            controller.checkForUpdates()
        }
        composeRule.waitForIdle()

        assertEquals(
            "Required update must stay hidden while learner is on attempt screen",
            UpdateState.None,
            controller.visibleState.value,
        )
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()

        controller.setInAttemptScreen(false)
        composeRule.waitForIdle()

        assertEquals(UpdateState.Required, controller.visibleState.value)
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()
    }

    @Test
    fun appUpdateRequiredFromPublicAuthenticatedAndImageClientsWaitsUntilLeavingAttemptAndOther410Ignored() {
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.active"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val imageLoader = Thi360ImageLoader.create(
            context = app,
            apiBaseUrl = stack.baseUrl,
            sessionStack = stack,
        )
        val controller = AppUpdateController(
            currentBuild = 200L,
            isDebugBuild = false,
            policyGateway = OpenApiAppUpdatePolicyGateway.fromSessionStack(stack),
            snoozeStore = inMemorySnoozeStore(),
            errorCodes = stack.apiErrorCodes.events,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                appUpdateController = controller,
            )
        }
        composeRule.waitForIdle()

        // HTTP 410 with another error code must NOT trigger update required screen.
        server.respondJson(
            "GET",
            "/api/v1/public/other-gone",
            410,
            """{"code":"LEGACY_RESOURCE_GONE","message":"Gone","fieldErrors":[],"traceId":"t-1"}""",
        )
        stack.publicOkHttpClient.newCall(
            Request.Builder().url(server.url("/api/v1/public/other-gone")).build(),
        ).execute().close()
        composeRule.waitForIdle()
        assertEquals(UpdateState.None, controller.state.value)
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()

        // 1. Public client returns 410 APP_UPDATE_REQUIRED while taking an exam.
        controller.setInAttemptScreen(true)
        server.respondJson(
            "GET",
            "/api/v1/public/retired",
            410,
            """{"code":"APP_UPDATE_REQUIRED","message":"Update app","fieldErrors":[],"traceId":"t-2"}""",
        )
        stack.publicOkHttpClient.newCall(
            Request.Builder().url(server.url("/api/v1/public/retired")).build(),
        ).execute().close()
        composeRule.waitForIdle()

        assertEquals(UpdateState.Required, controller.state.value)
        assertEquals(UpdateState.None, controller.visibleState.value)
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()

        // Leaving attempt immediately reveals the required update screen.
        controller.setInAttemptScreen(false)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()

        // Empty policy clears Required on the same build.
        server.respondApiFixture("GET", "/api/v1/public/app-versions/ANDROID", 200, "app-versions-200-empty.json")
        runBlocking { controller.checkForUpdates() }
        composeRule.waitForIdle()
        assertEquals(UpdateState.None, controller.visibleState.value)
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()

        // 2. Authenticated client returns 410 APP_UPDATE_REQUIRED.
        server.respondJson(
            "GET",
            "/api/v1/me/exams",
            410,
            """{"code":"APP_UPDATE_REQUIRED","message":"Update app","fieldErrors":[],"traceId":"t-3"}""",
        )
        runBlocking {
            stack.authenticatedService(MyExamsApi::class.java).listMyExams()
        }
        composeRule.waitForIdle()
        assertEquals(UpdateState.Required, controller.visibleState.value)
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()

        // Clear via empty policy, then verify 3. Image client triggers Required.
        runBlocking { controller.checkForUpdates() }
        composeRule.waitForIdle()
        assertEquals(UpdateState.None, controller.visibleState.value)

        server.respondJson(
            "GET",
            "/api/v1/public/covers/old",
            410,
            """{"code":"APP_UPDATE_REQUIRED","message":"Update app","fieldErrors":[],"traceId":"t-4"}""",
        )
        imageLoader.okHttpClient.newCall(
            Request.Builder().url(server.url("/api/v1/public/covers/old")).build(),
        ).execute().close()
        composeRule.waitForIdle()

        assertEquals(UpdateState.Required, controller.visibleState.value)
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()
        imageLoader.close()
    }

    @Test
    fun upgradingBuildClearsRequiredOverlayWhileKeepingSessionAndAttemptDraft() {
        server.respondApiFixture("GET", "/api/v1/public/app-versions/ANDROID", 200, "app-versions-200-configured.json")

        val sharedTokens = InMemoryTokenStore(
            Tokens("access-kept", "refresh-kept", 300, 604800, false, "student.upgraded"),
        )
        val draftStore = AccountScopedStore(storeRoot, "acc-upgraded")
        assertTrue(draftStore.writeString("attempt-draft", "a-1", """{"q1":"A"}"""))

        val stackOld = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = sharedTokens,
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        val oldBuildController = AppUpdateController(
            currentBuild = 202612141331L,
            isDebugBuild = false,
            policyGateway = OpenApiAppUpdatePolicyGateway.fromSessionStack(stackOld),
            snoozeStore = inMemorySnoozeStore(),
        )
        runBlocking { oldBuildController.checkForUpdates() }
        assertEquals(UpdateState.Required, oldBuildController.visibleState.value)

        // Simulate app upgrade to build >= minimumBuild keeping the exact same token & draft storage.
        val stackNew = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = sharedTokens,
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stackNew)
        val newBuildController = AppUpdateController(
            currentBuild = 202612151500L,
            isDebugBuild = false,
            policyGateway = OpenApiAppUpdatePolicyGateway.fromSessionStack(stackNew),
            snoozeStore = inMemorySnoozeStore(),
        )
        runBlocking { newBuildController.checkForUpdates() }

        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stackNew.sessionManager,
                validateOnLaunch = false,
                appUpdateController = newBuildController,
            )
        }
        composeRule.waitForIdle()

        assertEquals(UpdateState.None, newBuildController.visibleState.value)
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()
        assertTrue("Session must remain active after upgrade", stackNew.sessionManager.state.value is SessionState.Active)
        assertEquals("""{"q1":"A"}""", draftStore.readString("attempt-draft", "a-1"))
    }
}
