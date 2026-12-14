package vn.unicom.thi360.shell

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.android.controller.ActivityController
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
import vn.unicom.thi360.core.biometric.BiometricUnavailableReason
import vn.unicom.thi360.core.biometric.FakeBiometricAvailabilityChecker
import vn.unicom.thi360.core.biometric.FakeBiometricVault
import vn.unicom.thi360.core.biometric.InMemoryBiometricPromptMemoryStore
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.model.AnnouncementNotificationLink
import vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.push.PushNotificationChannel
import vn.unicom.thi360.core.push.PushTestTags
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.lock.LockTestTags
import vn.unicom.thi360.feature.myexams.MyExamsSessionMemory
import vn.unicom.thi360.feature.myexams.MyExamsTestFixtures
import vn.unicom.thi360.feature.notifications.NotificationItem
import vn.unicom.thi360.feature.notifications.NotificationSessionMemory
import vn.unicom.thi360.feature.notifications.NotificationTestTags
import vn.unicom.thi360.feature.result.ResultTestFixtures
import vn.unicom.thi360.feature.result.ResultTestTags
import vn.unicom.thi360.shell.routes.AppRoute
import vn.unicom.thi360.shell.routes.InboundLinkRouter
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class NotificationTapRoutingTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Thi360Application
    private lateinit var server: ContractFakeServer

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = ContractFakeServer().start()
        ResultTestFixtures.installCatalogRoutes(server)
        server.respondJson("GET", "/api/v1/me/exams", 200, MyExamsTestFixtures.encodeResponse(emptyList()))
        server.respondAuthFixture("POST", "/api/v1/auth/mobile/refresh", 200, "refresh-200.json")
        server.respondJson(
            "GET",
            "/api/v1/me/notifications",
            200,
            ResultTestFixtures.json.encodeToString(
                PageResponseStudentNotificationView.serializer(),
                PageResponseStudentNotificationView(emptyList(), 0, 20, 0L, 0),
            ),
        )
        app.setTestOverrides(
            appearanceRepository = offlineAppearanceRepository(),
            biometricController = disabledBiometricController(),
            connectivityMonitor = MutableConnectivityMonitor(initialOnline = true),
        )
    }

    @After
    fun tearDown() {
        NotificationSessionMemory.clearAllForTesting()
        MyExamsSessionMemory.clearAllForTesting()
        AppSessionContainer.setTestStack(app, null)
        app.setTestOverrides()
        server.shutdown()
    }

    private fun offlineAppearanceRepository(): AppearanceRepository = AppearanceRepository(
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

    private fun launchMainActivity(
        initialIntent: Intent,
        router: InboundLinkRouter = InboundLinkRouter { "10.0.2.2" },
    ): ActivityController<MainActivity> {
        app.setTestOverrides(
            appearanceRepository = offlineAppearanceRepository(),
            biometricController = disabledBiometricController(),
            connectivityMonitor = MutableConnectivityMonitor(initialOnline = true),
            inboundLinkRouter = router,
        )
        val controller = Robolectric.buildActivity(MainActivity::class.java, initialIntent).setup()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
        return controller
    }

    private fun deliverNewIntent(
        controller: ActivityController<MainActivity>,
        intent: Intent,
    ) {
        controller.newIntent(intent)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()
    }

    private fun pushIntent(notificationId: UUID): Intent =
        Intent(app, MainActivity::class.java).apply {
            action = PushNotificationChannel.notificationTapAction(notificationId.toString())
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(PushNotificationChannel.EXTRA_NOTIFICATION_ID, notificationId.toString())
        }

    @Test
    fun heldAcrossLockAndThreeTapsLastWinsAndRetapMarksReadOnlyOnceForBothKinds() {
        val id1 = UUID.fromString("00000000-0000-4000-8000-000000001001")
        val id2 = UUID.fromString("00000000-0000-4000-8000-000000001002")
        val id3System = UUID.fromString("00000000-0000-4000-8000-000000001003")
        val id4Announcement = UUID.fromString("00000000-0000-4000-8000-000000001004")

        val sysItem = NotificationItem.System(
            id = id3System,
            kind = NotificationItem.SystemKind.ESSAY_GRADED,
            attemptId = UUID.fromString(ResultTestFixtures.ATTEMPT_UUID_1),
            payload = mapOf("examName" to JsonPrimitive("BCA đầy đủ")),
            createdAt = OffsetDateTime.parse("2026-12-13T08:00:00Z"),
        )
        val annItem = NotificationItem.Announcement(
            id = id4Announcement,
            title = "Thông báo quan trọng",
            body = "Nội dung chi tiết thông báo",
            link = AnnouncementNotificationLink(code = "DE-0001", type = AnnouncementNotificationLink.Type.EXAM),
            createdAt = OffsetDateTime.parse("2026-12-13T09:00:00Z"),
        )

        val unreadCount = AtomicLong(3L)
        server.respondDynamic("GET", "/api/v1/me/notifications/unread-count") {
            ContractFakeServer.jsonResponse(200, """{"count":${unreadCount.get()}}""")
        }
        server.respondJson(
            "GET",
            "/api/v1/me/notifications/$id3System",
            200,
            ResultTestFixtures.json.encodeToString(NotificationItem.serializer(), sysItem),
        )
        server.respondJson(
            "GET",
            "/api/v1/me/notifications/$id4Announcement",
            200,
            ResultTestFixtures.json.encodeToString(NotificationItem.serializer(), annItem),
        )
        server.respondDynamic("POST", "/api/v1/me/notifications/$id3System/read") {
            unreadCount.decrementAndGet()
            MockResponse().setResponseCode(204)
        }
        server.respondDynamic("POST", "/api/v1/me/notifications/$id4Announcement/read") {
            unreadCount.decrementAndGet()
            MockResponse().setResponseCode(204)
        }
        server.respondJson(
            "GET",
            "/api/v1/me/attempts/${ResultTestFixtures.ATTEMPT_UUID_1}/result",
            200,
            ResultTestFixtures.readIndexedRaw("getResult", 200, "scored"),
        )

        val activityInfo = app.packageManager.getActivityInfo(
            Intent(app, MainActivity::class.java).component!!,
            0,
        )
        assertEquals(
            "MainActivity must declare singleTop launchMode for notification onNewIntent routing",
            ActivityInfo.LAUNCH_SINGLE_TOP,
            activityInfo.launchMode,
        )

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("acc", "ref", 300, 604800, mustChangePassword = false, username = "hv01", accountId = "acc-1"),
            ),
            localeProvider = { AppLocale.VI },
            startLocked = true,
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = launchMainActivity(pushIntent(id1))
        try {
            deliverNewIntent(controller, pushIntent(id2))
            deliverNewIntent(controller, pushIntent(id3System))
            assertEquals(0, server.requestCount("GET", "/api/v1/me/notifications/$id1"))
            assertEquals(0, server.requestCount("GET", "/api/v1/me/notifications/$id2"))
            assertEquals(0, server.requestCount("GET", "/api/v1/me/notifications/$id3System"))

            runBlocking {
                stack.sessionManager.adoptSession(
                    Tokens("acc-2", "ref-2", 300, 604800, mustChangePassword = false, username = "hv01", accountId = "acc-1"),
                )
            }
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(ResultTestTags.screenFor(ResultTestFixtures.ATTEMPT_UUID_1)))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(0, server.requestCount("GET", "/api/v1/me/notifications/$id1"))
            assertEquals(0, server.requestCount("GET", "/api/v1/me/notifications/$id2"))
            assertEquals(1, server.requestCount("GET", "/api/v1/me/notifications/$id3System"))
            composeRule.waitUntil(5_000L) {
                server.requestCount("POST", "/api/v1/me/notifications/$id3System/read") == 1
            }
            val memory = NotificationSessionMemory.forSession(stack, app.connectivityMonitor)
            assertEquals(2L, unreadCount.get())
            memory.viewModel.refreshUnreadCount()
            composeRule.waitUntil(5_000L) {
                memory.viewModel.state.value.unreadCount == 2L
            }

            deliverNewIntent(controller, pushIntent(id3System))
            composeRule.waitUntil(5_000L) {
                server.requestCount("GET", "/api/v1/me/notifications/$id3System") == 2
            }
            composeRule.waitForIdle()
            assertEquals(1, server.requestCount("POST", "/api/v1/me/notifications/$id3System/read"))
            assertEquals(2L, unreadCount.get())
            assertEquals(2L, memory.viewModel.state.value.unreadCount)

            deliverNewIntent(controller, pushIntent(id4Announcement))
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(NotificationTestTags.DETAIL_TITLE))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Thông báo quan trọng").assertIsDisplayed()
            composeRule.waitUntil(5_000L) {
                server.requestCount("POST", "/api/v1/me/notifications/$id4Announcement/read") == 1
            }
            assertEquals(1L, unreadCount.get())
            composeRule.waitUntil(5_000L) {
                memory.viewModel.state.value.unreadCount == 1L
            }

            deliverNewIntent(controller, pushIntent(id4Announcement))
            composeRule.waitUntil(5_000L) {
                server.requestCount("GET", "/api/v1/me/notifications/$id4Announcement") == 2
            }
            composeRule.waitForIdle()
            assertEquals(1, server.requestCount("POST", "/api/v1/me/notifications/$id4Announcement/read"))
            assertEquals(1L, unreadCount.get())
            assertEquals(1L, memory.viewModel.state.value.unreadCount)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun notFound404OpensListWithUnavailableMessageAndNoReadPost() {
        val missingId = UUID.fromString("00000000-0000-4000-8000-000000001044")
        server.respondJson("GET", "/api/v1/me/notifications/unread-count", 200, """{"count":2}""")
        server.respondJson(
            "GET",
            "/api/v1/me/notifications/$missingId",
            404,
            """{"code":"NOT_FOUND","message":"Not found"}""",
        )

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("acc", "ref", 300, 604800, false, "hv01", "acc-404"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val router = InboundLinkRouter { "10.0.2.2" }

        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                initialIntent = pushIntent(missingId),
                inboundLinkRouter = router,
            )
        }

        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.UNAVAILABLE_BANNER))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Thông báo này không còn khả dụng").assertIsDisplayed()
        assertEquals(0, server.requestCount("POST", "/api/v1/me/notifications/$missingId/read"))
    }

    @Test
    fun networkFailureStaysOnCurrentScreenShowsRetryAndRetriesGet() {
        val targetId = UUID.fromString("00000000-0000-4000-8000-000000001055")
        val annItem = NotificationItem.Announcement(
            id = targetId,
            title = "Tin sau khi thử lại",
            body = "Nội dung sau khi kết nối lại",
            createdAt = OffsetDateTime.parse("2026-12-13T09:00:00Z"),
        )
        val getAttempts = AtomicInteger(0)
        server.respondJson("GET", "/api/v1/me/notifications/unread-count", 200, """{"count":1}""")
        server.respondDynamic("GET", "/api/v1/me/notifications/$targetId") {
            if (getAttempts.incrementAndGet() == 1) {
                MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
            } else {
                ContractFakeServer.jsonResponse(
                    200,
                    ResultTestFixtures.json.encodeToString(NotificationItem.serializer(), annItem),
                )
            }
        }
        server.respondEmpty("POST", "/api/v1/me/notifications/$targetId/read", 204)

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("acc", "ref", 300, 604800, false, "hv01", "acc-net"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val router = InboundLinkRouter { "10.0.2.2" }
        var capturedNav: NavHostController? = null

        composeRule.setContent {
            val nav = rememberNavController()
            capturedNav = nav
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                navController = nav,
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                initialIntent = pushIntent(targetId),
                inboundLinkRouter = router,
            )
        }

        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(PushTestTags.TAP_ERROR_DIALOG))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(
            AppRoute.tabRoute(Destination.MyExams, AppRoute.MY_EXAMS_PATH),
            capturedNav?.currentDestination?.route,
        )
        assertEquals(0, server.requestCount("POST", "/api/v1/me/notifications/$targetId/read"))

        composeRule.onNodeWithTag(PushTestTags.TAP_ERROR_RETRY_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.DETAIL_TITLE))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(2, getAttempts.get())
        composeRule.onNodeWithText("Tin sau khi thử lại").assertIsDisplayed()
    }

    @Test
    fun cancelBiometricThenLogoutDropsPendingTapAndStaleResponseFromAIsDiscardedAfterSwitchToB() {
        val droppedId = UUID.fromString("00000000-0000-4000-8000-000000001066")
        server.respondEmpty("POST", "/api/v1/auth/mobile/logout", 204)
        server.respondJson("GET", "/api/v1/me/notifications/unread-count", 200, """{"count":0}""")

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("acc-a", "ref-a", 300, 604800, false, "hv.a", "acc-A"),
            ),
            localeProvider = { AppLocale.VI },
            startLocked = true,
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val router = InboundLinkRouter { "10.0.2.2" }
        val controller = launchMainActivity(pushIntent(droppedId), router = router)
        try {
            composeRule.onNodeWithTag(LockTestTags.OTHER_ACCOUNT_BUTTON).performClick()
            composeRule.waitUntil(5_000L) {
                router.pendingNotificationTap.value == null
            }

            runBlocking {
                stack.sessionManager.adoptSession(
                    Tokens("acc-b", "ref-b", 300, 604800, false, "hv.b", "acc-B"),
                )
            }
            composeRule.waitForIdle()
            assertEquals(0, server.requestCount("GET", "/api/v1/me/notifications/$droppedId"))

            val slowId = UUID.fromString("00000000-0000-4000-8000-000000001077")
            val requestStarted = CountDownLatch(1)
            val releaseResponse = CountDownLatch(1)
            val slowAnn = NotificationItem.Announcement(
                id = slowId,
                title = "Tin riêng của tài khoản B",
                body = "Không được mở trên C",
                createdAt = OffsetDateTime.parse("2026-12-13T09:00:00Z"),
            )
            server.respondDynamic("GET", "/api/v1/me/notifications/$slowId") {
                requestStarted.countDown()
                releaseResponse.await(5, TimeUnit.SECONDS)
                ContractFakeServer.jsonResponse(
                    200,
                    ResultTestFixtures.json.encodeToString(NotificationItem.serializer(), slowAnn),
                )
            }

            deliverNewIntent(controller, pushIntent(slowId))
            composeRule.waitUntil(5_000L) {
                requestStarted.count == 0L
            }
            runBlocking {
                stack.sessionManager.adoptSession(
                    Tokens("acc-c", "ref-c", 300, 604800, false, "hv.c", "acc-C"),
                )
            }
            releaseResponse.countDown()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag(NotificationTestTags.DETAIL_SCREEN).assertDoesNotExist()
            assertEquals(0, server.requestCount("POST", "/api/v1/me/notifications/$slowId/read"))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun heldAcrossSignedOutLoginAndMustChangePasswordAndTwoBuiltNotificationsOpenRightIds() {
        val ann1Id = UUID.fromString("00000000-0000-4000-8000-000000001081")
        val ann2Id = UUID.fromString("00000000-0000-4000-8000-000000001082")
        val ann1 = NotificationItem.Announcement(
            id = ann1Id,
            title = "Thông báo số 1",
            body = "Nội dung số 1",
            createdAt = OffsetDateTime.parse("2026-12-13T09:00:00Z"),
        )
        val ann2 = NotificationItem.Announcement(
            id = ann2Id,
            title = "Thông báo số 2",
            body = "Nội dung số 2",
            createdAt = OffsetDateTime.parse("2026-12-13T09:05:00Z"),
        )

        server.respondJson("GET", "/api/v1/me/notifications/unread-count", 200, """{"count":2}""")
        server.respondJson(
            "GET",
            "/api/v1/me/notifications/$ann1Id",
            200,
            ResultTestFixtures.json.encodeToString(NotificationItem.serializer(), ann1),
        )
        server.respondJson(
            "GET",
            "/api/v1/me/notifications/$ann2Id",
            200,
            ResultTestFixtures.json.encodeToString(NotificationItem.serializer(), ann2),
        )
        server.respondEmpty("POST", "/api/v1/me/notifications/$ann1Id/read", 204)
        server.respondEmpty("POST", "/api/v1/me/notifications/$ann2Id/read", 204)

        val nm = app.getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.cancelAll()
        val handler = vn.unicom.thi360.core.push.ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = {},
            canPostBanner = { true },
        )
        handler.handleMessage(ann1Id.toString(), "ANNOUNCEMENT", ann1.title, ann1.body)
        handler.handleMessage(ann2Id.toString(), "ANNOUNCEMENT", ann2.title, ann2.body)
        val shadowNm = Shadows.shadowOf(nm)
        val shadowApp = Shadows.shadowOf(app)
        shadowNm.getNotification(ann1Id.toString(), PushNotificationChannel.NOTIFICATION_ID_ZERO).contentIntent.send()
        val intentFor1 = shadowApp.nextStartedActivity
        shadowNm.getNotification(ann2Id.toString(), PushNotificationChannel.NOTIFICATION_ID_ZERO).contentIntent.send()
        val intentFor2 = shadowApp.nextStartedActivity

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(null),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = launchMainActivity(intentFor1)
        try {
            assertEquals(0, server.requestCount("GET", "/api/v1/me/notifications/$ann1Id"))

            runBlocking {
                stack.sessionManager.adoptSession(
                    Tokens("acc-m", "ref-m", 300, 604800, mustChangePassword = true, username = "hv.m", accountId = "acc-M"),
                )
            }
            composeRule.waitForIdle()
            assertEquals(0, server.requestCount("GET", "/api/v1/me/notifications/$ann1Id"))

            runBlocking {
                stack.sessionManager.markPasswordChanged()
            }
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(NotificationTestTags.DETAIL_TITLE))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Thông báo số 1").assertIsDisplayed()

            deliverNewIntent(controller, intentFor2)
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasText("Thông báo số 2"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, server.requestCount("GET", "/api/v1/me/notifications/$ann2Id"))
            composeRule.onNodeWithText("Thông báo số 2").assertIsDisplayed()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun failedMarkReadOnPushTapAllowsRetryAndConsistentBadgeForBothKinds() {
        val sysId = UUID.fromString("00000000-0000-4000-8000-000000001091")
        val annId = UUID.fromString("00000000-0000-4000-8000-000000001092")
        val sysItem = NotificationItem.System(
            id = sysId,
            kind = NotificationItem.SystemKind.ESSAY_GRADED,
            attemptId = UUID.fromString(ResultTestFixtures.ATTEMPT_UUID_1),
            payload = mapOf("examName" to JsonPrimitive("BCA đầy đủ")),
            createdAt = OffsetDateTime.parse("2026-12-13T08:00:00Z"),
        )
        val annItem = NotificationItem.Announcement(
            id = annId,
            title = "Thông báo lỗi đọc lần đầu",
            body = "Nội dung kiểm tra gửi lại POST read",
            createdAt = OffsetDateTime.parse("2026-12-13T09:00:00Z"),
        )

        val unreadCount = AtomicLong(2L)
        val sysReadCalls = AtomicInteger(0)
        val annReadCalls = AtomicInteger(0)

        server.respondDynamic("GET", "/api/v1/me/notifications/unread-count") {
            ContractFakeServer.jsonResponse(200, """{"count":${unreadCount.get()}}""")
        }
        server.respondJson(
            "GET",
            "/api/v1/me/notifications/$sysId",
            200,
            ResultTestFixtures.json.encodeToString(NotificationItem.serializer(), sysItem),
        )
        server.respondJson(
            "GET",
            "/api/v1/me/notifications/$annId",
            200,
            ResultTestFixtures.json.encodeToString(NotificationItem.serializer(), annItem),
        )
        server.respondJson(
            "GET",
            "/api/v1/me/attempts/${ResultTestFixtures.ATTEMPT_UUID_1}/result",
            200,
            ResultTestFixtures.readIndexedRaw("getResult", 200, "scored"),
        )
        server.respondDynamic("POST", "/api/v1/me/notifications/$sysId/read") {
            if (sysReadCalls.incrementAndGet() == 1) {
                MockResponse().setResponseCode(500)
            } else {
                unreadCount.decrementAndGet()
                MockResponse().setResponseCode(204)
            }
        }
        server.respondDynamic("POST", "/api/v1/me/notifications/$annId/read") {
            if (annReadCalls.incrementAndGet() == 1) {
                MockResponse().setResponseCode(500)
            } else {
                unreadCount.decrementAndGet()
                MockResponse().setResponseCode(204)
            }
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("acc", "ref", 300, 604800, false, "hv01", "acc-retry-read"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = launchMainActivity(Intent(app, MainActivity::class.java))
        try {
            val memory = NotificationSessionMemory.forSession(stack, app.connectivityMonitor)
            composeRule.waitUntil(5_000L) { memory.viewModel.state.value.unreadCount == 2L }

            deliverNewIntent(controller, pushIntent(sysId))
            composeRule.waitUntil(5_000L) { sysReadCalls.get() == 1 }
            composeRule.waitUntil(5_000L) { memory.viewModel.state.value.unreadCount == 2L }

            deliverNewIntent(controller, pushIntent(sysId))
            composeRule.waitUntil(5_000L) {
                server.requestCount("GET", "/api/v1/me/notifications/$sysId") == 2
            }
            composeRule.waitUntil(5_000L) { sysReadCalls.get() == 2 }
            composeRule.waitUntil(5_000L) { memory.viewModel.state.value.unreadCount == 1L }

            deliverNewIntent(controller, pushIntent(sysId))
            composeRule.waitUntil(5_000L) { server.requestCount("GET", "/api/v1/me/notifications/$sysId") == 3 }
            composeRule.waitForIdle()
            assertEquals(2, sysReadCalls.get())
            assertEquals(1L, memory.viewModel.state.value.unreadCount)

            deliverNewIntent(controller, pushIntent(annId))
            composeRule.waitUntil(5_000L) { annReadCalls.get() == 1 }
            composeRule.waitUntil(5_000L) { memory.viewModel.state.value.unreadCount == 1L }

            deliverNewIntent(controller, pushIntent(annId))
            composeRule.waitUntil(5_000L) {
                server.requestCount("GET", "/api/v1/me/notifications/$annId") == 2
            }
            composeRule.waitUntil(5_000L) { annReadCalls.get() == 2 }
            composeRule.waitUntil(5_000L) { memory.viewModel.state.value.unreadCount == 0L }

            deliverNewIntent(controller, pushIntent(annId))
            composeRule.waitUntil(5_000L) { server.requestCount("GET", "/api/v1/me/notifications/$annId") == 3 }
            composeRule.waitForIdle()
            assertEquals(2, annReadCalls.get())
            assertEquals(0L, memory.viewModel.state.value.unreadCount)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun hashCollidingForegroundPendingIntentsOpenTheirRespectiveNotifications() {
        val id1 = UUID.fromString("7b889da8-6fa3-48b0-83e6-b41f1c879fa9")
        val id2 = UUID.fromString("46fdfe1d-b7a6-465a-841d-ee2308681ae1")
        assertEquals(id1.toString().hashCode() and 0x7FFFFFFF, id2.toString().hashCode() and 0x7FFFFFFF)

        val ann1 = NotificationItem.Announcement(
            id = id1,
            title = "Thông báo va chạm A",
            body = "Nội dung va chạm A",
            createdAt = OffsetDateTime.parse("2026-12-13T09:00:00Z"),
        )
        val ann2 = NotificationItem.Announcement(
            id = id2,
            title = "Thông báo va chạm B",
            body = "Nội dung va chạm B",
            createdAt = OffsetDateTime.parse("2026-12-13T09:05:00Z"),
        )

        server.respondJson("GET", "/api/v1/me/notifications/unread-count", 200, """{"count":2}""")
        server.respondJson(
            "GET",
            "/api/v1/me/notifications/$id1",
            200,
            ResultTestFixtures.json.encodeToString(NotificationItem.serializer(), ann1),
        )
        server.respondJson(
            "GET",
            "/api/v1/me/notifications/$id2",
            200,
            ResultTestFixtures.json.encodeToString(NotificationItem.serializer(), ann2),
        )
        server.respondEmpty("POST", "/api/v1/me/notifications/$id1/read", 204)
        server.respondEmpty("POST", "/api/v1/me/notifications/$id2/read", 204)

        val nm = app.getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.cancelAll()
        val handler = vn.unicom.thi360.core.push.ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = {},
            canPostBanner = { true },
        )
        handler.handleMessage(id1.toString(), "ANNOUNCEMENT", ann1.title, ann1.body)
        handler.handleMessage(id2.toString(), "ANNOUNCEMENT", ann2.title, ann2.body)

        val shadowNm = Shadows.shadowOf(nm)
        val pi1 = shadowNm.getNotification(id1.toString(), PushNotificationChannel.NOTIFICATION_ID_ZERO).contentIntent
        val pi2 = shadowNm.getNotification(id2.toString(), PushNotificationChannel.NOTIFICATION_ID_ZERO).contentIntent

        val shadowApp = Shadows.shadowOf(app)
        pi1.send()
        val delivered1 = shadowApp.nextStartedActivity
        pi2.send()
        val delivered2 = shadowApp.nextStartedActivity

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("acc", "ref", 300, 604800, false, "hv01", "acc-collide"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = launchMainActivity(delivered1)
        try {
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasText("Thông báo va chạm A"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(
                "First PendingIntent must fetch notification id1, not colliding id2",
                1,
                server.requestCount("GET", "/api/v1/me/notifications/$id1"),
            )
            composeRule.onNodeWithText("Thông báo va chạm A").assertIsDisplayed()

            deliverNewIntent(controller, delivered2)
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasText("Thông báo va chạm B"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, server.requestCount("GET", "/api/v1/me/notifications/$id2"))
            composeRule.onNodeWithText("Thông báo va chạm B").assertIsDisplayed()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun recreatedAllocatorNotificationsKeepDistinctRequestCodesAndOpenTheirRespectiveTargets() {
        val idA = UUID.fromString("00000000-0000-4000-8000-000000002011")
        val idB = UUID.fromString("00000000-0000-4000-8000-000000002012")
        val annA = NotificationItem.Announcement(
            id = idA,
            title = "Thông báo giữ trên khay A",
            body = "Nội dung thông báo A",
            createdAt = OffsetDateTime.parse("2026-12-14T09:00:00Z"),
        )
        val annB = NotificationItem.Announcement(
            id = idB,
            title = "Thông báo sau khởi động lại B",
            body = "Nội dung thông báo B",
            createdAt = OffsetDateTime.parse("2026-12-14T09:05:00Z"),
        )

        server.respondJson("GET", "/api/v1/me/notifications/unread-count", 200, """{"count":2}""")
        server.respondJson(
            "GET",
            "/api/v1/me/notifications/$idA",
            200,
            ResultTestFixtures.json.encodeToString(NotificationItem.serializer(), annA),
        )
        server.respondJson(
            "GET",
            "/api/v1/me/notifications/$idB",
            200,
            ResultTestFixtures.json.encodeToString(NotificationItem.serializer(), annB),
        )
        server.respondEmpty("POST", "/api/v1/me/notifications/$idA/read", 204)
        server.respondEmpty("POST", "/api/v1/me/notifications/$idB/read", 204)

        val nm = app.getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.cancelAll()
        val sharedPrefs = app.getSharedPreferences("test_tap_request_code_restart", android.content.Context.MODE_PRIVATE)
        sharedPrefs.edit().clear().commit()

        val firstProcessHandler = vn.unicom.thi360.core.push.ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = {},
            canPostBanner = { true },
            requestCodeAllocator = vn.unicom.thi360.core.push.NotificationRequestCodeAllocator(sharedPrefs),
        )
        firstProcessHandler.handleMessage(idA.toString(), "ANNOUNCEMENT", annA.title, annA.body)

        val secondProcessHandler = vn.unicom.thi360.core.push.ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = {},
            canPostBanner = { true },
            requestCodeAllocator = vn.unicom.thi360.core.push.NotificationRequestCodeAllocator(sharedPrefs),
        )
        secondProcessHandler.handleMessage(idB.toString(), "ANNOUNCEMENT", annB.title, annB.body)

        val shadowNm = Shadows.shadowOf(nm)
        val piA = shadowNm.getNotification(idA.toString(), PushNotificationChannel.NOTIFICATION_ID_ZERO).contentIntent
        val piB = shadowNm.getNotification(idB.toString(), PushNotificationChannel.NOTIFICATION_ID_ZERO).contentIntent
        org.junit.Assert.assertNotEquals(
            "Active tray notifications across process recreation must not reuse the same requestCode",
            Shadows.shadowOf(piA).requestCode,
            Shadows.shadowOf(piB).requestCode,
        )

        val shadowApp = Shadows.shadowOf(app)
        piA.send()
        val deliveredA = shadowApp.nextStartedActivity
        piB.send()
        val deliveredB = shadowApp.nextStartedActivity

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("acc", "ref", 300, 604800, false, "hv01", "acc-restart"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = launchMainActivity(deliveredA)
        try {
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasText("Thông báo giữ trên khay A"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, server.requestCount("GET", "/api/v1/me/notifications/$idA"))
            composeRule.onNodeWithText("Thông báo giữ trên khay A").assertIsDisplayed()

            deliverNewIntent(controller, deliveredB)
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasText("Thông báo sau khởi động lại B"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, server.requestCount("GET", "/api/v1/me/notifications/$idB"))
            composeRule.onNodeWithText("Thông báo sau khởi động lại B").assertIsDisplayed()
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
