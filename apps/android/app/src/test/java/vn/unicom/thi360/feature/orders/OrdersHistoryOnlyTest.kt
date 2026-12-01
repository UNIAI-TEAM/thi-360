package vn.unicom.thi360.feature.orders

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.serialization.json.JsonObject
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
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.feature.orders.ui.PaymentTestTags
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.testing.AppRootTestHarness
import vn.unicom.thi360.testing.ContractFakeServer
import vn.unicom.thi360.testing.purchaseInvitations

private const val GENERIC = "Không thực hiện được thao tác. Vui lòng thử lại."
private const val NOT_PENDING = "Đơn không còn ở trạng thái chờ thanh toán."
private const val RATE_LIMITED = "Bạn thao tác quá nhanh. Vui lòng chờ một lát rồi thử lại."
private const val NOT_FOUND =
    "Không tìm thấy đơn trong tài khoản đang đăng nhập. Hãy kiểm tra bạn đã đăng nhập đúng tài khoản dùng để mua chưa."

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h2400dp")
class OrdersHistoryOnlyTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var harness: AppRootTestHarness
    private val orderCode = PaymentTestFixtures.ORDER_CODE
    private val detailPath = "/api/v1/me/orders/$orderCode"
    private val cancelPath = "$detailPath/cancel"

    @Before
    fun setUp() {
        harness = AppRootTestHarness(composeRule)
    }

    @After
    fun tearDown() {
        harness.close()
    }

    private fun openOrders(locale: AppLocale = AppLocale.VI) {
        harness.mount(locale)
        harness.openTab(Destination.Account)
        composeRule.runOnIdle { harness.navigator.openOrders() }
    }

    private fun openOrder(code: String) {
        composeRule.runOnIdle { harness.navigator.openOrder(code) }
        composeRule.waitForIdle()
        harness.awaitTag(PaymentTestTags.ORDER_DETAIL_SNAPSHOT_CARD)
    }

    private fun clickablesUnder(tag: String): List<String> =
        composeRule.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(tag)))
            .fetchSemanticsNodes()
            .mapNotNull { node ->
                node.config.getOrElseNullable(
                    androidx.compose.ui.semantics.SemanticsProperties.Text,
                ) { null }?.joinToString { it.text }
            }

    /** Plan A6: the API has no fixture for these codes on cancel, so the certified 409 body gets a new `code`. */
    private fun cancelError(status: Int, code: String): MockResponse = ContractFakeServer.jsonResponse(
        status,
        PaymentTestFixtures.mutateJson("orders-cancel-409-order-not-pending.json") { body ->
            JsonObject(body + ("code" to JsonPrimitive(code)))
        },
    )

    @Test
    fun ac173PendingRowShowsStateAndCancelOnly() {
        harness.server.respondApiFixture("GET", "/api/v1/me/orders", 200, "orders-list-200.json")
        openOrders()
        harness.awaitTag(PaymentTestTags.orderRow(orderCode))

        val row = PaymentTestTags.orderRow(orderCode)
        val texts = harness.textsUnder(row)
        assertTrue("AC-173': state chip, got $texts", "Chờ thanh toán" in texts)
        assertTrue("AC-173': cancel button, got $texts", "Hủy đơn" in texts)
        assertTrue("AC-173': amount paid/due stays as history, got $texts", texts.any { it.contains("200.000") })
        assertEquals("AC-173': nothing else", emptyList<String>(), texts.purchaseInvitations())
        assertEquals("AC-173': cancel is the only button", listOf("Hủy đơn"), clickablesUnder(row))
    }

    @Test
    fun ac173PendingRowInEnglishHasNoHoldLineOrPayButton() {
        harness.server.respondApiFixture("GET", "/api/v1/me/orders", 200, "orders-list-200.json")
        openOrders(AppLocale.EN)
        harness.awaitTag(PaymentTestTags.orderRow(orderCode))

        val texts = harness.textsUnder(PaymentTestTags.orderRow(orderCode))
        assertTrue("got $texts", "Cancel order" in texts)
        assertEquals("AC-173': en", emptyList<String>(), texts.purchaseInvitations())
    }

    @Test
    fun ac174EmptyOrdersShowsTitleAndDescriptionWithoutButton() {
        harness.server.respondApiFixture("GET", "/api/v1/me/orders", 200, "orders-list-200-empty.json")
        openOrders()
        harness.awaitTag(PaymentTestTags.ORDERS_EMPTY_STATE)

        assertEquals(
            "AC-174'",
            listOf("Bạn chưa có đơn nào", "Các đơn hàng của tài khoản sẽ hiện ở đây."),
            harness.textsUnder(PaymentTestTags.ORDERS_EMPTY_STATE).drop(1),
        )
        assertEquals(
            "AC-174': no button",
            0,
            composeRule.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(PaymentTestTags.ORDERS_EMPTY_STATE)))
                .fetchSemanticsNodes().size,
        )
    }

    private fun detailFixtures() = listOf(
        "pending-payment" to "Chờ thanh toán",
        "payment-failed" to "Chờ thanh toán",
        "paid" to "Đang kiểm tra",
        "fulfilled" to "Đã cấp bài thi",
        "duplicate-payment" to "Đã cấp bài thi",
        "free-voucher" to "Đã cấp bài thi",
        "cancelled" to "Đã hủy",
        "expired" to "Hết hạn",
        "refunded" to "Đã hoàn tiền",
        "replaced" to "Đã thay thế",
    )

    @Test
    fun ac179DetailNeverShowsHoldLineInAnyStateAndKeepsOtherFields() {
        harness.mount()
        harness.openTab(Destination.Account)
        val violations = mutableListOf<String>()
        detailFixtures().forEachIndexed { index, (variant, _) ->
            val code = "DH26112600010$index"
            harness.server.respondApiFixture(
                "GET",
                "/api/v1/me/orders/$code",
                200,
                "orders-detail-200-$variant.json",
            )
            openOrder(code)
            val texts = harness.textsUnder(PaymentTestTags.ORDER_DETAIL_SNAPSHOT_CARD)
            for (label in listOf("Thông tin đơn hàng", "Tài khoản mua", "Số tiền phải trả", "Tạo lúc", "Quyền lợi")) {
                assertTrue("AC-179' $variant: field '$label' stays, got $texts", label in texts)
            }
            if (texts.any { it.contains("Giữ giá tới") }) {
                violations += "AC-179' $variant: 'Giữ giá tới' is shown"
            }
            composeRule.runOnIdle { harness.navController.popBackStack() }
            composeRule.waitForIdle()
        }
        assertEquals("AC-179'", emptyList<String>(), violations)
    }

    @Test
    fun ac179EnglishPendingDetailHasNoHoldLine() {
        harness.server.respondApiFixture("GET", detailPath, 200, "orders-detail-200-pending-payment.json")
        harness.mount(AppLocale.EN)
        harness.openTab(Destination.Account)
        openOrder(orderCode)

        val texts = harness.textsUnder(PaymentTestTags.ORDER_DETAIL_SNAPSHOT_CARD)
        assertTrue("got $texts", "Amount due" in texts)
        assertEquals("AC-179': en", emptyList<String>(), texts.filter { it.contains("Price held until") })
    }

    @Test
    fun ac182DetailActionsHaveNoPurchaseInAnyState() {
        harness.mount()
        harness.openTab(Destination.Account)
        val violations = mutableListOf<String>()
        detailFixtures().forEachIndexed { index, (variant, state) ->
            val code = "DH26112600020$index"
            harness.server.respondApiFixture(
                "GET",
                "/api/v1/me/orders/$code",
                200,
                "orders-detail-200-$variant.json",
            )
            openOrder(code)
            composeRule.onNodeWithTag(PaymentTestTags.ORDER_DETAIL_STATE_CHIP, useUnmergedTree = true)
                .performScrollTo()
                .assertIsDisplayed()
            assertTrue("$variant: state '$state'", state in harness.visibleTexts())
            val cancelShown = composeRule.onAllNodesWithTag(PaymentTestTags.ORDER_DETAIL_CANCEL_BUTTON)
                .fetchSemanticsNodes().isNotEmpty()
            assertEquals("AC-182' $variant: cancel button", state == "Chờ thanh toán", cancelShown)
            val invitations = harness.visibleTexts().purchaseInvitations().filterNot { it.contains("Giữ giá tới") }
            if (invitations.isNotEmpty()) violations += "AC-182' $variant: $invitations"
            composeRule.runOnIdle { harness.navController.popBackStack() }
            composeRule.waitForIdle()
        }
        assertEquals("AC-182'", emptyList<String>(), violations)
    }

    private fun assertCancelError(response: MockResponse, expected: String, sameKeyOnRetry: Boolean) {
        harness.server.respondApiFixture("GET", detailPath, 200, "orders-detail-200-pending-payment.json")
        val first = response
        harness.server.respondSequence(
            "POST",
            cancelPath,
            { first },
            { ContractFakeServer.apiFixtureResponse(200, "orders-cancel-200.json") },
        )
        harness.mount()
        harness.openTab(Destination.Account)
        openOrder(orderCode)
        val readsBefore = harness.server.requestCount("GET", detailPath)

        composeRule.onNodeWithTag(PaymentTestTags.ORDER_DETAIL_CANCEL_BUTTON).performScrollTo().performClick()
        composeRule.onNodeWithTag(PaymentTestTags.CANCEL_DIALOG_CONFIRM).performClick()
        harness.awaitTag(PaymentTestTags.CANCEL_DIALOG_ERROR)

        composeRule.onNodeWithTag(PaymentTestTags.CANCEL_DIALOG).assertIsDisplayed()
        composeRule.onNodeWithTag(PaymentTestTags.CANCEL_DIALOG_ERROR).assertTextEquals(expected)
        composeRule.waitUntil(5_000) { harness.server.requestCount("GET", detailPath) > readsBefore }

        composeRule.onNodeWithTag(PaymentTestTags.CANCEL_DIALOG_CONFIRM).performClick()
        composeRule.waitUntil(5_000) { harness.server.requestCount("POST", cancelPath) == 2 }
        val keys = harness.server.requests("POST", cancelPath).map { it.getHeader("Idempotency-Key") }
        assertEquals("AC-187': key reuse, keys=$keys", sameKeyOnRetry, keys[0] == keys[1])
    }

    @Test
    fun ac187OrderNotPending() = assertCancelError(
        ContractFakeServer.apiFixtureResponse(409, "orders-cancel-409-order-not-pending.json"),
        NOT_PENDING,
        sameKeyOnRetry = false,
    )

    @Test
    fun ac187OrderNotFound() =
        assertCancelError(cancelError(404, "ORDER_NOT_FOUND"), NOT_FOUND, sameKeyOnRetry = false)

    @Test
    fun ac187Any404MapsToOrderNotFound() =
        assertCancelError(cancelError(404, "NOT_FOUND"), NOT_FOUND, sameKeyOnRetry = false)

    @Test
    fun ac187RateLimited() =
        assertCancelError(cancelError(429, "RATE_LIMITED"), RATE_LIMITED, sameKeyOnRetry = true)

    @Test
    fun ac187ServerError() =
        assertCancelError(cancelError(503, "SERVICE_UNAVAILABLE"), GENERIC, sameKeyOnRetry = true)

    @Test
    fun ac187Timeout408() =
        assertCancelError(
            // Retry-After keeps OkHttp from silently replaying the 408 before the app sees it.
            cancelError(408, "REQUEST_TIMEOUT").addHeader("Retry-After", "5"),
            GENERIC,
            sameKeyOnRetry = true,
        )

    @Test
    fun ac187NetworkLost() =
        assertCancelError(PaymentTestFixtures.networkDisconnectResponse(), GENERIC, sameKeyOnRetry = true)

    @Test
    fun ac187OrderExpiredIsGeneric() =
        assertCancelError(cancelError(409, "ORDER_EXPIRED"), GENERIC, sameKeyOnRetry = false)

    @Test
    fun ac187PaymentAttemptsExceededIsGeneric() =
        assertCancelError(cancelError(409, "PAYMENT_ATTEMPTS_EXCEEDED"), GENERIC, sameKeyOnRetry = false)

    @Test
    fun ac187ProductUnavailableIsGeneric() =
        assertCancelError(cancelError(409, "PRODUCT_UNAVAILABLE"), GENERIC, sameKeyOnRetry = false)

    @Test
    fun ac187EnglishGenericSentence() {
        harness.server.respondApiFixture("GET", detailPath, 200, "orders-detail-200-pending-payment.json")
        harness.server.respondDynamic("POST", cancelPath) { cancelError(503, "SERVICE_UNAVAILABLE") }
        harness.mount(AppLocale.EN)
        harness.openTab(Destination.Account)
        openOrder(orderCode)
        composeRule.onNodeWithTag(PaymentTestTags.ORDER_DETAIL_CANCEL_BUTTON).performScrollTo().performClick()
        composeRule.onNodeWithTag(PaymentTestTags.CANCEL_DIALOG_CONFIRM).performClick()
        harness.awaitTag(PaymentTestTags.CANCEL_DIALOG_ERROR)
        composeRule.onNodeWithTag(PaymentTestTags.CANCEL_DIALOG_ERROR)
            .assertTextEquals("Unable to complete the action. Please try again.")
    }
}
