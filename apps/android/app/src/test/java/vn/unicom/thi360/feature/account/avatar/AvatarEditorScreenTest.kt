package vn.unicom.thi360.feature.account.avatar

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.view.Window
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.account.AvatarFocus

@RunWith(RobolectricTestRunner::class)
class AvatarEditorScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testBitmap(width: Int, height: Int) =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(40, 120, 180))
        }.asImageBitmap()

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun portraitTalkBackExposesOnlyVerticalActionsValueAndUpdatesOnActionAndDragAndCenter() {
        var currentFocus by mutableStateOf(AvatarFocus(0.5, 0.2))
        var cancelCalls = 0
        var saveCalls = 0

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                AvatarEditorScreen(
                    sourceBitmap = testBitmap(300, 600),
                    focus = currentFocus,
                    saveState = SaveState.Idle(),
                    onDrag = { dx, dy, overflow ->
                        currentFocus = PositionMath.drag(currentFocus, dx, dy, overflow)
                    },
                    onMoveAction = { dir, overflow ->
                        currentFocus = PositionMath.step(currentFocus, dir, overflow)
                    },
                    onCenter = { currentFocus = AvatarFocus.Center },
                    onCancel = { cancelCalls++ },
                    onSave = { saveCalls++ },
                    onRetryReconcile = {},
                )
            }
        }

        val stageNode = composeRule.onNodeWithTag(AvatarEditorTestTags.STAGE).fetchSemanticsNode()
        assertEquals(
            listOf("Khung chỉnh ảnh đại diện"),
            stageNode.config[SemanticsProperties.ContentDescription],
        )
        assertEquals("Ngang 50%, dọc 20%", stageNode.config[SemanticsProperties.StateDescription])

        val actions = stageNode.config[SemanticsActions.CustomActions]
        assertEquals(listOf("Dời ảnh lên", "Dời ảnh xuống"), actions.map { it.label })

        composeRule.runOnIdle {
            assertTrue(actions.first { it.label == "Dời ảnh lên" }.action())
        }
        composeRule.waitForIdle()
        assertEquals(0.25, currentFocus.y, 0.001)
        val afterActionNode = composeRule.onNodeWithTag(AvatarEditorTestTags.STAGE).fetchSemanticsNode()
        assertEquals("Ngang 50%, dọc 25%", afterActionNode.config[SemanticsProperties.StateDescription])

        composeRule.onNodeWithTag(AvatarEditorTestTags.STAGE).performTouchInput {
            swipe(
                start = Offset(centerX, centerY),
                end = Offset(centerX, centerY - 120f),
                durationMillis = 120,
            )
        }
        composeRule.waitForIdle()
        assertTrue("Dragging upward should increase vertical focus y", currentFocus.y > 0.25)

        composeRule.onNodeWithTag(AvatarEditorTestTags.CENTER_BUTTON)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(AvatarFocus.Center, currentFocus)

        composeRule.onNodeWithTag(AvatarEditorTestTags.BACK_BUTTON).assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag(AvatarEditorTestTags.CANCEL_BUTTON).assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).assertHeightIsAtLeast(48.dp)

        composeRule.onNodeWithTag(AvatarEditorTestTags.CANCEL_BUTTON).performClick()
        assertEquals(1, cancelCalls)
        assertEquals(0, saveCalls)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun landscapeTalkBackExposesOnlyHorizontalActionsAndEnglishStringsHaveNoVietnamese() {
        var currentFocus by mutableStateOf(AvatarFocus(0.3, 0.5))

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.EN, themeMode = ThemeMode.DARK)) {
                AvatarEditorScreen(
                    sourceBitmap = testBitmap(600, 300),
                    focus = currentFocus,
                    saveState = SaveState.Idle(),
                    onDrag = { dx, dy, overflow ->
                        currentFocus = PositionMath.drag(currentFocus, dx, dy, overflow)
                    },
                    onMoveAction = { dir, overflow ->
                        currentFocus = PositionMath.step(currentFocus, dir, overflow)
                    },
                    onCenter = { currentFocus = AvatarFocus.Center },
                    onCancel = {},
                    onSave = {},
                    onRetryReconcile = {},
                )
            }
        }

        val stageNode = composeRule.onNodeWithTag(AvatarEditorTestTags.STAGE).fetchSemanticsNode()
        assertEquals(
            listOf("Profile picture adjustment frame"),
            stageNode.config[SemanticsProperties.ContentDescription],
        )
        assertEquals("Horizontal 30%, vertical 50%", stageNode.config[SemanticsProperties.StateDescription])
        val actions = stageNode.config[SemanticsActions.CustomActions]
        assertEquals(listOf("Move image left", "Move image right"), actions.map { it.label })

        composeRule.runOnIdle {
            assertTrue(actions.first { it.label == "Move image right" }.action())
        }
        composeRule.waitForIdle()
        assertEquals(0.25, currentFocus.x, 0.001)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun squareImageHidesCenterButtonDragHintAndCustomActions() {
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                AvatarEditorScreen(
                    sourceBitmap = testBitmap(300, 300),
                    focus = AvatarFocus.Center,
                    saveState = SaveState.Idle(),
                    onDrag = { _, _, _ -> },
                    onMoveAction = { _, _ -> },
                    onCenter = {},
                    onCancel = {},
                    onSave = {},
                    onRetryReconcile = {},
                )
            }
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.DESCRIPTION)
            .assertTextContains("Ảnh đã vừa khung, không cần chỉnh thêm.")
        composeRule.onNodeWithTag(AvatarEditorTestTags.DRAG_HINT).assertDoesNotExist()
        composeRule.onNodeWithTag(AvatarEditorTestTags.CENTER_BUTTON).assertDoesNotExist()
        val stageNode = composeRule.onNodeWithTag(AvatarEditorTestTags.STAGE).fetchSemanticsNode()
        assertFalse(SemanticsActions.CustomActions in stageNode.config)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun savingStateLocksAllControlsAndBlocksBackWhileUnknownShowsRetry() {
        var state by mutableStateOf<SaveState>(SaveState.Saving)
        var cancelCalls = 0
        var retryCalls = 0
        var backDispatcher: OnBackPressedDispatcher? = null

        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                AvatarEditorScreen(
                    sourceBitmap = testBitmap(300, 600),
                    focus = AvatarFocus(0.5, 0.2),
                    saveState = state,
                    onDrag = { _, _, _ -> },
                    onMoveAction = { _, _ -> },
                    onCenter = {},
                    onCancel = { cancelCalls++ },
                    onSave = {},
                    onRetryReconcile = { retryCalls++ },
                )
            }
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.DESCRIPTION).assertTextContains("Đang lưu vị trí ảnh…")
        composeRule.onNodeWithTag(AvatarEditorTestTags.BACK_BUTTON).assertIsNotEnabled()
        composeRule.onNodeWithTag(AvatarEditorTestTags.CANCEL_BUTTON).assertIsNotEnabled()
        composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).assertIsNotEnabled()
        composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_PROGRESS).assertIsDisplayed()
        composeRule.onNodeWithTag(AvatarEditorTestTags.CENTER_BUTTON).assertIsNotEnabled()
        composeRule.onNodeWithTag(AvatarEditorTestTags.DRAG_HINT).assertDoesNotExist()
        val savingStageNode = composeRule.onNodeWithTag(AvatarEditorTestTags.STAGE).fetchSemanticsNode()
        assertFalse("Saving state must remove TalkBack custom actions", SemanticsActions.CustomActions in savingStageNode.config)
        assertFalse("Saving state must omit editable stateDescription", SemanticsProperties.StateDescription in savingStageNode.config)

        composeRule.runOnIdle { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals("System back must not exit while saving", 0, cancelCalls)

        state = SaveState.Unknown
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AvatarEditorTestTags.EDITOR_UNKNOWN_BANNER)
            .assertIsDisplayed()
        composeRule.onNodeWithTag(AvatarEditorTestTags.EDITOR_UNKNOWN_RETRY_BUTTON)
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, retryCalls)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun systemInsetsOffsetTopBarBelowStatusBarAndBottomBarAboveNavBar() {
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                AvatarEditorScreen(
                    sourceBitmap = testBitmap(300, 600),
                    focus = AvatarFocus.Center,
                    saveState = SaveState.Idle(),
                    onDrag = { _, _, _ -> },
                    onMoveAction = { _, _ -> },
                    onCenter = {},
                    onCancel = {},
                    onSave = {},
                    onRetryReconcile = {},
                    systemInsets = WindowInsets(left = 16.dp, top = 48.dp, right = 16.dp, bottom = 24.dp),
                )
            }
        }

        val screenBounds = composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).getUnclippedBoundsInRoot()
        val backBounds = composeRule.onNodeWithTag(AvatarEditorTestTags.BACK_BUTTON).getUnclippedBoundsInRoot()
        val cancelBounds = composeRule.onNodeWithTag(AvatarEditorTestTags.CANCEL_BUTTON).getUnclippedBoundsInRoot()

        assertTrue("Back button top (${backBounds.top}) must sit below 48dp status bar", backBounds.top >= 48.dp)
        assertTrue("Back button left (${backBounds.left}) must respect 16dp cutout inset", backBounds.left >= 16.dp)
        assertTrue(
            "Cancel button bottom (${cancelBounds.bottom}) must stay above 24dp navigation bar (root bottom ${screenBounds.bottom})",
            cancelBounds.bottom <= screenBounds.bottom - 24.dp,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h480dp")
    fun landscapeShortScreenDisplaysStageCenterAndSaveSimultaneouslyAndVerticalSwipeDoesNotMoveLandscapeImage() {
        var currentFocus by mutableStateOf(AvatarFocus(0.3, 0.5))

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                AvatarEditorScreen(
                    sourceBitmap = testBitmap(600, 300),
                    focus = currentFocus,
                    saveState = SaveState.Idle(),
                    onDrag = { dx, dy, overflow ->
                        currentFocus = PositionMath.drag(currentFocus, dx, dy, overflow)
                    },
                    onMoveAction = { _, _ -> },
                    onCenter = { currentFocus = AvatarFocus.Center },
                    onCancel = {},
                    onSave = {},
                    onRetryReconcile = {},
                )
            }
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.STAGE).assertIsDisplayed()
        composeRule.onNodeWithTag(AvatarEditorTestTags.PREVIEW).assertIsDisplayed()
        composeRule.onNodeWithTag(AvatarEditorTestTags.CENTER_BUTTON).assertIsDisplayed()
        composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).assertIsDisplayed()

        composeRule.onNodeWithTag(AvatarEditorTestTags.STAGE).performTouchInput {
            swipe(
                start = Offset(centerX, centerY),
                end = Offset(centerX, centerY - 80f),
                durationMillis = 100,
            )
        }
        composeRule.waitForIdle()
        assertEquals("Vertical swipe on landscape image must not alter horizontal focus", 0.3, currentFocus.x, 0.001)

        composeRule.onNodeWithTag(AvatarEditorTestTags.STAGE).performTouchInput {
            swipe(
                start = Offset(centerX, centerY),
                end = Offset(centerX - 80f, centerY),
                durationMillis = 100,
            )
        }
        composeRule.waitForIdle()
        assertTrue("Horizontal swipe on landscape image must update focus x", currentFocus.x > 0.3)
    }

    @Test
    @Config(qualifiers = "w840dp-h720dp")
    fun tabletLandscapeDisplaysStageCenterAndSaveWithoutScrolling() {
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                AvatarEditorScreen(
                    sourceBitmap = testBitmap(300, 600),
                    focus = AvatarFocus.Center,
                    saveState = SaveState.Idle(),
                    onDrag = { _, _, _ -> },
                    onMoveAction = { _, _ -> },
                    onCenter = {},
                    onCancel = {},
                    onSave = {},
                    onRetryReconcile = {},
                )
            }
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.STAGE).assertIsDisplayed()
        composeRule.onNodeWithTag(AvatarEditorTestTags.PREVIEW).assertIsDisplayed()
        composeRule.onNodeWithTag(AvatarEditorTestTags.CENTER_BUTTON).assertIsDisplayed()
        composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun inlineErrorBannerDisplaysForRejectedAndRetryableAndSaveButtonAvoidsDuplicateTalkBackLabel() {
        var state by mutableStateOf<SaveState>(SaveState.Idle(EditorInlineError.SaveRejected))

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                AvatarEditorScreen(
                    sourceBitmap = testBitmap(300, 600),
                    focus = AvatarFocus.Center,
                    saveState = state,
                    onDrag = { _, _, _ -> },
                    onMoveAction = { _, _ -> },
                    onCenter = {},
                    onCancel = {},
                    onSave = {},
                    onRetryReconcile = {},
                )
            }
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.ERROR_BANNER)
            .assertIsDisplayed()
            .assertTextContains("Chưa lưu được vị trí ảnh.", substring = true)

        val idleSaveNode = composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).fetchSemanticsNode()
        assertFalse(
            "Idle Save button must not set redundant contentDescription alongside Text",
            SemanticsProperties.ContentDescription in idleSaveNode.config,
        )
        assertEquals(listOf("Lưu"), idleSaveNode.config[SemanticsProperties.Text].map { it.text })

        state = SaveState.Idle(EditorInlineError.SaveFailedRetryable)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AvatarEditorTestTags.ERROR_BANNER)
            .assertIsDisplayed()
            .assertTextContains("Chưa lưu được vị trí ảnh.", substring = true)

        state = SaveState.Saving
        composeRule.waitForIdle()
        val savingSaveNode = composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).fetchSemanticsNode()
        assertEquals(listOf("Lưu"), savingSaveNode.config[SemanticsProperties.ContentDescription])
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun unknownStatePortraitImageAllowsVerticalSwipeOnStageToScrollToRetryButton() {
        var dragCalls = 0
        var retryCalls = 0

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                AvatarEditorScreen(
                    sourceBitmap = testBitmap(300, 600),
                    focus = AvatarFocus.Center,
                    saveState = SaveState.Unknown,
                    onDrag = { _, _, _ -> dragCalls++ },
                    onMoveAction = { _, _ -> },
                    onCenter = {},
                    onCancel = {},
                    onSave = {},
                    onRetryReconcile = { retryCalls++ },
                )
            }
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.STAGE).assertIsDisplayed()
        val cancelTop = composeRule.onNodeWithTag(AvatarEditorTestTags.CANCEL_BUTTON).getUnclippedBoundsInRoot().top
        val beforeRetryBounds = composeRule.onNodeWithTag(AvatarEditorTestTags.EDITOR_UNKNOWN_RETRY_BUTTON)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Retry button bottom (${beforeRetryBounds.bottom}) should initially extend past bottom bar top ($cancelTop)",
            beforeRetryBounds.bottom > cancelTop,
        )

        composeRule.onNodeWithTag(AvatarEditorTestTags.STAGE).performTouchInput {
            swipe(
                start = Offset(centerX, bottom - 16f),
                end = Offset(centerX, top + 16f),
                durationMillis = 200,
            )
        }
        composeRule.waitForIdle()

        assertEquals("Vertical swipe on locked stage must not invoke onDrag", 0, dragCalls)
        val afterRetryBounds = composeRule.onNodeWithTag(AvatarEditorTestTags.EDITOR_UNKNOWN_RETRY_BUTTON)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Vertical swipe on locked stage must scroll Retry button upward (before=${beforeRetryBounds.top}, after=${afterRetryBounds.top})",
            afterRetryBounds.top < beforeRetryBounds.top,
        )
        assertTrue(
            "After scrolling, Retry button bottom (${afterRetryBounds.bottom}) must sit above bottom bar ($cancelTop)",
            afterRetryBounds.bottom <= cancelTop,
        )
        composeRule.onNodeWithTag(AvatarEditorTestTags.EDITOR_UNKNOWN_RETRY_BUTTON)
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, retryCalls)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun dialogWindowAppliesLightSystemBarsInLightModeAndDarkSystemBarsInDarkMode() {
        var themeMode by mutableStateOf(ThemeMode.LIGHT)
        var dialogWindow: Window? = null
        var dialogView: View? = null

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = themeMode)) {
                Dialog(
                    onDismissRequest = {},
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        decorFitsSystemWindows = false,
                    ),
                ) {
                    dialogView = LocalView.current
                    dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
                    AvatarEditorScreen(
                        sourceBitmap = testBitmap(300, 600),
                        focus = AvatarFocus.Center,
                        saveState = SaveState.Idle(),
                        onDrag = { _, _, _ -> },
                        onMoveAction = { _, _ -> },
                        onCenter = {},
                        onCancel = {},
                        onSave = {},
                        onRetryReconcile = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val window = requireNotNull(dialogWindow)
        val view = requireNotNull(dialogView)
        assertNotNull(window)
        val lightController = WindowCompat.getInsetsController(window, view)
        assertTrue(
            "AvatarEditorScreen dialog in Light mode must set isAppearanceLightStatusBars=true",
            lightController.isAppearanceLightStatusBars,
        )
        assertTrue(
            "AvatarEditorScreen dialog in Light mode must set isAppearanceLightNavigationBars=true",
            lightController.isAppearanceLightNavigationBars,
        )

        themeMode = ThemeMode.DARK
        composeRule.waitForIdle()
        val darkController = WindowCompat.getInsetsController(window, view)
        assertFalse(
            "AvatarEditorScreen dialog in Dark mode must set isAppearanceLightStatusBars=false",
            darkController.isAppearanceLightStatusBars,
        )
        assertFalse(
            "AvatarEditorScreen dialog in Dark mode must set isAppearanceLightNavigationBars=false",
            darkController.isAppearanceLightNavigationBars,
        )
    }
}
