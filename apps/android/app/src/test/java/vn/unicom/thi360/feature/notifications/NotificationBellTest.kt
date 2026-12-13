package vn.unicom.thi360.feature.notifications

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView
import vn.unicom.thi360.core.network.generated.model.UnreadNotificationCountResponse
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.LoadStateTestTags
import vn.unicom.thi360.feature.result.ResultTestFixtures
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class NotificationBellTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var server: ContractFakeServer
    private lateinit var connectivity: MutableConnectivityMonitor

    @Before
    fun setUp() {
        server = ContractFakeServer().start()
        connectivity = MutableConnectivityMonitor(initialOnline = true)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun sampleNotification(
        id: String,
        attemptId: String,
        kind: NotificationItem.SystemKind,
        readAt: OffsetDateTime? = null,
        payload: Map<String, kotlinx.serialization.json.JsonElement> = mapOf(
            "examName" to JsonPrimitive("BCA đầy đủ"),
            "score" to JsonPrimitive(7.5),
            "scaleMax" to JsonPrimitive(10),
        ),
    ) = NotificationItem.System(
        id = UUID.fromString(id),
        attemptId = UUID.fromString(attemptId),
        kind = kind,
        payload = payload,
        createdAt = OffsetDateTime.parse("2026-12-12T08:00:00Z"),
        readAt = readAt,
    )

    @Test
    fun ac36BellThreeTapDecrementsToTwoOpensResultAndMarkAllReadResetsToZero() {
        val n1 = sampleNotification(
            id = "00000000-0000-7000-8000-000000000001",
            attemptId = ResultTestFixtures.ATTEMPT_UUID_1,
            kind = NotificationItem.SystemKind.ESSAY_GRADED,
        )
        val n2 = sampleNotification(
            id = "00000000-0000-7000-8000-000000000002",
            attemptId = ResultTestFixtures.ATTEMPT_UUID_2,
            kind = NotificationItem.SystemKind.ESSAY_REGRADED,
            payload = mapOf(
                "examName" to JsonPrimitive("BCA đầy đủ"),
                "before" to JsonPrimitive(7),
                "after" to JsonPrimitive(8),
                "scaleMax" to JsonPrimitive(10),
                "isAppeal" to JsonPrimitive(true),
            ),
        )
        val n3 = sampleNotification(
            id = "00000000-0000-7000-8000-000000000003",
            attemptId = ResultTestFixtures.ATTEMPT_UUID_3,
            kind = NotificationItem.SystemKind.APPEAL_APPROVED,
            payload = mapOf(
                "examName" to JsonPrimitive("BCA đầy đủ"),
                "itemNumbers" to JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(2))),
            ),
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
        server.respondJson("GET", "/api/v1/me/notifications/unread-count", 200, """{"count":3}""")
        server.respondJson("GET", "/api/v1/me/notifications", 200, pageJson)
        server.respondEmpty("POST", "/api/v1/me/notifications/${n1.id}/read", 204)
        server.respondEmpty("POST", "/api/v1/me/notifications/read-all", 204)

        val stack = ResultTestFixtures.createSignedInStack(server = server)
        val repo = NotificationRepository.fromSessionStack(stack)
        val vm = NotificationBellViewModel(
            repository = repo,
            connectivityMonitor = connectivity,
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO),
        )
        var openedAttemptId: String? = null
        var showList by mutableStateOf(false)

        composeRule.setContent {
            val state by vm.state.collectAsStateWithLifecycle()
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                if (!showList) {
                    NotificationBell(
                        unreadCount = state.unreadCount,
                        onClick = {
                            showList = true
                            vm.loadNotifications()
                        },
                    )
                } else {
                    NotificationsScreen(
                        uiState = state,
                        onBack = { showList = false },
                        onRetry = vm::loadNotifications,
                        onLoadMore = vm::loadMore,
                        onMarkAllRead = vm::markAllRead,
                        onNotificationClick = { item ->
                            vm.markRead(item)
                            if (item is NotificationItem.System) {
                                openedAttemptId = item.attemptId.toString()
                            }
                            showList = false
                        },
                    )
                }
            }
        }

        vm.refreshUnreadCount()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.BELL_BADGE))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("3")

        composeRule.onNodeWithTag(NotificationTestTags.BELL_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.itemCard(n1.id.toString())))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Đã có điểm tự luận").assertIsDisplayed()
        composeRule.onNodeWithText("Đã có kết quả phúc khảo").assertIsDisplayed()
        composeRule.onNodeWithText("Phúc khảo được chấp nhận").assertIsDisplayed()
        composeRule.onNodeWithText(n1.id.toString(), substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(n1.attemptId.toString(), substring = true).assertDoesNotExist()

        composeRule.onNodeWithTag(NotificationTestTags.itemCard(n1.id.toString())).performClick()
        composeRule.waitForIdle()
        assertEquals(ResultTestFixtures.ATTEMPT_UUID_1, openedAttemptId)
        composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("2")

        composeRule.runOnIdle { showList = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NotificationTestTags.MARK_ALL_READ_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            server.requestCount("POST", "/api/v1/me/notifications/read-all") >= 1 &&
                vm.state.value.unreadCount == 0L
        }
        composeRule.runOnIdle { showList = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertDoesNotExist()
        vm.close()
    }

    @Test
    fun bellBadgeFormatsNinetyNinePlusAndHidesWhenZero() {
        var count by mutableStateOf(0L)
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                NotificationBell(unreadCount = count, onClick = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertDoesNotExist()

        count = 99L
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("99")

        count = 100L
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("99+")

        count = 250L
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NotificationTestTags.BELL_BADGE).assertTextEquals("99+")
    }

    @Test
    fun notificationsScreenRendersAllFourStatesInViAndEn() {
        val rejected = sampleNotification(
            id = "00000000-0000-7000-8000-000000000004",
            attemptId = ResultTestFixtures.ATTEMPT_UUID_1,
            kind = NotificationItem.SystemKind.APPEAL_REJECTED,
            payload = mapOf(
                "examName" to JsonPrimitive("BCA đầy đủ"),
                "rejectReason" to JsonPrimitive("Điểm chấm đã phù hợp với hướng dẫn chấm"),
            ),
        )
        var uiState by mutableStateOf(NotificationBellState(listState = LoadState.Loading))
        var locale by mutableStateOf(AppLocale.VI)
        var retried = 0

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale)) {
                NotificationsScreen(
                    uiState = uiState,
                    onBack = {},
                    onRetry = { retried++ },
                    onLoadMore = {},
                    onMarkAllRead = {},
                    onNotificationClick = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NotificationTestTags.LOADING).assertIsDisplayed()

        uiState = NotificationBellState(listState = LoadState.Empty)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NotificationTestTags.EMPTY).assertIsDisplayed()
        composeRule.onNodeWithText("Chưa có thông báo nào").assertIsDisplayed()

        uiState = NotificationBellState(listState = LoadState.Failed(LoadFailureKind.Server, canRetry = true))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LoadStateTestTags.ERROR_TITLE).assertIsDisplayed()
        composeRule.onNodeWithTag(LoadStateTestTags.RETRY_BUTTON).performClick()
        assertEquals(1, retried)

        uiState = NotificationBellState(
            unreadCount = 1L,
            listState = LoadState.Loaded(
                NotificationListData(
                    items = listOf(rejected),
                    page = 0,
                    totalPages = 2,
                    totalItems = 25L,
                ),
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Phúc khảo không được chấp nhận").assertIsDisplayed()
        composeRule.onNodeWithText("BCA đầy đủ · Lý do: Điểm chấm đã phù hợp với hướng dẫn chấm").assertIsDisplayed()
        composeRule.onNodeWithTag(NotificationTestTags.LOAD_MORE_BUTTON).assertIsDisplayed()

        locale = AppLocale.EN
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Notifications").assertIsDisplayed()
        composeRule.onNodeWithText("Mark all as read").assertIsDisplayed()
        composeRule.onNodeWithText("Appeal rejected").assertIsDisplayed()
        composeRule.onNodeWithText("Load more").assertIsDisplayed()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun bellPollsEvery60SecondsInForegroundAndStopsInBackground() = runTest {
        var unreadCalls = 0
        val fakeGateway = object : NotificationGateway {
            override suspend fun getUnreadCount(): ApiResult<UnreadNotificationCountResponse> {
                unreadCalls++
                return ApiResult.Success(UnreadNotificationCountResponse(count = unreadCalls.toLong()))
            }

            override suspend fun list(page: Int, size: Int): ApiResult<PageResponseStudentNotificationView> =
                ApiResult.Success(PageResponseStudentNotificationView(emptyList(), page, size, 0L, 0))

            override suspend fun getById(id: UUID): ApiResult<NotificationItem> =
                error("unused")

            override suspend fun markRead(id: UUID): ApiResult<Unit> = ApiResult.Success(Unit)

            override suspend fun markAllRead(): ApiResult<Unit> = ApiResult.Success(Unit)
        }
        val vm = NotificationBellViewModel(
            repository = NotificationRepository(fakeGateway),
            connectivityMonitor = connectivity,
            scope = this,
            pollIntervalMillis = 60_000L,
        )

        vm.startUnreadPolling()
        runCurrent()
        assertEquals(1, unreadCalls)
        assertEquals(1L, vm.state.value.unreadCount)

        advanceTimeBy(59_999L)
        runCurrent()
        assertEquals(1, unreadCalls)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(2, unreadCalls)

        vm.onBackground()
        advanceTimeBy(300_000L)
        runCurrent()
        assertEquals(2, unreadCalls)

        vm.onForeground()
        runCurrent()
        assertEquals(3, unreadCalls)

        vm.close()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun staleUnreadCountFetchDoesNotOverwriteOptimisticMarkRead() = runTest {
        val n1 = sampleNotification(
            id = "00000000-0000-7000-8000-000000000011",
            attemptId = ResultTestFixtures.ATTEMPT_UUID_1,
            kind = NotificationItem.SystemKind.ESSAY_GRADED,
        )
        val releaseLoadUnreadFetch = CompletableDeferred<Unit>()
        val releaseMarkRead = CompletableDeferred<Unit>()
        var serverUnreadCount = 3L
        var unreadCallIndex = 0
        val fakeGateway = object : NotificationGateway {
            override suspend fun getUnreadCount(): ApiResult<UnreadNotificationCountResponse> {
                unreadCallIndex++
                if (unreadCallIndex == 2) {
                    releaseLoadUnreadFetch.await()
                    return ApiResult.Success(UnreadNotificationCountResponse(count = 3L))
                }
                return ApiResult.Success(UnreadNotificationCountResponse(count = serverUnreadCount))
            }

            override suspend fun list(page: Int, size: Int): ApiResult<PageResponseStudentNotificationView> =
                ApiResult.Success(PageResponseStudentNotificationView(listOf(n1), page, size, 1L, 1))

            override suspend fun getById(id: UUID): ApiResult<NotificationItem> =
                ApiResult.Success(n1)

            override suspend fun markRead(id: UUID): ApiResult<Unit> {
                releaseMarkRead.await()
                serverUnreadCount = 2L
                return ApiResult.Success(Unit)
            }

            override suspend fun markAllRead(): ApiResult<Unit> = ApiResult.Success(Unit)
        }
        val vm = NotificationBellViewModel(
            repository = NotificationRepository(fakeGateway),
            connectivityMonitor = connectivity,
            scope = this,
        )

        vm.refreshUnreadCount()
        runCurrent()
        assertEquals(3L, vm.state.value.unreadCount)

        vm.loadNotifications()
        runCurrent()
        // List is loaded while loadNotifications()'s trailing unread-count fetch is still suspended.
        vm.markRead(n1)
        assertEquals(2L, vm.state.value.unreadCount)

        // Stale unread-count response from loadNotifications() arrives after markRead().
        releaseLoadUnreadFetch.complete(Unit)
        runCurrent()
        assertEquals(2L, vm.state.value.unreadCount)

        // A concurrent refresh while POST /read is still in flight must also not revert to stale 3.
        vm.refreshUnreadCount()
        runCurrent()
        assertEquals(2L, vm.state.value.unreadCount)

        // Once POST /read completes, subsequent server sync applies normally.
        releaseMarkRead.complete(Unit)
        runCurrent()
        serverUnreadCount = 5L
        vm.refreshUnreadCount()
        runCurrent()
        assertEquals(5L, vm.state.value.unreadCount)

        vm.close()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun defaultPollIntervalIs60SecondsAndForegroundPushDoesNotDisturbPollCadence() = runTest {
        assertEquals(60_000L, NotificationBellViewModel.DEFAULT_POLL_INTERVAL_MILLIS)
        var unreadCalls = 0
        val fakeGateway = object : NotificationGateway {
            override suspend fun getUnreadCount(): ApiResult<UnreadNotificationCountResponse> {
                unreadCalls++
                return ApiResult.Success(UnreadNotificationCountResponse(count = unreadCalls.toLong()))
            }

            override suspend fun list(page: Int, size: Int): ApiResult<PageResponseStudentNotificationView> =
                ApiResult.Success(PageResponseStudentNotificationView(emptyList(), page, size, 0L, 0))

            override suspend fun getById(id: UUID): ApiResult<NotificationItem> = error("unused")
            override suspend fun markRead(id: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
            override suspend fun markAllRead(): ApiResult<Unit> = ApiResult.Success(Unit)
        }
        val vm = NotificationBellViewModel(
            repository = NotificationRepository(fakeGateway),
            connectivityMonitor = connectivity,
            scope = this,
        )

        vm.startUnreadPolling()
        runCurrent()
        assertEquals(1, unreadCalls)

        advanceTimeBy(20_000L)
        runCurrent()
        vm.refreshUnreadCount()
        runCurrent()
        assertEquals(2, unreadCalls)

        advanceTimeBy(39_999L)
        runCurrent()
        assertEquals(2, unreadCalls)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(3, unreadCalls)

        vm.close()
    }

    @Test
    fun supportsAnnouncementSentOnAllThreeEndpointsAndAnnouncementRowReadOnce() {
        val ann = NotificationItem.Announcement(
            id = UUID.fromString("00000000-0000-4000-8000-000000000888"),
            title = "Lịch thi thử đợt 2",
            body = "Đề thi thử đợt 2 mở lúc 08:00 ngày 20/12/2026.",
            createdAt = OffsetDateTime.parse("2026-12-13T02:05:00Z"),
        )
        val pageJson = ResultTestFixtures.json.encodeToString(
            PageResponseStudentNotificationView.serializer(),
            PageResponseStudentNotificationView(listOf(ann), 0, 20, 1L, 1),
        )
        server.respondJson("GET", "/api/v1/me/notifications/unread-count", 200, """{"count":1}""")
        server.respondJson("GET", "/api/v1/me/notifications", 200, pageJson)
        server.respondEmpty("POST", "/api/v1/me/notifications/${ann.id}/read", 204)
        server.respondEmpty("POST", "/api/v1/me/notifications/read-all", 204)

        val stack = ResultTestFixtures.createSignedInStack(server = server)
        val repo = NotificationRepository.fromSessionStack(stack)
        val vm = NotificationBellViewModel(
            repository = repo,
            connectivityMonitor = connectivity,
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO),
        )

        composeRule.setContent {
            val state by vm.state.collectAsStateWithLifecycle()
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                NotificationsScreen(
                    uiState = state,
                    onBack = {},
                    onRetry = vm::loadNotifications,
                    onLoadMore = vm::loadMore,
                    onMarkAllRead = vm::markAllRead,
                    onNotificationClick = { vm.markRead(it) },
                )
            }
        }

        vm.refreshUnreadCount()
        vm.loadNotifications()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(NotificationTestTags.itemCard(ann.id.toString())))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(NotificationTestTags.announcementBadge(ann.id.toString()), useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("Lịch thi thử đợt 2", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Đề thi thử đợt 2 mở lúc 08:00 ngày 20/12/2026.", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag(NotificationTestTags.itemCard(ann.id.toString())).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NotificationTestTags.itemCard(ann.id.toString())).performClick()
        composeRule.waitUntil(5_000L) {
            server.requestCount("POST", "/api/v1/me/notifications/${ann.id}/read") == 1
        }
        assertEquals(0L, vm.state.value.unreadCount)
        assertEquals(1, server.requestCount("POST", "/api/v1/me/notifications/${ann.id}/read"))

        val unreadReq = server.requests("GET", "/api/v1/me/notifications/unread-count").first()
        assertEquals(listOf("ANNOUNCEMENT"), unreadReq.requestUrl?.queryParameterValues("supports"))
        val listReq = server.requests("GET", "/api/v1/me/notifications").first()
        assertEquals(listOf("ANNOUNCEMENT"), listReq.requestUrl?.queryParameterValues("supports"))

        kotlinx.coroutines.runBlocking { repo.markAllRead() }
        val readAllReq = server.requests("POST", "/api/v1/me/notifications/read-all").first()
        assertEquals(listOf("ANNOUNCEMENT"), readAllReq.requestUrl?.queryParameterValues("supports"))
        vm.close()
    }
}
