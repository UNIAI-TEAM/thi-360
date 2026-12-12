package vn.unicom.thi360.feature.result

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.math.BigDecimal
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class AppealSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var server: ContractFakeServer
    private lateinit var connectivity: MutableConnectivityMonitor

    @Before
    fun setUp() {
        server = ContractFakeServer().start()
        ResultTestFixtures.installCatalogRoutes(server)
        connectivity = MutableConnectivityMonitor(initialOnline = true)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun blocksShortReasonShowsRemindersAndReusesSameIdempotencyKeyOnRetry() {
        val attemptId = ResultTestFixtures.ATTEMPT_UUID_1
        val resultFixture = ResultTestFixtures.readIndexedRaw("getResult", 200, "appeal")
        val reviewFixture = ResultTestFixtures.readIndexedRaw("getReview", 200, "essay-rubric-unit")
        val appeal200 = ResultTestFixtures.readIndexedRaw("submitAttemptAppeal", 200)
        val appeal409 = ResultTestFixtures.readIndexedRaw("submitAttemptAppeal", 409, "regrade-already-open")

        server.respondJson("GET", "/api/v1/me/attempts/$attemptId/result", 200, resultFixture)
        server.respondJson("GET", "/api/v1/me/attempts/$attemptId/review", 200, reviewFixture)
        server.respondSequence(
            "POST",
            "/api/v1/me/attempts/$attemptId/appeals",
            { ContractFakeServer.jsonResponse(409, appeal409) },
            { ContractFakeServer.jsonResponse(200, appeal200) },
        )

        var keySeq = 0
        val stack = ResultTestFixtures.createSignedInStack(server = server)
        val repository = ResultRepository.fromSessionStack(stack)
        var capturedVm: ResultViewModel? = null

        composeRule.setContent {
            val scope = rememberCoroutineScope()
            val vm = remember {
                ResultViewModel(
                    attemptId = attemptId,
                    repository = repository,
                    connectivityMonitor = connectivity,
                    scope = scope,
                    idempotencyKeyGenerator = {
                        keySeq += 1
                        "appeal-key-$keySeq"
                    },
                ).also { capturedVm = it }
            }
            val uiState by vm.state.collectAsStateWithLifecycle()
            LaunchedEffect(vm) {
                vm.onInitialAppear()
            }
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                AppealSheetContent(
                    sheetState = uiState.appealSheet,
                    onDismiss = vm::dismissAppealSheet,
                    onRetryLoadItems = vm::retryLoadAppealItems,
                    onToggleItem = vm::toggleAppealItem,
                    onUpdateReason = vm::updateAppealReason,
                    onSubmit = vm::submitAppeal,
                )
            }
        }

        val vm = checkNotNull(capturedVm)
        composeRule.runOnIdle { vm.openAppealSheet() }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(ResultTestTags.appealItemRow(1)))
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("Điểm sau phúc khảo có thể tăng hoặc giảm").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Bài được chấm ẩn danh, đừng ghi họ tên hay email vào lý do").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Câu 1 · 0,125/0,125 điểm").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SUBMIT_BUTTON).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_VALIDATION_ERROR)
            .assertTextContains("Chọn ít nhất một câu tự luận", substring = true)
        assertEquals(0, server.requestCount("POST", "/api/v1/me/attempts/$attemptId/appeals"))

        composeRule.onNodeWithTag(ResultTestTags.appealItemRow(1)).performScrollTo().performClick()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_REASON_INPUT).performScrollTo().performTextInput("Lý do quá ngắn")
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SUBMIT_BUTTON).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_VALIDATION_ERROR)
            .assertTextContains("ít nhất 20 ký tự", substring = true)
        assertEquals(0, server.requestCount("POST", "/api/v1/me/attempts/$attemptId/appeals"))

        composeRule.runOnIdle {
            vm.updateAppealReason("Đề nghị xem xét lại tiêu chí trình bày của câu 1 vì đủ ý chính.")
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SUBMIT_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(ResultTestTags.APPEAL_SUBMIT_ERROR))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SUBMIT_ERROR)
            .assertTextContains("Lượt thi này đang có yêu cầu chấm lại chưa hoàn tất.", substring = true)

        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SUBMIT_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(5_000L) {
            server.requestCount("POST", "/api/v1/me/attempts/$attemptId/appeals") >= 2
        }

        val posts = server.requests("POST", "/api/v1/me/attempts/$attemptId/appeals")
        assertEquals(2, posts.size)
        assertEquals("appeal-key-1", posts[0].getHeader("Idempotency-Key"))
        assertEquals("appeal-key-1", posts[1].getHeader("Idempotency-Key"))

        composeRule.runOnIdle { vm.openAppealSheet() }
        composeRule.waitForIdle()
        assertNotEquals("appeal-key-1", vm.state.value.appealSheet.idempotencyKey)
        assertEquals("appeal-key-2", vm.state.value.appealSheet.idempotencyKey)
    }

    @Test
    fun displaysFriendlyLocalizedErrorsForAllAppealErrorCodes() {
        val sampleItem = AppealSelectableEssayItem(
            itemId = UUID.randomUUID(),
            displayNo = 1,
            earnedPoints = BigDecimal("6"),
            maxPoints = BigDecimal("10"),
        )
        var submitError by mutableStateOf<AppealSubmitError?>(AppealSubmitError.WindowClosed)
        var locale by mutableStateOf(AppLocale.VI)

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale)) {
                AppealSheetContent(
                    sheetState = AppealSheetState(
                        visible = true,
                        idempotencyKey = "k-1",
                        itemsState = LoadState.Loaded(listOf(sampleItem)),
                        selectedItemIds = setOf(sampleItem.itemId),
                        reason = "Lý do phúc khảo đầy đủ trên hai mươi ký tự.",
                        submitError = submitError,
                    ),
                    onDismiss = {},
                    onRetryLoadItems = {},
                    onToggleItem = {},
                    onUpdateReason = {},
                    onSubmit = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SUBMIT_ERROR)
            .performScrollTo()
            .assertTextContains("Đã hết thời hạn 7 ngày gửi phúc khảo.", substring = true)

        submitError = AppealSubmitError.LimitReached
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SUBMIT_ERROR)
            .assertTextContains("Bạn đã dùng hết 3 lần phúc khảo", substring = true)

        submitError = AppealSubmitError.AlreadyOpen
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SUBMIT_ERROR)
            .assertTextContains("đang có yêu cầu chấm lại chưa hoàn tất", substring = true)

        submitError = AppealSubmitError.ItemInvalid
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SUBMIT_ERROR)
            .assertTextContains("không hợp lệ để phúc khảo", substring = true)

        locale = AppLocale.EN
        submitError = AppealSubmitError.WindowClosed
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SUBMIT_ERROR)
            .assertTextContains("The 7-day appeal window has closed.", substring = true)
        composeRule.onNodeWithText("Your score may increase or decrease after regrading").assertExists()
        composeRule.onNodeWithText("Grading is anonymous; do not include your name or email in the reason").assertExists()
    }

    @Test
    fun modalBottomSheetBlocksDismissWhileSubmittingAndKeepsSubmitErrorVisible() {
        val sampleItem = AppealSelectableEssayItem(
            itemId = UUID.randomUUID(),
            displayNo = 1,
            earnedPoints = BigDecimal("6"),
            maxPoints = BigDecimal("10"),
        )
        var dismissCount = 0
        var sheetState by mutableStateOf(
            AppealSheetState(
                visible = true,
                idempotencyKey = "k-submit",
                itemsState = LoadState.Loaded(listOf(sampleItem)),
                selectedItemIds = setOf(sampleItem.itemId),
                reason = "Lý do phúc khảo đầy đủ trên hai mươi ký tự.",
                isSubmitting = true,
            ),
        )

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                if (sheetState.visible) {
                    AppealBottomSheet(
                        sheetState = sheetState,
                        onDismiss = {
                            dismissCount++
                            sheetState = sheetState.copy(visible = false)
                        },
                        onRetryLoadItems = {},
                        onToggleItem = {},
                        onUpdateReason = {},
                        onSubmit = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SHEET).assertIsDisplayed()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SHEET_CLOSE).assertIsNotEnabled()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SUBMIT_BUTTON).assertIsNotEnabled()

        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SHEET).performTouchInput { swipeDown() }
        composeRule.waitForIdle()
        assertEquals(0, dismissCount)
        assertTrue(sheetState.visible)
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SHEET).assertIsDisplayed()

        sheetState = sheetState.copy(
            isSubmitting = false,
            submitError = AppealSubmitError.Generic,
        )
        composeRule.waitForIdle()

        assertEquals(0, dismissCount)
        assertTrue(sheetState.visible)
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SHEET).assertIsDisplayed()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SUBMIT_ERROR)
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithTag(ResultTestTags.APPEAL_SHEET_CLOSE).performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        assertFalse(sheetState.visible)
    }
}
