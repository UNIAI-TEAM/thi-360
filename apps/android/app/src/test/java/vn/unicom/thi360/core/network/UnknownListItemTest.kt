package vn.unicom.thi360.core.network

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.config.SupportContact
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.MyExamsResponse
import vn.unicom.thi360.core.network.generated.model.PageResponseAttemptHistoryItem
import vn.unicom.thi360.core.network.generated.model.PageResponseOrderSummary
import vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView
import vn.unicom.thi360.core.network.generated.model.UnreadNotificationCountResponse
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.history.HistoryFeedState
import vn.unicom.thi360.feature.history.HistoryPage
import vn.unicom.thi360.feature.history.HistoryScreen
import vn.unicom.thi360.feature.history.HistoryTestTags
import vn.unicom.thi360.feature.myexams.MyExamsFeedState
import vn.unicom.thi360.feature.myexams.MyExamsScreen
import vn.unicom.thi360.feature.myexams.MyExamsTestTags
import vn.unicom.thi360.feature.notifications.NotificationBellState
import vn.unicom.thi360.feature.notifications.NotificationGateway
import vn.unicom.thi360.feature.notifications.NotificationItem
import vn.unicom.thi360.feature.notifications.NotificationListData
import vn.unicom.thi360.feature.notifications.NotificationRepository
import vn.unicom.thi360.feature.notifications.NotificationTestTags
import vn.unicom.thi360.feature.notifications.NotificationsScreen
import vn.unicom.thi360.feature.orders.ui.OrdersScreenContent
import vn.unicom.thi360.feature.orders.ui.PaymentTestTags
import vn.unicom.thi360.feature.orders.viewmodel.OrdersListUiState
import vn.unicom.thi360.feature.support.TicketDetail
import vn.unicom.thi360.feature.support.TicketList
import vn.unicom.thi360.feature.support.syntheticRepo
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class UnknownListItemTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun ordersListRendersKnownOrderAndUnknownStateWithoutActionButtons() {
        val base = Json.parseToJsonElement(
            ContractFixtureLoader.readApiFixture("orders-list-200.json"),
        ).jsonObject
        val knownItem = base["items"]!!.jsonArray.first().jsonObject
        val unknownItem = JsonObject(
            knownItem + mapOf(
                "id" to JsonPrimitive("00000000-0000-7000-8000-000000000099"),
                "code" to JsonPrimitive("DH261215999999"),
                "productName" to JsonPrimitive("Đơn hàng trạng thái mới"),
                "state" to JsonPrimitive("FUTURE_HOLD_STATE"),
            ),
        )
        val mutated = JsonObject(
            base + mapOf(
                "items" to JsonArray(listOf(knownItem, unknownItem)),
                "totalItems" to JsonPrimitive(2),
            ),
        ).toString()

        val decoded = Serializer.kotlinxSerializationJson.decodeFromString(
            PageResponseOrderSummary.serializer(),
            mutated,
        )
        assertEquals(2, decoded.items.size)

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                OrdersScreenContent(
                    state = OrdersListUiState(
                        username = "hv01",
                        orders = LoadState.Loaded(decoded.items),
                    ),
                    snackbarHostState = SnackbarHostState(),
                    supportContact = SupportContact(),
                    onBack = null,
                    onRefresh = {},
                    onLoadNextPage = {},
                    onSelectOrderInTwoPane = {},
                    onOpenOrderSinglePane = {},
                    onReloadSelectedDetail = {},
                    onOpenCancelDialog = {},
                    onConfirmCancel = {},
                    onDismissCancelDialog = {},
                    onOpenMyExams = {},
                    onSwitchAccount = {},
                )
            }
        }

        composeRule.onNodeWithTag(PaymentTestTags.orderRow("DH261126000001")).assertIsDisplayed()
        composeRule.onNodeWithTag(PaymentTestTags.orderCancelButton("DH261126000001")).assertIsDisplayed()

        composeRule.onNodeWithTag(PaymentTestTags.orderRow("DH261215999999")).assertIsDisplayed()
        composeRule.onNodeWithText("Cập nhật app để xem").assertIsDisplayed()
        composeRule.onNodeWithTag(PaymentTestTags.orderCancelButton("DH261215999999")).assertDoesNotExist()
        composeRule.onNodeWithTag(PaymentTestTags.orderGoMyExamsButton("DH261215999999")).assertDoesNotExist()
    }

    @Test
    fun myExamsListRendersKnownExamAndUnknownStateWithoutActionButtons() {
        val base = Json.parseToJsonElement(
            ContractFixtureLoader.readApiFixture("my-exams-list-200.json"),
        ).jsonObject
        val items = base["items"]!!.jsonArray
        val knownCard = items[1].jsonObject
        val unknownCard = JsonObject(
            knownCard + mapOf(
                "entitlementId" to JsonPrimitive("00000000-0000-7000-8000-000000000099"),
                "examId" to JsonPrimitive("00000000-0000-7000-8000-000000000199"),
                "code" to JsonPrimitive("EXAM-FUTURE-99"),
                "name" to JsonPrimitive("Đề thi trạng thái mới"),
                "state" to JsonPrimitive("FUTURE_LOCKED_STATE"),
                "actions" to JsonArray(listOf(JsonPrimitive("CONTINUE"), JsonPrimitive("FUTURE_ACTION"))),
                "bundles" to JsonArray(emptyList()),
            ),
        )
        val knownStandalone = JsonObject(
            knownCard + mapOf(
                "code" to JsonPrimitive("EXAM-KNOWN-01"),
                "name" to JsonPrimitive("Đề thi hợp lệ"),
                "bundles" to JsonArray(emptyList()),
            ),
        )
        val mutated = JsonObject(
            base + ("items" to JsonArray(listOf(knownStandalone, unknownCard))),
        ).toString()

        val decoded = Serializer.kotlinxSerializationJson.decodeFromString(
            MyExamsResponse.serializer(),
            mutated,
        )
        assertEquals(2, decoded.items.size)

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                MyExamsScreen(
                    feedState = MyExamsFeedState(loadState = LoadState.Loaded(decoded.items)),
                    greetingName = "Học viên",
                    supportContact = SupportContact(),
                    showCompactBrandHeader = false,
                    onPullToRefresh = {},
                    onRetry = {},
                    onOpenMoreExams = {},
                    onOpenOrder = {},
                    onContinueAttempt = {},
                    onStartPrepare = {},
                    onOpenResult = {},
                    onOpenHistoryReset = {},
                )
            }
        }

        composeRule.onNodeWithTag(MyExamsTestTags.examCard("EXAM-KNOWN-01")).assertIsDisplayed()
        composeRule.onNodeWithTag(MyExamsTestTags.examCard("EXAM-FUTURE-99")).assertIsDisplayed()
        composeRule.onNodeWithText("Cập nhật app để xem").assertIsDisplayed()
        composeRule.onNodeWithTag(MyExamsTestTags.examCardContinue("EXAM-FUTURE-99")).assertDoesNotExist()
        composeRule.onNodeWithTag(MyExamsTestTags.examCardStart("EXAM-FUTURE-99")).assertDoesNotExist()
        composeRule.onNodeWithTag(MyExamsTestTags.examCardViewResult("EXAM-FUTURE-99")).assertDoesNotExist()
        composeRule.onNodeWithTag(MyExamsTestTags.examCardHistory("EXAM-FUTURE-99")).assertDoesNotExist()
    }

    @Test
    fun historyListRendersKnownAttemptAndUnknownStateWithoutActionButtons() {
        val base = Json.parseToJsonElement(
            ContractFixtureLoader.readApiFixture("attempts-list-200.json"),
        ).jsonObject
        val items = base["items"]!!.jsonArray
        val knownAttempt = items[0].jsonObject
        val unknownAttemptId = "00000000-0000-7000-8000-000000000099"
        val unknownAttempt = JsonObject(
            items[1].jsonObject + mapOf(
                "attemptId" to JsonPrimitive(unknownAttemptId),
                "examName" to JsonPrimitive("Lượt thi trạng thái mới"),
                "state" to JsonPrimitive("FUTURE_AUDIT_STATE"),
                "action" to JsonPrimitive("VIEW_RESULT"),
            ),
        )
        val mutated = JsonObject(
            base + mapOf(
                "items" to JsonArray(listOf(knownAttempt, unknownAttempt)),
                "totalItems" to JsonPrimitive(2),
            ),
        ).toString()

        val decoded = Serializer.kotlinxSerializationJson.decodeFromString(
            PageResponseAttemptHistoryItem.serializer(),
            mutated,
        )
        assertEquals(2, decoded.items.size)

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                HistoryScreen(
                    feedState = HistoryFeedState(
                        loadState = LoadState.Loaded(
                            HistoryPage(
                                items = decoded.items,
                                currentPage = 0,
                                totalItems = 2L,
                                totalPages = 1,
                                hasMore = false,
                            ),
                        ),
                    ),
                    showCompactBrandHeader = false,
                    onSearchInputChanged = {},
                    onSearchSubmit = {},
                    onSelectKind = {},
                    onSelectScope = {},
                    onSelectFromDate = {},
                    onSelectToDate = {},
                    onClearAllFilters = {},
                    onLoadNextPage = {},
                    onRetry = {},
                    onGoToMyExams = {},
                    onContinueAttempt = {},
                    onOpenResult = {},
                )
            }
        }

        composeRule.onNodeWithTag(HistoryTestTags.rowCard("00000000-0000-7000-8000-000000000001")).assertIsDisplayed()
        composeRule.onNodeWithTag(HistoryTestTags.rowContinueButton("00000000-0000-7000-8000-000000000001")).assertIsDisplayed()

        composeRule.onNodeWithTag(HistoryTestTags.rowCard(unknownAttemptId)).assertIsDisplayed()
        composeRule.onNodeWithText("Cập nhật app để xem").assertIsDisplayed()
        composeRule.onNodeWithTag(HistoryTestTags.rowContinueButton(unknownAttemptId)).assertDoesNotExist()
        composeRule.onNodeWithTag(HistoryTestTags.rowViewResultButton(unknownAttemptId)).assertDoesNotExist()
    }

    @Test
    fun notificationsListRendersUnknownKindAndSupportsMarkingAsRead() {
        val knownId = UUID.fromString("11111111-1111-4000-8000-000000000001")
        val unknownId = UUID.fromString("22222222-2222-4000-8000-000000000002")
        val raw = """
            {
              "items": [
                {
                  "id": "$knownId",
                  "kind": "ANNOUNCEMENT",
                  "title": "Thông báo hợp lệ",
                  "body": "Nội dung thông báo chuẩn",
                  "createdAt": "2026-12-15T08:00:00Z",
                  "readAt": null
                },
                {
                  "id": "$unknownId",
                  "kind": "FUTURE_SURVEY_INVITE",
                  "createdAt": "2026-12-15T09:00:00Z",
                  "readAt": null
                }
              ],
              "page": 0,
              "size": 20,
              "totalItems": 2,
              "totalPages": 1
            }
        """.trimIndent()
        val decodedPage = Serializer.kotlinxSerializationJson.decodeFromString(
            PageResponseStudentNotificationView.serializer(),
            raw,
        )
        val clickedItems = mutableListOf<NotificationItem>()
        val markedIds = mutableListOf<UUID>()
        val repo = NotificationRepository(
            object : NotificationGateway {
                override suspend fun getUnreadCount(): ApiResult<UnreadNotificationCountResponse> =
                    ApiResult.Success(UnreadNotificationCountResponse(2L))

                override suspend fun list(page: Int, size: Int): ApiResult<PageResponseStudentNotificationView> =
                    ApiResult.Success(decodedPage)

                override suspend fun getById(id: UUID): ApiResult<NotificationItem> =
                    ApiResult.Success(decodedPage.items.first { it.id == id })

                override suspend fun markRead(id: UUID): ApiResult<Unit> {
                    markedIds += id
                    return ApiResult.Success(Unit)
                }

                override suspend fun markAllRead(): ApiResult<Unit> = ApiResult.Success(Unit)
            },
        )

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                NotificationsScreen(
                    uiState = NotificationBellState(
                        unreadCount = 2L,
                        listState = LoadState.Loaded(
                            NotificationListData(
                                items = decodedPage.items,
                                page = 0,
                                totalPages = 1,
                                totalItems = 2L,
                            ),
                        ),
                    ),
                    onBack = {},
                    onRetry = {},
                    onLoadMore = {},
                    onMarkAllRead = {},
                    onNotificationClick = { item ->
                        clickedItems += item
                        runBlocking { repo.markRead(item.id) }
                    },
                )
            }
        }

        composeRule.onNodeWithText("Thông báo hợp lệ", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Bạn có thông báo mới. Cập nhật app để xem.", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag(NotificationTestTags.unreadDot(unknownId.toString()), useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag(NotificationTestTags.itemCard(unknownId.toString())).performClick()
        assertEquals(1, clickedItems.size)
        assertTrue(clickedItems.single() is NotificationItem.Unknown)
        assertEquals(listOf(unknownId), markedIds)
    }

    @Test
    fun supportListRendersKnownTicketAndUnknownStateWithoutFollowUpOrReplyActions() {
        val server = ContractFakeServer(installDefaultMeHandler = false).start()
        try {
            val base = Json.parseToJsonElement(
                ContractFixtureLoader.readApiFixture("support-listMySupportTickets-200.json"),
            ).jsonObject
            val knownTicket = base["items"]!!.jsonArray.first().jsonObject
            val unknownTicketId = UUID.fromString("62c8dcab-f997-4461-8d57-758306316ddd")
            val unknownTicket = JsonObject(
                knownTicket + mapOf(
                    "ticketId" to JsonPrimitive(unknownTicketId.toString()),
                    "code" to JsonPrimitive("HT261215UNKNOWN"),
                    "shortTitle" to JsonPrimitive("Phiếu trạng thái mới"),
                    "state" to JsonPrimitive("FUTURE_ESCALATED"),
                    "category" to JsonPrimitive("FUTURE_CATEGORY"),
                ),
            )
            val listJson = JsonObject(
                base + ("items" to JsonArray(listOf(knownTicket, unknownTicket))),
            ).toString()

            server.respondJson("GET", "/api/v1/me/support/tickets", 200, listJson)
            server.respondJson("GET", "/api/v1/me/support/tickets/$unknownTicketId", 200, unknownTicket.toString())
            server.respondJson(
                "GET",
                "/api/v1/me/support/tickets/$unknownTicketId/messages",
                200,
                """{"items":[],"nextCursor":null}""",
            )
            val repo = syntheticRepo(server, AccountScopedStore(tempFolder.root, "account-A")) { true }
            val showDetail = mutableStateOf(false)

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    val nav = rememberNavController()
                    val navigator = remember(nav) { AppNavigator(nav) }
                    if (!showDetail.value) {
                        TicketList(repo, navigator)
                    } else {
                        TicketDetail(repo, unknownTicketId, navigator)
                    }
                }
            }
            composeRule.waitUntil(10_000L) {
                composeRule.onAllNodesWithText("Cập nhật app để xem", substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Mobile contract", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("Phiếu trạng thái mới", substring = true).assertIsDisplayed()
            assertTrue(
                composeRule.onAllNodesWithText("Cập nhật app để xem", substring = true)
                    .fetchSemanticsNodes().isNotEmpty(),
            )

            composeRule.runOnIdle { showDetail.value = true }
            composeRule.waitUntil(10_000L) {
                composeRule.onAllNodesWithText("HT261215UNKNOWN", substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Tạo yêu cầu tiếp nối").assertDoesNotExist()
            composeRule.onNodeWithText("Gửi").assertDoesNotExist()
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun supportFilterChipsExcludeUnknownPlaceholderOnNormalData() {
        val server = ContractFakeServer(installDefaultMeHandler = false).start()
        try {
            val listJson = ContractFixtureLoader.readApiFixture("support-listMySupportTickets-200.json")
            server.respondJson("GET", "/api/v1/me/support/tickets", 200, listJson)
            val repo = syntheticRepo(server, AccountScopedStore(tempFolder.root, "account-A")) { true }

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    val nav = rememberNavController()
                    val navigator = remember(nav) { AppNavigator(nav) }
                    TicketList(repo, navigator)
                }
            }
            composeRule.waitUntil(10_000L) {
                composeRule.onAllNodesWithText("Mobile contract", substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Tất cả").assertExists()
            composeRule.onAllNodesWithText("Mới").onFirst().assertExists()
            composeRule.onAllNodesWithText("Đang xử lý").onFirst().assertExists()
            composeRule.onAllNodesWithText("Đã xử lý").onFirst().assertExists()
            composeRule.onNodeWithText("Cập nhật app để xem").assertDoesNotExist()
        } finally {
            server.shutdown()
        }
    }
}
