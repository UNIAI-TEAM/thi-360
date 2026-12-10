package vn.unicom.thi360.feature.support

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import vn.unicom.thi360.MainActivity
import vn.unicom.thi360.R
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags

class WebReceiptInteropInstrumentedTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun label(id:Int):String {
        val locale=runBlocking { ReceiptJourney.app.preferencesRepository.preferences.first().effectiveLocale }
        val config=android.content.res.Configuration(ui.activity.resources.configuration)
        config.setLocales(android.os.LocaleList(locale.toJavaLocale()))
        return ui.activity.createConfigurationContext(config).getString(id)
    }
    private fun awaitNode(matcher:SemanticsMatcher):SemanticsNodeInteraction {
        ui.waitUntil(20_000) {ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()}
        return ui.onNode(matcher)
    }
    private fun open() {
        awaitNode(hasTestTag(ShellTestTags.navItem(Destination.Account))).performClick()
        val entry=awaitNode(hasText(label(R.string.support_title)))
        if(!entry.isDisplayed())entry.performScrollTo()
        entry.performClick()
    }
    @Test fun readWebReceipt() {
        val code = runBlocking { ReceiptJourney.read() }
        open()
        val id = ReceiptJourney.arg("ticketId")
        val row = awaitNode(hasText(code, substring = true) and hasClickAction())
        ui.onNodeWithText(id, substring = true).assertDoesNotExist()
        row.performScrollTo().performClick()
        awaitNode(hasText(code)).assertExists()
        ui.onNodeWithText(id, substring = true).assertDoesNotExist()
        awaitNode(hasText("Reply " + ReceiptJourney.arg("runId"))).performScrollTo().assertIsDisplayed()
        awaitNode(hasText(".pdf", substring = true) and hasClickAction()).assertExists()
        awaitNode(hasText(".png", substring = true) and hasClickAction()).assertExists()
    }
    @Test fun secondOwnerCannotReadWebReceipt() {
        runBlocking { ReceiptJourney.refused() }
        open()
        awaitNode(hasText(label(R.string.support_empty))).assertExists()
        ui.onNodeWithText(ReceiptJourney.arg("ticketId"),substring=true).assertDoesNotExist()
        ui.onNodeWithText(ReceiptJourney.arg("runId"),substring=true).assertDoesNotExist()
    }
}
