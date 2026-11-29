package vn.unicom.thi360.feature.attachments

import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.api.AttemptsApi
import vn.unicom.thi360.core.network.generated.model.AudioPolicyView
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.attachments.controller.AttemptAudioController
import vn.unicom.thi360.feature.attachments.gateway.AttemptAudioGateway
import vn.unicom.thi360.feature.attachments.gateway.OpenApiAttemptAudioGateway
import vn.unicom.thi360.feature.attachments.model.AudioGatewayResult
import vn.unicom.thi360.feature.attachments.model.AudioPlayerPhase
import vn.unicom.thi360.feature.attemptengine.AttemptEngine
import vn.unicom.thi360.feature.attemptengine.EditSessionState
import vn.unicom.thi360.feature.attemptengine.FakeAttemptServer
import vn.unicom.thi360.feature.attemptengine.createTempStoreRoot
import vn.unicom.thi360.feature.attemptengine.firstOpenPart
import vn.unicom.thi360.feature.attemptengine.newEngineHarness
import vn.unicom.thi360.feature.attemptengine.withFutureDeadlines

/**
 * AC-53: after spec R-4/R-5 the audio asset response carries `Accept-Ranges: bytes` and
 * `Cache-Control: private, no-store` from a streamed body. The app still downloads the whole body once
 * per play (no `Range`), plays it from memory, and keeps the two-plays and anti-seek rules.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AttemptAudioGatewayHeaderTest {

    private lateinit var storeRoot: File
    private lateinit var server: FakeAttemptServer
    private val assetId = UUID.fromString("00000000-0000-7000-8000-000000000008")
    private val payload = ByteArray(3 * 1024 * 1024) { (it % 253).toByte() }
    private val assetRequests = CopyOnWriteArrayList<RecordedRequest>()

    @Before
    fun setUp() {
        storeRoot = createTempStoreRoot("thi360-and-audio-header-")
        server = FakeAttemptServer()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        storeRoot.deleteRecursively()
    }

    private fun serveAssetWithNewHeaders(attemptId: UUID) {
        server.contractServer.respondDynamic("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") { request ->
            assetRequests += request
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "audio/mpeg")
                .addHeader("Accept-Ranges", "bytes")
                .addHeader("Cache-Control", "private, no-store")
                .setBody(Buffer().write(payload))
        }
    }

    private fun httpGateway(attemptId: UUID, sessionId: () -> UUID?): OpenApiAttemptAudioGateway {
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens(
                    accessToken = "audio-header-access",
                    refreshToken = "audio-header-refresh",
                    accessExpiresIn = 3600,
                    refreshExpiresIn = 86400,
                    mustChangePassword = false,
                    accountId = "account-A",
                ),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        return OpenApiAttemptAudioGateway(
            attemptId = attemptId,
            service = stack.authenticatedService(AttemptsApi::class.java),
            activeSessionIdProvider = sessionId,
        )
    }

    /** Play-lease endpoints keep the fake server's rules; the byte download goes over real HTTP. */
    private class HttpFetchGateway(
        private val playRules: AttemptAudioGateway,
        private val http: AttemptAudioGateway,
    ) : AttemptAudioGateway by playRules {
        override suspend fun fetchAudio(assetId: UUID, playId: UUID): AudioGatewayResult<ByteArray> =
            when (val allowed = playRules.fetchAudio(assetId, playId)) {
                is AudioGatewayResult.Success -> http.fetchAudio(assetId, playId)
                is AudioGatewayResult.Failure -> allowed
            }
    }

    private fun TestScope.awaitReal(condition: () -> Boolean) {
        repeat(500) {
            runCurrent()
            if (condition()) return
            Thread.sleep(10L)
        }
        runCurrent()
        assertTrue("condition not reached", condition())
    }

    private fun loadAudioAttempt() = server.loadStateFixture("audio-playing") { base ->
        base.copy(
            audioPolicy = AudioPolicyView(maxPlays = 2, seekable = false),
            audioPlays = emptyList(),
        ).withFutureDeadlines(
            serverNow = base.serverNow,
            attemptRemainingSeconds = 900L,
            partRemainingSeconds = 900L,
        )
    }

    private fun editingSession(engine: AttemptEngine): UUID? =
        (engine.state.value.session as? EditSessionState.Editing)?.sessionId

    @Test
    fun wholeBodyIsDownloadedOnceWithoutRangeDespiteTheNewHeaders() = runTest {
        server.start()
        val attempt = loadAudioAttempt()
        serveAssetWithNewHeaders(attempt.attemptId)
        val playId = UUID.randomUUID()
        val gateway = httpGateway(attempt.attemptId) { UUID.randomUUID() }

        val result = gateway.fetchAudio(assetId, playId)

        assertTrue("expected the full body, got $result", result is AudioGatewayResult.Success)
        assertArrayEquals(payload, (result as AudioGatewayResult.Success).value)
        val request = assetRequests.single()
        assertNull("the app never asks for a byte range", request.getHeader("Range"))
        assertEquals(playId.toString(), request.requestUrl?.queryParameter("playId"))
    }

    @Test
    fun twoPlaysAndAntiSeekBehaveAsBeforeWithTheNewResponse() = runTest {
        server.start()
        val attempt = loadAudioAttempt()
        val partId = attempt.firstOpenPart().partId!!
        serveAssetWithNewHeaders(attempt.attemptId)
        val audioServer = FakeAudioServerAddon(server, defaultDurationMs = 35_000L, defaultMaxPlays = 2)
        val (engine, _) = newEngineHarness(server, storeRoot)
        runCurrent()
        val playback = FakeAudioPlaybackEngine(testScope = this, mediaDurationMs = 35_000L)
        val controller = AttemptAudioController(
            attemptId = attempt.attemptId,
            assetId = assetId,
            partId = partId,
            fileName = "nghe-hieu.mp3",
            engine = engine,
            gateway = HttpFetchGateway(
                playRules = audioServer.virtualTimeGateway(engine),
                http = httpGateway(attempt.attemptId) { editingSession(engine) },
            ),
            playbackEngine = playback,
            scope = backgroundScope,
        )
        runCurrent()
        assertEquals(AudioPlayerPhase.Idle(playsLeft = 2), controller.uiState.value.phase)

        controller.onPrimaryAction()
        awaitReal { controller.uiState.value.phase is AudioPlayerPhase.Playing }
        assertEquals(1, assetRequests.size)
        assertTrue(playback.isPlaying())

        audioServer.enqueueFixture(AudioEndpoint.PROGRESS, "updateAudioProgress", 409, "audio-seek-rejected")
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(10_000L, playback.lastAuthorizedSeekMs)
        assertTrue(controller.uiState.value.phase is AudioPlayerPhase.Playing)

        playback.triggerCompleted()
        runCurrent()
        assertEquals(AudioPlayerPhase.Idle(playsLeft = 1), controller.uiState.value.phase)
        assertEquals(0, playback.heldBytesSize)

        controller.onPrimaryAction()
        awaitReal { controller.uiState.value.phase is AudioPlayerPhase.Playing }
        assertEquals(2, assetRequests.size)
        playback.triggerCompleted()
        runCurrent()
        assertEquals(AudioPlayerPhase.Exhausted, controller.uiState.value.phase)

        assertTrue(assetRequests.all { it.getHeader("Range") == null })
        assertEquals(2, audioServer.calls(AudioEndpoint.OPEN_PLAY).size)
        controller.close()
        engine.close()
    }
}
