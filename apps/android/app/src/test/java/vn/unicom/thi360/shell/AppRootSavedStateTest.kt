package vn.unicom.thi360.shell

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.composable
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SessionManager
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.testing.AppRootTestHarness
import vn.unicom.thi360.testing.SavedStateRestorer

/** AppRoot owns its nav controller here, as in the released app. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class AppRootSavedStateTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var harness: AppRootTestHarness
    private lateinit var restorer: SavedStateRestorer
    private lateinit var sessionManager: SessionManager
    private var hasRemovedRoute by mutableStateOf(false)

    @Before
    fun setUp() {
        harness = AppRootTestHarness(composeRule)
        harness.server.respondIndexed("listMyExams", 200, fixtureNameFilter = "empty")
        restorer = SavedStateRestorer(composeRule)
    }

    @After
    fun tearDown() {
        harness.close()
    }

    private fun mount() {
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = harness.server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(Tokens("access", "refresh", 300, 604800, false, "hv01", "acc-1")),
            localeProvider = { AppLocale.VI },
        )
        AppSessionContainer.setTestStack(harness.app, stack)
        sessionManager = stack.sessionManager
        restorer.setContent {
            CompositionLocalProvider(LocalShellGraphVersion provides if (hasRemovedRoute) 1 else 2) {
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    startDestination = REMOVED_ROUTE.takeIf { hasRemovedRoute },
                    extraDestinations = { if (hasRemovedRoute) composable(REMOVED_ROUTE) { Text(REMOVED_ROUTE) } },
                    sessionManager = sessionManager,
                    validateOnLaunch = false,
                    lockedContent = { Text("locked") },
                )
            }
        }
    }

    private fun lock() {
        composeRule.runOnIdle { sessionManager.lockSession() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LOCKED_HOST).assertIsDisplayed()
    }

    private fun unlock() {
        harness.server.respondIndexed("mobileRefresh", 200)
        runBlocking { sessionManager.unlockAndRefresh() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LOCKED_HOST).assertDoesNotExist()
    }

    private fun assertOpensAtMyExamsAndEveryTabWorks() {
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).assertIsSelected()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.MyExams)).assertIsDisplayed()
        for (tab in listOf(Destination.History, Destination.Account, Destination.MyExams)) {
            harness.openTab(tab)
            composeRule.onNodeWithTag(ShellTestTags.screenTitle(tab)).assertIsDisplayed()
        }
    }

    @Test
    fun ac803ProcessDeathKeepsOpenTabAndOtherTabsWork() {
        mount()
        harness.openTab(Destination.History)
        harness.openTab(Destination.Account)

        restorer.recreate()

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.Account)).assertIsSelected()
        harness.openTab(Destination.History)
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.History)).assertIsDisplayed()
    }

    @Test
    fun ac803StateOfRemovedRouteIsDroppedAfterProcessDeath() {
        hasRemovedRoute = true
        mount()

        restorer.recreate(beforeRestore = { hasRemovedRoute = false })

        assertOpensAtMyExamsAndEveryTabWorks()
    }

    @Test
    fun ac803LockedStateOfRemovedRouteIsDroppedAfterProcessDeath() {
        hasRemovedRoute = true
        mount()
        lock()

        restorer.recreate(beforeRestore = { hasRemovedRoute = false })
        unlock()

        assertOpensAtMyExamsAndEveryTabWorks()
    }

    @Test
    fun ac803LockedStateOfCurrentVersionKeepsOpenTabAfterProcessDeath() {
        mount()
        harness.openTab(Destination.History)
        lock()

        // Drops what SaveableStateHolder kept for the shell: only the state AppRoot saved when locking is left.
        restorer.recreate(
            transform = { saved ->
                saved.mapValues { (_, values) -> values.map { if (it is Map<*, *>) mutableMapOf<Any, Any>() else it } }
            },
        )
        unlock()

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).assertIsSelected()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.History)).assertIsDisplayed()
    }

    private companion object {
        const val REMOVED_ROUTE = "removed"
        const val LOCKED_HOST = "session_locked_host"
    }
}
