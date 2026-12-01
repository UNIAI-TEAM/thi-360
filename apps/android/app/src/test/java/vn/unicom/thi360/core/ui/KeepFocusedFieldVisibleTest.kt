package vn.unicom.thi360.core.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class KeepFocusedFieldVisibleTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val scroll = ScrollState(0)
    private val field = FocusRequester()
    private lateinit var focusManager: FocusManager
    private var keyboard by mutableIntStateOf(0)
    private var fieldHeight by mutableIntStateOf(FIELD)

    private var keyboardTarget by mutableIntStateOf(0)

    private val ime = insets { keyboard }
    private val imeTarget = insets { keyboardTarget }

    private fun insets(bottom: () -> Int) = object : WindowInsets {
        override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
        override fun getTop(density: Density) = 0
        override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
        override fun getBottom(density: Density) = bottom()
    }

    @Test
    fun `field that outgrows the viewport right before the keyboard opens is scrolled into view`() {
        mountWithFieldAtBottomEdge()

        openKeyboardWithGrowingLabel()

        assertFieldVisible()
    }

    @Test
    fun `the text field frame below the focus area also ends up above the keyboard`() {
        mountWithFieldAtBottomEdge(frameBelow = FRAME_BELOW)

        openKeyboardWithGrowingLabel()

        assertFieldVisible(frameBelow = FRAME_BELOW)
    }

    @Test
    fun `an opening animation that stalls halfway still ends with the frame above the keyboard`() {
        mountWithFieldAtBottomEdge(frameBelow = FRAME_BELOW)
        composeRule.runOnIdle {
            keyboardTarget = KEYBOARD
            keyboard = KEYBOARD / 2
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()

        composeRule.runOnIdle { keyboard = KEYBOARD }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()

        assertFieldVisible(frameBelow = FRAME_BELOW)
    }

    @Test
    fun `a keyboard that grows while the field is being scrolled into view still ends below the field`() {
        mountWithFieldAtBottomEdge()
        startScrollingIntoView()

        composeRule.runOnIdle { moveKeyboard(KEYBOARD + 40) }
        repeat(3) { advanceFrame() }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertFieldVisible()
    }

    @Test
    fun `works again when the keyboard is closed and reopened`() {
        mountWithFieldAtBottomEdge()
        openKeyboardWithGrowingLabel()
        composeRule.runOnIdle { moveKeyboard(0) }
        composeRule.waitForIdle()
        drag { swipeDown() }
        assertEquals(0, scroll.value)

        openKeyboardWithGrowingLabel()

        assertFieldVisible()
    }

    @Test
    fun `without the modifier the same field stays behind the keyboard`() {
        mountWithFieldAtBottomEdge(keep = false)

        openKeyboardWithGrowingLabel()

        assertEquals(0, scroll.value)
    }

    @Test
    fun `does nothing while the keyboard is closed`() {
        mountWithFieldAtBottomEdge()

        composeRule.runOnIdle { fieldHeight = FIELD + GROWTH }
        composeRule.waitForIdle()
        assertEquals(0, scroll.value)

        openKeyboardWithGrowingLabel()
        composeRule.runOnIdle { moveKeyboard(0) }
        composeRule.waitForIdle()
        drag { swipeDown() }
        val afterDrag = scroll.value
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()

        assertEquals(afterDrag, scroll.value)
    }

    @Test
    fun `does not scroll back when the user scrolls and the keyboard height changes`() {
        mountWithFieldAtBottomEdge()
        openKeyboardWithGrowingLabel()

        drag { swipeUp() }
        val afterDrag = scroll.value
        assertTrue("The drag has to move the content: $afterDrag", afterDrag > fieldTop())
        composeRule.runOnIdle { moveKeyboard(KEYBOARD + 40) }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()

        assertEquals(afterDrag, scroll.value)
    }

    @Test
    fun `does not scroll back when the user scrolls before the keyboard is fully open`() {
        mountWithFieldAtBottomEdge()
        composeRule.runOnIdle {
            keyboardTarget = KEYBOARD
            keyboard = KEYBOARD / 2
        }
        composeRule.waitForIdle()

        assertDragIsKept({ swipeUp() }) { keyboard = KEYBOARD }
    }

    @Test
    fun `does not scroll back when the user scrolls while the keyboard is still changing height`() {
        mountWithFieldAtBottomEdge()
        startScrollingIntoView()
        composeRule.runOnIdle {
            keyboardTarget = KEYBOARD + 100
            keyboard = KEYBOARD + 10
        }
        repeat(3) { advanceFrame() }
        composeRule.mainClock.autoAdvance = true

        assertDragIsKept({ swipeUp() }) { moveKeyboard(KEYBOARD + 100) }
    }

    @Test
    fun `does not scroll back when a drag that began before the keyboard ends while it opens`() {
        mountWithFieldAtBottomEdge()
        composeRule.onNodeWithTag(VIEWPORT).performTouchInput {
            down(bottomCenter)
            repeat(20) { moveBy(Offset(0f, -30f)) }
        }
        composeRule.runOnIdle {
            keyboardTarget = KEYBOARD
            keyboard = KEYBOARD / 2
        }
        composeRule.waitForIdle()

        assertDragIsKept({ up() }) { keyboard = KEYBOARD }
    }

    @Test
    fun `an opening keyboard does not interrupt a drag in progress`() {
        mountWithFieldAtBottomEdge()
        composeRule.onNodeWithTag(VIEWPORT).performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(0f, -30f)) }
        }
        val whileDragging = scroll.value
        assertTrue("The drag has to move the content", whileDragging > 0)

        openKeyboardWithGrowingLabel()
        assertEquals(whileDragging, scroll.value)

        composeRule.onNodeWithTag(VIEWPORT).performTouchInput { up() }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(1_000)
        assertEquals(whileDragging, scroll.value)
    }

    @Test
    fun `forgets the field after it loses focus`() {
        mountWithFieldAtBottomEdge()
        composeRule.runOnIdle { focusManager.clearFocus(force = true) }

        openKeyboardWithGrowingLabel()

        assertEquals(0, scroll.value)
    }

    private fun mountWithFieldAtBottomEdge(keep: Boolean = true, frameBelow: Int = 0) {
        composeRule.setContent {
            focusManager = LocalFocusManager.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Column(
                    Modifier
                        .testTag(VIEWPORT)
                        .fillMaxWidth()
                        .height((VIEWPORT_HEIGHT - keyboard).dp)
                        .verticalScroll(scroll)
                        .then(
                            if (keep) {
                                Modifier.keepFocusedFieldAboveKeyboard(scroll.interactionSource, ime, imeTarget)
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    Spacer(Modifier.height((VIEWPORT_HEIGHT - FIELD).dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(fieldHeight.dp)
                            .focusRequester(field)
                            .focusable(),
                    )
                    Spacer(Modifier.height(frameBelow.dp))
                    Spacer(Modifier.height(2_000.dp))
                }
            }
        }
        composeRule.runOnIdle { field.requestFocus() }
        composeRule.waitForIdle()
        assertEquals(0, scroll.value)
    }

    private fun startScrollingIntoView() {
        composeRule.runOnIdle { fieldHeight = FIELD + GROWTH }
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnIdle { moveKeyboard(KEYBOARD) }
        repeat(30) {
            if (!scroll.isScrollInProgress) advanceFrame()
        }
        advanceFrame()
        assertTrue("The scroll has to be running", scroll.isScrollInProgress)
    }

    private fun assertDragIsKept(gesture: TouchInjectionScope.() -> Unit, finishOpening: () -> Unit) {
        drag(gesture)
        val afterDrag = scroll.value
        assertTrue("The drag has to move the content: $afterDrag", afterDrag > fieldTop())
        composeRule.runOnIdle(finishOpening)
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()
        assertEquals(afterDrag, scroll.value)
    }

    private fun openKeyboardWithGrowingLabel() {
        composeRule.runOnIdle { fieldHeight = FIELD + GROWTH }
        composeRule.waitForIdle()
        composeRule.runOnIdle { moveKeyboard(KEYBOARD) }
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()
    }

    private fun moveKeyboard(bottom: Int) {
        keyboardTarget = bottom
        keyboard = bottom
    }

    private fun advanceFrame() {
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
    }

    private fun drag(gesture: TouchInjectionScope.() -> Unit) {
        composeRule.onNodeWithTag(VIEWPORT).performTouchInput(gesture)
        composeRule.waitForIdle()
    }

    private fun fieldTop() = VIEWPORT_HEIGHT - FIELD

    private fun assertFieldVisible(frameBelow: Int = 0) {
        val top = fieldTop() - scroll.value
        assertTrue("Field top $top", top >= 0)
        val bottom = top + fieldHeight + frameBelow
        assertTrue("Field bottom $bottom", bottom <= VIEWPORT_HEIGHT - keyboard)
    }

    private companion object {
        const val VIEWPORT = "viewport"
        const val VIEWPORT_HEIGHT = 400
        const val FIELD = 80
        const val GROWTH = 4
        const val KEYBOARD = 200
        const val FRAME_BELOW = 16
    }
}
