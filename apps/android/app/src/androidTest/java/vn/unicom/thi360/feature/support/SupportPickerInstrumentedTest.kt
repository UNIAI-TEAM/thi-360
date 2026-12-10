package vn.unicom.thi360.feature.support

import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.Test
import vn.unicom.thi360.MainActivity
import vn.unicom.thi360.R
import vn.unicom.thi360.feature.login.LoginTestTags
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags

class SupportPickerInstrumentedTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private fun label(id: Int): String {
        val app = ui.activity.application as vn.unicom.thi360.Thi360Application
        val locale = runBlocking { app.preferencesRepository.preferences.first().effectiveLocale }
        val config = android.content.res.Configuration(ui.activity.resources.configuration)
        config.setLocales(android.os.LocaleList(locale.toJavaLocale()))
        return ui.activity.createConfigurationContext(config).getString(id)
    }
    private fun node(id: Int) = ui.onNodeWithText(label(id))
    private fun click(id: Int) {
        ui.waitUntil(15_000) { ui.onAllNodesWithText(label(id)).fetchSemanticsNodes().isNotEmpty() }
        val item = node(id)
        if (!item.isDisplayed() && id != R.string.support_back && id != R.string.support_stay) item.performScrollTo()
        item.performClick()
    }
    private fun openFromAccount() {
        ui.waitUntil(20_000) { ui.onAllNodesWithTag(ShellTestTags.navItem(Destination.Account)).fetchSemanticsNodes().size == 1 }
        ui.onNodeWithTag(ShellTestTags.navItem(Destination.Account)).performClick()
        click(R.string.support_title)
    }

    @Test fun unpublishedAccountReturnsToSource() {
        val args = InstrumentationRegistry.getArguments()
        args.getString("closedFixtureUser")?.let { username ->
            check(vn.unicom.thi360.core.config.AppEnvironment.environment == vn.unicom.thi360.core.config.Environment.DEV)
            ui.waitUntil(15_000) { ui.onAllNodesWithTag(LoginTestTags.IDENTIFIER_FIELD).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithTag(LoginTestTags.IDENTIFIER_FIELD).performTextInput(username)
            ui.onNodeWithTag(LoginTestTags.PASSWORD_FIELD).performTextInput(checkNotNull(args.getString("closedFixturePassword")))
            ui.onNodeWithTag(LoginTestTags.SUBMIT_BUTTON).performClick()
            ui.waitUntil(30_000) { ui.onAllNodesWithTag(ShellTestTags.navItem(Destination.Account)).fetchSemanticsNodes().isNotEmpty() }
        }
        openFromAccount()
        node(R.string.support_closed).assertIsDisplayed()
        node(R.string.support_pick).assertDoesNotExist()
        node(R.string.support_send).assertDoesNotExist()
        ui.onNode(hasSetTextAction()).assertDoesNotExist()
        Espresso.pressBack()
        node(R.string.support_title).assertExists()
        ui.onNodeWithTag(ShellTestTags.navItem(Destination.History)).assertExists()
        ui.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).assertExists()
    }

    @Test fun selectRemoveRecoverImeAndBack() {
        runBlocking { ReceiptJourney.session(ReceiptJourney.id("ownerId")) }
        openFromAccount()
        click(R.string.support_new)
        ui.waitUntil(15_000) { ui.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 1 }
        val field = ui.onNode(hasSetTextAction())
        val marker = ReceiptJourney.arg("runId")
        field.performScrollTo().performClick().performTextReplacement(marker)
        fun ime() = ui.runOnIdle {
            ViewCompat.getRootWindowInsets(ui.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        ui.waitUntil(8_000) { ime() }
        field.assertIsDisplayed()
        Espresso.pressBack()
        ui.waitUntil(8_000) { !ime() }
        click(R.string.support_pick)
        // Select the actual OS document row, never inject an ActivityResult or URI.
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val name = "sample.png"
        fun selectSystemNode(find: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?) {
            var row: AccessibilityNodeInfo? = null
            ui.waitUntil(12_000) {
                val root = automation.rootInActiveWindow
                if (root != null && root.packageName?.toString() in setOf("com.google.android.documentsui", "com.android.documentsui")) {
                    row = find(root)
                }
                row != null
            }
            var target = checkNotNull(row)
            while (!target.isClickable) target = checkNotNull(target.parent)
            check(target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        // Fresh API 34 AVD in compact layout; toolbar navigation opens the roots drawer.
        selectSystemNode { it.findAccessibilityNodeInfosByViewId(it.packageName.toString() + ":id/toolbar").firstOrNull()
            ?.let { bar -> (0 until bar.childCount).mapNotNull(bar::getChild).firstOrNull { child ->
                child.className == "android.widget.ImageButton" && child.isClickable
            } } }
        selectSystemNode { root ->
            root.findAccessibilityNodeInfosByViewId(root.packageName.toString() + ":id/roots_list").firstOrNull()
                ?.findAccessibilityNodeInfosByText("Support lease documents")?.singleOrNull { it.text?.toString() == "Support lease documents" }
        }
        selectSystemNode { it.findAccessibilityNodeInfosByText(name).singleOrNull { n -> n.text?.toString() == name } }
        ui.waitUntil(15_000) { ui.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("unselected.png").assertDoesNotExist()
        val ready = label(R.string.support_ready)
        ui.waitUntil(20_000) { ui.onAllNodesWithText(ready).fetchSemanticsNodes().isNotEmpty() ||
            ui.onAllNodesWithText(label(R.string.support_scanning)).fetchSemanticsNodes().isNotEmpty() }
        if (ui.onAllNodesWithText(ready).fetchSemanticsNodes().isEmpty()) {
            click(R.string.support_file_check)
            ui.waitUntil(12_000) { ui.onAllNodesWithText(ready).fetchSemanticsNodes().isNotEmpty() }
        }
        ui.onNodeWithContentDescription(label(R.string.support_remove)).performClick()
        ui.waitUntil(15_000) { ui.onAllNodesWithText(name).fetchSemanticsNodes().isEmpty() }
        node(R.string.support_send).assertIsEnabled()
        // Leaving immediately keeps the draft without prompting.
        Espresso.pressBack()
        ui.onNodeWithText(label(R.string.support_discard_title)).assertDoesNotExist()
        click(R.string.support_new)
        ui.waitUntil(15_000) { ui.onAllNodes(hasSetTextAction() and hasText(marker, substring = true)).fetchSemanticsNodes().size == 1 }
        field.assertTextContains(marker, substring = true)
        // Discard draft opens confirmation; Keep editing keeps text, Discard clears it.
        click(R.string.support_discard)
        node(R.string.support_discard_title).assertIsDisplayed()
        click(R.string.support_stay)
        field.assertTextContains(marker, substring = true)
        click(R.string.support_discard)
        click(R.string.support_discard_confirm)
        ui.waitUntil(10_000) { ui.onAllNodesWithText(marker, substring = true).fetchSemanticsNodes().isEmpty() }
        field.performScrollTo().performClick().performTextReplacement(marker)
        click(R.string.support_send)
        // Re-opened text draft was sent without the removed file; its public message is now visible.
        ui.waitUntil(20_000) { ui.onAllNodesWithText(marker).fetchSemanticsNodes().isNotEmpty() &&
            ui.onAllNodesWithText(label(R.string.support_new)).fetchSemanticsNodes().isEmpty() }
    }
}
