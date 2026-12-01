package vn.unicom.thi360.core.ui

import android.content.ComponentName
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import vn.unicom.thi360.MainActivity

abstract class KeyboardInstrumentedTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var previousShowImeWithHardKeyboard = ""

    @Before
    fun enableSoftImeWithHardKeyboard() {
        previousShowImeWithHardKeyboard = shell("settings get secure show_ime_with_hard_keyboard").trim()
        shell("settings put secure show_ime_with_hard_keyboard 1")
    }

    @After
    fun restoreSoftImeWithHardKeyboard() {
        if (previousShowImeWithHardKeyboard.isEmpty() || previousShowImeWithHardKeyboard == "null") {
            shell("settings delete secure show_ime_with_hard_keyboard")
        } else {
            shell("settings put secure show_ime_with_hard_keyboard $previousShowImeWithHardKeyboard")
        }
    }

    protected fun focus(field: SemanticsNodeInteraction) {
        field.performScrollTo()
        composeRule.waitUntil(timeoutMillis = 15_000L) { composeRule.activity.hasWindowFocus() }
        field.performClick()
        composeRule.waitUntil(timeoutMillis = 15_000L) { imeBottom() > 0 }
    }

    protected fun assertAboveKeyboard(
        what: String,
        node: SemanticsNodeInteraction,
        topBar: SemanticsNodeInteraction? = null,
    ) {
        awaitStable { listOf(imeBottom(), node.boundsInWindow()) }
        val pan = composeRoot().locationInWindowY()
        val statusBarBottom = insets(WindowInsetsCompat.Type.statusBars()).top
        val keyboardTop = composeRule.activity.window.decorView.height - imeBottom()
        val bounds = node.boundsInWindow()
        val topBarBounds = topBar?.boundsInWindow()
        val visibleHeight = node.fetchSemanticsNode().boundsInRoot.height
        val state = "$what=$bounds visibleHeight=$visibleHeight topBar=$topBarBounds " +
            "statusBarBottom=$statusBarBottom keyboardTop=$keyboardTop pan=$pan"
        assertTrue("Window panned: $state", pan == 0)
        assertTrue("Top bar under status bar: $state", topBarBounds == null || topBarBounds.top >= statusBarBottom)
        assertTrue(
            "Covered: $state",
            bounds.bottom <= keyboardTop && bounds.top >= (topBarBounds?.bottom ?: statusBarBottom),
        )
        // On tab screens the scroll viewport ends well above the keyboard, so a cut field can still sit above it.
        assertEquals("Cut off by the scroll viewport: $state", bounds.height().toFloat(), visibleHeight, 1f)
    }

    private fun awaitStable(read: () -> Any) {
        var last: Any? = null
        var changedAt = SystemClock.uptimeMillis()
        composeRule.waitUntil(timeoutMillis = 20_000L) {
            val current = read()
            if (current != last) {
                last = current
                changedAt = SystemClock.uptimeMillis()
            }
            SystemClock.uptimeMillis() - changedAt >= 1_000L
        }
    }

    private fun SemanticsNodeInteraction.boundsInWindow(): Rect {
        val node = fetchSemanticsNode()
        val left = node.positionInRoot.x.toInt()
        val top = node.positionInRoot.y.toInt() + composeRoot().locationInWindowY()
        return Rect(left, top, left + node.size.width, top + node.size.height)
    }

    private fun composeRoot(): View = findComposeRoot(composeRule.activity.window.decorView)!!

    private fun findComposeRoot(view: View): View? = when (view) {
        is ViewRootForTest -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findComposeRoot(view.getChildAt(it)) }
        else -> null
    }

    // getLocationInWindow() includes the pan the window manager applies when it scrolls the whole window.
    private fun View.locationInWindowY(): Int = IntArray(2).also(::getLocationInWindow)[1]

    private fun insets(type: Int) =
        ViewCompat.getRootWindowInsets(composeRule.activity.window.decorView)!!.getInsets(type)

    private fun imeBottom(): Int = insets(WindowInsetsCompat.Type.ime()).bottom

    private fun shell(command: String): String =
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).use { pfd ->
            ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
        }

    companion object {
        // ViewRootImpl fixes the soft input mode when the window is attached, so the mode the app declares for
        // MainActivity has to reach the host activity before that.
        private val applyMainActivitySoftInputMode = ActivityLifecycleCallback { activity, stage ->
            if (stage == Stage.PRE_ON_CREATE) {
                val main = ComponentName(activity, MainActivity::class.java)
                activity.window.setSoftInputMode(activity.packageManager.getActivityInfo(main, 0).softInputMode)
            }
        }

        @JvmStatic
        @BeforeClass
        fun hostLikeMainActivity() {
            ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(applyMainActivitySoftInputMode)
        }

        @JvmStatic
        @AfterClass
        fun stopHostingLikeMainActivity() {
            ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(applyMainActivitySoftInputMode)
        }
    }
}
