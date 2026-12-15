package vn.unicom.thi360.feature.appupdate

import android.content.Intent
import android.net.Uri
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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.appupdate.AppUpdateController
import vn.unicom.thi360.core.appupdate.AppUpdatePolicy
import vn.unicom.thi360.core.appupdate.AppUpdatePolicyGateway
import vn.unicom.thi360.core.appupdate.UpdateReminderSnooze
import vn.unicom.thi360.core.appupdate.UpdateReminderSnoozeStore
import vn.unicom.thi360.core.appupdate.UpdateState
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.AttemptItemView
import vn.unicom.thi360.core.network.generated.model.AttemptPartStateView
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.MyExamCard
import vn.unicom.thi360.core.network.generated.model.SingleChoice
import vn.unicom.thi360.core.network.generated.model.StartAttemptResponse
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.push.PushNotificationChannel
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SignOutReason
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.attachments.AudioEndpoint
import vn.unicom.thi360.feature.attachments.FakeAudioPlaybackEngine
import vn.unicom.thi360.feature.attachments.FakeAudioServerAddon
import vn.unicom.thi360.feature.attachments.playback.AudioMediaSessionBridge
import vn.unicom.thi360.feature.attachments.ui.AttachmentTestTags
import vn.unicom.thi360.feature.attemptengine.DraftStore
import vn.unicom.thi360.feature.attemptengine.FakeAttemptServer
import vn.unicom.thi360.feature.attemptengine.PartSelection
import vn.unicom.thi360.feature.lock.LockTestTags
import vn.unicom.thi360.feature.login.LoginTestTags
import vn.unicom.thi360.feature.myexams.MyExamsSessionMemory
import vn.unicom.thi360.feature.myexams.MyExamsTestFixtures
import vn.unicom.thi360.feature.notifications.NotificationSessionMemory
import vn.unicom.thi360.feature.player.FakePlayerPrepareApi
import vn.unicom.thi360.feature.player.PlayerTestFixtures
import vn.unicom.thi360.feature.player.PlayerTestTags
import vn.unicom.thi360.feature.prepare.PrepareTestTags
import vn.unicom.thi360.feature.prepare.StartContext
import vn.unicom.thi360.feature.prepare.StartContextStore
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.feature.recovery.PasswordTestTags
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags
import vn.unicom.thi360.shell.routes.InboundLinkParser
import vn.unicom.thi360.shell.routes.InboundLinkRouter
import vn.unicom.thi360.shell.routes.LocalPlayerRouteOverrides
import vn.unicom.thi360.shell.routes.PlayerRouteOverrides
import vn.unicom.thi360.testing.ContractFakeServer
import vn.unicom.thi360.testing.SavedStateRestorer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h844dp")
class ResumeFlowTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: Thi360Application
    private lateinit var server: ContractFakeServer
    private lateinit var attemptServer: FakeAttemptServer
    private lateinit var storeRoot: File

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = ContractFakeServer().start()
        attemptServer = FakeAttemptServer().start()
        storeRoot = Files.createTempDirectory("thi360-resume-flow-").toFile()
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
        attemptServer.shutdown()
        server.shutdown()
        storeRoot.deleteRecursively()
    }

    private fun inMemorySnoozeStore(): UpdateReminderSnoozeStore = object : UpdateReminderSnoozeStore {
        private var stored: UpdateReminderSnooze? = null
        override suspend fun read(): UpdateReminderSnooze? = stored
        override suspend fun save(snooze: UpdateReminderSnooze) {
            stored = snooze
        }
    }

    private fun requiredController(): AppUpdateController = AppUpdateController(
        currentBuild = 100L,
        isDebugBuild = false,
        policyGateway = object : AppUpdatePolicyGateway {
            override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L))
        },
        snoozeStore = inMemorySnoozeStore(),
    ).also { runBlocking { it.checkForUpdates() } }

    @Test
    fun deepLinkCannotEscapeResumeFlow() {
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

        val router = InboundLinkRouter(allowedHostProvider = { "10.0.2.2" })
        val customDeepLinkRan = AtomicBoolean(false)
        router.register(
            parser = InboundLinkParser { uri ->
                if (uri.path == "/orders") ({ customDeepLinkRan.set(true) }) else null
            },
            requiresUnlockedSession = true,
        )
        val controller = requiredController()

        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                inboundLinkRouter = router,
                appUpdateController = controller,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_FLOW_HOST).assertIsDisplayed()

        val resetIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://10.0.2.2/reset-password?token=valid-reset-token-123456"),
        )
        assertFalse(router.handleIntent(resetIntent))
        composeRule.waitForIdle()
        assertNull(
            "Deep link must not open reset overlay while update is required",
            router.activeResetOverlay.value,
        )

        assertFalse(router.handleIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://10.0.2.2/orders"))))
        assertFalse("Custom deep link must not execute while update is required", customDeepLinkRan.get())

        val notifId = UUID.randomUUID()
        val notifIntent = Intent("${PushNotificationChannel.ACTION_OPEN_NOTIFICATION_PREFIX}$notifId").apply {
            putExtra(PushNotificationChannel.EXTRA_NOTIFICATION_ID, notifId.toString())
        }
        assertFalse(router.handleIntent(notifIntent))
        router.enqueueNotificationTap(notifId)
        assertNull("Notification tap must be ignored while update is required", router.pendingNotificationTap.value)

        composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_FLOW_HOST).assertIsDisplayed()
    }

    @Test
    fun noUnfinishedAttemptsShowsFriendlyEmptyMessageAndNoStartAction() {
        val canStartOnly = listOf(
            MyExamsTestFixtures.makeCard(
                code = "HSA-01",
                name = "Đề thi thử HSA số 1",
                state = MyExamCard.State.CAN_START,
                activeAttemptId = null,
                actions = listOf(MyExamCard.Actions.START),
            ),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.empty"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = requiredController()

        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                appUpdateController = controller,
                resumableAttemptsGateway = ResumableAttemptsGateway { ApiResult.Success(canStartOnly) },
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.RESUME_LIST_EMPTY)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Bạn không có bài nào đang làm dở").assertIsDisplayed()
        composeRule.onNodeWithText("Đề thi thử HSA số 1").assertDoesNotExist()
    }

    @Test
    fun singleStartingAttemptEntersPlayerDirectlyAndLeavingReturnsToRequiredScreen() {
        val starting = PlayerTestFixtures.attemptState("starting")
        attemptServer.setAttemptState(starting)

        val store = AccountScopedStore(storeRoot, "acc-single")
        val startContextStore = StartContextStore(store)
        startContextStore.save(
            starting.attemptId,
            StartContext(
                entitlementId = UUID.randomUUID().toString(),
                examTitle = "Đề HSA đang tạo",
                examKindLabel = "HSA",
            ),
        )
        val overrides = PlayerRouteOverrides(
            attemptApi = attemptServer.virtualTimeApi(),
            prepareApi = FakePlayerPrepareApi(getStateHandler = { ApiResult.Success(starting) }),
            store = store,
            accountId = "acc-single",
            connectivity = MutableConnectivityMonitor(true),
            startContextStore = startContextStore,
        )

        val singleCard = MyExamsTestFixtures.makeCard(
            code = "HSA-WAIT",
            name = "Đề HSA đang tạo",
            state = MyExamCard.State.IN_PROGRESS,
            activeAttemptId = starting.attemptId,
            actions = listOf(MyExamCard.Actions.CONTINUE),
        ).copy(activeAttemptState = MyExamCard.ActiveAttemptState.STARTING)

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.single"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = requiredController()

        composeRule.setContent {
            CompositionLocalProvider(LocalPlayerRouteOverrides provides overrides) {
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    sessionManager = stack.sessionManager,
                    validateOnLaunch = false,
                    appUpdateController = controller,
                    resumableAttemptsGateway = ResumableAttemptsGateway { ApiResult.Success(listOf(singleCard)) },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodes(hasTestTag(PrepareTestTags.WAITING_SCREEN)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_LIST_SCREEN).assertDoesNotExist()
    }

    @Test
    fun multipleUnfinishedAttemptsShowsListWithoutUuidsAndSelectingOpensPlayerAndBackReturnsToRequired() {
        val openAttempt = PlayerTestFixtures.withFutureDeadlines(
            PlayerTestFixtures.attemptState("in-progress-per-part"),
        )
        attemptServer.setAttemptState(openAttempt)
        val secondAttemptId = UUID.randomUUID()

        val cards = listOf(
            MyExamsTestFixtures.makeCard(
                code = "HSA-01",
                name = "Đề thi thử HSA 01",
                state = MyExamCard.State.IN_PROGRESS,
                activeAttemptId = openAttempt.attemptId,
                actions = listOf(MyExamCard.Actions.CONTINUE),
            ).copy(activeAttemptState = MyExamCard.ActiveAttemptState.IN_PROGRESS),
            MyExamsTestFixtures.makeCard(
                code = "TSA-02",
                name = "Đề thi thử TSA 02",
                state = MyExamCard.State.IN_PROGRESS,
                activeAttemptId = secondAttemptId,
                actions = listOf(MyExamCard.Actions.CONTINUE),
            ).copy(activeAttemptState = MyExamCard.ActiveAttemptState.STARTING),
            MyExamsTestFixtures.makeCard(
                code = "NEW-03",
                name = "Đề chưa bắt đầu",
                state = MyExamCard.State.CAN_START,
                activeAttemptId = null,
                actions = listOf(MyExamCard.Actions.START),
            ),
        )

        val store = AccountScopedStore(storeRoot, "acc-multi")
        val overrides = PlayerRouteOverrides(
            attemptApi = attemptServer.virtualTimeApi(),
            store = store,
            accountId = "acc-multi",
            connectivity = MutableConnectivityMonitor(true),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.multi"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = requiredController()

        composeRule.setContent {
            CompositionLocalProvider(LocalPlayerRouteOverrides provides overrides) {
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    sessionManager = stack.sessionManager,
                    validateOnLaunch = false,
                    appUpdateController = controller,
                    resumableAttemptsGateway = ResumableAttemptsGateway { ApiResult.Success(cards) },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.resumeAttemptCard(openAttempt.attemptId.toString())))
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("Đề thi thử HSA 01").assertIsDisplayed()
        composeRule.onNodeWithText("Đề thi thử TSA 02").assertIsDisplayed()
        composeRule.onNodeWithText("Đề chưa bắt đầu").assertDoesNotExist()
        composeRule.onNodeWithText(openAttempt.attemptId.toString(), substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(secondAttemptId.toString(), substring = true).assertDoesNotExist()

        composeRule.onNodeWithTag(AppUpdateTestTags.resumeAttemptCard(openAttempt.attemptId.toString())).performClick()
        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR).assertIsDisplayed()
        assertEquals(
            "AppUpdateController.visibleState must report None while learner is in ResumeFlowStep.Player",
            UpdateState.None,
            controller.visibleState.value,
        )
    }

    @Test
    fun networkErrorShowsRetryButtonNotEmptyMessageAndRetryRecovers() {
        val calls = AtomicInteger(0)
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.retry"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = requiredController()

        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                appUpdateController = controller,
                resumableAttemptsGateway = ResumableAttemptsGateway {
                    if (calls.incrementAndGet() == 1) {
                        ApiResult.HttpFailure(statusCode = 503, error = null)
                    } else {
                        ApiResult.Success(emptyList())
                    }
                },
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.RESUME_LIST_RETRY)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_LIST_ERROR).assertIsDisplayed()
        composeRule.onNodeWithText("Thử lại").assertIsDisplayed()
        composeRule.onNodeWithText("Bạn không có bài nào đang làm dở").assertDoesNotExist()

        composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_LIST_RETRY).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.RESUME_LIST_EMPTY)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(2, calls.get())
    }

    @Test
    fun authFlowsLockedMustChangePasswordAndSwitchAccountReturnToResumeListAndCancelReturnsToRequired() {
        val attemptB1 = UUID.randomUUID()
        val attemptB2 = UUID.randomUUID()
        val accountBCards = listOf(
            MyExamsTestFixtures.makeCard(
                code = "B-01",
                name = "Bài của tài khoản B - 1",
                state = MyExamCard.State.IN_PROGRESS,
                activeAttemptId = attemptB1,
                actions = listOf(MyExamCard.Actions.CONTINUE),
            ),
            MyExamsTestFixtures.makeCard(
                code = "B-02",
                name = "Bài của tài khoản B - 2",
                state = MyExamCard.State.IN_PROGRESS,
                activeAttemptId = attemptB2,
                actions = listOf(MyExamCard.Actions.CONTINUE),
            ),
        )
        val accountACards = listOf(
            MyExamsTestFixtures.makeCard(
                code = "A-01",
                name = "Bài của tài khoản A - 1",
                state = MyExamCard.State.IN_PROGRESS,
                activeAttemptId = UUID.randomUUID(),
                actions = listOf(MyExamCard.Actions.CONTINUE),
            ),
            MyExamsTestFixtures.makeCard(
                code = "A-02",
                name = "Bài của tài khoản A - 2",
                state = MyExamCard.State.IN_PROGRESS,
                activeAttemptId = UUID.randomUUID(),
                actions = listOf(MyExamCard.Actions.CONTINUE),
            ),
        )

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-a", "refresh-a", 300, 604800, false, "student.a"),
            ),
            localeProvider = { AppLocale.VI },
            startLocked = true,
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = requiredController()

        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                appUpdateController = controller,
                resumableAttemptsGateway = ResumableAttemptsGateway {
                    val user = (stack.sessionManager.state.value as? vn.unicom.thi360.core.session.SessionState.Active)?.username
                    if (user == "student.b") {
                        ApiResult.Success(accountBCards)
                    } else {
                        ApiResult.Success(accountACards)
                    }
                },
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LockTestTags.LOCK_SCREEN).assertIsDisplayed()

        composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_AUTH_CANCEL).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitForIdle()
        runBlocking { stack.sessionManager.unlockAndRefresh() }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.RESUME_LIST_SCREEN)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Bài của tài khoản A - 1").assertIsDisplayed()

        runBlocking { stack.sessionManager.clearSession(SignOutReason.Expired) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LoginTestTags.SCREEN_PHONE).assertIsDisplayed()

        server.respondAuthFixture("POST", "/api/v1/auth/mobile/login", 200, "login-200-must-change-password.json")
        runBlocking { stack.sessionManager.login("student.b", "Pass1234!") }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PasswordTestTags.SCREEN).assertIsDisplayed()

        runBlocking { stack.sessionManager.markPasswordChanged() }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.resumeAttemptCard(attemptB1.toString())))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Bài của tài khoản B - 1").assertIsDisplayed()
        composeRule.onNodeWithText("Bài của tài khoản B - 2").assertIsDisplayed()
        composeRule.onNodeWithText("Bài của tài khoản A - 1").assertDoesNotExist()
    }

    @Test
    fun attemptAlreadyClosedElsewhereShowsNoticeAndRefreshesList() {
        val base = PlayerTestFixtures.attemptState("in-progress-per-part")
        val submittedOnOtherDevice = base.copy(state = AttemptStateResponse.State.SCORED)
        attemptServer.setAttemptState(submittedOnOtherDevice)

        val staleCard = MyExamsTestFixtures.makeCard(
            code = "HSA-STALE",
            name = "Đề vừa nộp ở máy khác",
            state = MyExamCard.State.IN_PROGRESS,
            activeAttemptId = submittedOnOtherDevice.attemptId,
            actions = listOf(MyExamCard.Actions.CONTINUE),
        )
        val fetchCount = AtomicInteger(0)

        val store = AccountScopedStore(storeRoot, "acc-closed")
        val overrides = PlayerRouteOverrides(
            attemptApi = attemptServer.virtualTimeApi(),
            store = store,
            accountId = "acc-closed",
            connectivity = MutableConnectivityMonitor(true),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.closed"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = requiredController()

        composeRule.setContent {
            CompositionLocalProvider(LocalPlayerRouteOverrides provides overrides) {
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    sessionManager = stack.sessionManager,
                    validateOnLaunch = false,
                    appUpdateController = controller,
                    resumableAttemptsGateway = ResumableAttemptsGateway {
                        if (fetchCount.incrementAndGet() == 1) {
                            ApiResult.Success(listOf(staleCard))
                        } else {
                            ApiResult.Success(emptyList())
                        }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()

        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.RESUME_LIST_CLOSED_NOTICE))
                .fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.RESUME_LIST_EMPTY))
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_LIST_CLOSED_NOTICE).assertIsDisplayed()
        composeRule.onNodeWithText("Bạn không có bài nào đang làm dở").assertIsDisplayed()
        assertEquals("List must be refreshed after closed attempt detection", 2, fetchCount.get())
    }

    @Test
    fun abortedStartingAttemptInResumeFlowNeverSendsPostCreateAttempt() {
        val starting = PlayerTestFixtures.attemptState("starting")
        val aborted = PlayerTestFixtures.attemptState("aborted").copy(attemptId = starting.attemptId)
        attemptServer.setAttemptState(starting)

        val abortedJson = Serializer.kotlinxSerializationJson.encodeToString(
            AttemptStateResponse.serializer(),
            aborted,
        )
        val createdJson = Serializer.kotlinxSerializationJson.encodeToString(
            StartAttemptResponse.serializer(),
            StartAttemptResponse(
                attemptId = UUID.randomUUID(),
                resumed = false,
                retryable = false,
                state = StartAttemptResponse.State.STARTING,
            ),
        )
        server.respondJson("GET", "/api/v1/me/attempts/${starting.attemptId}", 200, abortedJson)
        server.respondJson("POST", "/api/v1/me/attempts", 201, createdJson)

        val store = AccountScopedStore(storeRoot, "acc-r12")
        val startContextStore = StartContextStore(store)
        startContextStore.save(
            starting.attemptId,
            StartContext(
                entitlementId = UUID.randomUUID().toString(),
                examTitle = "Đề HSA đang tạo bị huỷ",
                examKindLabel = "HSA",
            ),
        )
        val overrides = PlayerRouteOverrides(
            attemptApi = attemptServer.virtualTimeApi(),
            prepareApi = null,
            store = store,
            accountId = "acc-r12",
            connectivity = MutableConnectivityMonitor(true),
            startContextStore = startContextStore,
        )

        val singleCard = MyExamsTestFixtures.makeCard(
            code = "HSA-ABORT",
            name = "Đề HSA đang tạo bị huỷ",
            state = MyExamCard.State.IN_PROGRESS,
            activeAttemptId = starting.attemptId,
            actions = listOf(MyExamCard.Actions.CONTINUE),
        ).copy(activeAttemptState = MyExamCard.ActiveAttemptState.STARTING)
        val listFetches = AtomicInteger(0)

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.r12", accountId = "acc-r12"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = requiredController()

        composeRule.setContent {
            CompositionLocalProvider(LocalPlayerRouteOverrides provides overrides) {
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    sessionManager = stack.sessionManager,
                    validateOnLaunch = false,
                    appUpdateController = controller,
                    resumableAttemptsGateway = ResumableAttemptsGateway {
                        if (listFetches.incrementAndGet() == 1) {
                            ApiResult.Success(listOf(singleCard))
                        } else {
                            ApiResult.Success(emptyList())
                        }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitUntil(10_000L) {
            ShadowLooper.idleMainLooper()
            composeRule.onAllNodes(hasTestTag(PrepareTestTags.WAITING_SCREEN))
                .fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.RESUME_LIST_CLOSED_NOTICE))
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.mainClock.advanceTimeBy(2_000L)
        composeRule.waitUntil(10_000L) {
            ShadowLooper.idleMainLooper()
            composeRule.mainClock.advanceTimeBy(1_000L)
            composeRule.onAllNodes(hasTestTag(PrepareTestTags.WAITING_RETRY_BUTTON))
                .fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.RESUME_LIST_CLOSED_NOTICE))
                    .fetchSemanticsNodes().isNotEmpty()
        }

        if (composeRule.onAllNodes(hasTestTag(PrepareTestTags.WAITING_RETRY_BUTTON)).fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).performClick()
            composeRule.waitForIdle()
            val deadline = System.currentTimeMillis() + 3_000L
            while (server.requestCount("POST", "/api/v1/me/attempts") == 0 &&
                composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.RESUME_LIST_CLOSED_NOTICE))
                    .fetchSemanticsNodes().isEmpty() &&
                System.currentTimeMillis() < deadline
            ) {
                ShadowLooper.idleMainLooper()
                Thread.sleep(25L)
            }
        }

        assertEquals(
            "Resume flow must NEVER send POST /api/v1/me/attempts",
            0,
            server.requestCount("POST", "/api/v1/me/attempts"),
        )
        composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_LIST_CLOSED_NOTICE).assertIsDisplayed()
        assertTrue("List must be refreshed after aborted attempt", listFetches.get() >= 2)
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
    fun resumePlayerSurvivesConfigChangeAndOfflineWithoutInterruptingAudioOrLosingDraft() {
        val base = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("audio-playing"))
        val firstPart = base.parts.orEmpty().first()
        val audioAttempt = base.copy(
            navigationMode = AttemptStateResponse.NavigationMode.FREE,
            audioPlays = emptyList(),
            parts = listOf(firstPart),
        )
        val audioAssetId = requireNotNull(
            firstPart.items.orEmpty().first().attachments.orEmpty().first().assetId,
        )
        val itemId = requireNotNull(firstPart.items.orEmpty().first().itemId)
        val audioServer = FakeAudioServerAddon(attemptServer, defaultDurationMs = 30_000L, defaultMaxPlays = 2)
        attemptServer.setAttemptState(audioAttempt)

        val secondAttemptId = UUID.randomUUID()
        val cards = listOf(
            MyExamsTestFixtures.makeCard(
                code = "HSA-AUDIO",
                name = "Đề nghe HSA đang làm",
                state = MyExamCard.State.IN_PROGRESS,
                activeAttemptId = audioAttempt.attemptId,
                actions = listOf(MyExamCard.Actions.CONTINUE),
            ),
            MyExamsTestFixtures.makeCard(
                code = "TSA-OTHER",
                name = "Đề TSA khác đang dở",
                state = MyExamCard.State.IN_PROGRESS,
                activeAttemptId = secondAttemptId,
                actions = listOf(MyExamCard.Actions.CONTINUE),
            ),
        )

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = attemptServer.contractServer.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-rot", "refresh-rot", 300, 604800, false, "student.r13a", accountId = "acc-r13a"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)

        val store = AccountScopedStore(storeRoot, "acc-r13a")
        val connectivity = MutableConnectivityMonitor(true)
        val playback = FakeAudioPlaybackEngine(mediaDurationMs = 30_000L)
        val overrides = PlayerRouteOverrides(
            store = store,
            accountId = "acc-r13a",
            connectivity = connectivity,
            audioPlaybackEngineFactory = { playback },
        )
        val controller = requiredController()

        val listCalls = AtomicInteger(0)
        val offlineList = AtomicBoolean(false)
        val gateway = ResumableAttemptsGateway {
            listCalls.incrementAndGet()
            if (offlineList.get()) {
                ApiResult.NetworkFailure(IOException("offline"))
            } else {
                ApiResult.Success(cards)
            }
        }

        val retainedViewModelStore = ViewModelStore()
        val retainedOwner = object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = retainedViewModelStore
        }
        var changingConfig by mutableStateOf(false)
        var themeMode by mutableStateOf(ThemeMode.LIGHT)
        val restorer = SavedStateRestorer(composeRule)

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
                        resumableAttemptsGateway = gateway,
                    )
                }
            }

            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.resumeAttemptCard(audioAttempt.attemptId.toString())))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(AppUpdateTestTags.resumeAttemptCard(audioAttempt.attemptId.toString())).performClick()
            composeRule.waitUntil(10_000L) {
                ShadowLooper.idleMainLooper()
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty() &&
                    attemptServer.activeSessionId != null &&
                    runCatching {
                        composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)).assertIsEnabled()
                        true
                    }.getOrDefault(false)
            }

            composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)).performClick()
            composeRule.waitUntil(10_000L) {
                ShadowLooper.idleMainLooper()
                audioServer.calls(AudioEndpoint.OPEN_PLAY).isNotEmpty() &&
                    audioServer.calls(AudioEndpoint.FETCH_AUDIO).isNotEmpty() &&
                    playback.isPlaying()
            }
            offlineList.set(true)

            changingConfig = true
            restorer.recreate(
                beforeRestore = {
                    changingConfig = false
                    themeMode = ThemeMode.DARK
                },
            )

            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR).assertIsDisplayed()
            composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_LIST_ERROR).assertDoesNotExist()
            composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_LIST_SCREEN).assertDoesNotExist()
            assertTrue("Audio must keep playing across rotation/theme change", playback.isPlaying())
            assertEquals("Config change must not re-fetch /me/exams", 1, listCalls.get())

            connectivity.setOnline(false)
            composeRule.onAllNodesWithTag(QuestionTestTags.choiceOption("o1")).onFirst().performClick()
            composeRule.waitUntil(5_000L) {
                ShadowLooper.idleMainLooper()
                DraftStore(store).readDraft(audioAttempt.attemptId, itemId) != null
            }

            changingConfig = true
            restorer.recreate(
                beforeRestore = {
                    changingConfig = false
                    themeMode = ThemeMode.LIGHT
                },
            )

            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR).assertIsDisplayed()
            composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_LIST_ERROR).assertDoesNotExist()
            assertEquals("Offline config change must not re-fetch /me/exams", 1, listCalls.get())
            assertNotNull("Draft must remain intact after offline rotation", DraftStore(store).readDraft(audioAttempt.attemptId, itemId))
        } finally {
            retainedViewModelStore.clear()
        }
    }

    @Test
    fun resumePlayerRestoresAfterProcessDeathWithoutFlashingMyExams() {
        val openAttempt = PlayerTestFixtures.withFutureDeadlines(
            PlayerTestFixtures.attemptState("in-progress-per-part"),
        )
        attemptServer.setAttemptState(openAttempt)
        val firstOpenPart = PartSelection.sortedParts(openAttempt)
            .first { it.state == AttemptPartStateView.State.OPEN }
        val firstSingleChoice = PartSelection.leafItems(firstOpenPart)
            .first { it.questionType == AttemptItemView.QuestionType.SINGLE_CHOICE }
        val itemId = requireNotNull(firstSingleChoice.itemId)
        val optionId = requireNotNull((firstSingleChoice.questionBody as SingleChoice).options?.firstOrNull()?.id)

        val cards = listOf(
            MyExamsTestFixtures.makeCard(
                code = "HSA-PD1",
                name = "Đề 1 đang làm",
                state = MyExamCard.State.IN_PROGRESS,
                activeAttemptId = openAttempt.attemptId,
                actions = listOf(MyExamCard.Actions.CONTINUE),
            ),
            MyExamsTestFixtures.makeCard(
                code = "HSA-PD2",
                name = "Đề 2 đang làm",
                state = MyExamCard.State.IN_PROGRESS,
                activeAttemptId = UUID.randomUUID(),
                actions = listOf(MyExamCard.Actions.CONTINUE),
            ),
        )

        val sharedTokens = Tokens("access-pd", "refresh-pd", 300, 604800, false, "student.pd", accountId = "acc-pd")
        val store = AccountScopedStore(storeRoot, "acc-pd")
        val connectivity = MutableConnectivityMonitor(true)
        val overrides = PlayerRouteOverrides(
            attemptApi = attemptServer.virtualTimeApi(),
            store = store,
            accountId = "acc-pd",
            connectivity = connectivity,
        )

        fun newStack() = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(sharedTokens),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )

        var activeStack by mutableStateOf(newStack())
        AppSessionContainer.setTestStack(app, activeStack)
        var activeController by mutableStateOf(requiredController())
        var vmOwner by mutableStateOf<ViewModelStoreOwner>(
            object : ViewModelStoreOwner {
                override val viewModelStore: ViewModelStore = ViewModelStore()
            },
        )
        val restorer = SavedStateRestorer(composeRule)

        try {
            restorer.setContent {
                CompositionLocalProvider(
                    LocalViewModelStoreOwner provides vmOwner,
                    LocalPlayerRouteOverrides provides overrides,
                ) {
                    AppRoot(
                        preferences = AppPreferences(locale = AppLocale.VI),
                        onSelectLocale = {},
                        onSelectThemeMode = {},
                        sessionManager = activeStack.sessionManager,
                        validateOnLaunch = false,
                        appUpdateController = activeController,
                        resumableAttemptsGateway = ResumableAttemptsGateway { ApiResult.Success(cards) },
                    )
                }
            }

            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.resumeAttemptCard(openAttempt.attemptId.toString())))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(AppUpdateTestTags.resumeAttemptCard(openAttempt.attemptId.toString())).performClick()
            composeRule.waitUntil(10_000L) {
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty() &&
                    attemptServer.activeSessionId != null
            }

            connectivity.setOnline(false)
            composeRule.onAllNodesWithTag(QuestionTestTags.choiceOption(optionId)).onFirst().performClick()
            composeRule.waitUntil(5_000L) {
                DraftStore(store).readDraft(openAttempt.attemptId, itemId) != null
            }

            val oldStore = vmOwner.viewModelStore
            restorer.recreate(
                beforeRestore = {
                    oldStore.clear()
                    vmOwner = object : ViewModelStoreOwner {
                        override val viewModelStore: ViewModelStore = ViewModelStore()
                    }
                    activeStack = newStack()
                    AppSessionContainer.setTestStack(app, activeStack)
                    activeController = AppUpdateController(
                        currentBuild = 100L,
                        isDebugBuild = false,
                        policyGateway = object : AppUpdatePolicyGateway {
                            override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                                ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L))
                        },
                        snoozeStore = inMemorySnoozeStore(),
                    )
                },
            )

            composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.MyExams)).assertDoesNotExist()
            composeRule.waitUntil(10_000L) {
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR).assertIsDisplayed()
            assertNotNull(DraftStore(store).readDraft(openAttempt.attemptId, itemId))

            runBlocking { activeController.checkForUpdates() }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR).assertIsDisplayed()
            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()
        } finally {
            vmOwner.viewModelStore.clear()
        }
    }

    @Test
    fun resumePlayerReturnsToSameAttemptAfterLockUnlockEvenOffline() {
        val openAttempt = PlayerTestFixtures.withFutureDeadlines(
            PlayerTestFixtures.attemptState("in-progress-per-part"),
        )
        attemptServer.setAttemptState(openAttempt)

        val cards = listOf(
            MyExamsTestFixtures.makeCard(
                code = "HSA-L1",
                name = "Đề 1 khoá giữa chừng",
                state = MyExamCard.State.IN_PROGRESS,
                activeAttemptId = openAttempt.attemptId,
                actions = listOf(MyExamCard.Actions.CONTINUE),
            ),
            MyExamsTestFixtures.makeCard(
                code = "HSA-L2",
                name = "Đề 2 khác",
                state = MyExamCard.State.IN_PROGRESS,
                activeAttemptId = UUID.randomUUID(),
                actions = listOf(MyExamCard.Actions.CONTINUE),
            ),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-l", "refresh-l", 300, 604800, false, "student.lock", accountId = "acc-lock-r"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val connectivity = MutableConnectivityMonitor(true)
        val overrides = PlayerRouteOverrides(
            attemptApi = attemptServer.virtualTimeApi(),
            store = AccountScopedStore(storeRoot, "acc-lock-r"),
            accountId = "acc-lock-r",
            connectivity = connectivity,
        )
        val controller = requiredController()
        val listCalls = AtomicInteger(0)
        val offlineList = AtomicBoolean(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalPlayerRouteOverrides provides overrides) {
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    sessionManager = stack.sessionManager,
                    validateOnLaunch = false,
                    appUpdateController = controller,
                    resumableAttemptsGateway = ResumableAttemptsGateway {
                        listCalls.incrementAndGet()
                        if (offlineList.get()) {
                            ApiResult.NetworkFailure(IOException("offline"))
                        } else {
                            ApiResult.Success(cards)
                        }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.resumeAttemptCard(openAttempt.attemptId.toString())))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(AppUpdateTestTags.resumeAttemptCard(openAttempt.attemptId.toString())).performClick()
        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty()
        }

        offlineList.set(true)
        connectivity.setOnline(false)
        composeRule.runOnIdle { stack.sessionManager.lockSession() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LockTestTags.LOCK_SCREEN).assertIsDisplayed()

        runBlocking { stack.sessionManager.unlockAndRefresh() }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.RESUME_LIST_ERROR)).fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.RESUME_LIST_SCREEN)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR).assertIsDisplayed()
        composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_LIST_ERROR).assertDoesNotExist()
        assertEquals("Unlocking back to active resume attempt must not re-fetch /me/exams", 1, listCalls.get())
    }

    @Test
    fun resumeAuthHidesForgotPasswordHasNoDuplicateBackAndSystemBackReturnsToRequired() {
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-a", "refresh-a", 300, 604800, false, "student.auth"),
            ),
            localeProvider = { AppLocale.VI },
            startLocked = true,
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = requiredController()

        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                appUpdateController = controller,
                resumableAttemptsGateway = ResumableAttemptsGateway { ApiResult.Success(emptyList()) },
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LockTestTags.LOCK_SCREEN).assertIsDisplayed()

        composeRule.onNodeWithTag(LockTestTags.ENTER_PASSWORD_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LoginTestTags.SCREEN_PHONE).assertIsDisplayed()
        composeRule.onNodeWithTag(LoginTestTags.FORGOT_PASSWORD_LINK).assertDoesNotExist()

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LockTestTags.LOCK_SCREEN).assertIsDisplayed()

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()

        runBlocking { stack.sessionManager.clearSession(SignOutReason.Expired) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LoginTestTags.SCREEN_PHONE).assertIsDisplayed()
        composeRule.onNodeWithTag(LoginTestTags.FORGOT_PASSWORD_LINK).assertDoesNotExist()
        composeRule.onNodeWithTag(LockTestTags.FALLBACK_BACK_BUTTON).assertDoesNotExist()

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()

        server.respondAuthFixture("POST", "/api/v1/auth/mobile/login", 200, "login-200-must-change-password.json")
        runBlocking { stack.sessionManager.login("student.b", "Pass1234!") }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PasswordTestTags.SCREEN).assertIsDisplayed()

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()
    }

    @Test
    fun resumePlayerRotationOnClosedScreenAfterSubmitDoesNotKickBackToList() {
        val base = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("audio-playing"))
        val firstPart = base.parts.orEmpty().first()
        val openAttempt = base.copy(
            navigationMode = AttemptStateResponse.NavigationMode.FREE,
            audioPlays = emptyList(),
            parts = listOf(firstPart),
        )
        attemptServer.setAttemptState(openAttempt)

        val cards = listOf(
            MyExamsTestFixtures.makeCard(
                code = "HSA-CLOSED-ROT",
                name = "Đề nộp bài rồi xoay máy",
                state = MyExamCard.State.IN_PROGRESS,
                activeAttemptId = openAttempt.attemptId,
                actions = listOf(MyExamCard.Actions.CONTINUE),
            ),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = attemptServer.contractServer.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-cr", "refresh-cr", 300, 604800, false, "student.cr", accountId = "acc-cr"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)

        val overrides = PlayerRouteOverrides(
            store = AccountScopedStore(storeRoot, "acc-cr"),
            accountId = "acc-cr",
            connectivity = MutableConnectivityMonitor(true),
        )
        val controller = requiredController()
        val retainedViewModelStore = ViewModelStore()
        val retainedOwner = object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = retainedViewModelStore
        }
        var changingConfig by mutableStateOf(false)
        var themeMode by mutableStateOf(ThemeMode.LIGHT)
        val restorer = SavedStateRestorer(composeRule)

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
                        resumableAttemptsGateway = ResumableAttemptsGateway { ApiResult.Success(cards) },
                    )
                }
            }

            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
            composeRule.waitUntil(10_000L) {
                ShadowLooper.idleMainLooper()
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty() &&
                    attemptServer.activeSessionId != null
            }

            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON).performClick()
            composeRule.waitUntil(5_000L) {
                ShadowLooper.idleMainLooper()
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.SUBMIT_CONFIRM)).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(PlayerTestTags.SUBMIT_CONFIRM).performClick()
            composeRule.waitUntil(10_000L) {
                ShadowLooper.idleMainLooper()
                composeRule.onAllNodes(hasTestTag(PlayerTestTags.CLOSED_SCREEN)).fetchSemanticsNodes().isNotEmpty()
            }

            changingConfig = true
            restorer.recreate(
                beforeRestore = {
                    changingConfig = false
                    themeMode = ThemeMode.DARK
                },
            )

            composeRule.onNodeWithTag(PlayerTestTags.CLOSED_SCREEN).assertIsDisplayed()
            composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_LIST_CLOSED_NOTICE).assertDoesNotExist()
            composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_LIST_SCREEN).assertDoesNotExist()
            composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()
        } finally {
            retainedViewModelStore.clear()
        }
    }
}
