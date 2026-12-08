package vn.unicom.thi360.feature.support

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import vn.unicom.thi360.MainActivity
import vn.unicom.thi360.R
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags

/** Run only on the disposable AVD with TalkBack plus its private test synthesis engine. */
class SupportSpeechInstrumentedTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun await(m: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(20_000) { ui.onAllNodes(m).fetchSemanticsNodes().size == 1 }
        return ui.onNode(m)
    }
    private fun label(id: Int): String {
        val locale = runBlocking { ReceiptJourney.app.preferencesRepository.preferences.first().effectiveLocale }
        val config = android.content.res.Configuration(ui.activity.resources.configuration)
        config.setLocales(android.os.LocaleList(locale.toJavaLocale()))
        return ui.activity.createConfigurationContext(config).getString(id)
    }
    private fun click(m: SemanticsMatcher) {
        val element = await(m)
        if (!element.isDisplayed()) element.performScrollTo()
        element.performClick()
    }
    @Test fun talkBackAnnouncesFailedLoadAndRecordedReply() {
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val manager = ui.activity.getSystemService(AccessibilityManager::class.java)
        ui.waitUntil(15_000) {
            manager.isEnabled && manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo.serviceInfo.packageName == "com.google.android.marvin.talkback" }
        }
        fun observed(marker: String): Boolean {
            val fd = automation.executeShellCommand("logcat -d -s SupportSpeech:I")
            return ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText().contains(marker) }
        }
        check(!observed("TALKBACK_ERROR") && !observed("TALKBACK_NEW_MESSAGE"))
        val run = ReceiptJourney.arg("runId")
        click(hasTestTag(ShellTestTags.navItem(Destination.Account)))
        click(hasText(label(R.string.support_title)))
        click(hasText(label(R.string.support_new)) and hasClickAction())
        await(hasText(label(R.string.support_error))).assertExists()
        ui.waitUntil(18_000) { observed("TALKBACK_ERROR") }
        click(hasText(label(R.string.common_retry)) and hasClickAction())
        val field = hasSetTextAction()
        fun send(text: String) {
            await(field).performScrollTo().performTextInput(text)
            click(hasText(label(R.string.support_send)) and hasClickAction())
            await(hasText(text) and SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsActions.SetText)).assertExists()
        }
        send("Ticket " + run)
        send("Reply " + run)
        await(hasText(label(R.string.support_sent))).assertExists()
        ui.waitUntil(18_000) { observed("TALKBACK_NEW_MESSAGE") }
    }
}
