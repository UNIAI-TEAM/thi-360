package vn.unicom.thi360.feature.support

import android.graphics.Bitmap
import android.os.Bundle
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import vn.unicom.thi360.MainActivity
import vn.unicom.thi360.R
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags
import java.io.File

/** Runs on the enrolled emulator at the configured window size, not a preview surface. */
class SupportDeviceLayoutTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private fun unique(m: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(20_000) { ui.onAllNodes(m).fetchSemanticsNodes().size == 1 }
        return ui.onNode(m)
    }
    @Test fun openFormWithLargeTextAndKeyboard() {
        val locale = AppLocale.valueOf(ReceiptJourney.arg("locale"))
        val theme = ThemeMode.valueOf(ReceiptJourney.arg("theme"))
        runBlocking {
            ReceiptJourney.session(ReceiptJourney.id("ownerId"))
            ReceiptJourney.app.preferencesRepository.setLocale(locale)
            ReceiptJourney.app.preferencesRepository.setThemeMode(theme)
        }
        val config = android.content.res.Configuration(ui.activity.resources.configuration)
        check(config.fontScale >= 1.3f)
        config.setLocales(android.os.LocaleList(locale.toJavaLocale()))
        val strings = ui.activity.createConfigurationContext(config)
        fun button(id: Int) = unique(hasText(strings.getString(id)) and hasClickAction())
        unique(hasTestTag(ShellTestTags.navItem(Destination.Account))).performClick()
        fun clickButton(id: Int) {
            val action = button(id)
            if (!action.isDisplayed()) action.performScrollTo()
            action.performClick()
        }
        clickButton(R.string.support_title)
        clickButton(R.string.support_new)
        val field = unique(hasSetTextAction())
        field.performScrollTo().performClick().performTextReplacement("HT " + ReceiptJourney.arg("runId"))
        fun ime() = ui.runOnIdle {
            ViewCompat.getRootWindowInsets(ui.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        ui.waitUntil(10_000) { ime() }
        field.assertIsDisplayed()
        val inst = InstrumentationRegistry.getInstrumentation()
        fun capture(name: String) {
            val image = checkNotNull(inst.uiAutomation.takeScreenshot())
            try {
                File(ReceiptJourney.app.cacheDir,"ht-matrix-"+name+".png").outputStream().use {
                    check(image.compress(Bitmap.CompressFormat.PNG,100,it))
                }
            } finally { image.recycle() }
        }
        capture("keyboard")
        Espresso.pressBack()
        ui.waitUntil(10_000) { !ime() }
        val send = button(R.string.support_send)
        ui.waitUntil(10_000) { ui.onAllNodes(hasText(strings.getString(R.string.support_send)) and isEnabled()).fetchSemanticsNodes().size == 1 }
        send.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        capture("send")
        inst.sendStatus(2, Bundle().apply {
            putString("locale",locale.name); putString("theme",theme.name)
            putString("fontScale",config.fontScale.toString())
            putString("widthDp",config.screenWidthDp.toString()); putString("heightDp",config.screenHeightDp.toString())
        })
    }
}
