package vn.unicom.thi360.feature.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.generated.model.AttemptPartStateView
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.SingleChoiceAnswer
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.attemptengine.AnswerSyncStatus
import vn.unicom.thi360.feature.attemptengine.EnginePosition
import vn.unicom.thi360.feature.attemptengine.LocalAnswer
import vn.unicom.thi360.feature.attemptengine.PartSelection

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class PartTabsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun sequentialEnforcesD10LabelsAndShowsProgressLive() {
        val base = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("in-progress-per-part"))
        val parts = PartSelection.sortedParts(base)
        require(parts.size >= 3)
        val closedPart = parts[0].copy(state = AttemptPartStateView.State.CLOSED)
        val openPart = parts[1].copy(state = AttemptPartStateView.State.OPEN)
        val pendingPart = parts[2].copy(state = AttemptPartStateView.State.PENDING)
        val attempt = base.copy(
            navigationMode = AttemptStateResponse.NavigationMode.SEQUENTIAL,
            parts = listOf(closedPart, openPart, pendingPart),
        )
        val openLeaves = PartSelection.leafItems(openPart)
        val firstOpenLeafId = openLeaves.firstOrNull()?.itemId

        var engineState by mutableStateOf(
            PlayerTestFixtures.activeEngineState(
                attempt = attempt,
                positionOverride = EnginePosition(openPart.partId!!, firstOpenLeafId),
            ),
        )

        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = attempt.attemptId.toString(),
                    engineState = engineState,
                    localUi = PlayerLocalUi(),
                )
            }
        }

        // D-10: CLOSED tab does NOT visibly display "Đã hoàn thành" text, but TalkBack reads it.
        assertEquals(0, composeRule.onAllNodesWithText("Đã hoàn thành").fetchSemanticsNodes().size)
        val closedNode = composeRule.onNodeWithTag(PlayerTestTags.partTab(closedPart.partId!!.toString()))
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val closedA11y = closedNode.config.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ").orEmpty()
        assertTrue("Expected TalkBack to announce closed state: $closedA11y", closedA11y.contains("Đã hoàn thành"))

        // D-10: OPEN tab shows answered/total count and does NOT visibly show "Đang làm".
        assertEquals(0, composeRule.onAllNodesWithText("Đang làm").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag(PlayerTestTags.partTabProgress(openPart.partId.toString()), useUnmergedTree = true)
            .assertTextContains("0/${openLeaves.size} câu")

        if (firstOpenLeafId != null) {
            composeRule.runOnIdle {
                engineState = engineState.copy(
                    answers = engineState.answers + (
                        firstOpenLeafId to LocalAnswer(
                            value = SingleChoiceAnswer("opt-1"),
                            seq = 1L,
                            flagged = false,
                            sync = AnswerSyncStatus.Saved,
                        )
                        ),
                )
            }
            composeRule.onNodeWithTag(PlayerTestTags.partTabProgress(openPart.partId.toString()), useUnmergedTree = true)
                .assertTextContains("1/${openLeaves.size} câu")
        }

        // PENDING tab shows locked label and tabs are display-only in SEQUENTIAL mode.
        val pendingId = pendingPart.partId!!
        val closedId = closedPart.partId
        composeRule.onNodeWithTag(PlayerTestTags.partTabState(pendingId.toString()), useUnmergedTree = true)
            .assertTextContains("Đã khóa")
        assertFalse(hasClickAction().matches(composeRule.onNodeWithTag(PlayerTestTags.partTab(pendingId.toString())).fetchSemanticsNode()))
        assertFalse(hasClickAction().matches(composeRule.onNodeWithTag(PlayerTestTags.partTab(closedId.toString())).fetchSemanticsNode()))
    }

    @Test
    fun freeNavigationHidesPartTabsAndRendersAllPartsOnOneScreen() {
        val base = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("in-progress-per-part"))
        val parts = PartSelection.sortedParts(base)
        val p1 = parts[0].copy(state = AttemptPartStateView.State.OPEN)
        val p2 = parts[1].copy(state = AttemptPartStateView.State.OPEN)
        val attempt = base.copy(
            navigationMode = AttemptStateResponse.NavigationMode.FREE,
            parts = listOf(p1, p2),
        )

        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = attempt.attemptId.toString(),
                    engineState = PlayerTestFixtures.activeEngineState(
                        attempt = attempt,
                        positionOverride = EnginePosition(p1.partId!!, PartSelection.leafItems(p1).first().itemId),
                    ),
                    localUi = PlayerLocalUi(),
                )
            }
        }

        composeRule.onNodeWithTag(PlayerTestTags.PART_TABS).assertDoesNotExist()
        composeRule.onNodeWithTag(PlayerTestTags.partHeader(p1.partId!!.toString())).assertIsDisplayed()
    }

    @Test
    fun sequentialResolvesChosenNamePartCodeAndOrdFallback() {
        val base = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("in-progress-per-part"))
        val metadata = PlayerTestFixtures.partChoiceMetadata("per-part")
        val parts = PartSelection.sortedParts(base)
        require(parts.size >= 3)
        val chosenOption = metadata.choices.first().options!!.first()
        val p1 = parts[0].copy(
            state = AttemptPartStateView.State.OPEN,
            partName = "",
            partCode = "MATH-CODE",
        )
        val p2 = parts[1].copy(
            state = AttemptPartStateView.State.AWAITING_CHOICE,
            partName = "",
            partCode = "",
        )
        val p3 = parts[2].copy(
            state = AttemptPartStateView.State.SKIPPED,
            choice = mapOf("optionCode" to JsonPrimitive(chosenOption.code!!)),
        )
        val attempt = base.copy(
            navigationMode = AttemptStateResponse.NavigationMode.SEQUENTIAL,
            parts = listOf(p1, p2, p3),
        )

        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = attempt.attemptId.toString(),
                    engineState = PlayerTestFixtures.activeEngineState(
                        attempt = attempt,
                        positionOverride = EnginePosition(p1.partId!!, null),
                    ),
                    localUi = PlayerLocalUi(),
                    partChoiceLoad = LoadState.Loaded(metadata),
                )
            }
        }

        composeRule.onNodeWithTag(PlayerTestTags.partTab(p1.partId!!.toString()))
            .assertTextContains("MATH-CODE", substring = true)
        composeRule.onNodeWithTag(PlayerTestTags.partTab(p2.partId!!.toString()))
            .assertTextContains("#2", substring = true)
        composeRule.onNodeWithTag(PlayerTestTags.partTab(p3.partId!!.toString()))
            .assertTextContains(chosenOption.name!!, substring = true)
    }
}
