package vn.unicom.thi360.feature.notifications

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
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
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.PRINCIPAL_HEADER_NAME
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.myexams.MyExamsSessionMemory
import vn.unicom.thi360.feature.myexams.MyExamsTestFixtures
import vn.unicom.thi360.feature.result.ResultTestFixtures
import vn.unicom.thi360.feature.result.ResultTestTags
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags
import vn.unicom.thi360.shell.routes.AppRoute
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class NotificationNavigationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Thi360Application
    private lateinit var server: ContractFakeServer

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = ContractFakeServer().start()
        ResultTestFixtures.installCatalogRoutes(server)
        app.setTestOverrides(connectivityMonitor = MutableConnectivityMonitor(initialOnline = true))
    }

    @After
    fun tearDown() {
        NotificationSessionMemory.clearAllForTesting()
        MyExamsSessionMemory.clearAllForTesting()
        AppSessionContainer.setTestStack(app, null)
        app.setTestOverrides()
        server.shutdown()
    }

    @Test
    fun myExamsHeaderBellOpensNotificationsRouteAndTappingItemOpensResultAndDecrementsBadge() {
        val targetAttemptId = ResultTestFixtures.ATTEMPT_UUID_1
        val n1 = NotificationItem.System(
            id = UUID.fromString("00000000-0000-7000-8000-000000000701"),
            attemptId = UUID.fromString(targetAttemptId),
            kind = NotificationItem.SystemKind.ESSAY_GRADED,
            payload = mapOf(
                "examName" to JsonPrimitive("BCA đầy đủ"),
                "score" to JsonPrimitive(8.5),
                "scaleMax" to JsonPrimitive(10),
            ),
            createdAt = OffsetDateTime.parse("2026-12-12T08:00:00Z"),
            readAt = null,
        )
        val n2 = NotificationItem.System(
            id = UUID.fromString("00000000-0000-7000-8000-000000000702"),
            attemptId = UUID.fromString(ResultTestFixtures.ATTEMPT_UUID_2),
            kind = NotificationItem.SystemKind.APPEAL_APPROVED,
            payload = mapOf("examName" to JsonPrimitive("Đề tự luận 2")),
            createdAt = OffsetDateTime.parse("2026-12-12T07:30:00Z"),
            readAt = null,
        )
        val n3 = NotificationItem.System(
            id = UUID.fromString("00000000-0000-7000-8000-000000000703"),
            attemptId = UUID.fromString(ResultTestFixtures.ATTEMPT_UUID_3),
            kind = NotificationItem.SystemKind.APPEAL_REJECTED,
            payload = mapOf(
                "examName" to JsonPrimitive("Đề tự luận 3"),
                "rejectReason" to JsonPrimitive("Đã đúng biểu điểm"),
            ),
            createdAt = OffsetDateTime.parse("2026-12-12T07:00:00Z"),
            readAt = null,
        )
        val pageJson = ResultTestFixtures.json.encodeToString(
            PageResponseStudentNotificationView.serializer(),
            PageResponseStudentNotificationView(
                items = listOf(n1, n2, n3),
                page = 0,
                propertySize = 20,
                totalItems = 3L,
                totalPages = 1,
            ),
        )
        val unreadCount = AtomicLong(3L)

        server.respondJson("GET", "/api/v1/me/exams", 200, MyExamsTestFixtures.encodeResponse(emptyList()))
        server.respondDynamic("GET", "/api/v1/me/notifications/unread-count") {
            ContractFakeServer.jsonResponse(200, """{"count":${unreadCount.get()}}""")
        }
        server.respondJson("GET", "/api/v1/me/notifications", 200, pageJson)
        server.respondDynamic("POST", "/api/v1/me/notifications/${n1.id}/read") {
            unreadCount.set(2L)
            okhttp3.mockwebserver.MockResponse().setResponseCode(204)
        }
        server.respondJson(
            "GET",
            "/api/v1/me/attempts/$targetAttemptId/result",
            200,
            ResultTestFixtures.readIndexedRaw("getResult", 200, "scored"),
        )

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access", "refresh", 300, 604800, false, "hv01", ContractFakeServer.DEFAULT_ME_ACCOUNT_ID),
            ),
            localeProvider = { AppLocale.VI },
        )
        AppSessionContainer.setTestStack(app, stack)
        var capturedNavController: NavHostController? = null

        composeRule.setContent {
            val navController = rememberNavController()
            capturedNavController = navController
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                navController = navController,
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
            )
        }

        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.BELL_BADGE))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("3")

        val nav = checkNotNull(capturedNavController)
        composeRule.onNodeWithTag(NotificationTestTags.BELL_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.itemCard(n1.id.toString())))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(
            AppRoute.tabRoute(Destination.MyExams, AppRoute.NOTIFICATIONS_PATH),
            nav.currentDestination?.route,
        )

        composeRule.onNodeWithTag(NotificationTestTags.itemCard(n1.id.toString())).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(ResultTestTags.TOTAL_SCORE_VALUE))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(
            targetAttemptId,
            nav.currentBackStackEntry?.arguments?.getString(AppRoute.ARG_ATTEMPT_ID),
        )
        composeRule.onNodeWithTag(ResultTestTags.screenFor(targetAttemptId)).assertIsDisplayed()
        composeRule.waitUntil(5_000L) {
            server.requestCount("POST", "/api/v1/me/notifications/${n1.id}/read") >= 1
        }

        composeRule.onNodeWithTag(ResultTestTags.BACK_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.BACK_BUTTON))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(NotificationTestTags.BACK_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.BELL_BADGE))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("2")
    }

    @Test
    fun tappingAnnouncementInListOpensDetailAndReopeningSendsOnlyOneReadPost() {
        val ann = NotificationItem.Announcement(
            id = UUID.fromString("00000000-0000-7000-8000-000000000799"),
            title = "Thông báo lịch mở đề mới",
            body = "Đề thi thử đợt 2 mở lúc 08:00.\nChúc bạn thi tốt.",
            link = vn.unicom.thi360.core.network.generated.model.AnnouncementNotificationLink(
                type = vn.unicom.thi360.core.network.generated.model.AnnouncementNotificationLink.Type.EXAM,
                code = "DE-0001",
            ),
            createdAt = OffsetDateTime.parse("2026-12-13T02:05:00Z"),
            readAt = null,
        )
        val pageJson = ResultTestFixtures.json.encodeToString(
            PageResponseStudentNotificationView.serializer(),
            PageResponseStudentNotificationView(listOf(ann), 0, 20, 1L, 1),
        )
        val unreadCount = AtomicLong(1L)

        server.respondJson("GET", "/api/v1/me/exams", 200, MyExamsTestFixtures.encodeResponse(emptyList()))
        server.respondDynamic("GET", "/api/v1/me/notifications/unread-count") {
            ContractFakeServer.jsonResponse(200, """{"count":${unreadCount.get()}}""")
        }
        server.respondJson("GET", "/api/v1/me/notifications", 200, pageJson)
        server.respondDynamic("POST", "/api/v1/me/notifications/${ann.id}/read") {
            unreadCount.set(0L)
            okhttp3.mockwebserver.MockResponse().setResponseCode(204)
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access", "refresh", 300, 604800, false, "hv01", ContractFakeServer.DEFAULT_ME_ACCOUNT_ID),
            ),
            localeProvider = { AppLocale.VI },
        )
        AppSessionContainer.setTestStack(app, stack)

        composeRule.setContent {
            val navController = rememberNavController()
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                navController = navController,
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
            )
        }

        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.BELL_BADGE))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("1")

        composeRule.onNodeWithTag(NotificationTestTags.BELL_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.itemCard(ann.id.toString())))
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag(NotificationTestTags.itemCard(ann.id.toString())).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.DETAIL_TITLE))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(NotificationTestTags.DETAIL_VIEW_EXAM_BUTTON).assertIsDisplayed()
        composeRule.waitUntil(5_000L) {
            server.requestCount("POST", "/api/v1/me/notifications/${ann.id}/read") == 1
        }

        composeRule.onNodeWithTag(NotificationTestTags.DETAIL_BACK_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.itemCard(ann.id.toString())))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(NotificationTestTags.itemCard(ann.id.toString())).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.DETAIL_TITLE))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, server.requestCount("POST", "/api/v1/me/notifications/${ann.id}/read"))
    }

    @Test
    fun returningToMyExamsFromNotificationsAndOtherTabResumesBellPollingAndSse() {
        val principal = "principal-bell-return"
        val unreadCount = AtomicLong(2L)
        val sseOpens = AtomicInteger(0)
        val sseBody = buildString {
            append("event: ready\ndata: {}\n\n")
            repeat(40) { append("event: ping\ndata: {}\n\n") }
        }
        val emptyPageJson = ResultTestFixtures.json.encodeToString(
            PageResponseStudentNotificationView.serializer(),
            PageResponseStudentNotificationView(emptyList(), 0, 20, 0L, 0),
        )

        server.respondJson("GET", "/api/v1/me/exams", 200, MyExamsTestFixtures.encodeResponse(emptyList()))
        server.respondDynamic("GET", "/api/v1/me/notifications/unread-count") {
            ContractFakeServer.jsonResponse(200, """{"count":${unreadCount.get()}}""")
        }
        server.respondJson("GET", "/api/v1/me/notifications", 200, emptyPageJson)
        server.respond("GET", "/api/v1/me/events") {
            sseOpens.incrementAndGet()
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setHeader(PRINCIPAL_HEADER_NAME, principal)
                .setBody(sseBody)
                .throttleBody(24, 150, TimeUnit.MILLISECONDS)
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access", "refresh", 300, 604800, false, "hv01", ContractFakeServer.DEFAULT_ME_ACCOUNT_ID),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)
        AppSessionContainer.setTestStack(app, stack)
        val activityOwner = Any()
        AppSessionContainer.onActivityAttached(activityOwner, stack.realtimeHub)
        AppSessionContainer.onActivityStarted(activityOwner, stack.realtimeHub)

        try {
            composeRule.setContent {
                val navController = rememberNavController()
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    navController = navController,
                    sessionManager = stack.sessionManager,
                    validateOnLaunch = false,
                )
            }

            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(NotificationTestTags.BELL_BADGE))
                    .fetchSemanticsNodes().isNotEmpty() &&
                    stack.realtimeHub.health.value is Health.Healthy
            }
            composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("2")

            composeRule.onNodeWithTag(NotificationTestTags.BELL_BUTTON).performClick()
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(NotificationTestTags.BACK_BUTTON))
                    .fetchSemanticsNodes().isNotEmpty()
            }

            unreadCount.set(5L)
            val unreadGetsBeforeReturn = server.requestCount("GET", "/api/v1/me/notifications/unread-count")
            composeRule.onNodeWithTag(NotificationTestTags.BACK_BUTTON).performClick()
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(NotificationTestTags.BELL_BUTTON))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitUntil(5_000L) {
                server.requestCount("GET", "/api/v1/me/notifications/unread-count") > unreadGetsBeforeReturn &&
                    stack.realtimeHub.health.value is Health.Healthy
            }
            composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("5")

            unreadCount.set(6L)
            stack.realtimeHub.notifyPush()
            composeRule.waitUntil(5_000L) {
                runCatching {
                    composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("6")
                    true
                }.getOrDefault(false)
            }

            composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.Account)).performClick()
            composeRule.waitForIdle()

            unreadCount.set(8L)
            val unreadGetsBeforeTabReturn = server.requestCount("GET", "/api/v1/me/notifications/unread-count")
            composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).performClick()
            composeRule.waitUntil(5_000L) {
                server.requestCount("GET", "/api/v1/me/notifications/unread-count") > unreadGetsBeforeTabReturn &&
                    stack.realtimeHub.health.value is Health.Healthy
            }
            composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("8")
            assertTrue(sseOpens.get() >= 2)
        } finally {
            AppSessionContainer.onActivityDetached(activityOwner, notifyBackground = true)
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }

    @Test
    fun rapidTabSwitchBackDuringExitAnimationKeepsBellPollingAndSseActive() {
        val principal = "principal-bell-rapid-tab"
        val unreadCount = AtomicLong(2L)
        val sseBody = buildString {
            append("event: ready\ndata: {}\n\n")
            repeat(40) { append("event: ping\ndata: {}\n\n") }
        }

        server.respondJson("GET", "/api/v1/me/exams", 200, MyExamsTestFixtures.encodeResponse(emptyList()))
        server.respondDynamic("GET", "/api/v1/me/notifications/unread-count") {
            ContractFakeServer.jsonResponse(200, """{"count":${unreadCount.get()}}""")
        }
        server.respond("GET", "/api/v1/me/events") {
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setHeader(PRINCIPAL_HEADER_NAME, principal)
                .setBody(sseBody)
                .throttleBody(24, 150, TimeUnit.MILLISECONDS)
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access", "refresh", 300, 604800, false, "hv01", ContractFakeServer.DEFAULT_ME_ACCOUNT_ID),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind(principal)
        AppSessionContainer.setTestStack(app, stack)
        val activityOwner = Any()
        AppSessionContainer.onActivityAttached(activityOwner, stack.realtimeHub)
        AppSessionContainer.onActivityStarted(activityOwner, stack.realtimeHub)

        try {
            composeRule.setContent {
                val navController = rememberNavController()
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    navController = navController,
                    sessionManager = stack.sessionManager,
                    validateOnLaunch = false,
                )
            }

            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(NotificationTestTags.BELL_BADGE))
                    .fetchSemanticsNodes().isNotEmpty() &&
                    stack.realtimeHub.health.value is Health.Healthy
            }
            composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("2")

            composeRule.mainClock.autoAdvance = false
            composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.Account)).performClick()
            composeRule.mainClock.advanceTimeBy(50L)

            unreadCount.set(5L)
            val unreadGetsBeforeReturn = server.requestCount("GET", "/api/v1/me/notifications/unread-count")
            composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).performClick()
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()

            composeRule.waitUntil(5_000L) {
                server.requestCount("GET", "/api/v1/me/notifications/unread-count") > unreadGetsBeforeReturn &&
                    stack.realtimeHub.health.value is Health.Healthy
            }
            composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("5")

            unreadCount.set(6L)
            stack.realtimeHub.notifyPush()
            composeRule.waitUntil(5_000L) {
                runCatching {
                    composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("6")
                    true
                }.getOrDefault(false)
            }
        } finally {
            composeRule.mainClock.autoAdvance = true
            AppSessionContainer.onActivityDetached(activityOwner, notifyBackground = true)
            stack.realtimeHub.close()
            stack.authenticatedOkHttpClient.dispatcher.cancelAll()
        }
    }
}
