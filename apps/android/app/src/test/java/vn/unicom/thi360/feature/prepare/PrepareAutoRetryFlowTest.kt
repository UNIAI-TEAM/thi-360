package vn.unicom.thi360.feature.prepare

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.attemptId
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.busyStart
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.feature.richcontent.ui.LocalFormulaEngine
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.testing.ContractFakeServer

/** End-to-end through the prepare route: busy aborts restart on their own and the count belongs to the chain. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class PrepareAutoRetryFlowTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: Thi360Application
    private lateinit var server: ContractFakeServer
    private val starts = AtomicInteger(0)
    private val entitlementId = PrepareTestFixtures.loadPrepare("per-part").entitlementId.toString()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = ContractFakeServer().start()
        app.setTestOverrides(connectivityMonitor = MutableConnectivityMonitor(initialOnline = true))
        server.respondJson(
            "GET",
            "/api/v1/me/entitlements/$entitlementId/prepare",
            200,
            PrepareTestFixtures.encodePrepare(PrepareTestFixtures.loadPrepare("per-part")),
        )
        server.respond("POST", "/api/v1/me/attempts") {
            val n = starts.incrementAndGet()
            ContractFakeServer.jsonResponse(200, PrepareTestFixtures.encodeStart(busyStart(attemptId(n))))
        }
    }

    @After
    fun tearDown() {
        PrepareSessionMemory.clearAllForTesting()
        AppSessionContainer.setTestStack(app, null)
        app.setTestOverrides()
        server.shutdown()
    }

    private fun failedShown(): Boolean =
        composeRule.onAllNodes(hasTestTag(PrepareTestTags.WAITING_FAILED_SECTION)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun exhaustedChainShowsTheBusyErrorAndRetryOpensANewChain() {
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens(
                    accessToken = "flow-auto-retry-access",
                    refreshToken = "flow-auto-retry-refresh",
                    accessExpiresIn = 3600,
                    refreshExpiresIn = 86400,
                    mustChangePassword = false,
                    accountId = ContractFakeServer.DEFAULT_ME_ACCOUNT_ID,
                    username = "hv01",
                ),
            ),
            localeProvider = { AppLocale.VI },
        )
        AppSessionContainer.setTestStack(app, stack)
        var navigator: AppNavigator? = null
        composeRule.setContent {
            val navController = rememberNavController()
            val nav = remember(navController) { AppNavigator(navController) }
            navigator = nav
            CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    navController = navController,
                    navigator = nav,
                    sessionManager = stack.sessionManager,
                    validateOnLaunch = false,
                )
            }
        }
        composeRule.runOnIdle {
            val nav = checkNotNull(navigator)
            nav.switchTab(Destination.MyExams, reload = false)
            nav.openPrepare(entitlementId)
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            runCatching {
                composeRule.onNodeWithTag(PrepareTestTags.LIST)
                    .performScrollToNode(hasTestTag(PrepareTestTags.START_BUTTON))
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(PrepareTestTags.START_BUTTON).performClick()
        composeRule.waitUntil(timeoutMillis = 20_000) {
            ShadowLooper.idleMainLooper(250L, TimeUnit.MILLISECONDS)
            failedShown()
        }
        ShadowLooper.idleMainLooper(30_000L, TimeUnit.MILLISECONDS)
        composeRule.waitForIdle()
        assertEquals("one start and three automatic restarts", 4, starts.get())
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_FAILED_REASON)
            .assertTextContains("Hệ thống đang có nhiều yêu cầu tạo đề", substring = true)

        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).performClick()
        // The server counts the start when the request arrives; the screen leaves the retrying body
        // only once the response is processed, so wait for the body rather than the count.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            starts.get() == 5 &&
                composeRule.onAllNodes(hasTestTag(PrepareTestTags.WAITING_POLLING_SECTION))
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_POLLING_SECTION).assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper(250L, TimeUnit.MILLISECONDS)
            starts.get() == 6
        }
    }
}
