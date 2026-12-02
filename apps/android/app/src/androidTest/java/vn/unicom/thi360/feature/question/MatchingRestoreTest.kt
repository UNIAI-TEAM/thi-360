package vn.unicom.thi360.feature.question

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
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

@RunWith(AndroidJUnit4::class)
class MatchingRestoreTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun sampleItem(): QuestionItem.Matching = QuestionItem.Matching(
        id = "restore-match",
        displayNo = 7,
        stem = "<p>Ghép đúng cặp.</p>",
        left = listOf(
            MatchingSideItem("m1", "<p>Mục 1</p>"),
            MatchingSideItem("m2", "<p>Mục 2</p>"),
            MatchingSideItem("m3", "<p>Mục 3</p>"),
            MatchingSideItem("m4", "<p>Mục 4</p>"),
        ),
        right = listOf(
            MatchingSideItem("o1", "<p>Lựa chọn A</p>"),
            MatchingSideItem("o2", "<p>Lựa chọn B</p>"),
            MatchingSideItem("o3", "<p>Lựa chọn C</p>"),
            MatchingSideItem("o4", "<p>Lựa chọn D</p>"),
        ),
        reuseRight = false,
    )

    private val matchingAnswerSaver: Saver<MatchingAnswer?, String> = Saver(
        save = { it?.let { AnswerValues.encodeToJson(it) }.orEmpty() },
        restore = { raw ->
            if (raw.isEmpty()) null else AnswerValues.decodeFromJson(raw) as? MatchingAnswer
        },
    )

    @Test
    fun stateRestorationTesterPreservesSavedPairsAndLiftedWithoutExtraOnAnswer() {
        val item = sampleItem()
        val restorationTester = StateRestorationTester(composeRule)
        val emitted = mutableListOf<AnswerValue>()

        restorationTester.setContent {
            var savedAnswer by rememberSaveable(stateSaver = matchingAnswerSaver) {
                mutableStateOf<MatchingAnswer?>(null)
            }
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Thi360Theme.colors.bgPage)
                            .padding(16.dp),
                    ) {
                        QuestionView(
                            item = item,
                            answer = savedAnswer,
                            mode = QuestionMode.Answering,
                            onAnswer = {
                                savedAnswer = it as MatchingAnswer
                                emitted.add(it)
                            },
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1")).performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m1")).performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o2")).performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m2")).performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o3")).performClick()
        composeRule.waitForIdle()

        assertEquals(2, emitted.size)
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 2/4 mục")
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o3")).assertIsSelected()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        assertEquals(2, emitted.size)
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 2/4 mục")
        composeRule.onNodeWithTag(QuestionTestTags.matchClear("m1")).assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.matchClear("m2")).assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.matchTrayPlaceholder("o1")).assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.matchTrayPlaceholder("o2")).assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o3")).assertIsSelected()
    }

    @Test
    fun processDeathRestoreFromSavedAnswerPreservesPairsWithoutExtraOnAnswer() {
        val item = sampleItem()
        var persistedJson = ""
        var restoredAnswer by mutableStateOf<MatchingAnswer?>(null)
        var processEpoch by mutableIntStateOf(0)
        val emitted = mutableListOf<AnswerValue>()

        composeRule.setContent {
            key(processEpoch) {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Thi360Theme.colors.bgPage)
                                .padding(16.dp),
                        ) {
                            QuestionView(
                                item = item,
                                answer = restoredAnswer,
                                mode = QuestionMode.Answering,
                                onAnswer = {
                                    val ans = it as MatchingAnswer
                                    restoredAnswer = ans
                                    persistedJson = AnswerValues.encodeToJson(ans)
                                    emitted.add(ans)
                                },
                            )
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1")).performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m1")).performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o4")).performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m3")).performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o2")).performClick()
        composeRule.waitForIdle()
        assertEquals(2, emitted.size)

        composeRule.runOnIdle {
            restoredAnswer = AnswerValues.decodeFromJson(persistedJson) as MatchingAnswer
            processEpoch += 1
        }
        composeRule.waitForIdle()

        assertEquals(2, emitted.size)
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 2/4 mục")
        composeRule.onNodeWithTag(QuestionTestTags.matchClear("m1")).assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.matchClear("m3")).assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.matchTrayPlaceholder("o1")).assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.matchTrayPlaceholder("o4")).assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o2")).assertIsDisplayed().assertIsNotSelected()
    }
}
