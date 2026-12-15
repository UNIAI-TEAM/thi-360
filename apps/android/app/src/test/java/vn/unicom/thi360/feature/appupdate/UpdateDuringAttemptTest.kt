package vn.unicom.thi360.feature.appupdate

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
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
import vn.unicom.thi360.core.biometric.BiometricUnavailableReason
import vn.unicom.thi360.core.biometric.FakeBiometricAvailabilityChecker
import vn.unicom.thi360.core.biometric.FakeBiometricVault
import vn.unicom.thi360.core.biometric.InMemoryBiometricPromptMemoryStore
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
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.api.MyExamsApi
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.MyExamCard
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.PRINCIPAL_HEADER_NAME
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.session.SignOutReason
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.attachments.AudioEndpoint
import vn.unicom.thi360.feature.attachments.FakeAudioPlaybackEngine
import vn.unicom.thi360.feature.attachments.FakeAudioServerAddon
import vn.unicom.thi360.feature.attachments.playback.AudioMediaSessionBridge
import vn.unicom.thi360.feature.attachments.ui.AttachmentTestTags
import vn.unicom.thi360.feature.attemptengine.AttemptOperation
import vn.unicom.thi360.feature.attemptengine.DraftStore
import vn.unicom.thi360.feature.attemptengine.FakeAttemptServer
import vn.unicom.thi360.feature.lock.LockTestTags
import vn.unicom.thi360.feature.myexams.MyExamsSessionMemory
import vn.unicom.thi360.feature.myexams.MyExamsTestFixtures
import vn.unicom.thi360.feature.myexams.MyExamsTestTags
import vn.unicom.thi360.feature.notifications.NotificationSessionMemory
import vn.unicom.thi360.feature.player.PlayerTestFixtures
import vn.unicom.thi360.feature.player.PlayerTestTags
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.LocalPlayerRouteOverrides
import vn.unicom.thi360.shell.routes.PlayerRouteOverrides
import vn.unicom.thi360.testing.ContractFakeServer
import vn.unicom.thi360.testing.SavedStateRestorer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h844dp")
class UpdateDuringAttemptTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: Thi360Application
    private lateinit var attemptServer: FakeAttemptServer
    private lateinit var audioServer: FakeAudioServerAddon
    private lateinit var server: ContractFakeServer
    private lateinit var storeRoot: File

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        attemptServer = FakeAttemptServer().start()
        audioServer = FakeAudioServerAddon(attemptServer, defaultDurationMs = 30_000L, defaultMaxPlays = 2)
        server = attemptServer.contractServer
        storeRoot = Files.createTempDirectory("thi360-update-attempt-").toFile()
        server.respondJson("GET", "/api/v1/me/exams", 200, MyExamsTestFixtures.encodeResponse(emptyList()))
        server.respondAuthFixture("POST", "/api/v1/auth/mobile/refresh", 200, "refresh-200.json")
    }

    @After
    fun tearDown() {
        AudioMediaSessionBridge.getInstance(app).releaseForTests()
        NotificationSessionMemory.clearAllForTesting()
        MyExamsSessionMemory.clearAllForTesting()
        AppSessionContainer.setTestStack(app, null)
        app.setTestOverrides()
        runCatching { attemptServer.shutdown() }
        storeRoot.deleteRecursively()
    }

    private fun inMemorySnoozeStore(): UpdateReminderSnoozeStore = object : UpdateReminderSnoozeStore {
        private var stored: UpdateReminderSnooze? = null
        override suspend fun read(): UpdateReminderSnooze? = stored
        override suspend fun save(snooze: UpdateReminderSnooze) {
            stored = snooze
        }
    }

    private fun waitUntilWithMainLooper(timeoutMillis: Long = 10_000L, condition: () -> Boolean) {
        composeRule.waitUntil(timeoutMillis) {
            ShadowLooper.idleMainLooper()
            condition()
        }
    }

    private fun buildSinglePartAudioAttempt(): Pair<AttemptStateResponse, UUID> {
        val base = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("audio-playing"))
        val firstPart = base.parts.orEmpty().first()
        val attempt = base.copy(
            navigationMode = AttemptStateResponse.NavigationMode.FREE,
            audioPlays = emptyList(),
            parts = listOf(firstPart),
        )
        val audioAssetId = requireNotNull(
            firstPart.items.orEmpty().first().attachments.orEmpty().first().assetId,
        )
        return attempt to audioAssetId
    }

    @Test
    fun requiredUpdateDoesNotInterruptActiveAttempt() {
        val (attempt, audioAssetId) = buildSinglePartAudioAttempt()
        attemptServer.setAttemptState(attempt)

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.active", accountId = "acc-active"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)

        val playback = FakeAudioPlaybackEngine(mediaDurationMs = 30_000L)
        val store = AccountScopedStore(storeRoot, "acc-active")
        val overrides = PlayerRouteOverrides(
            store = store,
            accountId = "acc-active",
            connectivity = MutableConnectivityMonitor(true),
            audioPlaybackEngineFactory = { playback },
        )

        val controller = AppUpdateController(
            currentBuild = 100L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L))
            },
            snoozeStore = inMemorySnoozeStore(),
        )

        var navigator: AppNavigator? = null
        composeRule.setContent {
            val navController = rememberNavController()
            val appNav = AppNavigator(navController)
            navigator = appNav
            CompositionLocalProvider(LocalPlayerRouteOverrides provides overrides) {
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    navController = navController,
                    navigator = appNav,
                    sessionManager = stack.sessionManager,
                    validateOnLaunch = false,
                    appUpdateController = controller,
                )
            }
        }
        composeRule.waitForIdle()

        val nav = requireNotNull(navigator)
        composeRule.runOnIdle { nav.openAttempt(attempt.attemptId.toString()) }
        waitUntilWithMainLooper {
            composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty() &&
                attemptServer.activeSessionId != null &&
                runCatching {
                    composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)).assertIsEnabled()
                    true
                }.getOrDefault(false)
        }

        runBlocking {
            controller.checkForUpdates()
        }
        composeRule.waitForIdle()

        assertEquals(UpdateState.Required, controller.state.value)
        assertEquals(
            "Required update must stay hidden while learner is on attempt screen",
            UpdateState.None,
            controller.visibleState.value,
        )
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()
        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR).assertIsDisplayed()

        composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)).performClick()
        waitUntilWithMainLooper {
            audioServer.calls(AudioEndpoint.OPEN_PLAY).isNotEmpty() &&
                audioServer.calls(AudioEndpoint.FETCH_AUDIO).isNotEmpty() &&
                playback.isPlaying()
        }
        assertTrue(playback.isPlaying())

        composeRule.onAllNodesWithTag(QuestionTestTags.choiceOption("o1")).onFirst().performClick()
        waitUntilWithMainLooper {
            attemptServer.callCount(AttemptOperation.SAVE_ANSWERS) >= 1
        }
        assertTrue(attemptServer.callCount(AttemptOperation.SAVE_ANSWERS) >= 1)

        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON).performClick()
        waitUntilWithMainLooper {
            composeRule.onAllNodes(hasTestTag(PlayerTestTags.SUBMIT_CONFIRM)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(PlayerTestTags.SUBMIT_CONFIRM).performClick()
        waitUntilWithMainLooper {
            attemptServer.callCount(AttemptOperation.SUBMIT) >= 1 &&
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.CLOSED_SCREEN)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()

        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_MY_EXAMS).performClick()
        composeRule.waitForIdle()

        assertEquals(UpdateState.Required, controller.visibleState.value)
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()
    }

    @Test
    fun appUpdateRequiredFromPublicAuthenticatedAndImageClientsWaitsUntilLeavingAttemptAndOther410Ignored() {
        val (attempt, _) = buildSinglePartAudioAttempt()
        attemptServer.setAttemptState(attempt)

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.active", accountId = "acc-410"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val store = AccountScopedStore(storeRoot, "acc-410")
        val overrides = PlayerRouteOverrides(
            store = store,
            accountId = "acc-410",
            connectivity = MutableConnectivityMonitor(true),
        )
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

        var navigator: AppNavigator? = null
        composeRule.setContent {
            val navController = rememberNavController()
            val appNav = AppNavigator(navController)
            navigator = appNav
            CompositionLocalProvider(LocalPlayerRouteOverrides provides overrides) {
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    navController = navController,
                    navigator = appNav,
                    sessionManager = stack.sessionManager,
                    validateOnLaunch = false,
                    appUpdateController = controller,
                )
            }
        }
        composeRule.waitForIdle()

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

        val nav = requireNotNull(navigator)
        composeRule.runOnIdle { nav.openAttempt(attempt.attemptId.toString()) }
        waitUntilWithMainLooper {
            composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty()
        }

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

        composeRule.runOnIdle { nav.closeAttempt() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()

        server.respondApiFixture("GET", "/api/v1/public/app-versions/ANDROID", 200, "app-versions-200-empty.json")
        runBlocking { controller.checkForUpdates() }
        composeRule.waitForIdle()
        assertEquals(UpdateState.None, controller.visibleState.value)
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()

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
    fun lockDuringActiveAttemptKeepsLockScreenAboveRequiredUpdate() {
        val (attempt, _) = buildSinglePartAudioAttempt()
        attemptServer.setAttemptState(attempt)

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.lock", accountId = "acc-lock"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val overrides = PlayerRouteOverrides(
            store = AccountScopedStore(storeRoot, "acc-lock"),
            accountId = "acc-lock",
            connectivity = MutableConnectivityMonitor(true),
        )
        val controller = AppUpdateController(
            currentBuild = 100L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L))
            },
            snoozeStore = inMemorySnoozeStore(),
        )

        var navigator: AppNavigator? = null
        composeRule.setContent {
            val navController = rememberNavController()
            val appNav = AppNavigator(navController)
            navigator = appNav
            CompositionLocalProvider(LocalPlayerRouteOverrides provides overrides) {
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    navController = navController,
                    navigator = appNav,
                    sessionManager = stack.sessionManager,
                    validateOnLaunch = false,
                    appUpdateController = controller,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle { requireNotNull(navigator).openAttempt(attempt.attemptId.toString()) }
        waitUntilWithMainLooper {
            composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty()
        }

        runBlocking { controller.checkForUpdates() }
        composeRule.waitForIdle()
        assertEquals(UpdateState.Required, controller.state.value)
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()

        composeRule.runOnIdle { stack.sessionManager.lockSession() }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(LockTestTags.LOCK_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()

        runBlocking { stack.sessionManager.unlockAndRefresh() }
        waitUntilWithMainLooper {
            composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()

        runBlocking { stack.sessionManager.clearSession(SignOutReason.Expired) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()
    }

    private class TestRotatingActivity(
        private val host: ComponentActivity,
        private val isChangingProvider: () -> Boolean,
    ) : ComponentActivity() {
        init {
            attachBaseContext(host)
        }

        override fun getWindow(): android.view.Window = host.window

        override fun isChangingConfigurations(): Boolean = isChangingProvider()
    }

    @Test
    fun configChangeCoincidingWithSignOutDoesNotKeepAttemptFlagStuck() {
        val (attempt, _) = buildSinglePartAudioAttempt()
        attemptServer.setAttemptState(attempt)

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.rot", accountId = "acc-rot"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val overrides = PlayerRouteOverrides(
            store = AccountScopedStore(storeRoot, "acc-rot"),
            accountId = "acc-rot",
            connectivity = MutableConnectivityMonitor(true),
        )
        val controller = AppUpdateController(
            currentBuild = 100L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L))
            },
            snoozeStore = inMemorySnoozeStore(),
        )

        var changingConfig by mutableStateOf(false)
        var mounted by mutableStateOf(true)
        var navigator: AppNavigator? = null

        composeRule.setContent {
            val rotatingContext = remember(composeRule.activity) {
                TestRotatingActivity(composeRule.activity) { changingConfig }
            }
            CompositionLocalProvider(
                LocalContext provides rotatingContext,
                LocalPlayerRouteOverrides provides overrides,
            ) {
                if (mounted) {
                    val navController = rememberNavController()
                    val appNav = AppNavigator(navController)
                    navigator = appNav
                    AppRoot(
                        preferences = AppPreferences(locale = AppLocale.VI),
                        onSelectLocale = {},
                        onSelectThemeMode = {},
                        navController = navController,
                        navigator = appNav,
                        sessionManager = stack.sessionManager,
                        validateOnLaunch = false,
                        appUpdateController = controller,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle { requireNotNull(navigator).openAttempt(attempt.attemptId.toString()) }
        waitUntilWithMainLooper {
            composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty()
        }
        runBlocking { controller.checkForUpdates() }
        composeRule.waitForIdle()
        assertEquals(UpdateState.None, controller.visibleState.value)

        composeRule.runOnIdle {
            changingConfig = true
            mounted = false
        }
        composeRule.waitForIdle()
        runBlocking { stack.sessionManager.clearSession(SignOutReason.Expired) }
        composeRule.runOnIdle {
            changingConfig = false
            mounted = true
        }
        composeRule.waitForIdle()

        assertEquals(
            "Attempt flag must not remain stuck after config-change coinciding with sign-out",
            UpdateState.Required,
            controller.visibleState.value,
        )
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()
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

    @Test
    fun mainActivityNullNavControllerKeepsAttemptAcrossRotationThemeChangeAndLockUnlock() {
        val (attempt, audioAssetId) = buildSinglePartAudioAttempt()
        val itemId = requireNotNull(attempt.parts.orEmpty().first().items.orEmpty().first().itemId)
        attemptServer.setAttemptState(attempt)
        val examCode = "HSA-MAIN-NULL"
        server.respondJson(
            "GET",
            "/api/v1/me/exams",
            200,
            MyExamsTestFixtures.encodeResponse(
                listOf(
                    MyExamsTestFixtures.makeCard(
                        code = examCode,
                        name = "Đề nghe HSA đang làm trong shell chính",
                        state = MyExamCard.State.IN_PROGRESS,
                        activeAttemptId = attempt.attemptId,
                        actions = listOf(MyExamCard.Actions.CONTINUE),
                    ),
                ),
            ),
        )

        val accountId = "019320a0-0000-7000-8000-000000000001"
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-null", "refresh-null", 300, 604800, false, "student.nullnav", accountId = accountId),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)

        val store = AccountScopedStore(storeRoot, accountId)
        val connectivity = MutableConnectivityMonitor(true)
        app.setTestOverrides(connectivityMonitor = connectivity)
        val playback = FakeAudioPlaybackEngine(mediaDurationMs = 30_000L)
        val overrides = PlayerRouteOverrides(
            store = store,
            accountId = accountId,
            connectivity = connectivity,
            audioPlaybackEngineFactory = { playback },
        )
        val controller = AppUpdateController(
            currentBuild = 100L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L))
            },
            snoozeStore = inMemorySnoozeStore(),
        )

        val retainedViewModelStore = ViewModelStore()
        val retainedOwner = object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = retainedViewModelStore
        }
        var changingConfig by mutableStateOf(false)
        var themeMode by mutableStateOf(ThemeMode.LIGHT)
        val restorer = SavedStateRestorer(composeRule)
        val collectorScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val observedVisibleStates = CopyOnWriteArrayList<UpdateState>()

        try {
            restorer.setContent {
                val rotatingContext = remember(composeRule.activity) {
                    TestRotatingActivity(composeRule.activity) { changingConfig }
                }
                CompositionLocalProvider(
                    LocalContext provides rotatingContext,
                    LocalViewModelStoreOwner provides retainedOwner,
                    LocalPlayerRouteOverrides provides overrides,
                ) {
                    AppRoot(
                        preferences = AppPreferences(locale = AppLocale.VI, themeMode = themeMode),
                        onSelectLocale = {},
                        onSelectThemeMode = {},
                        sessionManager = stack.sessionManager,
                        validateOnLaunch = false,
                        appUpdateController = controller,
                    )
                }
            }

            waitUntilWithMainLooper {
                composeRule.onAllNodes(hasTestTag(MyExamsTestTags.examCardContinue(examCode)))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(MyExamsTestTags.examCardContinue(examCode)).performClick()
            waitUntilWithMainLooper {
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty() &&
                    attemptServer.activeSessionId != null &&
                    runCatching {
                        composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)).assertIsEnabled()
                        true
                    }.getOrDefault(false)
            }

            runBlocking { controller.checkForUpdates() }
            composeRule.waitForIdle()
            assertEquals(UpdateState.Required, controller.state.value)
            assertEquals(UpdateState.None, controller.visibleState.value)

            collectorScope.launch {
                controller.visibleState.collect { observedVisibleStates.add(it) }
            }

            composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)).performClick()
            waitUntilWithMainLooper {
                audioServer.calls(AudioEndpoint.OPEN_PLAY).isNotEmpty() &&
                    audioServer.calls(AudioEndpoint.FETCH_AUDIO).isNotEmpty() &&
                    playback.isPlaying()
            }
            assertTrue(playback.isPlaying())

            changingConfig = true
            restorer.recreate(
                beforeRestore = {
                    changingConfig = false
                    themeMode = ThemeMode.DARK
                },
            )

            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR).assertIsDisplayed()
            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()
            assertTrue("Audio must keep playing across rotation and theme change", playback.isPlaying())
            assertFalse(
                "visibleState must never emit Required during rotation/theme change: $observedVisibleStates",
                observedVisibleStates.contains(UpdateState.Required),
            )

            connectivity.setOnline(false)
            composeRule.onAllNodesWithTag(QuestionTestTags.choiceOption("o1")).onFirst().performClick()
            waitUntilWithMainLooper {
                DraftStore(store).readDraft(attempt.attemptId, itemId) != null
            }

            changingConfig = true
            restorer.recreate(
                beforeRestore = {
                    changingConfig = false
                    themeMode = ThemeMode.LIGHT
                },
            )

            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR).assertIsDisplayed()
            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()
            assertNotNull(
                "Draft must remain intact after offline rotation",
                DraftStore(store).readDraft(attempt.attemptId, itemId),
            )
            assertFalse(
                "visibleState must never emit Required during offline rotation: $observedVisibleStates",
                observedVisibleStates.contains(UpdateState.Required),
            )

            connectivity.setOnline(true)
            composeRule.runOnIdle { stack.sessionManager.lockSession() }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(LockTestTags.LOCK_SCREEN).assertIsDisplayed()
            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()
            assertFalse(
                "visibleState must never emit Required while locked during attempt: $observedVisibleStates",
                observedVisibleStates.contains(UpdateState.Required),
            )

            runBlocking { stack.sessionManager.unlockAndRefresh() }
            waitUntilWithMainLooper {
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR).assertIsDisplayed()
            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()
            assertFalse(
                "visibleState must never emit Required after lock->unlock on null navController: $observedVisibleStates",
                observedVisibleStates.contains(UpdateState.Required),
            )

            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON).performClick()
            waitUntilWithMainLooper {
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.SUBMIT_CONFIRM)).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(PlayerTestTags.SUBMIT_CONFIRM).performClick()
            waitUntilWithMainLooper {
                attemptServer.callCount(AttemptOperation.SUBMIT) >= 1 &&
                    composeRule.onAllNodes(hasTestTag(PlayerTestTags.CLOSED_SCREEN)).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()

            composeRule.onNodeWithTag(PlayerTestTags.CLOSED_MY_EXAMS).performClick()
            composeRule.waitForIdle()

            assertEquals(UpdateState.Required, controller.visibleState.value)
            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()
        } finally {
            collectorScope.cancel()
            retainedViewModelStore.clear()
        }
    }

    private fun createOfflineAppearanceRepository(): AppearanceRepository = AppearanceRepository(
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

    private fun disabledBiometricController(): BiometricController = BiometricController(
        availabilityChecker = FakeBiometricAvailabilityChecker(
            BiometricAvailability.Unavailable(BiometricUnavailableReason.NOT_ENROLLED),
        ),
        vault = FakeBiometricVault(),
        promptMemoryStore = InMemoryBiometricPromptMemoryStore(),
    )

    @Test
    fun leavingAttemptToRequiredUpdateStopsActiveRealtimeHubAndKeepsOfflineDraft() {
        val (attempt, _) = buildSinglePartAudioAttempt()
        val itemId = requireNotNull(attempt.parts.orEmpty().first().items.orEmpty().first().itemId)
        attemptServer.setAttemptState(attempt)

        val activeCard = MyExamsTestFixtures.makeCard(
            code = "HSA-RT-01",
            name = "Đề HSA kiểm tra SSE",
            state = MyExamCard.State.IN_PROGRESS,
            activeAttemptId = attempt.attemptId,
            actions = listOf(MyExamCard.Actions.CONTINUE),
        )
        server.respondJson("GET", "/api/v1/me/exams", 200, MyExamsTestFixtures.encodeResponse(listOf(activeCard)))

        val principal = "principal-attempt-leave"
        server.respond("GET", "/api/v1/me/events") {
            val payload = buildString {
                append("event: ready\ndata: {}\n\n")
                repeat(40) { append("event: ping\ndata: {}\n\n") }
            }
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setHeader(PRINCIPAL_HEADER_NAME, principal)
                .setBody(payload)
                .throttleBody(24, 150, TimeUnit.MILLISECONDS)
        }
        server.respondJson(
            "GET",
            "/api/v1/me/deprecated-check",
            410,
            """{"code":"APP_UPDATE_REQUIRED","message":"Update required","fieldErrors":[],"traceId":"t-rt"}""",
        )

        val accountId = "acc-rt-main"
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.rt", accountId = accountId),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)
        AccountScopedStore.wipeAccount(app.accountScopedStoreProvider.rootDir, accountId)
        val store = app.accountScopedStoreProvider.storeFor(accountId)
        val connectivity = MutableConnectivityMonitor(true)
        val controller = AppUpdateController(
            currentBuild = 200L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = null, recommendedBuild = null))
            },
            snoozeStore = inMemorySnoozeStore(),
            errorCodes = stack.apiErrorCodes.events,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

        app.setTestOverrides(
            appearanceRepository = createOfflineAppearanceRepository(),
            biometricController = disabledBiometricController(),
            connectivityMonitor = connectivity,
            appUpdateController = controller,
        )
        AppSessionContainer.setTestStack(app, stack)

        val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        val activityController = Robolectric.buildActivity(MainActivity::class.java).setup()
        var destroyed = false
        try {
            waitUntilWithMainLooper { stack.realtimeHub.health.value is Health.Healthy }
            waitUntilWithMainLooper {
                composeRule.onAllNodes(hasTestTag(MyExamsTestTags.examCardContinue("HSA-RT-01")))
                    .fetchSemanticsNodes().isNotEmpty()
            }

            composeRule.onNodeWithTag(MyExamsTestTags.examCardContinue("HSA-RT-01")).performClick()
            waitUntilWithMainLooper {
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty() &&
                    attemptServer.activeSessionId != null
            }

            connectivity.setOnline(false)
            composeRule.onAllNodesWithTag(QuestionTestTags.choiceOption("o1")).onFirst().performClick()
            waitUntilWithMainLooper {
                DraftStore(store).readDraft(attempt.attemptId, itemId) != null
            }
            val savedDraftBefore410 = requireNotNull(DraftStore(store).readDraft(attempt.attemptId, itemId))

            stack.authenticatedOkHttpClient.newCall(
                Request.Builder().url(server.url("/api/v1/me/deprecated-check")).build(),
            ).execute().close()
            composeRule.waitForIdle()

            assertEquals(UpdateState.Required, controller.state.value)
            assertEquals(UpdateState.None, controller.visibleState.value)
            assertTrue(
                "SSE must stay active while learner is still taking the attempt",
                stack.realtimeHub.health.value is Health.Healthy,
            )
            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()

            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_BACK).performClick()
            waitUntilWithMainLooper {
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.LEAVE_CONFIRM)).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(PlayerTestTags.LEAVE_CONFIRM).performClick()
            waitUntilWithMainLooper {
                controller.visibleState.value == UpdateState.Required &&
                    stack.realtimeHub.health.value == Health.Idle
            }
            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()
            assertEquals(
                "Offline attempt draft must stay intact after leaving attempt to Required Update screen",
                savedDraftBefore410,
                DraftStore(store).readDraft(attempt.attemptId, itemId),
            )

            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
            waitUntilWithMainLooper {
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty() &&
                    controller.visibleState.value == UpdateState.None &&
                    stack.realtimeHub.health.value is Health.Healthy
            }
            assertEquals(
                "Attempt draft must remain intact after resuming into attempt and restarting SSE",
                savedDraftBefore410,
                DraftStore(store).readDraft(attempt.attemptId, itemId),
            )

            activityController.pause().stop().destroy()
            destroyed = true
        } finally {
            if (!destroyed) runCatching { activityController.pause().stop().destroy() }
            sub.close()
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
            AccountScopedStore.wipeAccount(app.accountScopedStoreProvider.rootDir, accountId)
        }
    }

    @Test
    fun sse410AppUpdateRequiredDuringAttemptKeepsAttemptAndDraftWithoutReconnectStormAndStopsWhenLeaving() {
        val (attempt, _) = buildSinglePartAudioAttempt()
        val itemId = requireNotNull(attempt.parts.orEmpty().first().items.orEmpty().first().itemId)
        attemptServer.setAttemptState(attempt)

        val activeCard = MyExamsTestFixtures.makeCard(
            code = "HSA-SSE-410",
            name = "Đề HSA kiểm tra SSE 410",
            state = MyExamCard.State.IN_PROGRESS,
            activeAttemptId = attempt.attemptId,
            actions = listOf(MyExamCard.Actions.CONTINUE),
        )
        server.respondJson("GET", "/api/v1/me/exams", 200, MyExamsTestFixtures.encodeResponse(listOf(activeCard)))

        val return410ForEvents = AtomicBoolean(false)
        val sse410Calls = AtomicInteger(0)
        val principal = "principal-attempt-410"
        server.respond("GET", "/api/v1/me/events") {
            if (!return410ForEvents.get()) {
                val payload = buildString {
                    append("event: ready\ndata: {}\n\n")
                    repeat(40) { append("event: ping\ndata: {}\n\n") }
                }
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setHeader(PRINCIPAL_HEADER_NAME, principal)
                    .setBody(payload)
                    .throttleBody(24, 150, TimeUnit.MILLISECONDS)
            } else {
                sse410Calls.incrementAndGet()
                MockResponse()
                    .setResponseCode(410)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"code":"APP_UPDATE_REQUIRED","message":"Update required","fieldErrors":[],"traceId":"t-sse-410"}""")
            }
        }

        val accountId = "acc-rt-410"
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-410", "refresh-410", 300, 604800, false, "student.rt410", accountId = accountId),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)
        AccountScopedStore.wipeAccount(app.accountScopedStoreProvider.rootDir, accountId)
        val store = app.accountScopedStoreProvider.storeFor(accountId)
        val connectivity = MutableConnectivityMonitor(true)
        val controller = AppUpdateController(
            currentBuild = 200L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = null, recommendedBuild = null))
            },
            snoozeStore = inMemorySnoozeStore(),
            errorCodes = stack.apiErrorCodes.events,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

        app.setTestOverrides(
            appearanceRepository = createOfflineAppearanceRepository(),
            biometricController = disabledBiometricController(),
            connectivityMonitor = connectivity,
            appUpdateController = controller,
        )
        AppSessionContainer.setTestStack(app, stack)

        val activityController = Robolectric.buildActivity(MainActivity::class.java).setup()
        var destroyed = false
        var sub: AutoCloseable? = null
        try {
            waitUntilWithMainLooper {
                composeRule.onAllNodes(hasTestTag(MyExamsTestTags.examCardContinue("HSA-SSE-410")))
                    .fetchSemanticsNodes().isNotEmpty()
            }

            composeRule.onNodeWithTag(MyExamsTestTags.examCardContinue("HSA-SSE-410")).performClick()
            waitUntilWithMainLooper {
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty() &&
                    attemptServer.activeSessionId != null
            }

            connectivity.setOnline(false)
            composeRule.onAllNodesWithTag(QuestionTestTags.choiceOption("o1")).onFirst().performClick()
            waitUntilWithMainLooper {
                DraftStore(store).readDraft(attempt.attemptId, itemId) != null
            }
            val savedDraft = requireNotNull(DraftStore(store).readDraft(attempt.attemptId, itemId))

            waitUntilWithMainLooper { stack.realtimeHub.health.value == Health.Idle }
            return410ForEvents.set(true)
            sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
            waitUntilWithMainLooper {
                sse410Calls.get() >= 1 && controller.state.value == UpdateState.Required
            }

            assertEquals(UpdateState.None, controller.visibleState.value)
            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR).assertIsDisplayed()
            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()
            assertEquals(savedDraft, DraftStore(store).readDraft(attempt.attemptId, itemId))

            Thread.sleep(400L)
            ShadowLooper.idleMainLooper()
            assertEquals(
                "SSE 410 during attempt must respect backoff and avoid reconnect storm in initial window",
                1,
                sse410Calls.get(),
            )

            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_BACK).performClick()
            waitUntilWithMainLooper {
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.LEAVE_CONFIRM)).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(PlayerTestTags.LEAVE_CONFIRM).performClick()
            waitUntilWithMainLooper {
                controller.visibleState.value == UpdateState.Required &&
                    composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.REQUIRED_SCREEN)).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()
            assertFalse(stack.realtimeHub.health.value is Health.Healthy)
            assertFalse(stack.realtimeHub.health.value is Health.Connecting)

            activityController.pause().stop()
            ShadowLooper.idleMainLooper()
            activityController.start().resume()
            ShadowLooper.idleMainLooper()
            Thread.sleep(300L)
            ShadowLooper.idleMainLooper()
            assertEquals(
                "After leaving attempt to UpdateRequiredScreen, SSE must stay stopped with no further calls",
                1,
                sse410Calls.get(),
            )
            assertEquals(savedDraft, DraftStore(store).readDraft(attempt.attemptId, itemId))

            activityController.pause().stop().destroy()
            destroyed = true
        } finally {
            sub?.close()
            if (!destroyed) runCatching { activityController.pause().stop().destroy() }
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
            AccountScopedStore.wipeAccount(app.accountScopedStoreProvider.rootDir, accountId)
        }
    }
}
