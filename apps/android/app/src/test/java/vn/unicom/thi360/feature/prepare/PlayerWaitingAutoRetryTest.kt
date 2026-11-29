package vn.unicom.thi360.feature.prepare

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.feature.attemptengine.FakeAttemptServer
import vn.unicom.thi360.feature.player.FakePlayerPrepareApi
import vn.unicom.thi360.feature.player.PlayerTestFixtures
import vn.unicom.thi360.shell.Thi360App
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.AppRoute
import vn.unicom.thi360.shell.routes.LocalPlayerRouteOverrides
import vn.unicom.thi360.shell.routes.PlayerRouteOverrides

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class PlayerWaitingAutoRetryTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var server: FakeAttemptServer
    private lateinit var storeRoot: File

    @Before
    fun setUp() {
        server = FakeAttemptServer().start()
        storeRoot = Files.createTempDirectory("thi360-player-auto-retry-").toFile()
    }

    @After
    fun tearDown() {
        server.shutdown()
        storeRoot.deleteRecursively()
    }

    @Test
    fun chainCarriedThroughOnReplaceAttemptAcrossRoutesStopsAtTheThirdRestart() {
        val stale = PlayerTestFixtures.attemptState("aborted")
        server.setAttemptState(stale)
        val store = AccountScopedStore(storeRoot, "acc-auto-retry")
        val startContextStore = StartContextStore(store)
        startContextStore.save(
            stale.attemptId,
            StartContext(
                entitlementId = UUID.randomUUID().toString(),
                examTitle = "HSA Auto Retry",
                examKindLabel = "HSA",
            ),
        )

        val issuedAttemptIds = mutableListOf<UUID>()
        val prepareApi = FakePlayerPrepareApi(
            getStateHandler = { id -> ApiResult.Success(AutoRetryFixtures.busyState(id)) },
            startHandler = { _, _ ->
                val newId = AutoRetryFixtures.attemptId(issuedAttemptIds.size + 1)
                issuedAttemptIds += newId
                server.setAttemptState(AutoRetryFixtures.busyState(newId))
                ApiResult.Success(AutoRetryFixtures.startingStart(newId))
            },
        )
        val overrides = PlayerRouteOverrides(
            attemptApi = server.virtualTimeApi(),
            prepareApi = prepareApi,
            store = store,
            accountId = "acc-auto-retry",
            connectivity = MutableConnectivityMonitor(true),
            startContextStore = startContextStore,
        )

        var navigator: AppNavigator? = null
        composeRule.setContent {
            val navController = rememberNavController()
            val appNav = AppNavigator(navController)
            navigator = appNav
            CompositionLocalProvider(LocalPlayerRouteOverrides provides overrides) {
                Thi360App(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    navController = navController,
                    navigator = appNav,
                )
            }
        }

        val nav = navigator!!
        fun routeAttemptId(): String? =
            nav.navController.currentBackStackEntry?.arguments?.getString(AppRoute.ARG_ATTEMPT_ID)

        composeRule.runOnIdle { nav.openAttempt(stale.attemptId.toString()) }
        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodes(hasTestTag(PrepareTestTags.WAITING_RETRY_BUTTON))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(0, prepareApi.startCalls)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).performClick()

        val visitedRoutes = mutableListOf<String?>()
        composeRule.waitUntil(60_000L) {
            val routeId = routeAttemptId()
            if (visitedRoutes.lastOrNull() != routeId) visitedRoutes += routeId
            routeId != stale.attemptId.toString() &&
                composeRule.onAllNodes(hasTestTag(PrepareTestTags.WAITING_RETRY_BUTTON))
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.mainClock.advanceTimeBy(60_000L)
        composeRule.waitForIdle()

        assertEquals("one manual start and exactly three automatic restarts", 4, prepareApi.startCalls)
        assertEquals(issuedAttemptIds.last().toString(), routeAttemptId())
        assertEquals(
            "each restart replaced the route with the new attempt id",
            issuedAttemptIds.map(UUID::toString),
            visitedRoutes.filter { it != stale.attemptId.toString() },
        )
    }
}
