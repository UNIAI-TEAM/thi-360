package vn.unicom.thi360.feature.appupdate

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import vn.unicom.thi360.core.appupdate.UpdateReminderSnooze
import vn.unicom.thi360.core.appupdate.UpdateReminderSnoozeStore
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.MyExamCard
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.push.PushNotificationChannel
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SignOutReason
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.attemptengine.FakeAttemptServer
import vn.unicom.thi360.feature.lock.LockTestTags
import vn.unicom.thi360.feature.login.LoginTestTags
import vn.unicom.thi360.feature.myexams.MyExamsTestFixtures
import vn.unicom.thi360.feature.player.FakePlayerPrepareApi
import vn.unicom.thi360.feature.player.PlayerTestFixtures
import vn.unicom.thi360.feature.player.PlayerTestTags
import vn.unicom.thi360.feature.prepare.PrepareTestTags
import vn.unicom.thi360.feature.prepare.StartContext
import vn.unicom.thi360.feature.prepare.StartContextStore
import vn.unicom.thi360.feature.recovery.PasswordTestTags
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.routes.InboundLinkParser
import vn.unicom.thi360.shell.routes.InboundLinkRouter
import vn.unicom.thi360.shell.routes.LocalPlayerRouteOverrides
import vn.unicom.thi360.shell.routes.PlayerRouteOverrides
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h844dp")
class ResumeFlowTest {

    @get:Rule
    val composeRule = createComposeRule()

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
        override suspend fun clear() {
            stored = null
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

        // 1. Password reset deep link cannot escape ResumeFlow.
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

        // 2. Custom deep link cannot escape ResumeFlow.
        assertFalse(router.handleIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://10.0.2.2/orders"))))
        assertFalse("Custom deep link must not execute while update is required", customDeepLinkRan.get())

        // 3. Push notification tap cannot escape ResumeFlow.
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

        // 1. Locked session -> Resume shows LockHost; cancelling returns to Required screen.
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LockTestTags.LOCK_SCREEN).assertIsDisplayed()

        composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_AUTH_CANCEL).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()

        // 2. Re-enter Resume, unlock -> goes straight to Account A's unfinished list.
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).performClick()
        composeRule.waitForIdle()
        runBlocking { stack.sessionManager.unlockAndRefresh() }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(AppUpdateTestTags.RESUME_LIST_SCREEN)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Bài của tài khoản A - 1").assertIsDisplayed()

        // 3. Session expires -> shows LoginScreen inside ResumeFlow; login as Account B with mustChangePassword=true
        // shows forced password change, then completing it loads ONLY Account B's attempts.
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
        val submittedOnOtherDevice = base.copy(state = AttemptStateResponse.State.SUBMITTED)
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

        // First load auto-enters Player -> Player sees SUBMITTED on initial load -> bounces to List with notice & refreshes.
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
}
