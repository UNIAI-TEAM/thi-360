package vn.unicom.thi360.feature.player

import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.feature.attemptengine.AttemptEngine
import vn.unicom.thi360.feature.attemptengine.EditSessionState
import vn.unicom.thi360.feature.attemptengine.EnginePosition
import vn.unicom.thi360.feature.attemptengine.FakeAttemptServer
import vn.unicom.thi360.feature.attemptengine.ItemId
import vn.unicom.thi360.feature.attemptengine.PartSelection
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.formula.FormulaRenderResult
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.feature.richcontent.model.RichInline

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h640dp-xhdpi")
class PlayerScrollPerformanceTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var server: FakeAttemptServer
    private lateinit var storeRoot: File
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        server = FakeAttemptServer().start()
        storeRoot = Files.createTempDirectory("thi360-scroll-perf-").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
        storeRoot.deleteRecursively()
    }

    @Test
    fun scrollingDoesNotEmitVisibleItemWhileDragInProgressAndPersistsOnSettle() {
        val attempt = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attempt50())
        val firstPart = PartSelection.sortedParts(attempt).first()
        val firstLeaf = PartSelection.leafItems(firstPart).first().itemId!!

        var engineState by mutableStateOf(PlayerTestFixtures.activeEngineState(attempt))
        val reportedItems = mutableListOf<ItemId>()

        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = attempt.attemptId.toString(),
                    engineState = engineState,
                    localUi = PlayerLocalUi(),
                    onVisibleItemChanged = { partId, itemId ->
                        if (itemId != null) {
                            reportedItems += itemId
                        }
                        engineState = engineState.copy(position = EnginePosition(partId, itemId))
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).performTouchInput {
            down(Offset(centerX, bottom * 0.85f))
            repeat(14) {
                moveBy(Offset(0f, -140f), delayMillis = 16L)
            }
        }
        composeRule.waitForIdle()

        val midDragCallbacks = reportedItems.size
        assertEquals(
            "onVisibleItemChanged must not fire mid-scroll while user drag is still active",
            0,
            midDragCallbacks,
        )

        composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).performTouchInput {
            up()
        }
        composeRule.waitForIdle()

        assertTrue(
            "Expected visible item to be persisted once scrolling settles",
            reportedItems.isNotEmpty(),
        )
        assertNotEquals(
            "Expected settled visible item to advance past the first question",
            firstLeaf,
            reportedItems.last(),
        )
    }

    @Test
    fun playerHostDoesNotMutateEnginePositionMidScroll() {
        val attempt = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attempt50())
        val firstPart = PartSelection.sortedParts(attempt).first()
        val firstLeaf = PartSelection.leafItems(firstPart).first().itemId!!
        server.setAttemptState(attempt)

        val engine = AttemptEngine(
            attemptId = attempt.attemptId,
            accountId = "acc-scroll-perf",
            api = server.virtualTimeApi(),
            store = AccountScopedStore(storeRoot, "acc-scroll-perf"),
            connectivity = MutableConnectivityMonitor(true),
            scope = scope,
        )

        val positionChanges = AtomicInteger(0)
        var lastSeenItemId: ItemId? = null
        val collector = scope.launch {
            engine.state.collect { state ->
                val itemId = state.position?.itemId
                if (itemId != null && itemId != lastSeenItemId) {
                    if (lastSeenItemId != null) {
                        positionChanges.incrementAndGet()
                    }
                    lastSeenItemId = itemId
                }
            }
        }

        try {
            composeRule.setContent {
                PlayerTestTheme {
                    PlayerHost(
                        attemptId = attempt.attemptId.toString(),
                        engine = engine,
                        onCloseAttempt = {},
                        onBackToMyExams = {},
                        onViewResult = {},
                        onReplaceAttempt = {},
                        onOpenPrepare = {},
                    )
                }
            }

            waitForEngineState(composeRule, engine) { it.session is EditSessionState.Editing }
            val beforeDragChanges = positionChanges.get()

            composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).performTouchInput {
                down(Offset(centerX, bottom * 0.85f))
                repeat(14) {
                    moveBy(Offset(0f, -140f), delayMillis = 16L)
                }
            }
            composeRule.waitForIdle()

            assertEquals(
                "PlayerHost must not call engine.position() while scrolling is in progress",
                beforeDragChanges,
                positionChanges.get(),
            )

            composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).performTouchInput {
                up()
            }
            composeRule.waitForIdle()
            composeRule.mainClock.advanceTimeBy(350L)
            composeRule.waitForIdle()

            assertNotEquals(
                "Engine position must update to the visible question once scroll settles",
                firstLeaf,
                engine.state.value.position?.itemId,
            )
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun playerHostNarrowBarAndGridSheetFollowSettledPosition() {
        val attempt = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attempt50())
        val leafIds = PartSelection.leafItems(PartSelection.sortedParts(attempt).first()).map { it.itemId!! }
        server.setAttemptState(attempt)

        val engine = AttemptEngine(
            attemptId = attempt.attemptId,
            accountId = "acc-scroll-grid",
            api = server.virtualTimeApi(),
            store = AccountScopedStore(storeRoot, "acc-scroll-grid"),
            connectivity = MutableConnectivityMonitor(true),
            scope = scope,
        )

        composeRule.setContent {
            PlayerTestTheme {
                PlayerHost(
                    attemptId = attempt.attemptId.toString(),
                    engine = engine,
                    onCloseAttempt = {},
                    onBackToMyExams = {},
                    onViewResult = {},
                    onReplaceAttempt = {},
                    onOpenPrepare = {},
                )
            }
        }
        waitForEngineState(composeRule, engine) { it.session is EditSessionState.Editing }

        composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).performTouchInput {
            down(Offset(centerX, bottom * 0.85f))
            repeat(14) {
                moveBy(Offset(0f, -140f), delayMillis = 16L)
            }
            up()
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(350L)
        composeRule.waitForIdle()

        val settledId = engine.state.value.position?.itemId!!
        val settledIndex = leafIds.indexOf(settledId) + 1
        assertTrue("Expected the settled position to move past the first question", settledIndex > 1)

        composeRule.onNodeWithTag(PlayerTestTags.NARROW_GRID_BUTTON)
            .assertContentDescriptionEquals("Danh sách câu $settledIndex/${leafIds.size}")
            .performClick()
        composeRule.onNodeWithTag(PlayerTestTags.GRID_LIST)
            .performScrollToNode(hasTestTag(PlayerTestTags.gridCell(settledId.toString())))
        composeRule.onNodeWithTag(PlayerTestTags.gridCell(settledId.toString())).assertIsSelected()
    }

    @Test
    fun clockTickDoesNotRecomposeVisibleQuestionCards() {
        val baseAttempt = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attempt50())
        val basePart = PartSelection.sortedParts(baseAttempt).first()
        val sampleAttachments = basePart.items.orEmpty()
            .firstNotNullOf { item -> item.attachments?.takeIf { it.isNotEmpty() } }
        val patchedItems = basePart.items.orEmpty().mapIndexed { index, item ->
            if (index == 0) item.copy(attachments = sampleAttachments) else item
        }
        val attempt = baseAttempt.copy(
            parts = baseAttempt.parts?.map { part ->
                if (part.partId == basePart.partId) part.copy(items = patchedItems) else part
            },
        )

        var engineState by mutableStateOf(PlayerTestFixtures.activeEngineState(attempt))
        val attachmentRenderCount = AtomicInteger(0)
        val countingHost = object : PlayerAttachmentHost {
            @Composable
            override fun RenderAttachments(context: PlayerAttachmentContext) {
                attachmentRenderCount.incrementAndGet()
            }
        }

        composeRule.setContent {
            PlayerTestTheme {
                CompositionLocalProvider(LocalPlayerAttachmentHost provides countingHost) {
                    PlayerScreen(
                        attemptId = attempt.attemptId.toString(),
                        engineState = engineState,
                        localUi = PlayerLocalUi(),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val baselineRenders = attachmentRenderCount.get()
        assertTrue("Expected first item attachment slot to render once", baselineRenders >= 1)

        repeat(3) { step ->
            composeRule.runOnIdle {
                engineState = engineState.copy(
                    clock = engineState.clock.copy(
                        remainingMs = engineState.clock.remainingMs - (step + 1) * 1_000L,
                    ),
                )
            }
            composeRule.waitForIdle()
        }

        assertEquals(
            "1-second timer ticks must not recompose visible question items in PlayerContent",
            baselineRenders,
            attachmentRenderCount.get(),
        )
    }

    @Test
    fun playerContentPrewarmsOffscreenRowsOffMainThread() {
        val attempt = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attempt50())
        val engineState = PlayerTestFixtures.activeEngineState(attempt)

        val delegate = SourceBoxFormulaEngine()
        val backgroundFormulas = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
        val mainFormulas = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
        val trackingEngine = object : FormulaEngine {
            override fun render(
                formula: RichInline.Formula,
                textSizePx: Float,
                color: Int,
            ): FormulaRenderResult {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    mainFormulas += formula.source
                } else {
                    backgroundFormulas += formula.source
                }
                return delegate.render(formula, textSizePx, color)
            }
        }

        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = attempt.attemptId.toString(),
                    engineState = engineState,
                    localUi = PlayerLocalUi(),
                    formulaEngine = trackingEngine,
                )
            }
        }
        composeRule.waitForIdle()

        val deadlineMs = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadlineMs && backgroundFormulas.size < 10) {
            composeRule.mainClock.advanceTimeByFrame()
            Thread.sleep(25L)
        }

        assertTrue(
            "Expected off-screen rows beyond the first viewport to be prewarmed off the main thread before scrolling " +
                "(backgroundFormulas=${backgroundFormulas.size}, mainFormulas=${mainFormulas.size})",
            backgroundFormulas.size >= 10,
        )
    }
}
