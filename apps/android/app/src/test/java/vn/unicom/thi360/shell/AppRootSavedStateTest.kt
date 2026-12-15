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
import org.junit.Assert.assertEquals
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
import vn.unicom.thi360.testing.ContractFakeServer
import vn.unicom.thi360.testing.SavedStateRestorer

/** AppRoot owns its nav controller here, as in the released app. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class AppRootSavedStateTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var harness: AppRootTestHarness
    private lateinit var restorer: SavedStateRestorer
    private var session by mutableStateOf<SessionManager?>(null)
    private val tokens = Tokens("access", "refresh", 300, 604800, false, "hv01", ContractFakeServer.DEFAULT_ME_ACCOUNT_ID)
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

    /** A new app process: the stored tokens survive, the session generation starts again at 0. */
    private fun startProcess(startLocked: Boolean = false) {
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = harness.server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(tokens),
            localeProvider = { AppLocale.VI },
            startLocked = startLocked,
        )
        AppSessionContainer.setTestStack(harness.app, stack)
        session = stack.sessionManager
    }

    private fun mount() {
        startProcess()
        setContent()
    }

    private fun setContent() {
        restorer.setContent {
            CompositionLocalProvider(LocalShellGraphVersion provides if (hasRemovedRoute) 1 else 2) {
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    startDestination = REMOVED_ROUTE.takeIf { hasRemovedRoute },
                    extraDestinations = { if (hasRemovedRoute) composable(REMOVED_ROUTE) { Text(REMOVED_ROUTE) } },
                    sessionManager = session,
                    validateOnLaunch = false,
                    lockedContent = { Text("locked") },
                )
            }
        }
    }

    private fun lock() {
        composeRule.runOnIdle { checkNotNull(session).lockSession() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LOCKED_HOST).assertIsDisplayed()
    }

    private fun unlock() {
        harness.server.respondIndexed("mobileRefresh", 200)
        runBlocking { checkNotNull(session).unlockAndRefresh() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LOCKED_HOST).assertDoesNotExist()
    }

    private fun assertOpensAtMyExamsAndEveryTabWorks() {
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).assertIsSelected()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.MyExams)).assertIsDisplayed()
        for (tab in listOf(Destination.History, Destination.Analysis, Destination.Account, Destination.MyExams)) {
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

    /** Signed in during this run, so the shell state is kept under generation 1 and a restart looks under 0. */
    @Test
    fun ac803LockedStateOfCurrentVersionKeepsOpenTabAfterProcessDeath() {
        startProcess()
        runBlocking { checkNotNull(session).adoptSession(tokens) }
        setContent()
        harness.openTab(Destination.History)
        lock()
        assertEquals(1L, checkNotNull(session).sessionGeneration.value)

        restorer.recreate(beforeRestore = { startProcess(startLocked = true) })
        assertEquals(0L, checkNotNull(session).sessionGeneration.value)
        composeRule.onNodeWithTag(LOCKED_HOST).assertIsDisplayed()
        unlock()

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).assertIsSelected()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.History)).assertIsDisplayed()
    }

    private companion object {
        const val REMOVED_ROUTE = "removed"
        const val LOCKED_HOST = "session_locked_host"
    }
}
