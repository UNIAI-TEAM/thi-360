package vn.unicom.thi360.feature.myexams

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.generated.model.MyExamCard
import vn.unicom.thi360.core.network.generated.model.MyExamCard.Actions
import vn.unicom.thi360.core.network.generated.model.MyExamCard.SaleState
import vn.unicom.thi360.core.network.generated.model.MyExamCard.State
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.testing.AppRootTestHarness
import vn.unicom.thi360.testing.purchaseInvitations

private const val EXHAUSTED = "Đã hết lượt của bài thi này."
private const val EXHAUSTED_WITH_HISTORY =
    "Đã hết lượt của bài thi này. Kết quả và lịch sử vẫn xem được."

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h4000dp")
class NoPurchaseCardsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var harness: AppRootTestHarness

    @Before
    fun setUp() {
        harness = AppRootTestHarness(composeRule)
    }

    @After
    fun tearDown() {
        harness.close()
    }

    private fun mount(vararg cards: MyExamCard) {
        harness.server.respondJson(
            "GET",
            "/api/v1/me/exams",
            200,
            MyExamsTestFixtures.encodeResponse(cards.toList()),
        )
        harness.mount()
        harness.openTab(Destination.MyExams)
        harness.awaitTag(MyExamsTestTags.SECTION_HEADER)
        cards.forEach { composeRule.onNodeWithTag(MyExamsTestTags.examCard(it.code)).assertIsDisplayed() }
    }

    private fun clickableCount(parentTag: String): Int =
        composeRule.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(parentTag)))
            .fetchSemanticsNodes().size

    @Test
    fun ac220InProgressPurchaseShowsContinueThenResultAndHistoryOnly() {
        mount(
            MyExamsTestFixtures.makeCard(
                code = "INP",
                state = State.IN_PROGRESS,
                activeAttemptId = UUID.randomUUID(),
                resultAttemptId = UUID.randomUUID(),
                actions = listOf(Actions.CONTINUE, Actions.VIEW_RESULT, Actions.HISTORY, Actions.BUY_MORE),
            ),
        )

        val continueBounds = composeRule.onNodeWithTag(MyExamsTestTags.examCardContinue("INP"))
            .assertTextEquals("Tiếp tục").getUnclippedBoundsInRoot()
        val resultBounds = composeRule.onNodeWithTag(MyExamsTestTags.examCardViewResult("INP"))
            .assertTextEquals("Xem kết quả").getUnclippedBoundsInRoot()
        val historyBounds = composeRule.onNodeWithTag(MyExamsTestTags.examCardHistory("INP"))
            .assertTextEquals("Lịch sử").getUnclippedBoundsInRoot()
        assertTrue(continueBounds.bottom <= resultBounds.top)
        assertTrue(kotlin.math.abs((resultBounds.top - historyBounds.top).value) < 4f)
        composeRule.onNodeWithTag(MyExamsTestTags.examCardStart("INP")).assertDoesNotExist()
        assertEquals(
            "AC-220': only Continue, View result and History may be tappable",
            3,
            clickableCount(MyExamsTestTags.examCard("INP")),
        )
    }

    @Test
    fun ac790NoCardInvitesToBuyWhateverSourceAndSaleState() {
        val cards = buildList {
            for (source in listOf("PURCHASE", ENTITLEMENT_SOURCE_CLASS)) {
                for (sale in SaleState.entries) {
                    add(
                        MyExamsTestFixtures.makeCard(
                            code = "REBUY-$source-${sale.name}",
                            saleState = sale,
                            entitlementSource = source,
                            actions = listOf(Actions.START, Actions.REBUY),
                        ),
                    )
                    add(
                        MyExamsTestFixtures.makeCard(
                            code = "MORE-$source-${sale.name}",
                            state = State.EXHAUSTED,
                            saleState = sale,
                            entitlementSource = source,
                            attemptsLeft = 0,
                            actions = listOf(Actions.HISTORY, Actions.BUY_MORE),
                        ),
                    )
                }
            }
        }
        harness.server.respondJson("GET", "/api/v1/me/exams", 200, MyExamsTestFixtures.encodeResponse(cards))
        harness.mount()
        harness.openTab(Destination.MyExams)
        harness.awaitTag(MyExamsTestTags.SECTION_HEADER)

        val violations = cards.mapNotNull { card ->
            harness.scrollTo(MyExamsTestTags.LIST, MyExamsTestTags.examCard(card.code))
            val texts = harness.textsUnder(MyExamsTestTags.examCard(card.code))
            assertTrue("card ${card.code} must be composed", texts.contains(card.name))
            texts.purchaseInvitations().takeIf { it.isNotEmpty() }?.let { "${card.code}: $it" }
        }
        assertEquals("AC-790: cards must not invite to buy", emptyList<String>(), violations)
    }

    @Test
    fun ac791ExhaustedPurchaseShowsNeutralNoteForEverySaleState() {
        val sales = SaleState.entries
        val cards = sales.flatMap { sale ->
            listOf(
                MyExamsTestFixtures.makeCard(
                    code = "HIST-${sale.name}",
                    state = State.EXHAUSTED,
                    saleState = sale,
                    attemptsLeft = 0,
                    resultAttemptId = UUID.randomUUID(),
                    actions = listOf(Actions.VIEW_RESULT, Actions.HISTORY),
                ),
                MyExamsTestFixtures.makeCard(
                    code = "BARE-${sale.name}",
                    state = State.EXHAUSTED,
                    saleState = sale,
                    attemptsLeft = 0,
                    actions = emptyList(),
                ),
            )
        }
        mount(*cards.toTypedArray())

        for (sale in sales) {
            val withHistory = harness.textsUnder(MyExamsTestTags.examCard("HIST-${sale.name}"))
            assertTrue(
                "AC-791: ${sale.name} with history must show the neutral note, got $withHistory",
                EXHAUSTED_WITH_HISTORY in withHistory,
            )
            val bare = harness.textsUnder(MyExamsTestTags.examCard("BARE-${sale.name}"))
            assertTrue("AC-791: ${sale.name} without history must show the neutral note, got $bare", EXHAUSTED in bare)
        }
    }

    @Test
    fun ac791NoteSitsAboveTheSecondaryRow() {
        mount(
            MyExamsTestFixtures.makeCard(
                code = "ORDER",
                state = State.EXHAUSTED,
                attemptsLeft = 0,
                resultAttemptId = UUID.randomUUID(),
                actions = listOf(Actions.VIEW_RESULT, Actions.HISTORY),
            ),
        )
        val texts = harness.textsUnder(MyExamsTestTags.examCard("ORDER"))
        val note = texts.indexOf(EXHAUSTED_WITH_HISTORY)
        assertTrue("R-57': the note must be shown, got $texts", note >= 0)
        assertTrue("R-57': the note must come before View result", note < texts.indexOf("Xem kết quả"))
    }

    @Test
    fun ac228UnavailableWithAttemptsShowsStartAndNoNote() {
        mount(
            MyExamsTestFixtures.makeCard(
                code = "UNAV",
                saleState = SaleState.UNAVAILABLE,
                state = State.CAN_START,
                actions = listOf(Actions.START),
            ),
            MyExamsTestFixtures.makeCard(
                code = "UNAV-INP",
                saleState = SaleState.UNAVAILABLE,
                state = State.IN_PROGRESS,
                activeAttemptId = UUID.randomUUID(),
                actions = listOf(Actions.CONTINUE),
            ),
        )

        composeRule.onNodeWithTag(MyExamsTestTags.examCardStart("UNAV")).assertIsDisplayed()
        composeRule.onNodeWithTag(MyExamsTestTags.examCardContinue("UNAV-INP")).assertIsDisplayed()
        for (code in listOf("UNAV", "UNAV-INP")) {
            val sentences = harness.textsUnder(MyExamsTestTags.examCard(code)).filter { it.endsWith(".") }
            assertEquals("AC-228': $code must have no note", emptyList<String>(), sentences)
        }
    }

    @Test
    fun ac789BundleHeadShowsNameCountAndCodeWithoutButton() {
        val bundle = MyExamsTestFixtures.makeBundle("b1", "BO-789", "Bộ đề tổng hợp")
        mount(MyExamsTestFixtures.makeCard(code = "CHILD", bundles = listOf(bundle)))

        val tag = MyExamsTestTags.bundleGroup(bundle.bundleId)
        val texts = harness.textsUnder(tag)
        assertTrue("AC-789: name, got $texts", "Bộ đề tổng hợp" in texts)
        assertTrue("AC-789: code, got $texts", texts.any { it.contains("BO-789") })
        composeRule.onNodeWithTag(MyExamsTestTags.bundleCount(bundle.bundleId), useUnmergedTree = true)
            .assertIsDisplayed()
        val cardButtons = clickableCount(MyExamsTestTags.examCard("CHILD"))
        val headButtons = composeRule.onAllNodes(
            hasClickAction() and hasAnyAncestor(hasTestTag(tag)) and
                !hasAnyAncestor(hasTestTag(MyExamsTestTags.examCard("CHILD"))),
        ).fetchSemanticsNodes().size
        assertEquals("the child card keeps its Start button", 1, cardButtons)
        assertEquals("AC-789: the bundle head must have no button", 0, headButtons)
    }
}
