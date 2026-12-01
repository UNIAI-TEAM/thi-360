package vn.unicom.thi360.shell

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navigation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.brand.BrandMarkTestTags
import vn.unicom.thi360.core.config.AppEnvironment
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.feature.recovery.ResetLink
import vn.unicom.thi360.shell.routes.AppRoute
import vn.unicom.thi360.testing.AppRootTestHarness
import vn.unicom.thi360.testing.SavedStateRestorer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class ShellThreeTabsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var harness: AppRootTestHarness

    @Before
    fun setUp() {
        harness = AppRootTestHarness(composeRule)
        harness.server.respondIndexed("listMyExams", 200, fixtureNameFilter = "empty")
    }

    @After
    fun tearDown() {
        harness.close()
    }

    private fun tabLabels(chromeTag: String): List<String> =
        composeRule.onAllNodes(isSelectable() and hasAnyAncestor(hasTestTag(chromeTag)))
            .fetchSemanticsNodes()
            .map { node ->
                node.config[SemanticsProperties.Text].joinToString { it.text }
            }

    @Test
    fun ac1AppOpensAtMyExamsWithThreeTabs() {
        harness.mount()

        assertEquals(
            "AC-1'",
            listOf("Bài thi của tôi", "Lịch sử", "Tài khoản"),
            tabLabels(ShellTestTags.BOTTOM_BAR),
        )
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).assertIsSelected()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.MyExams)).assertIsDisplayed()
        assertTrue(harness.visibleTexts().none { it.contains("Chưa có nội dung") })
    }

    @Test
    fun ac1EnglishTabs() {
        harness.mount(AppLocale.EN)
        assertEquals(
            "AC-1' en",
            listOf("My exams", "History", "Account"),
            tabLabels(ShellTestTags.BOTTOM_BAR),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h720dp")
    fun ac3RailShowsThreeTabsAndOpensAtMyExams() {
        harness.mount()
        assertEquals(
            "AC-3",
            listOf("Bài thi của tôi", "Lịch sử", "Tài khoản"),
            tabLabels(ShellTestTags.NAV_RAIL),
        )
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).assertIsSelected()
    }

    @Test
    fun myExamsOpensWithBrandHeaderOnPhone() {
        harness.mount()
        val title = composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.MyExams))
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val brand = composeRule.onNodeWithTag(BrandMarkTestTags.CONTAINER, useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("the brand must sit above the first screen title", brand.bottom <= title.top)
    }

    @Test
    fun ac802RemovedRoutesDoNotParse() {
        val removed = listOf(
            "catalog",
            "home/catalog",
            "product/EXAM-DEMO-01",
            "my_exams/product/EXAM-DEMO-01",
            "checkout/EXAM-DEMO-01",
            "history/checkout/EXAM-DEMO-01?seenVersionNo=1&seenPrice=99000",
            "payment-result?orderCode=DH261126000001",
            "account/payment-result?orderCode=DH261126000001",
        )
        assertEquals(AppRoute.MyExams, AppRoute.parseOrNull("my-exams"))
        assertEquals(AppRoute.Order("DH261126000001"), AppRoute.parseOrNull("order/DH261126000001"))
        val parsed = removed.filter { AppRoute.parseOrNull(it) != null }
        assertEquals("AC-802: removed routes", emptyList<String>(), parsed)
        assertNull("AC-802: Home is not a tab", Destination.fromRouteOrNull("home"))
    }

    @Test
    fun ac802OldWebLinksAreNotHandledAndAppStaysOnMyExams() {
        harness.mount()
        val router = harness.app.inboundLinkRouter
        val host = ResetLink.allowedHostFromWebBaseUrl(AppEnvironment.webBaseUrl)
        val old = listOf(
            "https://$host/checkout/result/app?orderCode=DH261126000001",
            "https://$host/checkout/result/app",
            "https://$host/exams/EXAM-DEMO-01",
            "https://$host/checkout/EXAM-DEMO-01",
            "https://$host/#exams",
        )
        val handled = mutableListOf<String>()
        composeRule.runOnIdle {
            for (raw in old) {
                if (router.handleIntent(Intent(Intent.ACTION_VIEW, Uri.parse(raw)))) handled += raw
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(ShellTestTags.BOTTOM_BAR).assertIsDisplayed()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.MyExams)).assertIsDisplayed()
        assertEquals("AC-802: no parser may take old links", emptyList<String>(), handled)
        assertEquals(0, harness.server.requestCount("POST", "/api/v1/payments/vnpay/return"))
    }

    @Test
    fun ac802GatewayReturnLinkIsNotHandled() {
        harness.mount()
        val host = ResetLink.allowedHostFromWebBaseUrl(AppEnvironment.webBaseUrl)
        val link = Uri.Builder().scheme("https").authority(host).path("/checkout/result/app")
            .appendQueryParameter("vnp_TxnRef", "x")
            .appendQueryParameter("vnp_SecureHash", "x")
            .build()
        var handled = true
        composeRule.runOnIdle { handled = harness.app.inboundLinkRouter.handleUri(link) }
        composeRule.waitForIdle()

        assertFalse("AC-802: the gateway return link must not be handled", handled)
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.MyExams)).assertIsDisplayed()
    }

    /** Composes the previous graph, walks to a removed screen, then hands its saved state to [after]. */
    private fun withStateOfRemovedGraph(leaf: String, after: @Composable (Bundle) -> Unit) {
        var saved by mutableStateOf<Bundle?>(null)
        lateinit var oldController: NavHostController
        composeRule.setContent {
            val state = saved
            if (state == null) {
                oldController = rememberNavController()
                NavHost(oldController, startDestination = "home") {
                    navigation(route = "home", startDestination = "home/catalog") {
                        composable("home/catalog") { Text("catalog") }
                        composable("home/removed-screen/{code}") { Text("removed") }
                    }
                }
            } else {
                after(state)
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { if (leaf != "home/catalog") oldController.navigate(leaf) }
        composeRule.waitForIdle()
        var bundle: Bundle? = null
        composeRule.runOnIdle { bundle = oldController.saveState() }
        assertNotNull("the old back stack must be saved", bundle)
        composeRule.runOnIdle { saved = bundle }
        composeRule.waitForIdle()
    }

    private lateinit var fourTabController: NavHostController

    private fun openOldTab(route: String) {
        composeRule.runOnIdle {
            fourTabController.navigate(route) {
                popUpTo(fourTabController.graph.id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
        composeRule.waitForIdle()
    }

    /** Runs the previous four-tab graph, then restores its saved state in the app with the next graph version. */
    private fun restoreFourTabGraphInNextVersion(walk: () -> Unit) {
        val restorer = SavedStateRestorer(composeRule)
        var previousApp by mutableStateOf(true)
        restorer.setContent {
            CompositionLocalProvider(LocalShellGraphVersion provides if (previousApp) 1 else 2) {
                val controller = rememberShellNavController()
                if (previousApp) {
                    fourTabController = controller
                    FourTabGraph(controller)
                } else {
                    Thi360App(
                        preferences = AppPreferences(locale = AppLocale.VI),
                        navController = controller,
                        startDestination = Destination.entries.first().route,
                    )
                }
            }
        }
        walk()
        restorer.recreate(beforeRestore = { previousApp = false })
    }

    @Test
    fun ac803BackStackRestoredFromRemovedHomeOpensMyExams() {
        restoreFourTabGraphInNextVersion {}

        composeRule.onNodeWithTag(ShellTestTags.BOTTOM_BAR).assertIsDisplayed()
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).assertIsSelected()
    }

    @Test
    fun ac803EveryTabOpensAfterDroppingFourTabGraphWithAllTabsVisited() {
        restoreFourTabGraphInNextVersion {
            Destination.entries.forEach { openOldTab(it.route) }
            openOldTab("home")
        }

        for (tab in listOf(Destination.History, Destination.Account, Destination.MyExams)) {
            composeRule.onNodeWithTag(ShellTestTags.navItem(tab)).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(ShellTestTags.screenTitle(tab)).assertIsDisplayed()
        }
    }

    @Test
    fun ac803LockedShellStateFromRemovedHomeOpensMyExams() {
        withStateOfRemovedGraph("home/catalog") { state ->
            val controller = rememberNavController()
            remember(controller) { controller.restoreShellState(state); true }
            Thi360App(
                preferences = AppPreferences(locale = AppLocale.VI),
                navController = controller,
                startDestination = Destination.entries.first().route,
            )
        }

        composeRule.onNodeWithTag(ShellTestTags.BOTTOM_BAR).assertIsDisplayed()
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).assertIsSelected()
    }

    @Test
    fun ac803CurrentShellStateIsStillRestored() {
        var phase by mutableStateOf(0)
        var state: Bundle? = null
        lateinit var first: NavHostController
        composeRule.setContent {
            if (phase == 0) {
                first = rememberShellNavController()
                Thi360App(navController = first)
            } else {
                val second = rememberShellNavController()
                remember(second) { second.restoreShellState(checkNotNull(state)); true }
                Thi360App(navController = second)
            }
        }
        composeRule.runOnIdle { first.navigate(Destination.History.route) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).assertIsSelected()
        composeRule.runOnIdle {
            state = first.saveShellState()
            phase = 1
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).assertIsSelected()
    }
}

@Composable
private fun FourTabGraph(controller: NavHostController) {
    NavHost(controller, startDestination = "home") {
        navigation(route = "home", startDestination = "home/catalog") {
            composable("home/catalog") { Text("catalog") }
        }
        for (tab in Destination.entries) {
            navigation(route = tab.route, startDestination = AppRoute.rootRouteFor(tab)) {
                composable(AppRoute.rootRouteFor(tab)) { Text(tab.route) }
            }
        }
    }
}
