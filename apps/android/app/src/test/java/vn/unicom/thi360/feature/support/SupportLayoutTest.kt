package vn.unicom.thi360.feature.support

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.testing.AppRootTestHarness
import vn.unicom.thi360.shell.routes.AppRoute

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SupportLayoutTest {
    @get:Rule val compose = createComposeRule()
    private fun closed(size: String, mode: ThemeMode = ThemeMode.LIGHT) {
        val harness = AppRootTestHarness(compose)
        try {
            harness.server.respondJson("GET", "/api/v1/me/support/intake-state", 200, """{"intakeAllowed":false}""")
            harness.mount(themeMode = mode)
            val origin = compose.runOnIdle { harness.navController.currentBackStackEntry?.id }
            listOf(AppRoute.Support, AppRoute.SupportForm("RESULT", UUID.randomUUID()), AppRoute.SupportTicket(UUID.randomUUID())).forEach { route ->
                compose.runOnIdle { harness.navigator.openSupport(route) }
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("Để được hỗ trợ, hãy dùng thông tin liên hệ dưới đây.").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Để được hỗ trợ, hãy dùng thông tin liên hệ dưới đây.").assertIsDisplayed()
                compose.onNodeWithText("Chọn tệp").assertDoesNotExist()
                compose.onNodeWithText("Gửi").assertDoesNotExist()
                if (route == AppRoute.Support) {
                    compose.onRoot().captureRoboImage("src/test/snapshots/support_closed_${size}_${mode.wireValue}.png")
                }
                compose.onNodeWithContentDescription("Quay lại").performClick()
                compose.runOnIdle { assertEquals(origin, harness.navController.currentBackStackEntry?.id) }
            }
        } finally { harness.close() }
    }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun smallPhone() = closed("360x640")
    @Test @Config(qualifiers = "w412dp-h915dp-xhdpi") fun largePhoneDark() = closed("412x915",ThemeMode.DARK)
    @Test @Config(qualifiers = "w840dp-h720dp-xhdpi") fun fold() = closed("840x720")
    @Test @Config(qualifiers = "w1280dp-h800dp-xhdpi") fun tablet() = closed("1280x800")
}
