package vn.unicom.thi360.feature.question

import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import vn.unicom.thi360.core.network.generated.model.AnswerValue
import vn.unicom.thi360.core.network.generated.model.MatchingAnswer
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.question.model.MatchingSideItem
import vn.unicom.thi360.feature.question.model.QuestionItem
import vn.unicom.thi360.feature.question.model.QuestionMode
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.feature.question.ui.QuestionView
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.feature.richcontent.ui.LocalFormulaEngine

@RunWith(AndroidJUnit4::class)
class MatchingDragTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun sampleItem(
        leftCount: Int = 3,
        rightCount: Int = 4,
        reuseRight: Boolean = false,
    ): QuestionItem.Matching {
        val left = (1..leftCount).map { idx ->
            MatchingSideItem("m$idx", "<p>Mục $idx</p>")
        }
        val right = (1..rightCount).map { idx ->
            MatchingSideItem("o$idx", "<p>Phương án $idx</p>")
        }
        return QuestionItem.Matching(
            id = "drag-test-$leftCount-$rightCount-$reuseRight",
            displayNo = 61,
            stem = "<p>Ghép từng mục ở cột trái với lựa chọn tương ứng.</p>",
            left = left,
            right = right,
            reuseRight = reuseRight,
        )
    }

    @Composable
    private fun DragTestHost(
        locale: AppLocale = AppLocale.VI,
        content: @Composable () -> Unit,
    ) {
        Thi360Theme(
            preferences = AppPreferences(locale = locale, themeMode = ThemeMode.LIGHT),
        ) {
            CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Thi360Theme.colors.bgPage)
                        .padding(16.dp),
                ) {
                    content()
                }
            }
        }
    }

    @Test(timeout = 45_000L)
    fun dragFromTrayToSlotAfterHold150ms() {
        val item = sampleItem()
        var answer by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            DragTestHost {
                QuestionView(
                    item = item,
                    answer = answer,
                    mode = QuestionMode.Answering,
                    onAnswer = {
                        answer = it
                        emitted.add(it)
                    },
                )
            }
        }

        dragNodeToNode(QuestionTestTags.matchCard("o2"), QuestionTestTags.matchSlot("m1"))
        assertEquals(1, emitted.size)
        assertEquals(MatchingAnswer(mapOf("m1" to "o2")), emitted.last())
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 1/3 mục")
        composeRule.onNodeWithTag(QuestionTestTags.matchTrayPlaceholder("o2")).assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o2")).assertDoesNotExist()
    }

    @Test(timeout = 45_000L)
    fun dragSlotToSlotSwapsInSingleEmission() {
        val item = sampleItem()
        var answer by mutableStateOf<AnswerValue?>(MatchingAnswer(linkedMapOf("m1" to "o2", "m2" to "o3")))
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            DragTestHost {
                QuestionView(
                    item = item,
                    answer = answer,
                    mode = QuestionMode.Answering,
                    onAnswer = {
                        answer = it
                        emitted.add(it)
                    },
                )
            }
        }

        dragNodeToNode(QuestionTestTags.matchSlot("m1"), QuestionTestTags.matchSlot("m2"))
        assertEquals(1, emitted.size)
        assertEquals(MatchingAnswer(linkedMapOf("m1" to "o3", "m2" to "o2")), emitted.single())
    }

    @Test(timeout = 45_000L)
    fun dragSlotToTrayUnpairsAndDropOutsideKeepsPairs() {
        val item = sampleItem()
        var answer by mutableStateOf<AnswerValue?>(MatchingAnswer(linkedMapOf("m1" to "o1", "m2" to "o2")))
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            DragTestHost {
                Column(modifier = Modifier.fillMaxSize()) {
                    QuestionView(
                        item = item,
                        answer = answer,
                        mode = QuestionMode.Answering,
                        onAnswer = {
                            answer = it
                            emitted.add(it)
                        },
                    )
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag("outside_drop_zone"),
                    )
                }
            }
        }

        dragNodeToNode(QuestionTestTags.matchSlot("m1"), QuestionTestTags.MATCH_TRAY)
        assertEquals(1, emitted.size)
        val afterUnpair = emitted.last() as MatchingAnswer
        assertFalse(afterUnpair.pairs?.containsKey("m1") == true)
        assertEquals("o2", afterUnpair.pairs?.get("m2"))
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1")).assertIsDisplayed()

        dragNodeToNode(QuestionTestTags.matchCard("o1"), "outside_drop_zone")
        assertEquals(1, emitted.size)
        assertEquals(afterUnpair, answer)
    }

    @Test(timeout = 45_000L)
    fun fastSwipeUnder150msScrollsWithoutLifting() {
        val item = sampleItem(leftCount = 6, rightCount = 6)
        var answer by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()
        lateinit var scrollState: ScrollState

        composeRule.setContent {
            scrollState = rememberScrollState()
            DragTestHost {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                        .verticalScroll(scrollState),
                ) {
                    QuestionView(
                        item = item,
                        answer = answer,
                        mode = QuestionMode.Answering,
                        onAnswer = {
                            answer = it
                            emitted.add(it)
                        },
                    )
                }
            }
        }

        val cardNode = composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1"))
        val cardBounds = cardNode.fetchSemanticsNode().boundsInRoot
        composeRule.onRoot().performTouchInput {
            swipeUp(
                startY = cardBounds.center.y,
                endY = (cardBounds.center.y - 260f).coerceAtLeast(4f),
                durationMillis = 80L,
            )
        }
        composeRule.waitForIdle()

        assertTrue("Expected fast swipe to scroll parent container", scrollState.value > 0)
        assertEquals(0, emitted.size)
        cardNode.assertIsNotSelected()
    }

    @Test(timeout = 45_000L)
    fun secondFingerDuringDragIsIgnored() {
        val item = sampleItem()
        var answer by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            DragTestHost {
                QuestionView(
                    item = item,
                    answer = answer,
                    mode = QuestionMode.Answering,
                    onAnswer = {
                        answer = it
                        emitted.add(it)
                    },
                )
            }
        }

        val card1Center = composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1")).fetchSemanticsNode().boundsInRoot.center
        val card2Center = composeRule.onNodeWithTag(QuestionTestTags.matchCard("o2")).fetchSemanticsNode().boundsInRoot.center
        val slot1Center = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m1")).fetchSemanticsNode().boundsInRoot.center
        val slot2Center = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m2")).fetchSemanticsNode().boundsInRoot.center

        composeRule.onRoot().performTouchInput {
            down(0, card1Center)
            advanceEventTime(180L)
            moveTo(0, card1Center + Offset(0f, 24f))
            down(1, card2Center)
            moveTo(1, slot2Center)
            up(1)
            moveTo(0, slot1Center)
            advanceEventTime(32L)
            up(0)
        }
        composeRule.waitForIdle()

        assertEquals(1, emitted.size)
        assertEquals(MatchingAnswer(mapOf("m1" to "o1")), emitted.single())
    }

    @Test(timeout = 45_000L)
    fun twoTapPlacesAndSwapsInSingleEmission() {
        val item = sampleItem()
        var answer by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            DragTestHost {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                ) {
                    QuestionView(
                        item = item,
                        answer = answer,
                        mode = QuestionMode.Answering,
                        onAnswer = {
                            answer = it
                            emitted.add(it)
                        },
                    )
                }
            }
        }

        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o4")).performScrollTo().performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m3")).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(MatchingAnswer(mapOf("m3" to "o4")), emitted.last())

        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o2")).performScrollTo().performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m1")).performScrollTo().performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o3")).performScrollTo().performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m2")).performScrollTo().performClick()
        composeRule.waitForIdle()

        val countBeforeSwap = emitted.size
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m1")).performScrollTo().performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m2")).performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(countBeforeSwap + 1, emitted.size)
        assertEquals(
            MatchingAnswer(linkedMapOf("m1" to "o3", "m2" to "o2", "m3" to "o4")),
            emitted.last(),
        )
    }

    @Test(timeout = 45_000L)
    fun talkBackSemanticsClickCustomActionsAndLiveRegion() {
        val item = sampleItem()
        var answer by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            DragTestHost {
                QuestionView(
                    item = item,
                    answer = answer,
                    mode = QuestionMode.Answering,
                    onAnswer = {
                        answer = it
                        emitted.add(it)
                    },
                )
            }
        }

        val cardA = composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1"))
        val cardDesc = cardA.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        assertTrue(cardDesc.contains("Lựa chọn a"))

        cardA.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        cardA.assertIsSelected()
        assertEquals("Đang cầm", cardA.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))

        val cancelAction = cardA.fetchSemanticsNode().config
            .getOrNull(SemanticsActions.CustomActions)
            .orEmpty()
            .first { it.label == "Bỏ cầm" }
        composeRule.runOnIdle { cancelAction.action() }
        composeRule.waitForIdle()
        cardA.assertIsNotSelected()
        assertEquals(0, emitted.size)

        cardA.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val slot2 = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m2"))
        slot2.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(1, emitted.size)
        assertEquals(MatchingAnswer(mapOf("m2" to "o1")), emitted.single())

        val slot2Desc = slot2.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        assertTrue("Expected slot 2 accessibility label to mention matched a, got: $slot2Desc", slot2Desc.contains("Mục 2, đã ghép a"))

        val liveDesc = composeRule.onNodeWithTag(QuestionTestTags.MATCH_LIVE_STATUS)
            .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        assertTrue("Expected live region to announce placement, got: $liveDesc", liveDesc.contains("Đã đặt a vào mục 2"))

        val unpairAction = slot2.fetchSemanticsNode().config
            .getOrNull(SemanticsActions.CustomActions)
            .orEmpty()
            .first { it.label == "Bỏ ghép mục 2" }
        composeRule.runOnIdle { unpairAction.action() }
        composeRule.waitForIdle()
        assertEquals(2, emitted.size)
        assertEquals(MatchingAnswer(emptyMap()), emitted.last())
        val slot2EmptyDesc = slot2.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        assertTrue(slot2EmptyDesc.contains("Mục 2, chưa ghép"))
    }

    @Test(timeout = 45_000L)
    fun lockWhileLiftedOnTimeUpBlocksDrop() {
        val item = sampleItem()
        val initialAnswer = MatchingAnswer(mapOf("m2" to "o2"))
        var answer by mutableStateOf<AnswerValue?>(initialAnswer)
        var mode by mutableStateOf<QuestionMode>(QuestionMode.Answering)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            DragTestHost {
                QuestionView(
                    item = item,
                    answer = answer,
                    mode = mode,
                    onAnswer = {
                        answer = it
                        emitted.add(it)
                    },
                )
            }
        }

        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1")).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1")).assertIsSelected()

        composeRule.runOnIdle { mode = QuestionMode.Locked }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1")).assertIsNotSelected()
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_LIVE_STATUS).assertDoesNotExist()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m2")).performClick()
        composeRule.waitForIdle()

        assertEquals(0, emitted.size)
        assertEquals(initialAnswer, answer)
    }

    @Test(timeout = 45_000L)
    fun lockMidDragCancelsAndBlocksDrop() {
        val item = sampleItem()
        val initialAnswer = MatchingAnswer(mapOf("m2" to "o2"))
        var answer by mutableStateOf<AnswerValue?>(initialAnswer)
        var mode by mutableStateOf<QuestionMode>(QuestionMode.Answering)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            DragTestHost {
                QuestionView(
                    item = item,
                    answer = answer,
                    mode = mode,
                    onAnswer = {
                        answer = it
                        emitted.add(it)
                    },
                )
            }
        }

        val cardNode = composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1"))
        val cardBounds = cardNode.fetchSemanticsNode().boundsInRoot
        val slotBounds = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m1")).fetchSemanticsNode().boundsInRoot

        composeRule.onRoot().performTouchInput {
            down(cardBounds.center)
            advanceEventTime(180L)
            moveTo(cardBounds.center + Offset(0f, 24f))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_DRAG_OVERLAY).assertIsDisplayed()

        composeRule.runOnIdle { mode = QuestionMode.Locked }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_DRAG_OVERLAY).assertDoesNotExist()
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_LIVE_STATUS).assertDoesNotExist()

        composeRule.onRoot().performTouchInput {
            moveTo(slotBounds.center)
            up()
        }
        composeRule.waitForIdle()

        assertEquals(0, emitted.size)
        assertEquals(initialAnswer, answer)
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1")).assertIsDisplayed().assertIsNotSelected()
    }

    @Test(timeout = 45_000L)
    fun lockWhileLiftedOnTakeoverBlocksDrop() {
        val item = sampleItem()
        val initialAnswer = MatchingAnswer(mapOf("m2" to "o2"))
        var answer by mutableStateOf<AnswerValue?>(initialAnswer)
        var mode by mutableStateOf<QuestionMode>(QuestionMode.Answering)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            DragTestHost {
                QuestionView(
                    item = item,
                    answer = answer,
                    mode = mode,
                    onAnswer = {
                        answer = it
                        emitted.add(it)
                    },
                )
            }
        }

        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o3")).performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle { mode = QuestionMode.Locked }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(QuestionTestTags.MATCH_LIVE_STATUS).assertDoesNotExist()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m2")).performClick()
        composeRule.waitForIdle()

        assertEquals(0, emitted.size)
        assertEquals(initialAnswer, answer)
    }

    @Test(timeout = 45_000L)
    fun lockedFromStartBlocksAllInteractions() {
        val item = sampleItem()
        val initialAnswer = MatchingAnswer(mapOf("m1" to "o1"))
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            DragTestHost {
                QuestionView(
                    item = item,
                    answer = initialAnswer,
                    mode = QuestionMode.Locked,
                    onAnswer = { emitted.add(it) },
                )
            }
        }

        composeRule.onNodeWithTag(QuestionTestTags.matchClear("m1")).assertDoesNotExist()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o2")).performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m2")).performClick()
        dragNodeToNode(QuestionTestTags.matchCard("o2"), QuestionTestTags.matchSlot("m2"))
        dragNodeToNode(QuestionTestTags.matchSlot("m1"), QuestionTestTags.MATCH_TRAY)

        val slot1Actions = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m1"))
            .fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertTrue(slot1Actions.isEmpty())
        assertEquals(0, emitted.size)
    }

    @Test(timeout = 45_000L)
    fun placeThenLockKeepsLastPlacedValue() {
        val item = sampleItem()
        var answer by mutableStateOf<AnswerValue?>(null)
        var mode by mutableStateOf<QuestionMode>(QuestionMode.Answering)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            DragTestHost {
                QuestionView(
                    item = item,
                    answer = answer,
                    mode = mode,
                    onAnswer = {
                        answer = it
                        emitted.add(it)
                    },
                )
            }
        }

        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1")).performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m1")).performClick()
        composeRule.waitForIdle()
        assertEquals(1, emitted.size)
        assertEquals(MatchingAnswer(mapOf("m1" to "o1")), emitted.single())

        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o2")).performClick()
        composeRule.runOnIdle { mode = QuestionMode.Locked }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(QuestionTestTags.MATCH_LIVE_STATUS).assertDoesNotExist()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m2")).performClick()
        composeRule.waitForIdle()

        assertEquals(1, emitted.size)
        assertEquals(MatchingAnswer(mapOf("m1" to "o1")), answer)
    }

    @Test(timeout = 45_000L)
    fun dragInLazyColumnMiddleDoesNotScrollListAndPairsCorrectly() {
        val item = sampleItem(leftCount = 3, rightCount = 4)
        var answer by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()
        lateinit var listState: LazyListState

        composeRule.setContent {
            listState = rememberLazyListState()
            DragTestHost {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(580.dp)
                        .testTag("drag_lazy_list"),
                ) {
                    item { Box(Modifier.fillMaxWidth().height(120.dp)) }
                    item {
                        QuestionView(
                            item = item,
                            answer = answer,
                            mode = QuestionMode.Answering,
                            onAnswer = {
                                answer = it
                                emitted.add(it)
                            },
                        )
                    }
                    item { Box(Modifier.fillMaxWidth().height(400.dp)) }
                }
            }
        }
        composeRule.waitForIdle()

        val initialScrollPx = with(composeRule.density) { 80.dp.roundToPx() }
        composeRule.runOnIdle { runBlocking { listState.scrollToItem(0, initialScrollPx) } }
        composeRule.waitForIdle()
        val initialIndex = listState.firstVisibleItemIndex
        val initialOffset = listState.firstVisibleItemScrollOffset
        assertTrue("Expected initial scroll offset > 0", initialOffset > 0)

        val listBounds = composeRule.onNodeWithTag("drag_lazy_list").fetchSemanticsNode().boundsInRoot
        val edgePx = with(composeRule.density) { 56.dp.toPx() }
        val card2Center = composeRule.onNodeWithTag(QuestionTestTags.matchCard("o2")).fetchSemanticsNode().boundsInRoot.center
        val slot1Center = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m1")).fetchSemanticsNode().boundsInRoot.center
        assertTrue(
            "Expected card o2 inside middle viewport: ${card2Center.y} vs ${listBounds.top + edgePx}",
            card2Center.y > listBounds.top + edgePx,
        )
        assertTrue(
            "Expected slot m1 outside bottom auto-scroll edge: ${slot1Center.y} vs ${listBounds.bottom - edgePx}",
            slot1Center.y < listBounds.bottom - edgePx,
        )
        composeRule.onRoot().performTouchInput {
            down(card2Center)
            advanceEventTime(180L)
            moveTo(slot1Center)
            advanceEventTime(32L)
            up()
        }
        composeRule.waitForIdle()

        assertEquals(initialIndex, listState.firstVisibleItemIndex)
        assertEquals(initialOffset, listState.firstVisibleItemScrollOffset)
        assertEquals(1, emitted.size)
        assertEquals(MatchingAnswer(mapOf("m1" to "o2")), emitted.single())
    }

    @Test(timeout = 45_000L)
    fun holdTopTrayCardInMiddleOfLazyColumnDoesNotAutoScroll() {
        val item = sampleItem(leftCount = 2, rightCount = 4)
        var answer by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()
        lateinit var listState: LazyListState

        composeRule.setContent {
            listState = rememberLazyListState()
            DragTestHost {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(640.dp)
                        .testTag("drag_lazy_list"),
                ) {
                    item { Box(Modifier.fillMaxWidth().height(260.dp)) }
                    item {
                        QuestionView(
                            item = item,
                            answer = answer,
                            mode = QuestionMode.Answering,
                            onAnswer = {
                                answer = it
                                emitted.add(it)
                            },
                        )
                    }
                    item { Box(Modifier.fillMaxWidth().height(500.dp)) }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle { runBlocking { listState.scrollToItem(0, 140) } }
        composeRule.waitForIdle()
        val initialIndex = listState.firstVisibleItemIndex
        val initialOffset = listState.firstVisibleItemScrollOffset
        assertTrue(initialOffset > 0)

        val cardBounds = composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1")).fetchSemanticsNode().boundsInRoot
        val topTouch = Offset(cardBounds.center.x, cardBounds.top + 8f)
        composeRule.onRoot().performTouchInput {
            down(topTouch)
            advanceEventTime(180L)
            moveTo(topTouch + Offset(0f, 4f))
        }
        composeRule.waitForIdle()
        Thread.sleep(250L)
        composeRule.mainClock.advanceTimeBy(350L)
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(initialIndex, listState.firstVisibleItemIndex)
        assertEquals(initialOffset, listState.firstVisibleItemScrollOffset)
        assertEquals(0, emitted.size)
    }

    @Test(timeout = 45_000L)
    fun holdTopTrayCardOnPinnedTrayDoesNotAutoScrollUp() {
        val item = sampleItem(leftCount = 8, rightCount = 4)
        var answer by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()
        lateinit var scrollState: ScrollState

        composeRule.setContent {
            scrollState = rememberScrollState()
            DragTestHost {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(480.dp)
                        .verticalScroll(scrollState)
                        .testTag("drag_scroll_box"),
                ) {
                    QuestionView(
                        item = item,
                        answer = answer,
                        mode = QuestionMode.Answering,
                        onAnswer = {
                            answer = it
                            emitted.add(it)
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val boxBounds = composeRule.onNodeWithTag("drag_scroll_box").fetchSemanticsNode().boundsInWindow
        val trayInitial = composeRule.onNodeWithTag(QuestionTestTags.MATCH_TRAY).fetchSemanticsNode().boundsInWindow
        val extraPinPx = with(composeRule.density) { 120.dp.roundToPx() }
        val targetScroll = ((trayInitial.top - boxBounds.top).roundToInt() + extraPinPx).coerceAtLeast(1)
        composeRule.runOnIdle { runBlocking { scrollState.scrollTo(targetScroll) } }
        composeRule.waitForIdle()
        val initialScroll = scrollState.value
        assertTrue(initialScroll > 0)

        val trayBounds = composeRule.onNodeWithTag(QuestionTestTags.MATCH_TRAY).fetchSemanticsNode().boundsInWindow
        assertTrue("Expected tray pinned near top of scroll box", trayBounds.top <= boxBounds.top + 24f)

        val cardBounds = composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1")).fetchSemanticsNode().boundsInRoot
        val topTouch = Offset(cardBounds.center.x, cardBounds.top + 8f)
        composeRule.onRoot().performTouchInput {
            down(topTouch)
            advanceEventTime(180L)
            moveTo(topTouch + Offset(0f, 4f))
        }
        composeRule.waitForIdle()
        Thread.sleep(250L)
        composeRule.mainClock.advanceTimeBy(350L)
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(initialScroll, scrollState.value)
        assertEquals(0, emitted.size)
    }

    @Test(timeout = 45_000L)
    fun dragNearBottomEdgeAutoScrollsToHiddenLastSlotAndPairs() {
        val item = sampleItem(leftCount = 7, rightCount = 4)
        var answer by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()
        lateinit var listState: LazyListState

        composeRule.setContent {
            listState = rememberLazyListState()
            DragTestHost {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(420.dp)
                        .testTag("drag_lazy_list"),
                ) {
                    item { Box(Modifier.fillMaxWidth().height(40.dp)) }
                    item {
                        QuestionView(
                            item = item,
                            answer = answer,
                            mode = QuestionMode.Answering,
                            onAnswer = {
                                answer = it
                                emitted.add(it)
                            },
                        )
                    }
                    item { Box(Modifier.fillMaxWidth().height(120.dp)) }
                }
            }
        }
        composeRule.waitForIdle()

        val listBounds = composeRule.onNodeWithTag("drag_lazy_list").fetchSemanticsNode().boundsInRoot
        val initialSlot7Node = runCatching {
            composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m7")).fetchSemanticsNode()
        }.getOrNull()
        assertTrue(
            "Expected slot m7 to start below viewport",
            initialSlot7Node == null ||
                initialSlot7Node.boundsInRoot.height <= 4f ||
                initialSlot7Node.positionInRoot.y >= listBounds.bottom - 4f,
        )

        val cardBounds = composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1")).fetchSemanticsNode().boundsInRoot
        composeRule.onRoot().performTouchInput {
            down(cardBounds.center)
            advanceEventTime(180L)
            moveTo(Offset(cardBounds.center.x, listBounds.bottom - 14f))
        }
        composeRule.waitForIdle()

        val minVisibleHeight = with(composeRule.density) { 40.dp.toPx() }
        val bottomMarginPx = with(composeRule.density) { 60.dp.toPx() }
        var revealed = false
        repeat(120) {
            val slot7Node = runCatching {
                composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m7")).fetchSemanticsNode()
            }.getOrNull()
            val clipped = slot7Node?.boundsInRoot
            if (
                clipped != null &&
                clipped.height >= minVisibleHeight &&
                clipped.top >= listBounds.top &&
                clipped.bottom <= listBounds.bottom - bottomMarginPx
            ) {
                revealed = true
                return@repeat
            }
            Thread.sleep(24L)
            composeRule.mainClock.advanceTimeBy(24L)
            composeRule.waitForIdle()
        }
        assertTrue("Expected auto-scroll to reveal slot m7", revealed)

        val slot7Center = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m7")).fetchSemanticsNode().boundsInRoot.center
        composeRule.onRoot().performTouchInput {
            moveTo(slot7Center)
            advanceEventTime(32L)
            up()
        }
        composeRule.waitForIdle()

        assertEquals(1, emitted.size)
        assertEquals(MatchingAnswer(mapOf("m7" to "o1")), emitted.single())
    }

    @Test(timeout = 45_000L)
    fun dragFromLowerSlotOntoPinnedTrayOverlappingSlot1UnpairsInsteadOfSwappingIntoSlot1() {
        val item = sampleItem(leftCount = 7, rightCount = 4)
        var answer by mutableStateOf<AnswerValue?>(MatchingAnswer(linkedMapOf("m1" to "o1", "m3" to "o2")))
        val emitted = mutableListOf<AnswerValue>()
        lateinit var scrollState: ScrollState

        composeRule.setContent {
            scrollState = rememberScrollState()
            DragTestHost {
                Box(
                    modifier = Modifier
                        .widthIn(max = 390.dp)
                        .fillMaxWidth()
                        .height(540.dp)
                        .verticalScroll(scrollState)
                        .testTag("drag_scroll_box"),
                ) {
                    QuestionView(
                        item = item,
                        answer = answer,
                        mode = QuestionMode.Answering,
                        onAnswer = {
                            answer = it
                            emitted.add(it)
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val boxBounds = composeRule.onNodeWithTag("drag_scroll_box").fetchSemanticsNode().boundsInWindow
        val trayInitial = composeRule.onNodeWithTag(QuestionTestTags.MATCH_TRAY).fetchSemanticsNode().boundsInWindow
        val slot1Initial = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m1")).fetchSemanticsNode().boundsInWindow
        val targetScroll = (slot1Initial.center.y - (boxBounds.top + trayInitial.height / 2f)).roundToInt().coerceAtLeast(1)
        composeRule.runOnIdle { runBlocking { scrollState.scrollTo(targetScroll) } }
        composeRule.waitForIdle()

        val trayBounds = composeRule.onNodeWithTag(QuestionTestTags.MATCH_TRAY).fetchSemanticsNode().boundsInWindow
        val slot1BoundsInRoot = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m1")).fetchSemanticsNode().boundsInRoot
        val slot1BoundsInWindow = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m1")).fetchSemanticsNode().boundsInWindow
        assertTrue(
            "Expected pinned tray ($trayBounds) to overlap slot m1 center (${slot1BoundsInWindow.center})",
            trayBounds.contains(slot1BoundsInWindow.center),
        )

        val slot3Center = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m3")).fetchSemanticsNode().boundsInRoot.center
        composeRule.onRoot().performTouchInput {
            down(slot3Center)
            advanceEventTime(180L)
            moveTo(slot1BoundsInRoot.center)
            advanceEventTime(32L)
            up()
        }
        composeRule.waitForIdle()

        assertEquals(1, emitted.size)
        assertEquals(MatchingAnswer(mapOf("m1" to "o1")), emitted.single())
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o2")).assertIsDisplayed()
    }

    private fun dragNodeToNode(fromTag: String, toTag: String) {
        val fromNode = composeRule.onNodeWithTag(fromTag)
        val toNode = composeRule.onNodeWithTag(toTag)
        val fromBounds = fromNode.fetchSemanticsNode().boundsInRoot
        val toBounds = toNode.fetchSemanticsNode().boundsInRoot
        composeRule.onRoot().performTouchInput {
            down(fromBounds.center)
            advanceEventTime(180L)
            moveTo(toBounds.center)
            advanceEventTime(32L)
            up()
        }
        composeRule.waitForIdle()
    }
}
