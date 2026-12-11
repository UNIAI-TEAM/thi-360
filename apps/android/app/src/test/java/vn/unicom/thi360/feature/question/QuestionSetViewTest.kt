package vn.unicom.thi360.feature.question

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.generated.model.AnswerValue
import vn.unicom.thi360.core.network.generated.model.ShortAnswerValue
import vn.unicom.thi360.core.network.generated.model.SingleChoiceAnswer
import vn.unicom.thi360.feature.question.model.ChoiceOptionItem
import vn.unicom.thi360.feature.question.model.QuestionItem
import vn.unicom.thi360.feature.question.model.QuestionMode
import vn.unicom.thi360.feature.question.ui.QuestionSetPassageSummary
import vn.unicom.thi360.feature.question.ui.QuestionSetStickyHost
import vn.unicom.thi360.feature.question.ui.QuestionSetView
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.feature.richcontent.model.RichParseOptions
import vn.unicom.thi360.feature.richcontent.parser.RichHtmlParser

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h720dp-xhdpi")
class QuestionSetViewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun switchesBetweenSingleAndTwoColumnPreservingDraftAndEmitsChildItemIds() {
        val sample = QuestionSamplesLoader.loadByKey("set")
        val setItem = sample.item as QuestionItem.QuestionSet
        var containerWidthDp by mutableStateOf(360)
        var answers by mutableStateOf<Map<String, AnswerValue>>(emptyMap())
        val emittedIds = mutableListOf<String>()
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            QuestionTestHost {
                Box(
                    modifier = Modifier
                        .width(containerWidthDp.dp)
                        .fillMaxHeight()
                        .let { mod ->
                            if (containerWidthDp < 840) mod.verticalScroll(rememberScrollState()) else mod
                        },
                ) {
                    QuestionSetView(
                        item = setItem,
                        answers = answers,
                        mode = QuestionMode.Answering,
                        onAnswer = { childId, value ->
                            emittedIds.add(childId)
                            answers = answers + (childId to value)
                        },
                    )
                }
            }
        }

        composeRule.onNodeWithTag(QuestionTestTags.SET_SINGLE_COLUMN).assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.choiceOption("s1"))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals("demo-set-a", emittedIds.last())
        assertEquals(SingleChoiceAnswer("s1"), answers["demo-set-a"])

        val inputBeforeSwitch = findFirstEditText(rootView!!)!!
        composeRule.runOnIdle {
            inputBeforeSwitch.setText("2148,6")
        }
        composeRule.waitForIdle()
        assertEquals("demo-set-b", emittedIds.last())
        assertEquals(ShortAnswerValue("2148,6"), answers["demo-set-b"])
        assertTrue(emittedIds.none { it == setItem.id })

        containerWidthDp = 880
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(QuestionTestTags.SET_TWO_COLUMN).assertIsDisplayed()
        val passageBounds = composeRule.onNodeWithTag(QuestionTestTags.SET_PASSAGE_PANE)
            .fetchSemanticsNode().boundsInRoot
        val childrenBounds = composeRule.onNodeWithTag(QuestionTestTags.SET_CHILDREN_PANE)
            .fetchSemanticsNode().boundsInRoot
        assertTrue(passageBounds.right <= childrenBounds.left + 1f)

        assertEquals(SingleChoiceAnswer("s1"), answers["demo-set-a"])
        assertEquals(ShortAnswerValue("2148,6"), answers["demo-set-b"])
        val inputAfterSwitch = findFirstEditText(rootView)
        assertEquals("2148,6", inputAfterSwitch?.text?.toString())
    }

    @Test
    fun twoColumnPassageStaysPinnedWhenOuterSheetScrollsAndScrollsIndependently() {
        val longPassage = (1..24).joinToString("") { idx ->
            "<p>Đoạn ngữ liệu số $idx trình bày bảng số liệu thí nghiệm vật lý chi tiết qua nhiều mốc thời gian đo khác nhau.</p>"
        }
        val tallChildren = (1..5).map { idx ->
            QuestionItem.SingleChoice(
                id = "sticky-child-$idx",
                displayNo = 30 + idx,
                stem = "<p>Câu hỏi con số $idx dựa trên ngữ liệu ở khung bên trái?</p>",
                options = listOf(
                    ChoiceOptionItem("c$idx-o1", "<p>Phương án A cho câu $idx</p>"),
                    ChoiceOptionItem("c$idx-o2", "<p>Phương án B cho câu $idx</p>"),
                    ChoiceOptionItem("c$idx-o3", "<p>Phương án C cho câu $idx</p>"),
                    ChoiceOptionItem("c$idx-o4", "<p>Phương án D cho câu $idx</p>"),
                ),
            )
        }
        val setItem = QuestionItem.QuestionSet(
            id = "sticky-set",
            displayNo = 31,
            stem = "<p>Đọc ngữ liệu và trả lời các câu 31–35.</p>",
            passage = longPassage,
            children = tallChildren,
        )

        lateinit var sheetScroll: androidx.compose.foundation.ScrollState
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            sheetScroll = rememberScrollState()
            scope = rememberCoroutineScope()
            QuestionTestHost {
                Column(
                    modifier = Modifier
                        .width(880.dp)
                        .height(520.dp)
                        .verticalScroll(sheetScroll)
                        .testTag("outer_exam_sheet"),
                ) {
                    QuestionSetView(
                        item = setItem,
                        answers = emptyMap(),
                        mode = QuestionMode.Answering,
                    )
                    Spacer(modifier = Modifier.height(600.dp))
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.SET_TWO_COLUMN).assertIsDisplayed()

        val sheetBounds = composeRule.onNodeWithTag("outer_exam_sheet")
            .fetchSemanticsNode().boundsInWindow
        assertTrue("Expected outer sheet to be scrollable", sheetScroll.maxValue > 800)

        val midScroll = 700
        composeRule.runOnIdle {
            scope.launch { sheetScroll.scrollTo(midScroll) }
        }
        composeRule.waitForIdle()

        val passageMid = composeRule.onNodeWithTag(QuestionTestTags.SET_PASSAGE_PANE)
            .fetchSemanticsNode().boundsInWindow
        assertTrue(
            "Expected sticky passage top (${passageMid.top}) pinned near viewport top (${sheetBounds.top})",
            passageMid.top >= sheetBounds.top - 2f && passageMid.top <= sheetBounds.top + 12f,
        )
        assertTrue(
            "Expected sticky passage to fit inside viewport (${passageMid.bottom} <= ${sheetBounds.bottom + 2f})",
            passageMid.bottom <= sheetBounds.bottom + 2f,
        )

        val childrenBeforePassageScroll = composeRule.onNodeWithTag(QuestionTestTags.SET_CHILDREN_PANE)
            .fetchSemanticsNode().boundsInWindow
        composeRule.onNodeWithTag(QuestionTestTags.SET_PASSAGE_PANE)
            .performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        val childrenAfterPassageScroll = composeRule.onNodeWithTag(QuestionTestTags.SET_CHILDREN_PANE)
            .fetchSemanticsNode().boundsInWindow
        assertTrue(
            "Scrolling inside passage pane must not move child questions",
            abs(childrenAfterPassageScroll.top - childrenBeforePassageScroll.top) <= 1f,
        )

        composeRule.runOnIdle {
            scope.launch { sheetScroll.scrollTo(sheetScroll.maxValue) }
        }
        composeRule.waitForIdle()

        val passageAtEnd = composeRule.onNodeWithTag(QuestionTestTags.SET_PASSAGE_PANE)
            .fetchSemanticsNode().boundsInWindow
        val twoColAtEnd = composeRule.onNodeWithTag(QuestionTestTags.SET_TWO_COLUMN)
            .fetchSemanticsNode().boundsInWindow
        assertTrue(
            "Sticky passage must clamp cleanly within two-column row bottom (${passageAtEnd.bottom} <= ${twoColAtEnd.bottom + 2f})",
            passageAtEnd.bottom <= twoColAtEnd.bottom + 2f,
        )
    }

    @Test
    fun passageBlanksFollowChildDisplayNoWithFallback() {
        val child1 = QuestionItem.SingleChoice(
            id = "c-31",
            displayNo = 31,
            stem = "<p>Câu 31</p>",
            options = listOf(ChoiceOptionItem("a", "<p>A</p>")),
        )
        val child2 = QuestionItem.SingleChoice(
            id = "c-35",
            displayNo = 35,
            stem = "<p>Câu 35</p>",
            options = listOf(ChoiceOptionItem("b", "<p>B</p>")),
        )
        val setItem = QuestionItem.QuestionSet(
            id = "set-blanks",
            displayNo = 31,
            stem = "",
            passage = """<p>A <span class="blank" data-blank="1"></span> B <span class="blank" data-blank="2"></span> C <span class="blank" data-blank="3"></span></p>""",
            children = listOf(child1, child2),
        )

        composeRule.setContent {
            QuestionTestHost {
                QuestionSetView(
                    item = setItem,
                    answers = emptyMap(),
                    mode = QuestionMode.Answering,
                )
            }
        }
        composeRule.waitForIdle()

        val passageNode = composeRule.onNodeWithTag(QuestionTestTags.SET_PASSAGE_PANE)
            .fetchSemanticsNode()
        val combinedText = buildString {
            fun walk(node: androidx.compose.ui.semantics.SemanticsNode) {
                node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)
                    ?.forEach { append(it).append(' ') }
                node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)
                    ?.forEach { append(it.text).append(' ') }
                node.children.forEach { walk(it) }
            }
            walk(passageNode)
        }
        assertTrue("Expected blank (31) ____ in '$combinedText'", combinedText.contains("(31) ____"))
        assertTrue("Expected blank (35) ____ in '$combinedText'", combinedText.contains("(35) ____"))
        assertTrue("Expected fallback blank (33) ____ in '$combinedText'", combinedText.contains("(33) ____"))
    }

    @Test
    fun passageBlanksHonorExplicitBlankNumbersWhenChildrenAreSliced() {
        val child2 = QuestionItem.SingleChoice(
            id = "c-32",
            displayNo = 32,
            stem = "<p>Câu 32</p>",
            options = listOf(ChoiceOptionItem("b", "<p>B</p>")),
        )
        val setItem = QuestionItem.QuestionSet(
            id = "set-sliced",
            displayNo = 31,
            stem = "",
            passage = """<p>A <span class="blank" data-blank="1"></span> B <span class="blank" data-blank="2"></span></p>""",
            children = listOf(child2),
            blankNumbers = listOf(31, 32),
        )

        composeRule.setContent {
            QuestionTestHost {
                QuestionSetView(
                    item = setItem,
                    answers = emptyMap(),
                    mode = QuestionMode.Answering,
                )
            }
        }
        composeRule.waitForIdle()

        val passageNode = composeRule.onNodeWithTag(QuestionTestTags.SET_PASSAGE_PANE)
            .fetchSemanticsNode()
        val combinedText = buildString {
            fun walk(node: androidx.compose.ui.semantics.SemanticsNode) {
                node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)
                    ?.forEach { append(it).append(' ') }
                node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)
                    ?.forEach { append(it.text).append(' ') }
                node.children.forEach { walk(it) }
            }
            walk(passageNode)
        }
        assertTrue("Expected blank (31) ____ in '$combinedText'", combinedText.contains("(31) ____"))
        assertTrue("Expected blank (32) ____ in '$combinedText'", combinedText.contains("(32) ____"))
    }

    @Test
    fun narrowSingleColumnShowsStickyStripExpandsCollapsesOnKeyboardAndAvoidsDuplicateAttachments() {
        val longPassage = (1..12).joinToString("") { idx ->
            "<p>Đoạn dẫn thứ $idx trình bày dữ liệu nghiên cứu về năng lượng tái tạo và hiệu suất pin mặt trời.</p>"
        }
        val tallChildren = (1..6).map { idx ->
            QuestionItem.SingleChoice(
                id = "narrow-child-$idx",
                displayNo = idx,
                stem = "<p>Câu hỏi con số $idx dựa vào đoạn dẫn chung?</p>",
                options = listOf(
                    ChoiceOptionItem("n$idx-a", "<p>Phương án A câu $idx</p>"),
                    ChoiceOptionItem("n$idx-b", "<p>Phương án B câu $idx</p>"),
                    ChoiceOptionItem("n$idx-c", "<p>Phương án C câu $idx</p>"),
                    ChoiceOptionItem("n$idx-d", "<p>Phương án D câu $idx</p>"),
                ),
            )
        }
        val setItem = QuestionItem.QuestionSet(
            id = "narrow-sticky-set",
            displayNo = 1,
            stem = "",
            passage = longPassage,
            children = tallChildren,
        )

        lateinit var sheetScroll: androidx.compose.foundation.ScrollState
        lateinit var scope: CoroutineScope
        var imeVisible by mutableStateOf(false)

        composeRule.setContent {
            sheetScroll = rememberScrollState()
            scope = rememberCoroutineScope()
            QuestionTestHost {
                QuestionSetStickyHost(
                    modifier = Modifier
                        .width(360.dp)
                        .height(640.dp),
                    imeVisibleOverride = imeVisible,
                ) {
                    Column(
                        modifier = Modifier
                            .width(360.dp)
                            .height(640.dp)
                            .verticalScroll(sheetScroll),
                    ) {
                        QuestionSetView(
                            item = setItem,
                            answers = emptyMap(),
                            mode = QuestionMode.Answering,
                            attachments = {
                                Box(modifier = Modifier.height(48.dp).testTag("single_audio_player"))
                            },
                        )
                        Spacer(modifier = Modifier.height(900.dp))
                    }
                }
            }
        }

        composeRule.waitForIdle()
        // At top of passage: sticky bar must not show
        composeRule.onNodeWithTag(QuestionTestTags.SET_STICKY_BAR).assertDoesNotExist()
        assertEquals(1, composeRule.onAllNodesWithTag("single_audio_player").fetchSemanticsNodes().size)

        // Scroll past the inline passage into child questions
        val passageNode = composeRule.onNodeWithTag(QuestionTestTags.SET_PASSAGE_PANE)
            .fetchSemanticsNode()
        val scrollPastPassage = (passageNode.positionInWindow.y + passageNode.size.height + 60f).toInt()
        composeRule.runOnIdle {
            scope.launch { sheetScroll.scrollTo(scrollPastPassage) }
        }
        composeRule.waitForIdle()

        // Collapsed sticky bar appears with label + plain excerpt
        composeRule.onNodeWithTag(QuestionTestTags.SET_STICKY_BAR).assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.SET_STICKY_TOGGLE)
            .assertTextContains("Đoạn dẫn chung", substring = true)
        composeRule.onNodeWithTag(QuestionTestTags.SET_STICKY_EXCERPT, useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Đoạn dẫn thứ 1", substring = true)
        composeRule.onNodeWithTag(QuestionTestTags.SET_STICKY_EXPANDED_BODY).assertDoesNotExist()

        // Tap to expand: shows rich passage, capped at ~50% height, and never creates a second audio player
        composeRule.onNodeWithTag(QuestionTestTags.SET_STICKY_TOGGLE).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.SET_STICKY_EXPANDED_BODY).assertIsDisplayed()
        val expandedHeight = composeRule.onNodeWithTag(QuestionTestTags.SET_STICKY_EXPANDED_BODY)
            .fetchSemanticsNode().boundsInWindow.height
        val hostHeight = composeRule.onNodeWithTag(QuestionTestTags.SET_STICKY_BAR)
            .fetchSemanticsNode().parent!!.boundsInWindow.height
        assertTrue(
            "Expanded passage height ($expandedHeight) must stay within ~55% of viewport ($hostHeight)",
            expandedHeight <= hostHeight * 0.56f,
        )
        assertEquals(
            "Audio/attachments must never be duplicated when sticky passage expands",
            1,
            composeRule.onAllNodesWithTag("single_audio_player").fetchSemanticsNodes().size,
        )

        // Keyboard opens -> automatically collapses expanded passage and hides excerpt
        composeRule.runOnIdle { imeVisible = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.SET_STICKY_EXPANDED_BODY).assertDoesNotExist()
        composeRule.onNodeWithTag(QuestionTestTags.SET_STICKY_EXCERPT, useUnmergedTree = true).assertDoesNotExist()

        // Keyboard closes -> collapsed excerpt returns
        composeRule.runOnIdle { imeVisible = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.SET_STICKY_EXCERPT, useUnmergedTree = true).assertIsDisplayed()

        // Scroll past the end of the question set -> sticky bar disappears
        composeRule.runOnIdle {
            scope.launch { sheetScroll.scrollTo(sheetScroll.maxValue) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(QuestionTestTags.SET_STICKY_BAR).assertDoesNotExist()
    }

    @Test
    fun plainExcerptExtractsFormulasBlanksAndFallsBackForMediaOnly() {
        val docWithFormulaAndBlank = RichHtmlParser.parse(
            """<p>Xét phản ứng <span class="math-inline">\ce{H2 + O2 -> H2O}</span> tại vị trí <span class="blank" data-blank="1"></span>.</p>""",
            RichParseOptions(blankNumbers = listOf(31)),
        )
        val excerpt = QuestionSetPassageSummary.extractPlainExcerpt(
            stemDoc = null,
            passageDoc = docWithFormulaAndBlank,
            blankNumbers = listOf(31),
            fallbackLabel = "Fallback",
        )
        assertTrue("Expected cleaned formula in '$excerpt'", excerpt.contains("H2 + O2"))
        assertTrue("Expected resolved blank (31) ____ in '$excerpt'", excerpt.contains("(31) ____"))

        val imageOnlyDoc = RichHtmlParser.parse(
            """<figure class="image" data-width="full" data-zoom="true"><img src="attempt-asset://00000000-0000-7000-8000-000000000010" alt=""></figure>""",
        )
        val fallback = QuestionSetPassageSummary.extractPlainExcerpt(
            stemDoc = null,
            passageDoc = imageOnlyDoc,
            blankNumbers = emptyList(),
            fallbackLabel = "Đoạn dẫn có công thức hoặc hình ảnh.",
        )
        assertEquals("Đoạn dẫn có công thức hoặc hình ảnh.", fallback)
    }
}
