package vn.unicom.thi360.feature.prepare

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
    val composeRule = createAndroidComposeRule<ComponentActivity>()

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

    private class Mounted(
        val navigator: AppNavigator,
        val prepareApi: FakePlayerPrepareApi,
        val issuedAttemptIds: List<UUID>,
        val staleAttemptId: UUID,
    ) {
        fun routeAttemptId(): String? =
            navigator.navController.currentBackStackEntry?.arguments?.getString(AppRoute.ARG_ATTEMPT_ID)
    }

    /** Opens a stale aborted attempt in the player; every restart then aborts with `GENERATION_BUSY`. */
    private fun mountStaleAttemptInPlayer(): Mounted {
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
        composeRule.runOnIdle { nav.openAttempt(stale.attemptId.toString()) }
        composeRule.waitUntil(10_000L) { retryButtonShown() }
        assertEquals(0, prepareApi.startCalls)
        return Mounted(nav, prepareApi, issuedAttemptIds, stale.attemptId)
    }

    private fun retryButtonShown(): Boolean =
        composeRule.onAllNodes(hasTestTag(PrepareTestTags.WAITING_RETRY_BUTTON)).fetchSemanticsNodes().isNotEmpty()

    private fun failedSectionShown(): Boolean =
        composeRule.onAllNodes(hasTestTag(PrepareTestTags.WAITING_FAILED_SECTION)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun chainCarriedThroughOnReplaceAttemptAcrossRoutesStopsAtTheThirdRestart() {
        val mounted = mountStaleAttemptInPlayer()
        val stale = mounted.staleAttemptId.toString()
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).performClick()

        val visitedRoutes = mutableListOf<String?>()
        composeRule.waitUntil(60_000L) {
            val routeId = mounted.routeAttemptId()
            if (visitedRoutes.lastOrNull() != routeId) visitedRoutes += routeId
            routeId != stale && retryButtonShown()
        }
        composeRule.mainClock.advanceTimeBy(60_000L)
        composeRule.waitForIdle()

        assertEquals("one manual start and exactly three automatic restarts", 4, mounted.prepareApi.startCalls)
        assertEquals(mounted.issuedAttemptIds.last().toString(), mounted.routeAttemptId())
        assertEquals(
            "each restart replaced the route with the new attempt id",
            mounted.issuedAttemptIds.map(UUID::toString),
            visitedRoutes.filter { it != stale },
        )
    }

    private companion object {
        /** Longer than the NavHost default fade (700 ms), shorter than the first delay (2 s ± 20 %). */
        const val STALE_EXIT_FRAMES = 1_000 / 32
    }

    @Test
    fun errorScreenNeverShowsDuringTheRouteTransitionsOfTheChain() {
        // R1-1 (AC-13): the popped entry stays composed while the NavHost fades it out, so it must
        // keep its body instead of switching to the error screen. Step the clock frame by frame.
        val mounted = mountStaleAttemptInPlayer()
        val stale = mounted.staleAttemptId.toString()
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).performClick()
        composeRule.mainClock.autoAdvance = false

        var failedFramesMidChain = 0
        var frames = 0
        while (!(mounted.prepareApi.startCalls == 4 && mounted.routeAttemptId() != stale && retryButtonShown())) {
            composeRule.mainClock.advanceTimeBy(32L)
            frames++
            // The stale screen was the error screen before the tap; skip its own fade-out.
            if (frames > STALE_EXIT_FRAMES && mounted.prepareApi.startCalls < 4 && failedSectionShown()) {
                failedFramesMidChain++
            }
            assertTrue("chain did not finish within 60 s of virtual time", frames < 60_000 / 32)
        }

        assertEquals("the error screen showed while the chain was still running", 0, failedFramesMidChain)
        assertEquals(4, mounted.prepareApi.startCalls)
        assertEquals(mounted.issuedAttemptIds.last().toString(), mounted.routeAttemptId())
    }

    @Test
    fun goingToBackgroundRightAfterAHandOffStopsTheChainBeforeTheNextScreenMounts() {
        // R2-1 (AC-19): the next route is still loading when the app goes to the background; on
        // return its waiting screen must show the error screen instead of restarting on its own.
        val mounted = mountStaleAttemptInPlayer()
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).performClick()
        composeRule.mainClock.autoAdvance = false

        var frames = 0
        while (mounted.prepareApi.startCalls < 2) {
            composeRule.mainClock.advanceTimeBy(16L)
            frames++
            assertTrue("first automatic restart did not happen", frames < 10_000 / 16)
        }
        assertEquals(mounted.issuedAttemptIds[1].toString(), mounted.routeAttemptId())
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.mainClock.advanceTimeBy(10_000L)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.mainClock.advanceTimeBy(60_000L)
        composeRule.waitForIdle()

        assertEquals("no automatic restart after the return", 2, mounted.prepareApi.startCalls)
        assertTrue(failedSectionShown())
        assertTrue(retryButtonShown())
    }
}
