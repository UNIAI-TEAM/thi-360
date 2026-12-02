package vn.unicom.thi360.feature.question

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.generated.model.AnswerValue
import vn.unicom.thi360.core.network.generated.model.MatchingAnswer
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.question.logic.AnswerValues
import vn.unicom.thi360.feature.question.model.MatchingSideItem
import vn.unicom.thi360.feature.question.model.QuestionItem
import vn.unicom.thi360.feature.question.model.QuestionMode
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.feature.question.ui.QuestionView
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.feature.richcontent.ui.LocalFormulaEngine

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-xhdpi")
class MatchingQuestionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun exclusiveMatchingDimsUsedOptionAndClearFreesItForOtherLeftItem() {
        val sample = QuestionSamplesLoader.loadByKey("matching")
        var current by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            QuestionTestHost {
                QuestionView(
                    item = sample.item,
                    answer = current,
                    mode = QuestionMode.Answering,
                    onAnswer = {
                        current = it
                        emitted.add(it)
                    },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 0/4 mục")
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1"))
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l1"))
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(MatchingAnswer(mapOf("l1" to "r1")), emitted.last())
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 1/4 mục")

        composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1")).assertDoesNotExist()
        val emittedBeforeUsedAttempt = emitted.size
        composeRule.onNodeWithTag(QuestionTestTags.matchTrayPlaceholder("r1"))
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l2"))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(emittedBeforeUsedAttempt, emitted.size)

        composeRule.onNodeWithTag(QuestionTestTags.matchCard("r2"))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l2"))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(MatchingAnswer(linkedMapOf("l1" to "r1", "l2" to "r2")), emitted.last())

        composeRule.onNodeWithTag(QuestionTestTags.matchClear("l1"))
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val afterClear = emitted.last() as MatchingAnswer
        assertFalse(afterClear.pairs?.containsKey("l1") == true)
        assertEquals("r2", afterClear.pairs?.get("l2"))
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1"))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun reusableMatchingAllowsSameRightAndRendersChemistryFormula() {
        val chemMatching = QuestionItem.Matching(
            id = "chem-match",
            displayNo = 10,
            stem = "<p>Ghép công thức hóa học</p>",
            left = listOf(
                MatchingSideItem("l1", "<p>Axit sunfuric</p>"),
                MatchingSideItem("l2", "<p>Dung dịch axit mạnh</p>"),
            ),
            right = listOf(
                MatchingSideItem("r1", """<p><span class="math-inline">\(\ce{H2SO4}\)</span></p>"""),
                MatchingSideItem("r2", """<p><span class="math-inline">\(\ce{NaOH}\)</span></p>"""),
            ),
            optionOrder = listOf("r2", "r1"),
            reuseRight = true,
        )
        var current by mutableStateOf<AnswerValue?>(null)

        composeRule.setContent {
            QuestionTestHost {
                QuestionView(
                    item = chemMatching,
                    answer = current,
                    mode = QuestionMode.Answering,
                    onAnswer = { current = it },
                )
            }
        }

        composeRule.onNodeWithContentDescription("""\(\ce{H2SO4}\)""", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1")).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l1")).performClick()
        composeRule.waitForIdle()
        composeRule.onNode(
            hasTestTag(QuestionTestTags.matchCard("r1")) and
                hasContentDescription("""\(\ce{H2SO4}\)""", substring = true),
        ).assertIsDisplayed()
        composeRule.onNode(
            hasTestTag(QuestionTestTags.matchSlot("l1")) and
                hasContentDescription("""\(\ce{H2SO4}\)""", substring = true),
        ).assertIsDisplayed()

        composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1")).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l2")).performClick()
        composeRule.waitForIdle()

        assertEquals(MatchingAnswer(linkedMapOf("l1" to "r1", "l2" to "r1")), current)
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 2/2 mục")
    }

    private class SequenceHarness(
        initialItem: QuestionItem.Matching,
    ) {
        var item by mutableStateOf(initialItem)
        var current by mutableStateOf<AnswerValue?>(null)
        var epoch by mutableStateOf(0)
        val emitted = mutableListOf<AnswerValue>()

        fun reset(nextItem: QuestionItem.Matching): MutableList<AnswerValue> {
            emitted.clear()
            current = null
            item = nextItem
            epoch += 1
            return emitted
        }
    }

    @Test
    fun twoTapDragAndTalkBackProduceIdenticalMatchingAnswers() {
        val exclusiveItem = QuestionItem.Matching(
            id = "equiv-excl",
            displayNo = 1,
            stem = "<p>Ghép cặp</p>",
            left = listOf(
                MatchingSideItem("l1", "<p>Mục 1</p>"),
                MatchingSideItem("l2", "<p>Mục 2</p>"),
            ),
            right = listOf(
                MatchingSideItem("r1", "<p>A</p>"),
                MatchingSideItem("r2", "<p>B</p>"),
                MatchingSideItem("r3", "<p>C</p>"),
            ),
            reuseRight = false,
        )
        val reusableItem = exclusiveItem.copy(id = "equiv-reuse", reuseRight = true)
        val harness = SequenceHarness(exclusiveItem)

        composeRule.setContent {
            QuestionTestHost {
                androidx.compose.runtime.key(harness.epoch) {
                    QuestionView(
                        item = harness.item,
                        answer = harness.current,
                        mode = QuestionMode.Answering,
                        onAnswer = {
                            harness.current = it
                            harness.emitted.add(it)
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val expectedExclusive = listOf(
            AnswerValues.matching(exclusiveItem, mapOf("l1" to "r1")),
            AnswerValues.matching(exclusiveItem, mapOf("l1" to "r1", "l2" to "r2")),
            AnswerValues.matching(exclusiveItem, mapOf("l1" to "r2", "l2" to "r1")),
            AnswerValues.matching(exclusiveItem, mapOf("l1" to null, "l2" to "r1")),
        )
        assertEquals(expectedExclusive, runTwoTapSequence(harness, exclusiveItem))
        assertEquals(expectedExclusive, runDragSequence(harness, exclusiveItem))
        assertEquals(expectedExclusive, runTalkBackSequence(harness, exclusiveItem))

        val expectedReusable = listOf(
            AnswerValues.matching(reusableItem, mapOf("l1" to "r1")),
            AnswerValues.matching(reusableItem, mapOf("l1" to "r1", "l2" to "r1")),
            AnswerValues.matching(reusableItem, mapOf("l1" to null, "l2" to "r1")),
        )
        assertEquals(expectedReusable, runReusableTwoTap(harness, reusableItem))
        assertEquals(expectedReusable, runReusableDrag(harness, reusableItem))
        assertEquals(expectedReusable, runReusableTalkBack(harness, reusableItem))
    }

    private fun runTwoTapSequence(harness: SequenceHarness, item: QuestionItem.Matching): List<AnswerValue> {
        val emitted = resetBoard(harness, item)
        click(QuestionTestTags.matchCard("r1"))
        click(QuestionTestTags.matchSlot("l1"))
        click(QuestionTestTags.matchCard("r2"))
        click(QuestionTestTags.matchSlot("l2"))
        click(QuestionTestTags.matchSlot("l1"))
        click(QuestionTestTags.matchSlot("l2"))
        click(QuestionTestTags.matchClear("l1"))
        return emitted.toList()
    }

    private fun runDragSequence(harness: SequenceHarness, item: QuestionItem.Matching): List<AnswerValue> {
        val emitted = resetBoard(harness, item)
        drag(QuestionTestTags.matchCard("r1"), QuestionTestTags.matchSlot("l1"))
        drag(QuestionTestTags.matchCard("r2"), QuestionTestTags.matchSlot("l2"))
        drag(QuestionTestTags.matchSlot("l1"), QuestionTestTags.matchSlot("l2"))
        drag(QuestionTestTags.matchSlot("l1"), QuestionTestTags.MATCH_TRAY)
        return emitted.toList()
    }

    private fun runTalkBackSequence(harness: SequenceHarness, item: QuestionItem.Matching): List<AnswerValue> {
        val emitted = resetBoard(harness, item)
        a11yClick(QuestionTestTags.matchCard("r1"))
        a11yClick(QuestionTestTags.matchSlot("l1"))
        a11yClick(QuestionTestTags.matchCard("r2"))
        a11yClick(QuestionTestTags.matchSlot("l2"))
        a11yClick(QuestionTestTags.matchSlot("l1"))
        a11yClick(QuestionTestTags.matchSlot("l2"))
        a11yCustomAction(QuestionTestTags.matchSlot("l1"), "Bỏ ghép mục 1")
        return emitted.toList()
    }

    private fun runReusableTwoTap(harness: SequenceHarness, item: QuestionItem.Matching): List<AnswerValue> {
        val emitted = resetBoard(harness, item)
        click(QuestionTestTags.matchCard("r1"))
        click(QuestionTestTags.matchSlot("l1"))
        click(QuestionTestTags.matchCard("r1"))
        click(QuestionTestTags.matchSlot("l2"))
        click(QuestionTestTags.matchClear("l1"))
        return emitted.toList()
    }

    private fun runReusableDrag(harness: SequenceHarness, item: QuestionItem.Matching): List<AnswerValue> {
        val emitted = resetBoard(harness, item)
        drag(QuestionTestTags.matchCard("r1"), QuestionTestTags.matchSlot("l1"))
        drag(QuestionTestTags.matchCard("r1"), QuestionTestTags.matchSlot("l2"))
        drag(QuestionTestTags.matchSlot("l1"), QuestionTestTags.MATCH_TRAY)
        return emitted.toList()
    }

    private fun runReusableTalkBack(harness: SequenceHarness, item: QuestionItem.Matching): List<AnswerValue> {
        val emitted = resetBoard(harness, item)
        a11yClick(QuestionTestTags.matchCard("r1"))
        a11yClick(QuestionTestTags.matchSlot("l1"))
        a11yClick(QuestionTestTags.matchCard("r1"))
        a11yClick(QuestionTestTags.matchSlot("l2"))
        a11yCustomAction(QuestionTestTags.matchSlot("l1"), "Bỏ ghép mục 1")
        return emitted.toList()
    }

    private fun resetBoard(harness: SequenceHarness, item: QuestionItem.Matching): MutableList<AnswerValue> {
        val emitted = harness.reset(item)
        composeRule.waitForIdle()
        return emitted
    }

    private fun click(tag: String) {
        composeRule.onNodeWithTag(tag).performClick()
        composeRule.waitForIdle()
    }

    private fun a11yClick(tag: String) {
        composeRule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    private fun a11yCustomAction(tag: String, label: String) {
        val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
        val actions = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        val action = actions.first { it.label == label }
        composeRule.runOnIdle { action.action() }
        composeRule.waitForIdle()
    }

    private fun drag(fromTag: String, toTag: String) {
        val fromBounds = composeRule.onNodeWithTag(fromTag).fetchSemanticsNode().boundsInRoot
        val toBounds = composeRule.onNodeWithTag(toTag).fetchSemanticsNode().boundsInRoot
        composeRule.onRoot().performTouchInput {
            down(fromBounds.center)
            advanceEventTime(180L)
            moveTo(Offset(toBounds.center.x, toBounds.center.y))
            advanceEventTime(32L)
            up()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun staleAnswerEchoDoesNotClobberNewerLocalPairs() {
        val item = QuestionItem.Matching(
            id = "stale-echo",
            displayNo = 11,
            stem = "<p>Ghép cặp</p>",
            left = listOf(
                MatchingSideItem("l1", "<p>Mục 1</p>"),
                MatchingSideItem("l2", "<p>Mục 2</p>"),
                MatchingSideItem("l3", "<p>Mục 3</p>"),
            ),
            right = listOf(
                MatchingSideItem("r1", "<p>A</p>"),
                MatchingSideItem("r2", "<p>B</p>"),
                MatchingSideItem("r3", "<p>C</p>"),
                MatchingSideItem("r4", "<p>D</p>"),
            ),
            reuseRight = false,
        )
        var answer by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            QuestionTestHost {
                QuestionView(
                    item = item,
                    answer = answer,
                    mode = QuestionMode.Answering,
                    onAnswer = { emitted.add(it) },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }
        composeRule.waitForIdle()

        click(QuestionTestTags.matchCard("r1"))
        click(QuestionTestTags.matchSlot("l1"))
        click(QuestionTestTags.matchCard("r2"))
        click(QuestionTestTags.matchSlot("l2"))
        assertEquals(2, emitted.size)

        composeRule.runOnIdle { answer = emitted[0] }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 2/3 mục")
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l2"))
            .assert(hasContentDescription("Mục 2, đã ghép b", substring = true))

        click(QuestionTestTags.matchCard("r3"))
        click(QuestionTestTags.matchSlot("l3"))
        assertEquals(3, emitted.size)
        assertEquals(
            MatchingAnswer(linkedMapOf("l1" to "r1", "l2" to "r2", "l3" to "r3")),
            emitted[2],
        )
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 3/3 mục")

        composeRule.runOnIdle { answer = MatchingAnswer(mapOf("l1" to "r4")) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 1/3 mục")
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l1"))
            .assert(hasContentDescription("Mục 1, đã ghép d", substring = true))
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l2"))
            .assert(hasContentDescription("Mục 2, chưa ghép", substring = true))
    }

    @Test
    fun rejectedSaveBeforeLockRevertsDisplayedPairsToAuthoritativeAnswer() {
        val item = QuestionItem.Matching(
            id = "rejected-lock",
            displayNo = 12,
            stem = "<p>Ghép cặp</p>",
            left = listOf(
                MatchingSideItem("l1", "<p>Mục 1</p>"),
                MatchingSideItem("l2", "<p>Mục 2</p>"),
                MatchingSideItem("l3", "<p>Mục 3</p>"),
            ),
            right = listOf(
                MatchingSideItem("r1", "<p>A</p>"),
                MatchingSideItem("r2", "<p>B</p>"),
                MatchingSideItem("r3", "<p>C</p>"),
            ),
            reuseRight = false,
        )
        val authoritative = MatchingAnswer(mapOf("l2" to "r2"))
        var answer by mutableStateOf<AnswerValue?>(authoritative)
        var mode by mutableStateOf<QuestionMode>(QuestionMode.Answering)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            QuestionTestHost {
                QuestionView(
                    item = item,
                    answer = answer,
                    mode = mode,
                    onAnswer = { emitted.add(it) },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }
        composeRule.waitForIdle()

        click(QuestionTestTags.matchCard("r1"))
        click(QuestionTestTags.matchSlot("l1"))
        assertEquals(1, emitted.size)
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 2/3 mục")

        composeRule.runOnIdle { mode = QuestionMode.Locked }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 1/3 mục")
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l1"))
            .assert(hasContentDescription("Mục 1, chưa ghép", substring = true))
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l2"))
            .assert(hasContentDescription("Mục 2, đã ghép b", substring = true))
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1")).assertIsDisplayed()
    }

    @Test
    fun lockWhileLiftedClearsLiveAnnouncementAndRemovesLiveRegion() {
        val item = QuestionItem.Matching(
            id = "lock-live",
            displayNo = 13,
            stem = "<p>Ghép cặp</p>",
            left = listOf(
                MatchingSideItem("l1", "<p>Mục 1</p>"),
                MatchingSideItem("l2", "<p>Mục 2</p>"),
            ),
            right = listOf(
                MatchingSideItem("r1", "<p>A</p>"),
                MatchingSideItem("r2", "<p>B</p>"),
            ),
        )
        var mode by mutableStateOf<QuestionMode>(QuestionMode.Answering)

        composeRule.setContent {
            QuestionTestHost {
                QuestionView(
                    item = item,
                    answer = null,
                    mode = mode,
                )
            }
        }
        composeRule.waitForIdle()

        click(QuestionTestTags.matchCard("r1"))
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1")).assertIsSelected()
        val liveWhileLifted = composeRule.onNodeWithTag(QuestionTestTags.MATCH_LIVE_STATUS)
            .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        assertTrue(liveWhileLifted.contains("Đang cầm"))

        composeRule.runOnIdle { mode = QuestionMode.Locked }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(QuestionTestTags.MATCH_LIVE_STATUS).assertDoesNotExist()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1")).assertIsNotSelected()

        composeRule.runOnIdle { mode = QuestionMode.Answering }
        composeRule.waitForIdle()

        val liveAfterReopen = composeRule.onNodeWithTag(QuestionTestTags.MATCH_LIVE_STATUS)
            .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        assertFalse(liveAfterReopen.contains("Đang cầm"))
    }

    @Test(timeout = 10_000L)
    fun secondFingerDuringDragDoesNotHangAndIsIgnored() {
        val item = QuestionItem.Matching(
            id = "multi-touch",
            displayNo = 14,
            stem = "<p>Ghép cặp</p>",
            left = listOf(
                MatchingSideItem("l1", "<p>Mục 1</p>"),
                MatchingSideItem("l2", "<p>Mục 2</p>"),
            ),
            right = listOf(
                MatchingSideItem("r1", "<p>A</p>"),
                MatchingSideItem("r2", "<p>B</p>"),
            ),
        )
        var answer by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            QuestionTestHost {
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
        composeRule.waitForIdle()

        val card1Center = composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1")).fetchSemanticsNode().boundsInRoot.center
        val card2Center = composeRule.onNodeWithTag(QuestionTestTags.matchCard("r2")).fetchSemanticsNode().boundsInRoot.center
        val slot1Center = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l1")).fetchSemanticsNode().boundsInRoot.center
        val slot2Center = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l2")).fetchSemanticsNode().boundsInRoot.center

        composeRule.onRoot().performTouchInput {
            down(0, card1Center)
            advanceEventTime(180L)
            moveTo(0, card1Center + Offset(0f, 20f))
            down(1, card2Center)
            moveTo(1, slot2Center)
            up(1)
            moveTo(0, slot1Center)
            advanceEventTime(32L)
            up(0)
        }
        composeRule.waitForIdle()

        assertEquals(1, emitted.size)
        assertEquals(MatchingAnswer(mapOf("l1" to "r1")), emitted.single())
    }

    @Test(timeout = 10_000L)
    fun lockMidDragDetachesPointerInputWithoutHangingAndBlocksDrop() {
        val item = QuestionItem.Matching(
            id = "lock-mid-drag-repro",
            displayNo = 16,
            stem = "<p>Ghép cặp</p>",
            left = listOf(
                MatchingSideItem("l1", "<p>Mục 1</p>"),
                MatchingSideItem("l2", "<p>Mục 2</p>"),
            ),
            right = listOf(
                MatchingSideItem("r1", "<p>A</p>"),
                MatchingSideItem("r2", "<p>B</p>"),
            ),
        )
        val initialAnswer = MatchingAnswer(mapOf("l2" to "r2"))
        var answer by mutableStateOf<AnswerValue?>(initialAnswer)
        var mode by mutableStateOf<QuestionMode>(QuestionMode.Answering)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            QuestionTestHost {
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
        composeRule.waitForIdle()

        val card1Center = composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1")).fetchSemanticsNode().boundsInRoot.center
        val slot1Center = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l1")).fetchSemanticsNode().boundsInRoot.center

        composeRule.onRoot().performTouchInput {
            down(card1Center)
            advanceEventTime(180L)
            moveTo(card1Center + Offset(0f, 24f))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_DRAG_OVERLAY).assertIsDisplayed()

        composeRule.runOnIdle { mode = QuestionMode.Locked }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_DRAG_OVERLAY).assertDoesNotExist()
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_LIVE_STATUS).assertDoesNotExist()

        composeRule.onRoot().performTouchInput {
            moveTo(slot1Center)
            up()
        }
        composeRule.waitForIdle()

        assertEquals(0, emitted.size)
        assertEquals(initialAnswer, answer)
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1")).assertIsDisplayed().assertIsNotSelected()
    }

    @Test(timeout = 15_000L)
    fun lazyColumnViewportPreventsFalseAutoScrollAndScrollsAtBottomEdge() {
        val item = QuestionItem.Matching(
            id = "lazy-viewport",
            displayNo = 15,
            stem = "<p>Ghép cặp</p>",
            left = listOf(
                MatchingSideItem("l1", "<p>Mục 1</p>"),
                MatchingSideItem("l2", "<p>Mục 2</p>"),
            ),
            right = listOf(
                MatchingSideItem("r1", "<p>A</p>"),
                MatchingSideItem("r2", "<p>B</p>"),
                MatchingSideItem("r3", "<p>C</p>"),
                MatchingSideItem("r4", "<p>D</p>"),
            ),
        )
        lateinit var listState: LazyListState
        var answer by mutableStateOf<AnswerValue?>(null)

        composeRule.setContent {
            listState = rememberLazyListState()
            QuestionTestHost {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(520.dp)
                        .testTag("lazy_viewport"),
                ) {
                    item {
                        Box(modifier = Modifier.fillMaxWidth().height(200.dp))
                    }
                    item {
                        QuestionView(
                            item = item,
                            answer = answer,
                            mode = QuestionMode.Answering,
                            onAnswer = { answer = it },
                        )
                    }
                    item {
                        Box(modifier = Modifier.fillMaxWidth().height(400.dp))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            runBlocking { listState.scrollToItem(0, 80) }
        }
        composeRule.waitForIdle()
        val initialIndex = listState.firstVisibleItemIndex
        val initialOffset = listState.firstVisibleItemScrollOffset

        val cardBounds = composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1")).fetchSemanticsNode().boundsInRoot
        val topTouchPoint = Offset(cardBounds.center.x, cardBounds.top + 8f)
        composeRule.onRoot().performTouchInput {
            down(topTouchPoint)
            advanceEventTime(180L)
            moveTo(topTouchPoint + Offset(0f, 4f))
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput {
            up()
        }
        composeRule.waitForIdle()

        assertEquals(initialIndex, listState.firstVisibleItemIndex)
        assertEquals(initialOffset, listState.firstVisibleItemScrollOffset)

        val listBounds = composeRule.onNodeWithTag("lazy_viewport").fetchSemanticsNode().boundsInRoot
        val cardBoundsAfter = composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1")).fetchSemanticsNode().boundsInRoot
        composeRule.onRoot().performTouchInput {
            down(cardBoundsAfter.center)
            advanceEventTime(180L)
            moveTo(Offset(cardBoundsAfter.center.x, listBounds.bottom - 12f))
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput {
            up()
        }
        composeRule.waitForIdle()

        assertTrue(
            "Expected auto-scroll at LazyColumn bottom edge, was index=${listState.firstVisibleItemIndex}, offset=${listState.firstVisibleItemScrollOffset}",
            listState.firstVisibleItemIndex > initialIndex || listState.firstVisibleItemScrollOffset > initialOffset,
        )
    }

    @Test
    fun conflatedRoundTripEchoDoesNotSwallowSubsequentExternalUpdate() {
        val item = QuestionItem.Matching(
            id = "conflated-round-trip",
            displayNo = 17,
            stem = "<p>Ghép cặp</p>",
            left = listOf(
                MatchingSideItem("l1", "<p>Mục 1</p>"),
                MatchingSideItem("l2", "<p>Mục 2</p>"),
                MatchingSideItem("l3", "<p>Mục 3</p>"),
            ),
            right = listOf(
                MatchingSideItem("r1", "<p>A</p>"),
                MatchingSideItem("r2", "<p>B</p>"),
                MatchingSideItem("r3", "<p>C</p>"),
                MatchingSideItem("r4", "<p>D</p>"),
            ),
            reuseRight = false,
        )
        var answer by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            QuestionTestHost {
                QuestionView(
                    item = item,
                    answer = answer,
                    mode = QuestionMode.Answering,
                    onAnswer = { emitted.add(it) },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }
        composeRule.waitForIdle()

        click(QuestionTestTags.matchCard("r1"))
        click(QuestionTestTags.matchSlot("l1"))
        click(QuestionTestTags.matchCard("r2"))
        click(QuestionTestTags.matchSlot("l2"))
        click(QuestionTestTags.matchClear("l2"))
        assertEquals(3, emitted.size)
        val stateA = emitted[0]
        val stateB = emitted[1]
        assertEquals(stateA, emitted[2])

        composeRule.runOnIdle { answer = stateA }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 1/3 mục")

        composeRule.runOnIdle { answer = stateB }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 2/3 mục")
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l1"))
            .assert(hasContentDescription("Mục 1, đã ghép a", substring = true))
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l2"))
            .assert(hasContentDescription("Mục 2, đã ghép b", substring = true))
    }

    @Test
    fun unEchoedEditsBeyondQueueCapStillSyncWithLaterExternalAnswer() {
        val item = QuestionItem.Matching(
            id = "queue-cap",
            displayNo = 18,
            stem = "<p>Ghép cặp</p>",
            left = listOf(
                MatchingSideItem("l1", "<p>Mục 1</p>"),
                MatchingSideItem("l2", "<p>Mục 2</p>"),
                MatchingSideItem("l3", "<p>Mục 3</p>"),
            ),
            right = listOf(
                MatchingSideItem("r1", "<p>A</p>"),
                MatchingSideItem("r2", "<p>B</p>"),
                MatchingSideItem("r3", "<p>C</p>"),
                MatchingSideItem("r4", "<p>D</p>"),
            ),
            reuseRight = false,
        )
        var answer by mutableStateOf<AnswerValue?>(null)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            QuestionTestHost {
                QuestionView(
                    item = item,
                    answer = answer,
                    mode = QuestionMode.Answering,
                    onAnswer = { emitted.add(it) },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }
        composeRule.waitForIdle()

        repeat(10) {
            click(QuestionTestTags.matchCard("r1"))
            click(QuestionTestTags.matchSlot("l1"))
            click(QuestionTestTags.matchClear("l1"))
        }
        click(QuestionTestTags.matchCard("r4"))
        click(QuestionTestTags.matchSlot("l3"))
        assertEquals(21, emitted.size)

        composeRule.runOnIdle {
            answer = MatchingAnswer(linkedMapOf("l1" to "r2", "l2" to "r3"))
        }
        composeRule.waitForIdle()

        assertEquals(21, emitted.size)
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 2/3 mục")
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l1"))
            .assert(hasContentDescription("Mục 1, đã ghép b", substring = true))
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l2"))
            .assert(hasContentDescription("Mục 2, đã ghép c", substring = true))
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l3"))
            .assert(hasContentDescription("Mục 3, chưa ghép", substring = true))
    }

    @Test
    fun narrow320dpAt200PercentFontScaleFitsWithoutHorizontalOverflow() {
        val item = QuestionItem.Matching(
            id = "narrow-320-200",
            displayNo = 61,
            stem = "<p>Ghép mỗi chất ở cột trái với một ứng dụng phù hợp ở cột phải.</p>",
            left = listOf(
                MatchingSideItem("m1", "<p>Dung dịch H₂SO₄ đặc</p>"),
                MatchingSideItem("m2", "<p>NaHCO₃</p>"),
                MatchingSideItem("m3", "<p>Thạch cao nung CaSO₄·H₂O</p>"),
            ),
            right = listOf(
                MatchingSideItem("o1", "<p>Sản xuất phân supephotphat</p>"),
                MatchingSideItem("o2", "<p>Làm khô một số khí ẩm</p>"),
                MatchingSideItem("o3", "<p>Bó bột khi gãy xương</p>"),
                MatchingSideItem("o4", "<p>Làm thuốc giảm đau dạ dày</p>"),
            ),
            reuseRight = false,
        )
        val initialAnswer = MatchingAnswer(mapOf("m1" to "o1"))
        lateinit var hScroll: ScrollState

        composeRule.setContent {
            val base = LocalDensity.current
            hScroll = rememberScrollState()
            val vScroll = rememberScrollState()
            CompositionLocalProvider(
                LocalDensity provides Density(base.density, fontScale = 2.0f),
                LocalFormulaEngine provides SourceBoxFormulaEngine(),
            ) {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    Box(modifier = Modifier.horizontalScroll(hScroll)) {
                        Box(modifier = Modifier.verticalScroll(vScroll)) {
                            Box(
                                modifier = Modifier
                                    .width(320.dp)
                                    .background(Thi360Theme.colors.bgPage)
                                    .padding(12.dp),
                            ) {
                                QuestionView(
                                    item = item,
                                    answer = initialAnswer,
                                    mode = QuestionMode.Answering,
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val rootNode = composeRule.onNodeWithTag(QuestionTestTags.FRAME_ROOT).fetchSemanticsNode()
        val rootLeft = rootNode.positionInRoot.x
        val rootRight = rootLeft + rootNode.size.width
        val maxWidthPx = with(composeRule.density) { 320.dp.toPx() } + 1f
        val minTargetPx = with(composeRule.density) { 48.dp.toPx() } - 0.5f

        assertTrue("Expected root width <= 320dp, got ${rootNode.size.width}", rootNode.size.width <= maxWidthPx)
        assertEquals(0, hScroll.maxValue)

        val interactiveTags = listOf(
            QuestionTestTags.matchCard("o2"),
            QuestionTestTags.matchCard("o3"),
            QuestionTestTags.matchCard("o4"),
            QuestionTestTags.matchSlot("m1"),
            QuestionTestTags.matchSlot("m2"),
            QuestionTestTags.matchSlot("m3"),
            QuestionTestTags.matchClear("m1"),
        )
        for (tag in interactiveTags) {
            composeRule.onNodeWithTag(tag).performScrollTo()
            composeRule.waitForIdle()
            val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
            val bounds = node.boundsInRoot
            assertTrue("$tag not visible after scroll: $bounds", bounds.width > 0f && bounds.height > 0f)
            assertTrue("$tag overflowed left: ${bounds.left} < $rootLeft", bounds.left >= rootLeft - 1f)
            assertTrue("$tag overflowed right: ${bounds.right} > $rootRight", bounds.right <= rootRight + 1f)
            assertTrue("$tag height < 48dp: ${bounds.height} < $minTargetPx", bounds.height >= minTargetPx)
            assertTrue("$tag width < 48dp: ${bounds.width} < $minTargetPx", bounds.width >= minTargetPx)
        }
    }

    @Test
    fun tabletWideLayoutViaForcedSizePlacesTrayRightOfSlots() {
        val item = QuestionItem.Matching(
            id = "tablet-forced",
            displayNo = 62,
            stem = "<p>Ghép cặp.</p>",
            left = listOf(
                MatchingSideItem("m1", "<p>Mục 1</p>"),
                MatchingSideItem("m2", "<p>Mục 2</p>"),
                MatchingSideItem("m3", "<p>Mục 3</p>"),
            ),
            right = listOf(
                MatchingSideItem("o1", "<p>A</p>"),
                MatchingSideItem("o2", "<p>B</p>"),
                MatchingSideItem("o3", "<p>C</p>"),
                MatchingSideItem("o4", "<p>D</p>"),
            ),
            reuseRight = false,
        )

        composeRule.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(960.dp, 800.dp)),
            ) {
                CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                    Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Thi360Theme.colors.bgPage)
                                .padding(24.dp),
                        ) {
                            QuestionView(
                                item = item,
                                answer = null,
                                mode = QuestionMode.Answering,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val slotsBounds = composeRule.onNodeWithTag(QuestionTestTags.MATCH_SLOTS).fetchSemanticsNode().boundsInRoot
        val trayBounds = composeRule.onNodeWithTag(QuestionTestTags.MATCH_TRAY).fetchSemanticsNode().boundsInRoot
        val rootBounds = composeRule.onNodeWithTag(QuestionTestTags.FRAME_ROOT).fetchSemanticsNode().boundsInRoot

        assertTrue(slotsBounds.width > 0f)
        assertTrue(trayBounds.width > 0f)
        assertTrue(
            "Expected tray to sit to the right of slots (tray.left=${trayBounds.left}, slots.right=${slotsBounds.right})",
            trayBounds.left >= slotsBounds.right - 2f,
        )
        assertTrue(trayBounds.right <= rootBounds.right + 1f)
    }
}
