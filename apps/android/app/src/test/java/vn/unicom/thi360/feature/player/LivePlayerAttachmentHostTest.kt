package vn.unicom.thi360.feature.player

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.model.AttemptAttachmentView
import vn.unicom.thi360.core.network.generated.model.AttemptItemView
import vn.unicom.thi360.core.network.generated.model.AttemptPartStateView
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.OptionView
import vn.unicom.thi360.core.network.generated.model.SingleChoice
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.attachments.FakeAudioPlaybackEngine
import vn.unicom.thi360.feature.attachments.FakeAudioServerAddon
import vn.unicom.thi360.feature.attachments.controller.AttemptAudioSessionRegistry
import vn.unicom.thi360.feature.attachments.playback.AudioMediaSessionBridge
import vn.unicom.thi360.feature.attachments.ui.AttachmentTestTags
import vn.unicom.thi360.feature.attemptengine.AttemptOperation
import vn.unicom.thi360.feature.attemptengine.FakeAttemptServer
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.shell.Thi360App
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.LocalPlayerRouteOverrides
import vn.unicom.thi360.shell.routes.PlayerRouteOverrides
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class LivePlayerAttachmentHostTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var server: FakeAttemptServer
    private lateinit var storeRoot: File
    private lateinit var appContext: Context

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        server = FakeAttemptServer().start()
        storeRoot = Files.createTempDirectory("thi360-live-host-").toFile()

        val testStack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.contractServer.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens(
                    accessToken = "live-host-token",
                    refreshToken = "live-host-refresh",
                    accessExpiresIn = 300,
                    refreshExpiresIn = 604_800,
                    mustChangePassword = false,
                    username = "student.live.host",
                    accountId = ContractFakeServer.DEFAULT_ME_ACCOUNT_ID,
                ),
            ),
            localeProvider = { AppLocale.VI },
            onSessionCleared = {},
        )
        AppSessionContainer.setTestStack(appContext, testStack)
    }

    @After
    fun tearDown() {
        AudioMediaSessionBridge.getInstance(appContext).releaseForTests()
        AppSessionContainer.setTestStack(appContext, null)
        runCatching { server.shutdown() }
        storeRoot.deleteRecursively()
    }

    @Test
    fun finishPartStopsLiveAudioBeforeHttpRequest() {
        val attempt = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("audio-playing"))
            .copy(audioPlays = emptyList())
        val audioAssetId = requireNotNull(attempt.parts!!.first().items!!.first().attachments!!.first().assetId)
        server.setAttemptState(attempt)
        FakeAudioServerAddon(server, defaultDurationMs = 30_000L, defaultMaxPlays = 2)

        val trace = CopyOnWriteArrayList<String>()
        server.onRequest(AttemptOperation.FINISH_PART) {
            trace.add("http_finish_part")
        }
        val playback = FakeAudioPlaybackEngine(
            mediaDurationMs = 30_000L,
            onStopHook = { trace.add("audio_stopped") },
        )

        launchRoute(attempt.attemptId, playback = playback)
        startPlaybackAndWaitPlaying(audioAssetId, playback)

        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON).performClick()
        composeRule.onNodeWithTag(PlayerTestTags.FINISH_PART_CONFIRM).performClick()

        waitUntilWithMainLooper(10_000L) {
            trace.contains("http_finish_part")
        }
        assertFalse(playback.isPlaying())
        assertEquals(listOf("audio_stopped", "http_finish_part"), trace.toList())
    }

    @Test
    fun submitStopsLiveAudioBeforeHttpRequest() {
        val attempt = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("audio-playing"))
            .copy(
                navigationMode = AttemptStateResponse.NavigationMode.FREE,
                audioPlays = emptyList(),
            )
        val audioAssetId = requireNotNull(attempt.parts!!.first().items!!.first().attachments!!.first().assetId)
        server.setAttemptState(attempt)
        FakeAudioServerAddon(server, defaultDurationMs = 30_000L, defaultMaxPlays = 2)

        val trace = CopyOnWriteArrayList<String>()
        server.onRequest(AttemptOperation.SUBMIT) {
            trace.add("http_submit")
        }
        val playback = FakeAudioPlaybackEngine(
            mediaDurationMs = 30_000L,
            onStopHook = { trace.add("audio_stopped") },
        )

        launchRoute(attempt.attemptId, playback = playback)
        startPlaybackAndWaitPlaying(audioAssetId, playback)

        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON).performClick()
        composeRule.onNodeWithTag(PlayerTestTags.SUBMIT_CONFIRM).performClick()

        waitUntilWithMainLooper(10_000L) {
            trace.contains("http_submit")
        }
        assertFalse(playback.isPlaying())
        assertEquals(listOf("audio_stopped", "http_submit"), trace.toList())
    }

    @Test
    fun freeModeMultiPartKeepsPartOneAudioPlayingWhilePartTwoIsOnSameScreen() {
        val base = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("audio-playing"))
        val baseParts = requireNotNull(base.parts)
        val part1 = baseParts[0]
        val part2ItemId = UUID.fromString("00000000-0000-7000-8000-00000000c201")
        val part2 = baseParts[1].copy(
            state = AttemptPartStateView.State.OPEN,
            items = listOf(
                AttemptItemView(
                    itemId = part2ItemId,
                    displayNo = 2,
                    content = "<p>Câu hỏi phần 2</p>",
                    questionType = AttemptItemView.QuestionType.SINGLE_CHOICE,
                    questionBody = SingleChoice(
                        options = listOf(OptionView(id = "p2a", content = "A")),
                    ),
                ),
            ),
        )
        val attempt = base.copy(
            navigationMode = AttemptStateResponse.NavigationMode.FREE,
            audioPlays = emptyList(),
            parts = listOf(part1, part2),
        )
        val audioAssetId = requireNotNull(part1.items!!.first().attachments!!.first().assetId)
        server.setAttemptState(attempt)
        FakeAudioServerAddon(server, defaultDurationMs = 30_000L, defaultMaxPlays = 2)

        val playback = FakeAudioPlaybackEngine(mediaDurationMs = 30_000L)
        launchRoute(attempt.attemptId, playback = playback)
        startPlaybackAndWaitPlaying(audioAssetId, playback)

        // FREE multi-part hides part tabs and allows answering Part 2 without stopping Part 1 audio.
        composeRule.onNodeWithTag(PlayerTestTags.PART_TABS).assertDoesNotExist()
        composeRule.onNodeWithTag(PlayerTestTags.NARROW_GRID_BUTTON).performClick()
        composeRule.onNodeWithTag(PlayerTestTags.gridCell(part2ItemId.toString())).performClick()
        waitUntilWithMainLooper(5_000L) {
            composeRule.onAllNodes(hasTestTag(QuestionTestTags.choiceOption("p2a")))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(QuestionTestTags.choiceOption("p2a")).performClick()
        assertTrue("Scrolling/answering Part 2 on the same FREE screen must not stop Part 1 audio", playback.isPlaying())
    }

    @Test
    fun closingAttemptRouteStopsPlaybackAndUnregistersAudioControllers() {
        val attempt = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("audio-playing"))
            .copy(audioPlays = emptyList())
        val audioAssetId = requireNotNull(attempt.parts!!.first().items!!.first().attachments!!.first().assetId)
        server.setAttemptState(attempt)
        FakeAudioServerAddon(server, defaultDurationMs = 30_000L, defaultMaxPlays = 2)

        val playback = FakeAudioPlaybackEngine(mediaDurationMs = 30_000L)
        val navigator = launchRoute(attempt.attemptId, playback = playback)
        startPlaybackAndWaitPlaying(audioAssetId, playback)
        assertTrue(AttemptAudioSessionRegistry.activeCount() > 0)

        composeRule.runOnIdle { navigator.closeAttempt() }
        waitUntilWithMainLooper(5_000L) {
            !playback.isPlaying() && AttemptAudioSessionRegistry.activeCount() == 0
        }
        assertFalse(playback.isPlaying())
        assertEquals(0, AttemptAudioSessionRegistry.activeCount())
    }

    @Test
    fun parentPdfTapFetchesAuthenticatedAssetAndHandlesNotFoundWithoutLosingAnswer() {
        val pdfAssetId = UUID.fromString("00000000-0000-7000-8000-00000000d101")
        val base = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("audio-playing"))
        val firstPart = base.parts!!.first()
        val firstItem = firstPart.items!!.first().copy(
            questionType = AttemptItemView.QuestionType.SINGLE_CHOICE,
            questionBody = SingleChoice(
                options = listOf(
                    OptionView(id = "opt-a", content = "Phương án A"),
                    OptionView(id = "opt-b", content = "Phương án B"),
                ),
            ),
            attachments = listOf(
                AttemptAttachmentView(
                    assetId = pdfAssetId,
                    fileName = "bang-so-lieu.pdf",
                    mime = "application/pdf",
                    url = "/api/v1/me/attempts/${base.attemptId}/assets/$pdfAssetId",
                ),
            ),
        )
        val attempt = base.copy(
            audioPlays = emptyList(),
            parts = listOf(firstPart.copy(items = listOf(firstItem))),
        )
        server.setAttemptState(attempt)
        FakeAudioServerAddon(server)

        launchRoute(attemptId = attempt.attemptId)

        val optionTag = QuestionTestTags.choiceOption("opt-b")
        waitUntilWithMainLooper(10_000L) {
            composeRule.onAllNodes(hasTestTag(AttachmentTestTags.fileRow(pdfAssetId)))
                .fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodes(hasTestTag(optionTag)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(optionTag).performClick()
        composeRule.onNodeWithTag(optionTag).assertIsSelected()

        composeRule.onNodeWithTag(AttachmentTestTags.fileRow(pdfAssetId)).performClick()
        waitUntilWithMainLooper(5_000L) {
            composeRule.onAllNodes(hasTestTag(AttachmentTestTags.ATTACHMENTS_OPEN_ERROR))
                .fetchSemanticsNodes().isNotEmpty()
        }

        val pdfReq = server.contractServer.lastRequest("GET", "/api/v1/me/attempts/${attempt.attemptId}/assets/$pdfAssetId")
        assertEquals("Bearer live-host-token", pdfReq?.getHeader("Authorization"))
        composeRule.onNodeWithTag(AttachmentTestTags.ATTACHMENTS_OPEN_ERROR).assertIsDisplayed()
        composeRule.onNodeWithTag(optionTag).assertIsSelected()
    }

    private fun launchRoute(
        attemptId: UUID,
        playback: FakeAudioPlaybackEngine? = null,
    ): AppNavigator {
        val store = AccountScopedStore(storeRoot, ContractFakeServer.DEFAULT_ME_ACCOUNT_ID)
        val overrides = PlayerRouteOverrides(
            store = store,
            accountId = ContractFakeServer.DEFAULT_ME_ACCOUNT_ID,
            connectivity = MutableConnectivityMonitor(true),
            audioPlaybackEngineFactory = playback?.let { engine -> { engine } },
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
        val appNav = requireNotNull(navigator)
        composeRule.runOnIdle { appNav.openAttempt(attemptId.toString()) }
        waitUntilWithMainLooper(10_000L) {
            composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty()
        }
        return appNav
    }

    private fun startPlaybackAndWaitPlaying(
        audioAssetId: UUID,
        playback: FakeAudioPlaybackEngine,
    ) {
        waitUntilWithMainLooper(10_000L) {
            composeRule.onAllNodes(hasTestTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)))
                .fetchSemanticsNodes().isNotEmpty()
        }
        waitUntilWithMainLooper(10_000L) {
            runCatching {
                composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)).assertIsEnabled()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)).performClick()
        waitUntilWithMainLooper(10_000L) { playback.isPlaying() }
        composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId))
            .assertIsDisplayed()
            .assertTextEquals("Đang phát…")
    }

    private fun waitUntilWithMainLooper(
        timeoutMillis: Long = 10_000L,
        condition: () -> Boolean,
    ) {
        composeRule.waitUntil(timeoutMillis) {
            ShadowLooper.idleMainLooper()
            condition()
        }
    }
}
