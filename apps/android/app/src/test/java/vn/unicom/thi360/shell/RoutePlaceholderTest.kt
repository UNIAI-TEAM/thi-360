package vn.unicom.thi360.shell

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.navigation.compose.rememberNavController
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.legal.LegalId
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.AppRoute

@RunWith(RobolectricTestRunner::class)
class RoutePlaceholderTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun everyRouteOpenedViaAppNavigatorRendersPlaceholderWithTypedParams() {
        var navigator: AppNavigator? = null

        composeRule.setContent {
            val navController = rememberNavController()
            val appNav = AppNavigator(navController)
            navigator = appNav
            Thi360App(
                preferences = AppPreferences(locale = AppLocale.VI),
                navController = navController,
                navigator = appNav,
            )
        }

        val nav = checkNotNull(navigator)

        composeRule.runOnIdle { nav.openOrders() }
        composeRule.onNodeWithTag(vn.unicom.thi360.feature.orders.ui.PaymentTestTags.ORDERS_SCREEN).assertIsDisplayed()

        composeRule.runOnIdle { nav.openOrder("ORD-88") }
        composeRule.onNodeWithTag(vn.unicom.thi360.feature.orders.ui.PaymentTestTags.ORDER_DETAIL_SCREEN).assertIsDisplayed()

        composeRule.runOnIdle { nav.openPrepare("ent-99") }
        composeRule.onNodeWithTag(vn.unicom.thi360.feature.prepare.PrepareTestTags.SCREEN).assertIsDisplayed()

        composeRule.runOnIdle { nav.openAttempt("att-55") }
        composeRule.onNodeWithTag(vn.unicom.thi360.feature.player.PlayerTestTags.SCREEN).assertIsDisplayed()
        org.junit.Assert.assertEquals(
            "att-55",
            nav.navController.currentBackStackEntry?.arguments?.getString(AppRoute.ARG_ATTEMPT_ID),
        )
        composeRule.runOnIdle { nav.closeAttempt() }

        composeRule.runOnIdle { nav.openResult("att-55") }
        composeRule.onNodeWithTag(vn.unicom.thi360.feature.result.ResultTestTags.SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(vn.unicom.thi360.feature.result.ResultTestTags.screenFor("att-55")).assertIsDisplayed()

        composeRule.runOnIdle { nav.openReview("att-55") }
        composeRule.onNodeWithTag(vn.unicom.thi360.feature.result.review.ReviewTestTags.SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(vn.unicom.thi360.feature.result.review.ReviewTestTags.screenFor("att-55")).assertIsDisplayed()

        composeRule.runOnIdle { nav.switchTab(Destination.Account) }
        composeRule.runOnIdle { nav.openProfile() }
        composeRule.onNodeWithTag(vn.unicom.thi360.feature.account.ProfileTestTags.SCREEN).assertIsDisplayed()

        composeRule.runOnIdle { nav.openProfileVerifyEmail() }
        composeRule.onNodeWithTag(vn.unicom.thi360.feature.account.VerifyEmailTestTags.SCREEN).assertIsDisplayed()

        composeRule.runOnIdle { nav.openDeleteAccount() }
        composeRule.onNodeWithTag(vn.unicom.thi360.feature.account.DeleteAccountTestTags.SCREEN).assertIsDisplayed()

        composeRule.runOnIdle { nav.openLegal(LegalId.TERMS) }
        composeRule.onNodeWithTag(vn.unicom.thi360.core.legal.LegalTestTags.SCREEN).assertIsDisplayed()
    }
}
