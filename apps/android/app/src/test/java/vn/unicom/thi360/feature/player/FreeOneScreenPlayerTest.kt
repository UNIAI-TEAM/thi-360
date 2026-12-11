package vn.unicom.thi360.feature.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import java.math.BigDecimal
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.generated.model.AttemptDisplaySegmentView
import vn.unicom.thi360.core.network.generated.model.AttemptItemView
import vn.unicom.thi360.core.network.generated.model.AttemptPartStateView
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.OptionView
import vn.unicom.thi360.core.network.generated.model.SingleChoice
import vn.unicom.thi360.core.network.generated.model.SingleChoiceAnswer
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.attemptengine.AttemptEngine
import vn.unicom.thi360.feature.attemptengine.AttemptOperation
import vn.unicom.thi360.feature.attemptengine.EditSessionState
import vn.unicom.thi360.feature.attemptengine.EnginePosition
import vn.unicom.thi360.feature.attemptengine.FakeAttemptServer
import vn.unicom.thi360.feature.attemptengine.PartSelection
import vn.unicom.thi360.feature.question.ui.QuestionTestTags

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class FreeOneScreenPlayerTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun unitGroupingMergesAllPartsWithUniqueKeysAndPreservesSubHeadersAndInlinePanels() {
        val p1Id = UUID.randomUUID()
        val p2Id = UUID.randomUUID()
        val p3Id = UUID.randomUUID()
        val p4Id = UUID.randomUUID()
        val q1 = leafItem(1, "p1-opt-a")
        val q2 = leafItem(2, "p2-opt-a")
        val p1 = AttemptPartStateView(
            partId = p1Id,
            ord = 1,
            partName = "Phần 1: Toán",
            state = AttemptPartStateView.State.OPEN,
            displaySegments = listOf(
                AttemptDisplaySegmentView(
                    code = "S1",
                    name = "Trắc nghiệm",
                    fromPosition = 1,
                    toPosition = 1,
                    maxPoints = BigDecimal("2"),
                ),
            ),
            items = listOf(q1),
        )
        val p2 = AttemptPartStateView(
            partId = p2Id,
            ord = 2,
            partName = "Phần 2: Ngữ văn",
            state = AttemptPartStateView.State.OPEN,
            displaySegments = listOf(
                AttemptDisplaySegmentView(
                    code = "S1",
                    name = "Đọc hiểu",
                    fromPosition = 1,
                    toPosition = 1,
                ),
            ),
            items = listOf(q2),
        )
        val p3 = AttemptPartStateView(
            partId = p3Id,
            ord = 3,
            partName = "Phần 3: Tự chọn",
            state = AttemptPartStateView.State.AWAITING_CHOICE,
        )
        val p4 = AttemptPartStateView(
            partId = p4Id,
            ord = 4,
            partName = "Phần 4: Đang tạo",
            state = AttemptPartStateView.State.GENERATING,
        )

        val groups = UnitGrouping.buildMultiPartGroups(listOf(p1, p2, p3, p4)) { part, ord ->
            part.partName ?: "#$ord"
        }

        // All keys are unique despite both Part 1 and Part 2 having segment code "S1".
        val keys = groups.map { it.key }
        assertEquals(keys.size, keys.toSet().size)

        // Part 1 header + Segment, Part 2 header + Segment, Part 3 inline Choice, Part 4 inline Generation.
        assertEquals(6, groups.size)
        assertTrue(groups[0].header is UnitGroupHeader.Part)
        assertEquals(p1Id, (groups[0].header as UnitGroupHeader.Part).partId)
        assertEquals(p1Id, groups[1].units.single().partId)
        assertTrue(groups[2].header is UnitGroupHeader.Part)
        assertEquals(p2Id, (groups[2].header as UnitGroupHeader.Part).partId)
        assertEquals(p2Id, groups[3].units.single().partId)
        assertEquals(InlinePartPanelKind.Choice, groups[4].inlinePanelKind)
        assertEquals(p3Id, groups[4].partId)
        assertEquals(InlinePartPanelKind.Generation, groups[5].inlinePanelKind)
        assertEquals(p4Id, groups[5].partId)
    }

    @Test
    fun playerUiWithCurrentItemPreservesMultiPartGridGrouping() {
        val attempt = buildThreePartFreeAttempt()
        val parts = PartSelection.sortedParts(attempt)
        val p1Leaf = PartSelection.leafItems(parts[0]).first().itemId!!
        val p3Leaf = PartSelection.leafItems(parts[2]).last().itemId!!

        val ui = PlayerUi.of(
            state = PlayerTestFixtures.activeEngineState(
                attempt = attempt,
                positionOverride = EnginePosition(parts[0].partId!!, p1Leaf),
            ),
            layout = PlayerLayout.Wide,
            local = PlayerLocalUi(),
        )

        assertTrue(ui.isFreeMultiPart)
        assertFalse(ui.showPartTabs)
        assertTrue(ui.partTabs.isEmpty())
        assertEquals(6, ui.allGridCells.size)
        assertEquals(3, ui.gridGroups.size)
        assertEquals(p1Leaf, ui.currentItemId)
        assertEquals(1, ui.currentDisplayIndex)

        val moved = PlayerUi.withCurrentItem(ui, p3Leaf)
        assertEquals(p3Leaf, moved.currentItemId)
        assertEquals(6, moved.currentDisplayIndex)
        assertEquals(3, moved.gridGroups.size)
        assertTrue(moved.gridGroups.all { it.header is UnitGroupHeader.Part })
        assertTrue(moved.allGridCells.last().isCurrent)
        assertFalse(moved.allGridCells.first().isCurrent)
    }

    @Test
    fun freeThreePartShowsAllPartsOnOneScreenSavesAcrossPartsAndCountsAllMissingOnSubmit() {
        val attempt = buildThreePartFreeAttempt()
        val parts = PartSelection.sortedParts(attempt)
        val p1Id = parts[0].partId!!
        val p2Id = parts[1].partId!!
        val p3Id = parts[2].partId!!
        val p1q1 = PartSelection.leafItems(parts[0])[0].itemId!!
        val p3q6 = PartSelection.leafItems(parts[2])[1].itemId!!

        val server = FakeAttemptServer().start()
        val storeRoot = Files.createTempDirectory("thi360-free-one-screen-").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            server.setAttemptState(attempt)
            val engine = AttemptEngine(
                attemptId = attempt.attemptId,
                accountId = "acc-free-1",
                api = server.virtualTimeApi(),
                store = AccountScopedStore(storeRoot, "acc-free-1"),
                connectivity = MutableConnectivityMonitor(true),
                scope = scope,
            )

            composeRule.setContent {
                PlayerTestTheme {
                    PlayerHost(
                        attemptId = attempt.attemptId.toString(),
                        engine = engine,
                        onCloseAttempt = {},
                        onBackToMyExams = {},
                        onViewResult = {},
                        onReplaceAttempt = {},
                        onOpenPrepare = {},
                    )
                }
            }

            waitForEngineState(composeRule, engine) { it.session is EditSessionState.Editing }

            // No part tabs; SHARED timer is shown; bottom bar reports all 6 questions across 3 parts.
            composeRule.onNodeWithTag(PlayerTestTags.PART_TABS).assertDoesNotExist()
            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_TIMER).assertIsDisplayed()
            composeRule.onNodeWithTag(PlayerTestTags.NARROW_ANSWERED_TEXT).assertTextContains("0/6", substring = true)

            // Part 1 header is visible and question 1 can be answered.
            composeRule.onNodeWithTag(PlayerTestTags.partHeader(p1Id.toString())).assertIsDisplayed()
            composeRule.onNodeWithTag(QuestionTestTags.choiceOption("p1-q1-a")).performClick()
            waitForEngineState(composeRule, engine) {
                it.answers[p1q1]?.value is SingleChoiceAnswer
            }

            // Open grid: all 6 questions from all 3 parts are listed; tapping Q6 jumps to Part 3 with Part 3's partId.
            composeRule.onNodeWithTag(PlayerTestTags.NARROW_GRID_BUTTON).performClick()
            composeRule.onNodeWithTag(PlayerTestTags.gridGroupHeader("part::$p1Id")).assertIsDisplayed()
            composeRule.onNodeWithTag(PlayerTestTags.gridGroupHeader("part::$p2Id")).assertIsDisplayed()
            composeRule.onNodeWithTag(PlayerTestTags.gridGroupHeader("part::$p3Id")).assertIsDisplayed()
            composeRule.onNodeWithTag(PlayerTestTags.gridCell(p3q6.toString())).performClick()

            waitForEngineState(composeRule, engine) {
                val pos = it.position
                pos != null && pos.partId == p3Id && pos.itemId == p3q6
            }

            // Answer Q6 in Part 3 without switching any tab; engine saves both Q1 (Part 1) and Q6 (Part 3).
            composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST)
                .performScrollToNode(hasTestTag(PlayerTestTags.contentItem(p3q6.toString())))
            composeRule.onNodeWithTag(QuestionTestTags.choiceOption("p3-q6-b")).performClick()
            waitForEngineState(composeRule, engine) {
                it.answers[p3q6]?.value == SingleChoiceAnswer("p3-q6-b")
            }

            composeRule.onNodeWithTag(PlayerTestTags.NARROW_ANSWERED_TEXT).assertTextContains("2/6", substring = true)

            // Open submit dialog: counts 2 answered / 6 total (4 blank) across all 3 parts.
            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON).performClick()
            composeRule.onNodeWithTag(PlayerTestTags.SUBMIT_DIALOG).assertIsDisplayed()
            composeRule.onNodeWithTag(PlayerTestTags.SUBMIT_PART_BREAKDOWN).assertIsDisplayed()
            val summary = PlayerUi.of(
                state = engine.state.value,
                layout = PlayerLayout.Compact,
                local = PlayerLocalUi(dialog = PlayerDialog.Submit),
            ).submitSummary
            assertNotNull(summary)
            assertEquals(2, summary!!.answeredCount)
            assertEquals(4, summary.blankCount)
            assertEquals(6, summary.totalCount)
            assertEquals(3, summary.partBreakdown.size)
            assertTrue(server.callCount(AttemptOperation.SAVE_ANSWERS) >= 1)
        } finally {
            scope.cancel()
            server.shutdown()
            storeRoot.deleteRecursively()
        }
    }

    @Test
    fun freeMultiPartRendersAwaitingChoiceAndGeneratingInlineWithoutHidingOpenPartsOrSharedTimer() {
        val base = buildThreePartFreeAttempt()
        val metadata = PlayerTestFixtures.partChoiceMetadata("per-part")
        val parts = PartSelection.sortedParts(base)
        val p1 = parts[0].copy(state = AttemptPartStateView.State.OPEN)
        val p2 = parts[1].copy(
            state = AttemptPartStateView.State.AWAITING_CHOICE,
            ord = 3,
            partCode = metadata.choices.first().partCode,
            choiceDeadlineAt = base.serverNow.plusSeconds(600L),
            items = emptyList(),
        )
        val p3 = parts[2].copy(
            state = AttemptPartStateView.State.GENERATING,
            ord = 4,
            items = emptyList(),
        )
        val attempt = base.copy(parts = listOf(p1, p2, p3))

        val ui = PlayerUi.of(
            state = PlayerTestFixtures.activeEngineState(
                attempt = attempt,
                positionOverride = EnginePosition(p1.partId!!, PartSelection.leafItems(p1).first().itemId),
            ),
            layout = PlayerLayout.Compact,
            local = PlayerLocalUi(),
            partChoiceLoad = LoadState.Loaded(metadata),
        )

        // Full-screen replacements are NOT used; panels render inline while Part 1 & SHARED timer remain active.
        assertNull(ui.choicePanel)
        assertNull(ui.generationPanel)
        assertTrue(ui.inlineChoicePanels.containsKey(p2.partId!!))
        assertTrue(ui.inlineGenerationPanels.containsKey(p3.partId!!))
        assertTrue(ui.timer.visible && ui.timer.isShared)
        assertEquals(PlayerTopAction.Submit, ui.topAction)
        assertTrue(ui.topActionEnabled)

        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = attempt.attemptId.toString(),
                    engineState = PlayerTestFixtures.activeEngineState(
                        attempt = attempt,
                        positionOverride = EnginePosition(p1.partId, PartSelection.leafItems(p1).first().itemId),
                    ),
                    localUi = PlayerLocalUi(),
                    partChoiceLoad = LoadState.Loaded(metadata),
                )
            }
        }

        composeRule.onNodeWithTag(PlayerTestTags.PART_TABS).assertDoesNotExist()
        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_TIMER).assertIsDisplayed()
        composeRule.onNodeWithTag(PlayerTestTags.partHeader(p1.partId.toString())).assertIsDisplayed()

        composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(PlayerTestTags.inlineChoicePanel(p2.partId.toString())))
        composeRule.onNodeWithTag(PlayerTestTags.inlineChoicePanel(p2.partId.toString())).assertIsDisplayed()

        composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(PlayerTestTags.inlineGenerationPanel(p3.partId.toString())))
        composeRule.onNodeWithTag(PlayerTestTags.inlineGenerationPanel(p3.partId.toString())).assertIsDisplayed()
    }

    @Test
    fun free150QuestionsAcrossThreePartsRendersLazilyWithoutDuplicateKeys() {
        val base = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("in-progress-shared"))
        val parts = (1..3).map { partOrd ->
            val startNo = (partOrd - 1) * 50 + 1
            val items = (0 until 50).map { offset ->
                val displayNo = startNo + offset
                leafItem(displayNo, "p$partOrd-q$displayNo-a")
            }
            AttemptPartStateView(
                partId = UUID.randomUUID(),
                ord = partOrd,
                partName = "Phần $partOrd",
                state = AttemptPartStateView.State.OPEN,
                questionCount = 50,
                items = items,
            )
        }
        val attempt = base.copy(
            navigationMode = AttemptStateResponse.NavigationMode.FREE,
            timing = AttemptStateResponse.Timing.SHARED,
            parts = parts,
        )

        val engineState = PlayerTestFixtures.activeEngineState(attempt)
        val ui = PlayerUi.of(
            state = engineState,
            layout = PlayerLayout.Compact,
            local = PlayerLocalUi(),
        )
        assertEquals(150, ui.allGridCells.size)
        assertEquals(3, ui.unitGroups.size)

        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = attempt.attemptId.toString(),
                    engineState = engineState,
                    localUi = PlayerLocalUi(),
                )
            }
        }

        composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).assertIsDisplayed()
        composeRule.onNodeWithTag(PlayerTestTags.partHeader(parts[0].partId!!.toString())).assertIsDisplayed()
        composeRule.onNodeWithTag(PlayerTestTags.NARROW_ANSWERED_TEXT).assertTextContains("0/150", substring = true)

        // LazyColumn must not eagerly materialize question 150 at initial mount.
        val lastItemId = parts[2].items!!.last().itemId!!
        composeRule.onNodeWithTag(PlayerTestTags.contentItem(lastItemId.toString())).assertDoesNotExist()
    }

    @Test
    fun sequentialMultiPartRemainsUnchangedWithPartTabsAndActivePartScope() {
        val base = buildThreePartFreeAttempt()
        val parts = PartSelection.sortedParts(base)
        val attempt = base.copy(
            navigationMode = AttemptStateResponse.NavigationMode.SEQUENTIAL,
            timing = AttemptStateResponse.Timing.PER_PART,
            parts = listOf(
                parts[0].copy(state = AttemptPartStateView.State.OPEN),
                parts[1].copy(state = AttemptPartStateView.State.PENDING),
                parts[2].copy(state = AttemptPartStateView.State.PENDING),
            ),
        )
        val ui = PlayerUi.of(
            state = PlayerTestFixtures.activeEngineState(attempt),
            layout = PlayerLayout.Compact,
            local = PlayerLocalUi(),
        )

        assertFalse(ui.isFreeMultiPart)
        assertTrue(ui.showPartTabs)
        assertEquals(3, ui.partTabs.size)
        assertEquals(2, ui.allGridCells.size)
        assertEquals(PlayerTopAction.FinishPart(parts[0].partId!!), ui.topAction)
    }

    private fun buildThreePartFreeAttempt(): AttemptStateResponse {
        val base = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("in-progress-shared"))
        val p1 = AttemptPartStateView(
            partId = UUID.fromString("00000000-0000-7000-8000-00000000f101"),
            ord = 1,
            partName = "Phần 1: Tư duy định lượng",
            state = AttemptPartStateView.State.OPEN,
            questionCount = 2,
            items = listOf(leafItem(1, "p1-q1-a"), leafItem(2, "p1-q2-a")),
        )
        val p2 = AttemptPartStateView(
            partId = UUID.fromString("00000000-0000-7000-8000-00000000f102"),
            ord = 2,
            partName = "Phần 2: Tư duy định tính",
            state = AttemptPartStateView.State.OPEN,
            questionCount = 2,
            items = listOf(leafItem(3, "p2-q3-a"), leafItem(4, "p2-q4-a")),
        )
        val p3 = AttemptPartStateView(
            partId = UUID.fromString("00000000-0000-7000-8000-00000000f103"),
            ord = 3,
            partName = "Phần 3: Khoa học",
            state = AttemptPartStateView.State.OPEN,
            questionCount = 2,
            items = listOf(
                leafItem(5, "p3-q5-a"),
                AttemptItemView(
                    itemId = UUID.randomUUID(),
                    displayNo = 6,
                    content = "<p>Câu hỏi 6</p>",
                    questionType = AttemptItemView.QuestionType.SINGLE_CHOICE,
                    questionBody = SingleChoice(
                        options = listOf(
                            OptionView(id = "p3-q6-a", content = "A"),
                            OptionView(id = "p3-q6-b", content = "B"),
                        ),
                    ),
                ),
            ),
        )
        return base.copy(
            navigationMode = AttemptStateResponse.NavigationMode.FREE,
            timing = AttemptStateResponse.Timing.SHARED,
            parts = listOf(p1, p2, p3),
        )
    }

    private fun leafItem(displayNo: Int, optionId: String): AttemptItemView = AttemptItemView(
        itemId = UUID.randomUUID(),
        displayNo = displayNo,
        content = "<p>Câu hỏi $displayNo</p>",
        questionType = AttemptItemView.QuestionType.SINGLE_CHOICE,
        questionBody = SingleChoice(
            options = listOf(
                OptionView(id = optionId, content = "Phương án A"),
                OptionView(id = "$optionId-b", content = "Phương án B"),
            ),
        ),
    )
}
