package vn.unicom.thi360.feature.question

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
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
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.generated.model.AnswerValue
import vn.unicom.thi360.core.network.generated.model.MatchingAnswer
import vn.unicom.thi360.feature.question.logic.AnswerValues
import vn.unicom.thi360.feature.question.model.MatchingSideItem
import vn.unicom.thi360.feature.question.model.QuestionItem
import vn.unicom.thi360.feature.question.model.QuestionMode
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.feature.question.ui.QuestionView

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
}
