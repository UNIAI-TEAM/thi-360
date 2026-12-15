package vn.unicom.thi360.feature.prepare

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.StartAttemptResponse
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.abortedStart
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.attemptId
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.busyStart
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.busyState
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.startingStart
import vn.unicom.thi360.feature.prepare.waiting.AttemptRestart
import vn.unicom.thi360.feature.prepare.waiting.AttemptWaitingScreen
import vn.unicom.thi360.feature.prepare.waiting.AutoRetryChain
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.feature.richcontent.ui.LocalFormulaEngine
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.testing.ContractFakeServer

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class WaitingAutoRetryLifecycleTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var storeRoot: File
    private lateinit var store: StartContextStore
    private val entitlementId = PrepareTestFixtures.loadPrepare("per-part").entitlementId.toString()

    @Before
    fun setUp() {
        val (root, created) = AutoRetryFixtures.tempStore("thi360-auto-retry-lifecycle-")
        storeRoot = root
        store = created
        store.save(
            attemptId(1),
            StartContext(entitlementId = entitlementId, examTitle = "HSA", examKindLabel = "HSA"),
        )
    }

    @After
    fun tearDown() {
        PrepareSessionMemory.clearAllForTesting()
        storeRoot.deleteRecursively()
    }

    @Test
    fun viewModelGoingToBackgroundDuringTheDelayStopsTheChainAndShowsTheErrorOnReturn() = runTest {
        val api = ScriptedPrepareApi()
        api.enqueueStart(
            ApiResult.Success(busyStart(attemptId(1))),
            ApiResult.Success(startingStart(attemptId(2))),
        )
        val vm = PrepareViewModel(
            entitlementId = entitlementId,
            api = api,
            startContextStore = store,
            scope = backgroundScope,
            clockMillis = { testScheduler.currentTime },
            random = AutoRetryFixtures.fixedRandom(0.5),
        )
        vm.ensureLoaded()
        runCurrent()
        vm.startAttempt()
        runCurrent()
        assertEquals(WaitingPhase.AutoRetrying(used = 1, showsBusy = false), vm.state.value.waiting)

        advanceTimeBy(1_000L)
        vm.setForeground(false)
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(1, api.startKeys.size)

        vm.setForeground(true)
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(1, api.startKeys.size)
        assertEquals(WaitingPhase.Failed("GENERATION_BUSY"), vm.state.value.waiting)

        vm.retryFromWaiting()
        runCurrent()
        assertEquals(2, api.startKeys.size)
        vm.clear()
    }

    @Test
    fun viewModelBackgroundedWhilePollingDoesNotRestartWhenTheBusyAbortIsSeenOnReturn() = runTest {
        val api = ScriptedPrepareApi()
        api.enqueueStart(ApiResult.Success(startingStart(attemptId(1))))
        val vm = PrepareViewModel(
            entitlementId = entitlementId,
            api = api,
            startContextStore = store,
            scope = backgroundScope,
            clockMillis = { testScheduler.currentTime },
            random = AutoRetryFixtures.fixedRandom(0.5),
        )
        vm.ensureLoaded()
        runCurrent()
        vm.startAttempt()
        runCurrent()
        vm.setForeground(false)
        api.stateFor = { id -> ApiResult.Success(busyState(id)) }
        vm.setForeground(true)
        runCurrent()
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(1, api.startKeys.size)
        assertEquals(WaitingPhase.Failed("GENERATION_BUSY"), vm.state.value.waiting)
        vm.clear()
    }

    @Test
    fun waitingScreenGoingToBackgroundDuringTheDelayStopsTheChainAndShowsTheErrorOnReturn() {
        val api = ScriptedPrepareApi()
        api.enqueueStart(ApiResult.Success(startingStart(attemptId(2))))
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.currentState = Lifecycle.State.RESUMED

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                    AttemptWaitingScreen(
                        attemptId = attemptId(1).toString(),
                        examTitle = "HSA",
                        context = null,
                        origin = WaitingOrigin.Player,
                        onReady = {},
                        onRestarted = {},
                        onOpenPrepare = {},
                        onMyExams = {},
                        initialState = AttemptStateResponse.State.ABORTED,
                        initialAbortReason = "GENERATION_BUSY",
                        autoRetryChain = AutoRetryChain(),
                        random = AutoRetryFixtures.fixedRandom(0.5),
                        prepareApi = api,
                        startContextStore = store,
                        clockMillis = { composeRule.mainClock.currentTime },
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_POLLING_SECTION).assertIsDisplayed()

        composeRule.runOnIdle { owner.registry.currentState = Lifecycle.State.CREATED }
        composeRule.mainClock.advanceTimeBy(60_000L)
        composeRule.runOnIdle { owner.registry.currentState = Lifecycle.State.RESUMED }
        composeRule.mainClock.advanceTimeBy(60_000L)
        composeRule.waitForIdle()
        assertEquals(0, api.startKeys.size)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_FAILED_SECTION).assertIsDisplayed()

        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).performClick()
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule.waitForIdle()
        assertEquals(1, api.startKeys.size)
    }

    private fun resumedOwner() = object : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }.also { it.registry.currentState = Lifecycle.State.RESUMED }

    private fun mountWithOwner(
        owner: LifecycleOwner,
        api: ScriptedPrepareApi,
        restarts: MutableList<AttemptRestart>,
        chain: AutoRetryChain?,
        initialState: AttemptStateResponse.State,
        initialAbortReason: String?,
    ) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                    AttemptWaitingScreen(
                        attemptId = attemptId(1).toString(),
                        examTitle = "HSA",
                        context = null,
                        origin = WaitingOrigin.Player,
                        onReady = {},
                        onRestarted = { restarts += it },
                        onOpenPrepare = {},
                        onMyExams = {},
                        initialState = initialState,
                        initialAbortReason = initialAbortReason,
                        autoRetryChain = chain,
                        random = AutoRetryFixtures.fixedRandom(0.5),
                        prepareApi = api,
                        startContextStore = store,
                        clockMillis = { composeRule.mainClock.currentTime },
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
    }

    private fun advanceScreen(ms: Long) {
        composeRule.mainClock.advanceTimeBy(ms)
        composeRule.waitForIdle()
    }

    @Test
    fun viewModelGoingToBackgroundWhileAManualRetryCallIsInFlightEndsThatChain() = runTest {
        // R1-2: the chain opened by the retry tap must not come back when the call returns.
        val api = ScriptedPrepareApi()
        api.enqueueStart(
            ApiResult.Success(abortedStart(attemptId(1), StartAttemptResponse.AbortReason.STALE_STARTING)),
            ApiResult.Success(startingStart(attemptId(2))),
        )
        val vm = PrepareViewModel(
            entitlementId = entitlementId,
            api = api,
            startContextStore = store,
            scope = backgroundScope,
            clockMillis = { testScheduler.currentTime },
            random = AutoRetryFixtures.fixedRandom(0.5),
        )
        vm.ensureLoaded()
        runCurrent()
        vm.startAttempt()
        runCurrent()
        assertEquals(WaitingPhase.Failed("STALE_STARTING"), vm.state.value.waiting)

        val gate = CompletableDeferred<Unit>()
        api.startGate = gate
        vm.retryFromWaiting()
        runCurrent()
        assertEquals(2, api.startKeys.size)
        vm.setForeground(false)
        gate.complete(Unit)
        runCurrent()

        api.stateFor = { id -> ApiResult.Success(busyState(id)) }
        vm.setForeground(true)
        runCurrent()
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(2, api.startKeys.size)
        assertEquals(WaitingPhase.Failed("GENERATION_BUSY"), vm.state.value.waiting)
        vm.clear()
    }

    @Test
    fun waitingScreenGoingToBackgroundWhileAManualRetryCallIsInFlightHandsOffNoChain() {
        val api = ScriptedPrepareApi()
        api.enqueueStart(ApiResult.Success(startingStart(attemptId(2))))
        val restarts = mutableListOf<AttemptRestart>()
        val owner = resumedOwner()
        mountWithOwner(
            owner,
            api,
            restarts,
            chain = null,
            initialState = AttemptStateResponse.State.ABORTED,
            initialAbortReason = "GENERATION_BUSY",
        )
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_FAILED_SECTION).assertIsDisplayed()

        val gate = CompletableDeferred<Unit>()
        api.startGate = gate
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).performClick()
        advanceScreen(100L)
        assertEquals(1, api.startKeys.size)
        composeRule.runOnIdle { owner.registry.currentState = Lifecycle.State.CREATED }
        composeRule.runOnIdle { gate.complete(Unit) }
        advanceScreen(100L)
        assertEquals(listOf(AttemptRestart(attemptId(2).toString(), null)), restarts)
    }

    @Test
    fun waitingScreenBackgroundedWhilePollingDoesNotRestartWhenTheBusyAbortIsSeenOnReturn() {
        // R1-3 (a): ON_STOP while polling clears the chain.
        val api = ScriptedPrepareApi()
        val restarts = mutableListOf<AttemptRestart>()
        val owner = resumedOwner()
        mountWithOwner(
            owner,
            api,
            restarts,
            chain = AutoRetryChain(),
            initialState = AttemptStateResponse.State.STARTING,
            initialAbortReason = null,
        )
        advanceScreen(1_000L)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_POLLING_SECTION).assertIsDisplayed()

        composeRule.runOnIdle { owner.registry.currentState = Lifecycle.State.CREATED }
        api.stateFor = { id -> ApiResult.Success(busyState(id)) }
        advanceScreen(5_000L)
        composeRule.runOnIdle { owner.registry.currentState = Lifecycle.State.RESUMED }
        advanceScreen(60_000L)
        assertEquals(0, api.startKeys.size)
        assertTrue(restarts.isEmpty())
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_FAILED_SECTION).assertIsDisplayed()
    }

    @Test
    fun rotatingThePlayerWaitingScreenDuringTheDelayKeepsTheCountAndStillRestarts() {
        // R1-3 (b): a real activity recreation is a configuration change; the chain survives it.
        val api = ScriptedPrepareApi()
        api.enqueueStart(ApiResult.Success(startingStart(attemptId(2))))
        val restarts = mutableListOf<AttemptRestart>()
        fun mount() {
            composeRule.activityRule.scenario.onActivity { activity ->
                activity.setContent {
                    Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                        AttemptWaitingScreen(
                            attemptId = attemptId(1).toString(),
                            examTitle = "HSA",
                            context = null,
                            origin = WaitingOrigin.Player,
                            onReady = {},
                            onRestarted = { restarts += it },
                            onOpenPrepare = {},
                            onMyExams = {},
                            initialState = AttemptStateResponse.State.ABORTED,
                            initialAbortReason = "GENERATION_BUSY",
                            autoRetryChain = AutoRetryChain(used = 1),
                            random = AutoRetryFixtures.fixedRandom(0.5),
                            prepareApi = api,
                            startContextStore = store,
                            clockMillis = { SystemClock.uptimeMillis() },
                        )
                    }
                }
            }
        }
        mount()
        ShadowLooper.idleMainLooper(1_000L, TimeUnit.MILLISECONDS)
        composeRule.waitForIdle()
        assertEquals(0, api.startKeys.size)

        composeRule.activityRule.scenario.recreate()
        mount()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_POLLING_SECTION).assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodes(hasTestTag(PrepareTestTags.WAITING_FAILED_SECTION)).fetchSemanticsNodes().isEmpty(),
        )

        composeRule.waitUntil(timeoutMillis = 10_000) {
            ShadowLooper.idleMainLooper(250L, TimeUnit.MILLISECONDS)
            restarts.isNotEmpty()
        }
        assertEquals(1, api.startKeys.size)
        assertEquals(2, restarts.single().chain?.used)
    }


    @Test
    fun rotatingThePrepareScreenMidChainKeepsTheCountSoTheChainStillStopsAtTheThirdRestart() {
        val app = ApplicationProvider.getApplicationContext<Thi360Application>()
        val server = ContractFakeServer().start()
        app.setTestOverrides(connectivityMonitor = MutableConnectivityMonitor(initialOnline = true))
        try {
            val preparePath = "/api/v1/me/entitlements/$entitlementId/prepare"
            server.respondJson(
                "GET",
                preparePath,
                200,
                PrepareTestFixtures.encodePrepare(PrepareTestFixtures.loadPrepare("per-part")),
            )
            val starts = AtomicInteger(0)
            server.respond("POST", "/api/v1/me/attempts") {
                val n = starts.incrementAndGet()
                ContractFakeServer.jsonResponse(200, PrepareTestFixtures.encodeStart(busyStart(attemptId(n))))
            }
            val stack = Thi360ApiFactory.createSessionStack(
                baseUrl = server.url("/"),
                environment = Environment.DEV,
                tokenStore = InMemoryTokenStore(
                    Tokens(
                        accessToken = "auto-retry-access",
                        refreshToken = "auto-retry-refresh",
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
            fun mountAppRoot() {
                composeRule.activityRule.scenario.onActivity { activity ->
                    activity.setContent {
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
                }
            }

            mountAppRoot()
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
            composeRule.waitUntil(timeoutMillis = 5_000) {
                ShadowLooper.idleMainLooper()
                starts.get() == 1
            }

            // Advance in small steps: the 2 s delay only starts once response 1 has been processed.
            composeRule.waitUntil(timeoutMillis = 10_000) {
                ShadowLooper.idleMainLooper(250L, TimeUnit.MILLISECONDS)
                starts.get() == 2
            }

            composeRule.activityRule.scenario.recreate()
            mountAppRoot()
            composeRule.waitForIdle()

            composeRule.waitUntil(timeoutMillis = 20_000) {
                ShadowLooper.idleMainLooper(250L, TimeUnit.MILLISECONDS)
                composeRule.onAllNodes(hasTestTag(PrepareTestTags.WAITING_FAILED_SECTION))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            ShadowLooper.idleMainLooper(30_000L, TimeUnit.MILLISECONDS)
            composeRule.waitForIdle()
            assertEquals(4, starts.get())
        } finally {
            AppSessionContainer.setTestStack(app, null)
            app.setTestOverrides()
            server.shutdown()
        }
    }
}
