package vn.unicom.thi360.feature.question

import android.app.UiAutomation
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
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

    @Test(timeout = 60_000L)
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

    @Test(timeout = 60_000L)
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

    @Test(timeout = 60_000L)
    fun activityRecreatePreservesSavedPairsWithoutExtraOnAnswer() {
        val item = sampleItem()
        var persistedJson = ""
        val emitted = mutableListOf<AnswerValue>()
        val beforeActivity = currentActivity()

        mountMatchingContent(item = item, initialAnswer = null) { ans ->
            persistedJson = AnswerValues.encodeToJson(ans)
            emitted.add(ans)
        }

        pairByTwoTap("o1", "m1")
        pairByTwoTap("o3", "m2")
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).performScrollTo()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o4")).performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(2, emitted.size)
        assertTrue(persistedJson.isNotEmpty())
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 2/4 mục")
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o4")).assertIsSelected()

        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()

        val recreatedActivity = currentActivity()
        assertNotSame(beforeActivity, recreatedActivity)

        val restoredAnswer = AnswerValues.decodeFromJson(persistedJson) as MatchingAnswer
        mountMatchingContent(item = item, initialAnswer = restoredAnswer) { ans ->
            persistedJson = AnswerValues.encodeToJson(ans)
            emitted.add(ans)
        }
        composeRule.waitForIdle()

        assertRestoredMatchingState(expectedEmittedCount = 2, emitted = emitted)

        pairByTwoTap("o2", "m3")
        assertEquals(3, emitted.size)
        assertEquals(
            MatchingAnswer(linkedMapOf("m1" to "o1", "m2" to "o3", "m3" to "o2")),
            emitted.last(),
        )
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER)
            .performScrollTo()
            .assertTextEquals("Đã ghép 3/4 mục")
    }

    @Test(timeout = 60_000L)
    fun orientationChangeLandscapeAndBackToPortraitPreservesSavedPairsWithoutExtraOnAnswer() {
        val item = sampleItem()
        var persistedJson = ""
        val emitted = mutableListOf<AnswerValue>()

        val initialActivity = currentActivity()
        val initialOrientation = initialActivity.resources.configuration.orientation
        val initialRotation = displayRotation(initialActivity)
        val returnFreeze = freezeConstantForSurfaceRotation(initialRotation)
        val rotatedFreeze = if (initialRotation == Surface.ROTATION_0 || initialRotation == Surface.ROTATION_180) {
            UiAutomation.ROTATION_FREEZE_90
        } else {
            UiAutomation.ROTATION_FREEZE_0
        }
        val rotatedOrientation = if (initialOrientation == Configuration.ORIENTATION_PORTRAIT) {
            Configuration.ORIENTATION_LANDSCAPE
        } else {
            Configuration.ORIENTATION_PORTRAIT
        }

        try {
            mountMatchingContent(item = item, initialAnswer = null) { ans ->
                persistedJson = AnswerValues.encodeToJson(ans)
                emitted.add(ans)
            }

            pairByTwoTap("o1", "m1")
            pairByTwoTap("o3", "m2")
            composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).performScrollTo()
            composeRule.onNodeWithTag(QuestionTestTags.matchCard("o4")).performScrollTo().performClick()
            composeRule.waitForIdle()

            assertEquals(2, emitted.size)
            assertTrue(persistedJson.isNotEmpty())
            composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).assertTextEquals("Đã ghép 2/4 mục")

            val rotatedActivity = rotateDisplayAndAwaitRecreate(
                freezeRotation = rotatedFreeze,
                expectedConfigOrientation = rotatedOrientation,
            )
            assertNotSame(initialActivity, rotatedActivity)
            assertEquals(
                rotatedOrientation,
                rotatedActivity.resources.configuration.orientation,
            )

            mountMatchingContent(
                item = item,
                initialAnswer = AnswerValues.decodeFromJson(persistedJson) as MatchingAnswer,
            ) { ans ->
                persistedJson = AnswerValues.encodeToJson(ans)
                emitted.add(ans)
            }
            composeRule.waitForIdle()

            assertRestoredMatchingState(expectedEmittedCount = 2, emitted = emitted)

            val restoredInitialActivity = rotateDisplayAndAwaitRecreate(
                freezeRotation = returnFreeze,
                expectedConfigOrientation = initialOrientation,
            )
            assertNotSame(rotatedActivity, restoredInitialActivity)
            assertEquals(
                initialOrientation,
                restoredInitialActivity.resources.configuration.orientation,
            )

            mountMatchingContent(
                item = item,
                initialAnswer = AnswerValues.decodeFromJson(persistedJson) as MatchingAnswer,
            ) { ans ->
                persistedJson = AnswerValues.encodeToJson(ans)
                emitted.add(ans)
            }
            composeRule.waitForIdle()

            assertRestoredMatchingState(expectedEmittedCount = 2, emitted = emitted)

            pairByTwoTap("o2", "m3")
            assertEquals(3, emitted.size)
            assertEquals(
                MatchingAnswer(linkedMapOf("m1" to "o1", "m2" to "o3", "m3" to "o2")),
                emitted.last(),
            )
            composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER)
                .performScrollTo()
                .assertTextEquals("Đã ghép 3/4 mục")
        } finally {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val currentOrientation = resumedComponentActivity()?.resources?.configuration?.orientation
            if (currentOrientation != null && currentOrientation != initialOrientation) {
                instrumentation.uiAutomation.setRotation(returnFreeze)
                instrumentation.waitForIdleSync()
            }
            instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
            instrumentation.waitForIdleSync()
        }
    }

    private fun mountMatchingContent(
        item: QuestionItem.Matching,
        initialAnswer: MatchingAnswer?,
        onSaved: (MatchingAnswer) -> Unit,
    ) {
        composeRule.setContent {
            var currentAnswer by remember(item.id, initialAnswer) {
                mutableStateOf<AnswerValue?>(initialAnswer)
            }
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Thi360Theme.colors.bgPage)
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                    ) {
                        QuestionView(
                            item = item,
                            answer = currentAnswer,
                            mode = QuestionMode.Answering,
                            onAnswer = { value ->
                                val matching = value as MatchingAnswer
                                currentAnswer = matching
                                onSaved(matching)
                            },
                        )
                    }
                }
            }
        }
    }

    private fun pairByTwoTap(cardId: String, slotId: String) {
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER).performScrollTo()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard(cardId)).performScrollTo().performClick()
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot(slotId)).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun currentActivity(): ComponentActivity {
        var current: ComponentActivity? = null
        composeRule.activityRule.scenario.onActivity { activity ->
            current = activity
        }
        return requireNotNull(current)
    }

    private fun resumedComponentActivityOnMain(): ComponentActivity? =
        ActivityLifecycleMonitorRegistry.getInstance()
            .getActivitiesInStage(Stage.RESUMED)
            .filterIsInstance<ComponentActivity>()
            .lastOrNull()

    private fun resumedComponentActivity(): ComponentActivity? {
        var resumed: ComponentActivity? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            resumed = resumedComponentActivityOnMain()
        }
        return resumed
    }

    private fun displayRotation(activity: ComponentActivity): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display?.rotation ?: Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay.rotation
        }

    private fun freezeConstantForSurfaceRotation(surfaceRotation: Int): Int = when (surfaceRotation) {
        Surface.ROTATION_90 -> UiAutomation.ROTATION_FREEZE_90
        Surface.ROTATION_180 -> UiAutomation.ROTATION_FREEZE_180
        Surface.ROTATION_270 -> UiAutomation.ROTATION_FREEZE_270
        else -> UiAutomation.ROTATION_FREEZE_0
    }

    private fun rotateDisplayAndAwaitRecreate(
        freezeRotation: Int,
        expectedConfigOrientation: Int,
    ): ComponentActivity {
        val before = currentActivity()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assertTrue(
            "UiAutomation.setRotation($freezeRotation) failed",
            instrumentation.uiAutomation.setRotation(freezeRotation),
        )
        val deadline = SystemClock.uptimeMillis() + 10_000L
        var rotated: ComponentActivity? = null
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            val candidate = resumedComponentActivity()
            if (
                candidate != null &&
                candidate !== before &&
                candidate.resources.configuration.orientation == expectedConfigOrientation
            ) {
                rotated = candidate
                break
            }
            Thread.sleep(50L)
        }
        val newActivity = rotated ?: throw AssertionError(
            "Timed out waiting for Activity recreate with orientation=$expectedConfigOrientation",
        )
        instrumentation.waitForIdleSync()
        composeRule.waitForIdle()
        return newActivity
    }

    private fun assertRestoredMatchingState(
        expectedEmittedCount: Int,
        emitted: List<AnswerValue>,
    ) {
        assertEquals(expectedEmittedCount, emitted.size)
        composeRule.onNodeWithTag(QuestionTestTags.MATCH_COUNTER)
            .performScrollTo()
            .assertTextEquals("Đã ghép 2/4 mục")

        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o1")).assertDoesNotExist()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o3")).assertDoesNotExist()
        composeRule.onNodeWithTag(QuestionTestTags.matchTrayPlaceholder("o1"))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.matchTrayPlaceholder("o3"))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o2"))
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotSelected()
        val card4Semantics = composeRule.onNodeWithTag(QuestionTestTags.matchCard("o4"))
            .performScrollTo()
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .config
        if (card4Semantics.getOrNull(SemanticsProperties.Selected) == true) {
            assertEquals(
                "Đang cầm",
                card4Semantics.getOrNull(SemanticsProperties.StateDescription),
            )
        }

        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m1"))
            .performScrollTo()
            .assertIsNotSelected()
            .assert(hasContentDescription("Mục 1, đã ghép a", substring = true))
        composeRule.onNodeWithTag(QuestionTestTags.matchClear("m1"))
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m2"))
            .performScrollTo()
            .assertIsNotSelected()
            .assert(hasContentDescription("Mục 2, đã ghép c", substring = true))
        composeRule.onNodeWithTag(QuestionTestTags.matchClear("m2"))
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m3"))
            .performScrollTo()
            .assertIsNotSelected()
            .assert(hasContentDescription("Mục 3, chưa ghép", substring = true))
        composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m4"))
            .performScrollTo()
            .assertIsNotSelected()
            .assert(hasContentDescription("Mục 4, chưa ghép", substring = true))
    }
}
