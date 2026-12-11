package vn.unicom.thi360.feature.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import java.math.BigDecimal
import java.nio.file.Files
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
import vn.unicom.thi360.feature.attemptengine.CountdownTarget
import vn.unicom.thi360.feature.attemptengine.EditSessionState
import vn.unicom.thi360.feature.attemptengine.EnginePosition
import vn.unicom.thi360.feature.attemptengine.FakeAttemptServer
import vn.unicom.thi360.feature.attemptengine.PartSelection
import vn.unicom.thi360.feature.attemptengine.newEngineHarness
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

    @Test
    fun sequentialNextPartStartsAtTopAfterDeepScrollInPreviousPart() {
        val base = PlayerTestFixtures.attemptState("in-progress-shared")
        fun longPart(ord: Int, state: AttemptPartStateView.State) = AttemptPartStateView(
            partId = UUID.randomUUID(),
            ord = ord,
            partName = "Phần $ord",
            state = state,
            questionCount = 15,
            items = (1..15).map { no -> leafItem((ord - 1) * 15 + no, "seq-p$ord-q$no") },
        )
        val p1 = longPart(1, AttemptPartStateView.State.OPEN)
        val p2 = longPart(2, AttemptPartStateView.State.PENDING)
        val part1Attempt = PlayerTestFixtures.withFutureDeadlines(
            base.copy(
                navigationMode = AttemptStateResponse.NavigationMode.SEQUENTIAL,
                timing = AttemptStateResponse.Timing.PER_PART,
                parts = listOf(p1, p2),
            ),
        )
        val p1FirstLeaf = p1.items!!.first().itemId!!
        val p2FirstLeaf = p2.items!!.first().itemId!!

        var engineState by mutableStateOf(PlayerTestFixtures.activeEngineState(part1Attempt))
        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = part1Attempt.attemptId.toString(),
                    engineState = engineState,
                    localUi = PlayerLocalUi(),
                    onVisibleItemChanged = { partId, itemId ->
                        engineState = engineState.copy(position = EnginePosition(partId, itemId))
                    },
                )
            }
        }

        repeat(4) {
            composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).performTouchInput {
                swipeUp(startY = bottom * 0.85f, endY = top + 40f, durationMillis = 150L)
            }
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithTag(PlayerTestTags.contentItem(p1FirstLeaf.toString())).assertDoesNotExist()

        // Part 1 closes; the reloaded snapshot opens Part 2 at its first question on the same composition.
        val part2Attempt = PlayerTestFixtures.withFutureDeadlines(
            part1Attempt.copy(
                parts = listOf(
                    p1.copy(state = AttemptPartStateView.State.CLOSED),
                    p2.copy(state = AttemptPartStateView.State.OPEN),
                ),
            ),
        )
        val part2Position = EnginePosition(p2.partId!!, p2FirstLeaf)
        engineState = PlayerTestFixtures.activeEngineState(part2Attempt, positionOverride = part2Position)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(PlayerTestTags.contentItem(p2FirstLeaf.toString())).assertIsDisplayed()
        assertEquals(part2Position, engineState.position)
    }

    @Test
    fun inlinePanelPositionIsTrackedOnlyWhenVisibleRestoredOnReopenAndPreservedAcrossTransitions() {
        val base = buildThreePartFreeAttempt()
        val metadata = PlayerTestFixtures.partChoiceMetadata("per-part")
        val baseParts = PartSelection.sortedParts(base)
        val p1 = baseParts[0].copy(state = AttemptPartStateView.State.OPEN)
        val p2 = baseParts[1].copy(
            state = AttemptPartStateView.State.AWAITING_CHOICE,
            ord = 2,
            partCode = metadata.choices.first().partCode,
            choiceDeadlineAt = base.serverNow.plusSeconds(600L),
            items = emptyList(),
        )
        val p3 = baseParts[2].copy(state = AttemptPartStateView.State.OPEN, ord = 3)
        val p4Id = UUID.fromString("00000000-0000-7000-8000-00000000f104")
        val p4 = AttemptPartStateView(
            partId = p4Id,
            ord = 4,
            partName = "Phần 4: Đang sinh",
            state = AttemptPartStateView.State.GENERATING,
            items = emptyList(),
        )
        val attempt = base.copy(parts = listOf(p1, p2, p3, p4))
        val p1Id = p1.partId!!
        val p2Id = p2.partId!!
        val p3Id = p3.partId!!

        val groups = PlayerUi.buildUnitGroups(attempt, activePart = p1, metadata = metadata)
        val rows = buildPlayerContentRows(groups)
        val p2HeaderIdx = rows.indexOfFirst { it is PlayerContentRow.Header && (it.header as? UnitGroupHeader.Part)?.partId == p2Id }
        val p2PanelIdx = rows.indexOfFirst { it is PlayerContentRow.InlineChoice && it.partId == p2Id }
        val p4HeaderIdx = rows.indexOfFirst { it is PlayerContentRow.Header && (it.header as? UnitGroupHeader.Part)?.partId == p4Id }
        val p4PanelIdx = rows.indexOfFirst { it is PlayerContentRow.InlineGeneration && it.partId == p4Id }
        assertTrue(p2HeaderIdx >= 0 && p2PanelIdx == p2HeaderIdx + 1)
        assertTrue(p4HeaderIdx >= 0 && p4PanelIdx == p4HeaderIdx + 1)

        // Viewport showing only Part 2 header + inline choice panel must record (p2Id, null), NOT off-screen Part 3!
        val middlePos = resolveVisibleContentPosition(
            visibleItems = listOf(
                VisibleRowInfo(index = p2HeaderIdx, offset = 0, size = 80),
                VisibleRowInfo(index = p2PanelIdx, offset = 96, size = 420),
            ),
            rows = rows,
            viewportStartOffset = 0,
            fallbackPartId = p1Id,
        )
        assertEquals(EnginePosition(p2Id, null), middlePos)

        // Viewport showing end-of-list Part 4 generation panel must record (p4Id, null), NOT stale Part 3 item!
        val endPos = resolveVisibleContentPosition(
            visibleItems = listOf(
                VisibleRowInfo(index = p4HeaderIdx, offset = 0, size = 80),
                VisibleRowInfo(index = p4PanelIdx, offset = 96, size = 300),
            ),
            rows = rows,
            viewportStartOffset = 0,
            fallbackPartId = p3Id,
        )
        assertEquals(EnginePosition(p4Id, null), endPos)

        // Restore resolves middle panel and end panel to their part header + panel, while valid itemId wins when present.
        assertEquals(p2HeaderIdx, resolveRestoreRowIndex(rows, EnginePosition(p2Id, null)))
        assertEquals(p4HeaderIdx, resolveRestoreRowIndex(rows, EnginePosition(p4Id, null)))
        val p3LastLeaf = PartSelection.leafItems(p3).last().itemId!!
        val p3LastUnitIdx = rows.indexOfFirst { it is PlayerContentRow.Unit && p3LastLeaf in it.unit.leafIds }
        assertEquals(p3LastUnitIdx, resolveRestoreRowIndex(rows, EnginePosition(p3Id, p3LastLeaf)))

        // Transition Part 2: AWAITING_CHOICE -> GENERATING keeps stable row keys & (p2Id, null) position.
        val p2Generating = p2.copy(state = AttemptPartStateView.State.GENERATING)
        val genAttempt = attempt.copy(parts = listOf(p1, p2Generating, p3, p4))
        val genRows = buildPlayerContentRows(PlayerUi.buildUnitGroups(genAttempt, activePart = p2Generating, metadata = metadata))
        assertEquals(rows[p2HeaderIdx].rowKey, genRows[p2HeaderIdx].rowKey)
        assertEquals(rows[p2PanelIdx].rowKey, genRows[p2PanelIdx].rowKey)
        assertEquals(EnginePosition(p2Id, null), PartSelection.resolveNextPosition(genAttempt, EnginePosition(p2Id, null)))
        assertEquals(p2HeaderIdx, resolveRestoreRowIndex(genRows, EnginePosition(p2Id, null)))

        // Transition Part 2: GENERATING -> OPEN upgrades position to Part 2's first leaf and restores to Part 2 header/unit.
        val p2OpenFirstLeaf = leafItem(3, "p2-open-q1")
        val p2Open = p2Generating.copy(
            state = AttemptPartStateView.State.OPEN,
            displaySegments = listOf(
                AttemptDisplaySegmentView(code = "SEG2", name = "Mục 2", fromPosition = 1, toPosition = 1),
            ),
            items = listOf(p2OpenFirstLeaf),
        )
        val openAttempt = attempt.copy(parts = listOf(p1, p2Open, p3, p4))
        val openRows = buildPlayerContentRows(PlayerUi.buildUnitGroups(openAttempt, activePart = p2Open, metadata = metadata))
        assertEquals(
            rows[p2HeaderIdx].rowKey,
            openRows.first { it is PlayerContentRow.Header && (it.header as? UnitGroupHeader.Part)?.partId == p2Id }.rowKey,
        )
        val nextPosAfterOpen = PartSelection.resolveNextPosition(openAttempt, EnginePosition(p2Id, null))
        assertEquals(EnginePosition(p2Id, p2OpenFirstLeaf.itemId), nextPosAfterOpen)
        val restoredOpenIdx = resolveRestoreRowIndex(openRows, nextPosAfterOpen)
        assertEquals(p2HeaderIdx, restoredOpenIdx)

        // Compose reopen test: mounting PlayerScreen with saved position at end-of-list panel scrolls directly to it.
        val longPart1Items = (1..12).map { no -> leafItem(no, "long-p1-q$no") }
        val reopenAttempt = attempt.copy(
            parts = listOf(
                p1.copy(items = longPart1Items, questionCount = longPart1Items.size),
                p2,
                p4,
            ),
        )
        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = reopenAttempt.attemptId.toString(),
                    engineState = PlayerTestFixtures.activeEngineState(
                        attempt = reopenAttempt,
                        positionOverride = EnginePosition(p4Id, null),
                    ),
                    localUi = PlayerLocalUi(),
                    partChoiceLoad = LoadState.Loaded(metadata),
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PlayerTestTags.inlineGenerationPanel(p4Id.toString())).assertIsDisplayed()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun multipleAwaitingChoicePanelsWithoutAttemptDeadlineBothTickAndExpire() = runTest {
        val baseNow = OffsetDateTime.parse("2026-11-20T10:00:00Z")
        val metadata = PlayerTestFixtures.partChoiceMetadata("per-part")
        val choice = metadata.choices.first()
        val firstOption = choice.options!!.first()
        val optionCode = requireNotNull(firstOption.code)
        val requiredSubjects = (firstOption.chooseSubjects ?: 0).coerceAtLeast(0)
        val validSubjects = firstOption.subjects.orEmpty().mapNotNull { it.code }.take(requiredSubjects)

        val p1Id = UUID.fromString("00000000-0000-7000-8000-00000000c101")
        val p2Id = UUID.fromString("00000000-0000-7000-8000-00000000c102")
        val server = FakeAttemptServer()
        server.serverNow = baseNow
        server.onRequest(AttemptOperation.HEARTBEAT) {
            server.serverNow = baseNow.plusNanos(testScheduler.currentTime * 1_000_000L)
        }
        server.onRequest(AttemptOperation.GET_STATE) {
            server.serverNow = baseNow.plusNanos(testScheduler.currentTime * 1_000_000L)
            server.setAttemptState(
                server.currentAttemptState().copy(serverNow = server.serverNow),
            )
        }
        server.loadStateFixture("in-progress-shared") { state ->
            state.copy(
                navigationMode = AttemptStateResponse.NavigationMode.FREE,
                timing = AttemptStateResponse.Timing.SHARED,
                serverNow = baseNow,
                deadlineAt = null,
                parts = listOf(
                    AttemptPartStateView(
                        partId = p1Id,
                        ord = 1,
                        partCode = choice.partCode,
                        partName = "Phần 1: Tự chọn A",
                        state = AttemptPartStateView.State.AWAITING_CHOICE,
                        choiceDeadlineAt = baseNow.plusSeconds(120L),
                        items = emptyList(),
                    ),
                    AttemptPartStateView(
                        partId = p2Id,
                        ord = 2,
                        partCode = choice.partCode,
                        partName = "Phần 2: Tự chọn B",
                        state = AttemptPartStateView.State.AWAITING_CHOICE,
                        choiceDeadlineAt = baseNow.plusSeconds(180L),
                        items = emptyList(),
                    ),
                ),
            )
        }

        val storeRoot = Files.createTempDirectory("thi360-multi-choice-clock-").toFile()
        try {
            val (engine, _) = newEngineHarness(server = server, storeRoot = storeRoot)
            runCurrent()
            assertEquals(CountdownTarget.Choice(p1Id), engine.state.value.clock.target)

            val drafts = PlayerLocalUi(
                choiceDrafts = mapOf(
                    p1Id.toString() to PartChoiceDraft(optionCode = optionCode, subjectCodes = validSubjects),
                    p2Id.toString() to PartChoiceDraft(optionCode = optionCode, subjectCodes = validSubjects),
                ),
            )

            fun panels(): Pair<ChoicePanelUi, ChoicePanelUi> {
                val ui = PlayerUi.of(
                    state = engine.state.value,
                    layout = PlayerLayout.Compact,
                    local = drafts,
                    partChoiceLoad = LoadState.Loaded(metadata),
                )
                return ui.inlineChoicePanels.getValue(p1Id) to ui.inlineChoicePanels.getValue(p2Id)
            }

            val (init1, init2) = panels()
            assertTrue(abs(init1.remainingMs - 120_000L) <= 1_000L)
            assertTrue(abs(init2.remainingMs - 180_000L) <= 1_000L)
            assertTrue(init1.canConfirm)
            assertTrue(init2.canConfirm)

            // Advance 60s: BOTH panels must tick down by 60s.
            advanceTimeBy(60_000L)
            runCurrent()
            val (t60_1, t60_2) = panels()
            assertTrue("Panel 1 must tick to ~60s (was ${t60_1.remainingMs})", abs(t60_1.remainingMs - 60_000L) <= 1_500L)
            assertTrue("Panel 2 must tick to ~120s (was ${t60_2.remainingMs})", abs(t60_2.remainingMs - 120_000L) <= 1_500L)
            assertFalse(t60_1.isExpired)
            assertFalse(t60_2.isExpired)
            assertTrue(t60_1.canConfirm)
            assertTrue(t60_2.canConfirm)

            // Advance another 65s (125s total): Panel 1 expires and locks confirm; Panel 2 keeps ticking at ~55s.
            advanceTimeBy(65_000L)
            runCurrent()
            val (t125_1, t125_2) = panels()
            assertEquals(0L, t125_1.remainingMs)
            assertTrue(t125_1.isExpired)
            assertFalse(t125_1.canConfirm)
            assertTrue("Panel 2 must keep ticking after Panel 1 expires (was ${t125_2.remainingMs})", abs(t125_2.remainingMs - 55_000L) <= 1_500L)
            assertFalse(t125_2.isExpired)
            assertTrue(t125_2.canConfirm)

            // Advance another 60s (185s total): Panel 2 also expires and locks confirm.
            advanceTimeBy(60_000L)
            runCurrent()
            val (t185_1, t185_2) = panels()
            assertEquals(0L, t185_1.remainingMs)
            assertTrue(t185_1.isExpired)
            assertFalse(t185_1.canConfirm)
            assertEquals(0L, t185_2.remainingMs)
            assertTrue(t185_2.isExpired)
            assertFalse(t185_2.canConfirm)

            engine.close()
        } finally {
            storeRoot.deleteRecursively()
        }
    }

    @Test
    fun multipleChoicePanelsPreserveIndependentDraftsAndPruneCompletedParts() {
        val base = buildThreePartFreeAttempt()
        val metadata = PlayerTestFixtures.partChoiceMetadata("per-part")
        val choice = metadata.choices.first()
        val subjectOption = choice.options!!.first { it.kind == "SUBJECT_CHOICE" }
        val subjectOptionCode = requireNotNull(subjectOption.code)
        val subjectCodes = subjectOption.subjects!!.mapNotNull { it.code }
        assertTrue(subjectCodes.size >= 2)
        val otherOption = choice.options.firstOrNull { it.code != subjectOptionCode }

        val p1Id = UUID.fromString("00000000-0000-7000-8000-00000000d101")
        val p2Id = UUID.fromString("00000000-0000-7000-8000-00000000d102")
        val attempt = base.copy(
            parts = listOf(
                AttemptPartStateView(
                    partId = p1Id,
                    ord = 1,
                    partCode = choice.partCode,
                    partName = "Phần 1: Tự chọn A",
                    state = AttemptPartStateView.State.AWAITING_CHOICE,
                    choiceDeadlineAt = base.serverNow.plusSeconds(600L),
                    items = emptyList(),
                ),
                AttemptPartStateView(
                    partId = p2Id,
                    ord = 2,
                    partCode = choice.partCode,
                    partName = "Phần 2: Tự chọn B",
                    state = AttemptPartStateView.State.AWAITING_CHOICE,
                    choiceDeadlineAt = base.serverNow.plusSeconds(600L),
                    items = emptyList(),
                ),
            ),
        )

        val prepareResp = PlayerTestFixtures.prepareResponse("per-part")
        val myExamsBase = PlayerTestFixtures.myExamsResponse()
        val myExamsWithAttempt = myExamsBase.copy(
            items = listOf(
                myExamsBase.items.first().copy(
                    entitlementId = prepareResp.entitlementId,
                    activeAttemptId = attempt.attemptId,
                ),
            ),
        )
        val server = FakeAttemptServer().start()
        val storeRoot = Files.createTempDirectory("thi360-multi-draft-").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            server.setAttemptState(attempt)
            val engine = AttemptEngine(
                attemptId = attempt.attemptId,
                accountId = "acc-multi-draft",
                api = server.virtualTimeApi(),
                store = AccountScopedStore(storeRoot, "acc-multi-draft"),
                connectivity = MutableConnectivityMonitor(true),
                scope = scope,
            )

            composeRule.setContent {
                PlayerTestTheme {
                    PlayerHost(
                        attemptId = attempt.attemptId.toString(),
                        engine = engine,
                        partChoiceLoader = PartChoiceOptionsLoader(
                            startContextStore = null,
                            api = object : PartChoiceMetadataApi {
                                override suspend fun listMyExams() =
                                    vn.unicom.thi360.core.network.ApiResult.Success(myExamsWithAttempt)

                                override suspend fun prepare(entitlementId: UUID) =
                                    vn.unicom.thi360.core.network.ApiResult.Success(prepareResp)
                            },
                        ),
                        onCloseAttempt = {},
                        onBackToMyExams = {},
                        onViewResult = {},
                        onReplaceAttempt = {},
                        onOpenPrepare = {},
                    )
                }
            }

            waitForEngineState(composeRule, engine) { it.session is EditSessionState.Editing }

            val panelATag = PlayerTestTags.inlineChoicePanel(p1Id.toString())
            val panelBTag = PlayerTestTags.inlineChoicePanel(p2Id.toString())

            // Select option + first subject in Panel A.
            composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).performScrollToNode(hasTestTag(panelATag))
            composeRule.onNode(
                hasTestTag(PlayerTestTags.choiceOption(subjectOptionCode)) and hasAnyAncestor(hasTestTag(panelATag)),
            ).performClick()
            composeRule.onNode(
                hasTestTag(PlayerTestTags.choiceSubject(subjectCodes[0])) and hasAnyAncestor(hasTestTag(panelATag)),
            ).performClick()

            // Select option + second subject in Panel B.
            composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).performScrollToNode(hasTestTag(panelBTag))
            val panelBOptionCode = otherOption?.code ?: subjectOptionCode
            composeRule.onNode(
                hasTestTag(PlayerTestTags.choiceOption(panelBOptionCode)) and hasAnyAncestor(hasTestTag(panelBTag)),
            ).performClick()
            if (panelBOptionCode == subjectOptionCode) {
                composeRule.onNode(
                    hasTestTag(PlayerTestTags.choiceSubject(subjectCodes[1])) and hasAnyAncestor(hasTestTag(panelBTag)),
                ).performClick()
            }

            // Scroll back to Panel A: its subject progress still shows 1/<required> (draft was NOT cleared by Panel B).
            composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).performScrollToNode(hasTestTag(panelATag))
            val required = (subjectOption.chooseSubjects ?: 1).coerceAtLeast(1)
            composeRule.onNode(
                hasTestTag(PlayerTestTags.CHOICE_SUBJECT_PROGRESS) and hasAnyAncestor(hasTestTag(panelATag)),
            ).assertTextContains("1/$required", substring = true)

            // Verify PlayerLocalUi pruning removes completed Part A while preserving Part B.
            val localBoth = PlayerLocalUi()
                .withChoiceOption(p1Id.toString(), subjectOptionCode)
                .withToggledChoiceSubject(p1Id.toString(), subjectCodes[0], required)
                .withChoiceOption(p2Id.toString(), subjectOptionCode)
                .withToggledChoiceSubject(p2Id.toString(), subjectCodes[1], required)
            val afterPartACompleted = localBoth.retainChoiceDraftsFor(setOf(p2Id.toString()))
            assertEquals(PartChoiceDraft(), afterPartACompleted.choiceDraftFor(p1Id.toString()))
            assertEquals(
                PartChoiceDraft(optionCode = subjectOptionCode, subjectCodes = listOf(subjectCodes[1])),
                afterPartACompleted.choiceDraftFor(p2Id.toString()),
            )
        } finally {
            scope.cancel()
            server.shutdown()
            storeRoot.deleteRecursively()
        }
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
