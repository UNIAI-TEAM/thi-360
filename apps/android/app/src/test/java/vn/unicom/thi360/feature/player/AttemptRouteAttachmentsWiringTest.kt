package vn.unicom.thi360.feature.player

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.attachments.AudioEndpoint
import vn.unicom.thi360.feature.attachments.FakeAudioServerAddon
import vn.unicom.thi360.feature.attachments.playback.AudioMediaSessionBridge
import vn.unicom.thi360.feature.attachments.ui.AttachmentTestTags
import vn.unicom.thi360.feature.attemptengine.FakeAttemptServer
import vn.unicom.thi360.shell.Thi360App
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.LocalPlayerRouteOverrides
import vn.unicom.thi360.shell.routes.PlayerRouteOverrides
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class AttemptRouteAttachmentsWiringTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var server: FakeAttemptServer
    private lateinit var audioServer: FakeAudioServerAddon
    private lateinit var storeRoot: File
    private lateinit var appContext: Context

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        server = FakeAttemptServer().start()
        audioServer = FakeAudioServerAddon(server, defaultDurationMs = 30_000L, defaultMaxPlays = 2)
        storeRoot = Files.createTempDirectory("thi360-route-attach-").toFile()

        val testStack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.contractServer.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens(
                    accessToken = "route-audio-token",
                    refreshToken = "route-audio-refresh",
                    accessExpiresIn = 300,
                    refreshExpiresIn = 604_800,
                    mustChangePassword = false,
                    username = "student.route.audio",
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
    fun playerRouteRendersStandaloneAudioAndTriggersOpenPlayAndFetchOnTap() {
        // Plan A6 mutation on certified audio-playing fixture: clear initial audioPlays and set future deadlines.
        val base = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("audio-playing"))
        val attempt = base.copy(audioPlays = emptyList())
        val audioAssetId = requireNotNull(
            attempt.parts.orEmpty()
                .first()
                .items.orEmpty()
                .first()
                .attachments.orEmpty()
                .first()
                .assetId,
        )
        server.setAttemptState(attempt)

        val navigator = launchPlayerRoute(attempt.attemptId)
        assertNotNull(navigator)

        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodes(hasTestTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(AttachmentTestTags.ATTACHMENTS_CONTAINER).assertIsDisplayed()
        composeRule.onNodeWithTag(AttachmentTestTags.audioPlayer(audioAssetId)).assertIsDisplayed()

        waitUntilWithMainLooper(10_000L) {
            server.activeSessionId != null &&
                runCatching {
                    composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)).assertIsEnabled()
                    true
                }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)).performClick()

        waitUntilWithMainLooper(10_000L) {
            audioServer.calls(AudioEndpoint.OPEN_PLAY).isNotEmpty() &&
                audioServer.calls(AudioEndpoint.FETCH_AUDIO).isNotEmpty()
        }

        val openCall = audioServer.calls(AudioEndpoint.OPEN_PLAY).first()
        assertEquals(audioAssetId, openCall.assetId)
        assertEquals(server.activeSessionId?.toString(), openCall.sessionHeader)
        assertTrue(!openCall.requestId.isNullOrBlank())

        val fetchCall = audioServer.calls(AudioEndpoint.FETCH_AUDIO).first()
        assertEquals(audioAssetId, fetchCall.assetId)
        assertNotNull(fetchCall.playId)
        assertEquals("Bearer route-audio-token", fetchCall.authorizationHeader)
    }

    @Test
    fun playerRouteHoistsChildAudioToQuestionSetHeaderDeduplicatesAndHidesChildPdf() {
        val childAudioId = UUID.fromString("00000000-0000-7000-8000-00000000a101")
        val childPdfId = UUID.fromString("00000000-0000-7000-8000-00000000a102")
        val attempt = buildQuestionSetAttachmentFixture(
            parentAttachments = emptyList(),
            firstChildAttachments = listOf(
                AttemptAttachmentView(
                    assetId = childPdfId,
                    fileName = "child-only-hidden.pdf",
                    mime = "application/pdf",
                    url = "/api/v1/me/attempts/00000000-0000-7000-8000-000000000001/assets/$childPdfId",
                ),
                AttemptAttachmentView(
                    assetId = childAudioId,
                    fileName = "hoisted-listening.mp3",
                    mime = "audio/mpeg",
                    url = "/api/v1/me/attempts/00000000-0000-7000-8000-000000000001/assets/$childAudioId",
                ),
            ),
            secondChildAttachments = listOf(
                AttemptAttachmentView(
                    assetId = childAudioId,
                    fileName = "hoisted-listening.mp3",
                    mime = "audio/mpeg",
                    url = "/api/v1/me/attempts/00000000-0000-7000-8000-000000000001/assets/$childAudioId",
                ),
            ),
        )
        server.setAttemptState(attempt)

        launchPlayerRoute(attempt.attemptId)

        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodes(hasTestTag(AttachmentTestTags.audioPrimaryButton(childAudioId)))
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onAllNodes(hasTestTag(AttachmentTestTags.ATTACHMENTS_CONTAINER)).assertCountEquals(1)
        composeRule.onAllNodes(hasTestTag(AttachmentTestTags.audioPlayer(childAudioId))).assertCountEquals(1)
        composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(childAudioId)).assertIsDisplayed()
        composeRule.onNodeWithTag(AttachmentTestTags.fileRow(childPdfId)).assertDoesNotExist()

        waitUntilWithMainLooper(10_000L) {
            server.activeSessionId != null &&
                runCatching {
                    composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(childAudioId)).assertIsEnabled()
                    true
                }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(childAudioId)).performClick()
        waitUntilWithMainLooper(10_000L) {
            audioServer.calls(AudioEndpoint.OPEN_PLAY).any { it.assetId == childAudioId } &&
                audioServer.calls(AudioEndpoint.FETCH_AUDIO).any { it.assetId == childAudioId }
        }
    }

    @Test
    fun playerRouteRendersParentPdfAlongsideHoistedChildAudioWithoutChildPdf() {
        val parentPdfId = UUID.fromString("00000000-0000-7000-8000-00000000b101")
        val childAudioId = UUID.fromString("00000000-0000-7000-8000-00000000b102")
        val childPdfId = UUID.fromString("00000000-0000-7000-8000-00000000b103")
        val attempt = buildQuestionSetAttachmentFixture(
            parentAttachments = listOf(
                AttemptAttachmentView(
                    assetId = parentPdfId,
                    fileName = "reading-sheet.pdf",
                    mime = "application/pdf",
                    url = "/api/v1/me/attempts/00000000-0000-7000-8000-000000000001/assets/$parentPdfId",
                ),
            ),
            firstChildAttachments = listOf(
                AttemptAttachmentView(
                    assetId = childAudioId,
                    fileName = "set-audio.mp3",
                    mime = "audio/mpeg",
                    url = "/api/v1/me/attempts/00000000-0000-7000-8000-000000000001/assets/$childAudioId",
                ),
                AttemptAttachmentView(
                    assetId = childPdfId,
                    fileName = "child-hidden.pdf",
                    mime = "application/pdf",
                    url = "/api/v1/me/attempts/00000000-0000-7000-8000-000000000001/assets/$childPdfId",
                ),
            ),
            secondChildAttachments = emptyList(),
        )
        server.setAttemptState(attempt)

        launchPlayerRoute(attempt.attemptId)

        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodes(hasTestTag(AttachmentTestTags.ATTACHMENTS_CONTAINER))
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag(AttachmentTestTags.fileRow(parentPdfId)).assertIsDisplayed()
        composeRule.onNodeWithTag(AttachmentTestTags.audioPlayer(childAudioId)).assertIsDisplayed()
        composeRule.onNodeWithTag(AttachmentTestTags.fileRow(childPdfId)).assertDoesNotExist()
    }

    private fun launchPlayerRoute(attemptId: UUID): AppNavigator {
        val store = AccountScopedStore(storeRoot, ContractFakeServer.DEFAULT_ME_ACCOUNT_ID)
        val overrides = PlayerRouteOverrides(
            store = store,
            accountId = ContractFakeServer.DEFAULT_ME_ACCOUNT_ID,
            connectivity = MutableConnectivityMonitor(true),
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
        composeRule.waitUntil(10_000L) {
            ShadowLooper.idleMainLooper()
            composeRule.onAllNodes(hasTestTag(PlayerTestTags.TOP_BAR)).fetchSemanticsNodes().isNotEmpty()
        }
        return appNav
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

    private fun buildQuestionSetAttachmentFixture(
        parentAttachments: List<AttemptAttachmentView>,
        firstChildAttachments: List<AttemptAttachmentView>,
        secondChildAttachments: List<AttemptAttachmentView>,
    ): AttemptStateResponse {
        // Plan A6 mutation on certified attempt-50.json: isolate its QUESTION_SET + children and attach test assets.
        val base = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attempt50())
        val firstPart = base.parts.orEmpty().first()
        val items = firstPart.items.orEmpty()
        val parent = items.first { it.questionType == AttemptItemView.QuestionType.QUESTION_SET }
        val children = items.filter { it.parentItemId == parent.itemId }
        require(children.size >= 2) { "Expected QUESTION_SET with >= 2 children in attempt-50.json" }

        val mutatedChildren = children.mapIndexed { idx, child ->
            when (idx) {
                0 -> child.copy(attachments = firstChildAttachments)
                1 -> child.copy(attachments = secondChildAttachments)
                else -> child.copy(attachments = emptyList())
            }
        }
        val mutatedPart = firstPart.copy(
            state = AttemptPartStateView.State.OPEN,
            items = listOf(parent.copy(attachments = parentAttachments)) + mutatedChildren,
        )
        return base.copy(
            audioPlays = emptyList(),
            parts = listOf(mutatedPart),
        )
    }
}
