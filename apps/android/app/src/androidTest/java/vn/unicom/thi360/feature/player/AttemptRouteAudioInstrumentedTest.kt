package vn.unicom.thi360.feature.player

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.serialization.encodeToString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.AttemptAttachmentView
import vn.unicom.thi360.core.network.generated.model.AttemptAudioPlayResponse
import vn.unicom.thi360.core.network.generated.model.AttemptItemView
import vn.unicom.thi360.core.network.generated.model.AttemptPartStateView
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.AudioPolicyView
import vn.unicom.thi360.core.network.generated.model.ClaimSessionResponse
import vn.unicom.thi360.core.network.generated.model.HeartbeatResponse
import vn.unicom.thi360.core.network.generated.model.OptionView
import vn.unicom.thi360.core.network.generated.model.QuestionSet
import vn.unicom.thi360.core.network.generated.model.SingleChoice
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.storage.TokenStore
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.attachments.controller.AttemptAudioSessionRegistry
import vn.unicom.thi360.feature.attachments.playback.AudioMediaSessionBridge
import vn.unicom.thi360.feature.attachments.ui.AttachmentTestTags
import vn.unicom.thi360.feature.attachments.viewer.AttachmentOpener
import vn.unicom.thi360.feature.attachments.viewer.ViewerIntentLauncher
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.shell.Thi360App
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.LocalPlayerRouteOverrides
import vn.unicom.thi360.shell.routes.PlayerRouteOverrides

@RunWith(AndroidJUnit4::class)
class AttemptRouteAudioInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var storeRoot: File
    private var server: LocalPlayerAudioServer? = null

    @Before
    fun setUp() {
        storeRoot = File(composeRule.activity.cacheDir, "route-audio-it-${UUID.randomUUID()}").apply {
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        AudioMediaSessionBridge.getInstance(targetContext).releaseForTests()
        AppSessionContainer.setTestStack(targetContext, null)
        runCatching { server?.close() }
        server = null
        storeRoot.deleteRecursively()
    }

    @Test
    fun playerRouteHoistsQuestionSetChildAudioAndPlaysViaRealMediaPlayer() {
        val wavBytes = InstrumentationRegistry.getInstrumentation().context.assets
            .open("attachments/silence-35s.wav")
            .use { it.readBytes() }
        val localServer = LocalPlayerAudioServer(wavBytes = wavBytes)
        server = localServer

        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = localServer.baseUrl,
            environment = Environment.DEV,
            tokenStore = MemoryTokenStore(
                Tokens(
                    accessToken = "android-route-audio-token",
                    refreshToken = "android-route-audio-refresh",
                    accessExpiresIn = 300,
                    refreshExpiresIn = 604_800,
                    mustChangePassword = false,
                    username = "student.it.audio",
                    accountId = "acc-it-audio",
                ),
            ),
            localeProvider = { AppLocale.VI },
            onSessionCleared = {},
        )
        AppSessionContainer.setTestStack(targetContext, stack)

        val overrides = PlayerRouteOverrides(
            store = AccountScopedStore(storeRoot, "acc-it-audio"),
            accountId = "acc-it-audio",
            connectivity = MutableConnectivityMonitor(true),
        )
        val navRef = AtomicReference<AppNavigator?>(null)
        composeRule.setContent {
            val navController = rememberNavController()
            val appNav = AppNavigator(navController)
            navRef.set(appNav)
            CompositionLocalProvider(LocalPlayerRouteOverrides provides overrides) {
                Thi360App(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    navController = navController,
                    navigator = appNav,
                )
            }
        }

        val audioAssetId = localServer.childAudioAssetId
        val hiddenChildPdfId = localServer.childPdfAssetId

        composeRule.runOnIdle { navRef.get()!!.openAttempt(localServer.attemptId.toString()) }

        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodes(hasTestTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)))
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onAllNodes(hasTestTag(AttachmentTestTags.ATTACHMENTS_CONTAINER)).assertCountEquals(1)
        composeRule.onAllNodes(hasTestTag(AttachmentTestTags.audioPlayer(audioAssetId))).assertCountEquals(1)
        composeRule.onNodeWithTag(AttachmentTestTags.fileRow(hiddenChildPdfId)).assertDoesNotExist()

        composeRule.waitUntil(10_000L) {
            runCatching {
                composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)).assertIsEnabled()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId)).performClick()

        composeRule.waitUntil(10_000L) {
            runCatching {
                composeRule.onNodeWithTag(AttachmentTestTags.audioPrimaryButton(audioAssetId))
                    .assertTextEquals("Đang phát…")
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AttachmentTestTags.audioPlaysBadge(audioAssetId))
            .assertIsDisplayed()
            .assertTextEquals("Còn 1/2 lần nghe")

        assertTrue(localServer.recordedPaths.any { it.endsWith("/audio/$audioAssetId/plays") })
        assertTrue(localServer.recordedPaths.any { it.contains("/assets/$audioAssetId") })

        composeRule.runOnIdle { navRef.get()!!.closeAttempt() }
        composeRule.waitUntil(5_000L) { AttemptAudioSessionRegistry.activeCount() == 0 }
        assertEquals(0, AttemptAudioSessionRegistry.activeCount())
    }

    @Test
    fun playerRouteOpensParentPdfWithReadOnlyFileProviderIntentAndCleansTempFile() {
        val wavBytes = InstrumentationRegistry.getInstrumentation().context.assets
            .open("attachments/silence-35s.wav")
            .use { it.readBytes() }
        val pdfBytes = "%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\n%%EOF\n".toByteArray()
        val localServer = LocalPlayerAudioServer(wavBytes = wavBytes, parentPdfBytes = pdfBytes)
        server = localServer

        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = localServer.baseUrl,
            environment = Environment.DEV,
            tokenStore = MemoryTokenStore(
                Tokens(
                    accessToken = "android-route-pdf-token",
                    refreshToken = "android-route-pdf-refresh",
                    accessExpiresIn = 300,
                    refreshExpiresIn = 604_800,
                    mustChangePassword = false,
                    username = "student.it.pdf",
                    accountId = "acc-it-pdf",
                ),
            ),
            localeProvider = { AppLocale.VI },
            onSessionCleared = {},
        )
        AppSessionContainer.setTestStack(targetContext, stack)

        val launchedIntent = AtomicReference<Intent?>(null)
        val onViewerClosed = AtomicReference<(() -> Unit)?>(null)
        val overrides = PlayerRouteOverrides(
            store = AccountScopedStore(storeRoot, "acc-it-pdf"),
            accountId = "acc-it-pdf",
            connectivity = MutableConnectivityMonitor(true),
            viewerIntentLauncher = ViewerIntentLauncher { intent, onClosed ->
                launchedIntent.set(intent)
                onViewerClosed.set(onClosed)
            },
        )
        val navRef = AtomicReference<AppNavigator?>(null)
        composeRule.setContent {
            val navController = rememberNavController()
            val appNav = AppNavigator(navController)
            navRef.set(appNav)
            CompositionLocalProvider(LocalPlayerRouteOverrides provides overrides) {
                Thi360App(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    navController = navController,
                    navigator = appNav,
                )
            }
        }

        val parentPdfId = localServer.parentPdfAssetId
        composeRule.runOnIdle { navRef.get()!!.openAttempt(localServer.attemptId.toString()) }

        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodes(hasTestTag(AttachmentTestTags.fileRow(parentPdfId)))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(AttachmentTestTags.fileRow(parentPdfId)).performClick()
        composeRule.waitUntil(10_000L) { launchedIntent.get() != null }

        val intent = requireNotNull(launchedIntent.get())
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/pdf", intent.type)
        assertTrue((intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertEquals(AttachmentOpener.fileProviderAuthority(targetContext), intent.data?.authority)

        val tempDir = AttemptAssetSource.tempAssetDirectory(targetContext.cacheDir)
        val pdfTempFiles = tempDir.listFiles()?.filter { it.extension == "pdf" }.orEmpty()
        assertTrue("Expected temp PDF file in ${tempDir.absolutePath}", pdfTempFiles.isNotEmpty())

        onViewerClosed.get()?.invoke()
        assertFalse(
            "Closing viewer must delete temp PDF file immediately",
            pdfTempFiles.any { it.exists() },
        )

        composeRule.runOnIdle { navRef.get()!!.closeAttempt() }
    }

    private class MemoryTokenStore(initial: Tokens? = null) : TokenStore {
        @Volatile
        private var current: Tokens? = initial

        override fun read(): Tokens? = current

        override fun write(tokens: Tokens) {
            current = tokens
        }

        override fun clear() {
            current = null
        }
    }

    private class LocalPlayerAudioServer(
        private val wavBytes: ByteArray,
        private val parentPdfBytes: ByteArray? = null,
    ) : AutoCloseable {
        val attemptId: UUID = UUID.fromString("00000000-0000-7000-8000-00000000e101")
        val partId: UUID = UUID.fromString("00000000-0000-7000-8000-00000000e201")
        val parentPdfAssetId: UUID = UUID.fromString("00000000-0000-7000-8000-00000000e300")
        val childAudioAssetId: UUID = UUID.fromString("00000000-0000-7000-8000-00000000e301")
        val childPdfAssetId: UUID = UUID.fromString("00000000-0000-7000-8000-00000000e302")
        val recordedPaths = CopyOnWriteArrayList<String>()

        private val json = Serializer.kotlinxSerializationJson
        private val sessionId: UUID = UUID.fromString("00000000-0000-7000-8000-00000000e401")
        private val playId: UUID = UUID.fromString("00000000-0000-7000-8000-00000000e501")
        private val serverSocket = ServerSocket(0)
        private val running = AtomicBoolean(true)

        val baseUrl: String = "http://127.0.0.1:${serverSocket.localPort}/"

        private val acceptThread = thread(isDaemon = true, name = "local-player-audio-server") {
            while (running.get()) {
                try {
                    handle(serverSocket.accept())
                } catch (_: Throwable) {
                    if (!running.get()) break
                }
            }
        }

        override fun close() {
            running.set(false)
            runCatching { serverSocket.close() }
            acceptThread.join(1_500L)
        }

        private fun handle(socket: Socket) {
            socket.use { s ->
                val input = s.getInputStream()
                val rawHead = readHeaders(input) ?: return
                val lines = rawHead.toString(Charsets.UTF_8).split("\r\n")
                val parts = lines.firstOrNull()?.split(" ") ?: return
                if (parts.size < 2) return
                val method = parts[0]
                val target = parts[1]
                val path = target.substringBefore('?')
                recordedPaths.add(path)

                var contentLen = 0
                for (i in 1 until lines.size) {
                    val line = lines[i]
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                }
                if (contentLen > 0) {
                    val drain = ByteArray(contentLen)
                    var read = 0
                    while (read < contentLen) {
                        val n = input.read(drain, read, contentLen - read)
                        if (n <= 0) break
                        read += n
                    }
                }

                val prefix = "/api/v1/me/attempts/$attemptId"
                val now = OffsetDateTime.now()
                val (status, contentType, body) = when {
                    method == "GET" && path == prefix -> {
                        val setId = UUID.fromString("00000000-0000-7000-8000-00000000e601")
                        val c1Id = UUID.fromString("00000000-0000-7000-8000-00000000e602")
                        val c2Id = UUID.fromString("00000000-0000-7000-8000-00000000e603")
                        val state = AttemptStateResponse(
                            attemptId = attemptId,
                            examId = UUID.fromString("00000000-0000-7000-8000-00000000e701"),
                            examName = "Nghe hiểu HSA",
                            attemptNo = 1,
                            state = AttemptStateResponse.State.IN_PROGRESS,
                            navigationMode = AttemptStateResponse.NavigationMode.SEQUENTIAL,
                            timing = AttemptStateResponse.Timing.SHARED,
                            serverNow = now,
                            deadlineAt = now.plusMinutes(20),
                            audioPolicy = AudioPolicyView(maxPlays = 2, seekable = false),
                            audioPlays = emptyList(),
                            parts = listOf(
                                AttemptPartStateView(
                                    partId = partId,
                                    ord = 0,
                                    partName = "Phần Nghe",
                                    state = AttemptPartStateView.State.OPEN,
                                    deadlineAt = now.plusMinutes(20),
                                    items = listOf(
                                        AttemptItemView(
                                            itemId = setId,
                                            displayNo = 1,
                                            questionType = AttemptItemView.QuestionType.QUESTION_SET,
                                            questionBody = QuestionSet(passage = "<p>Nghe đoạn hội thoại sau.</p>"),
                                            attachments = if (parentPdfBytes != null) {
                                                listOf(
                                                    AttemptAttachmentView(
                                                        assetId = parentPdfAssetId,
                                                        fileName = "reading-sheet.pdf",
                                                        mime = "application/pdf",
                                                        url = "$prefix/assets/$parentPdfAssetId",
                                                    ),
                                                )
                                            } else {
                                                emptyList()
                                            },
                                        ),
                                        AttemptItemView(
                                            itemId = c1Id,
                                            parentItemId = setId,
                                            displayNo = 1,
                                            content = "<p>Câu 1</p>",
                                            questionType = AttemptItemView.QuestionType.SINGLE_CHOICE,
                                            questionBody = SingleChoice(
                                                options = listOf(OptionView(id = "a", content = "A")),
                                            ),
                                            attachments = listOf(
                                                AttemptAttachmentView(
                                                    assetId = childPdfAssetId,
                                                    fileName = "hidden-child.pdf",
                                                    mime = "application/pdf",
                                                    url = "$prefix/assets/$childPdfAssetId",
                                                ),
                                                AttemptAttachmentView(
                                                    assetId = childAudioAssetId,
                                                    fileName = "listening-it.wav",
                                                    mime = "audio/wav",
                                                    url = "$prefix/assets/$childAudioAssetId",
                                                ),
                                            ),
                                        ),
                                        AttemptItemView(
                                            itemId = c2Id,
                                            parentItemId = setId,
                                            displayNo = 2,
                                            content = "<p>Câu 2</p>",
                                            questionType = AttemptItemView.QuestionType.SINGLE_CHOICE,
                                            questionBody = SingleChoice(
                                                options = listOf(OptionView(id = "b", content = "B")),
                                            ),
                                            attachments = listOf(
                                                AttemptAttachmentView(
                                                    assetId = childAudioAssetId,
                                                    fileName = "listening-it.wav",
                                                    mime = "audio/wav",
                                                    url = "$prefix/assets/$childAudioAssetId",
                                                ),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        )
                        Triple(200, "application/json; charset=utf-8", json.encodeToString(state).toByteArray())
                    }

                    method == "POST" && path == "$prefix/session" -> {
                        val resp = ClaimSessionResponse(serverNow = now, sessionId = sessionId)
                        Triple(200, "application/json; charset=utf-8", json.encodeToString(resp).toByteArray())
                    }

                    method == "POST" && path == "$prefix/heartbeat" -> {
                        val resp = HeartbeatResponse(serverNow = now, state = HeartbeatResponse.State.IN_PROGRESS)
                        Triple(200, "application/json; charset=utf-8", json.encodeToString(resp).toByteArray())
                    }

                    method == "POST" && path == "$prefix/audio/$childAudioAssetId/plays" -> {
                        val resp = AttemptAudioPlayResponse(
                            durationMs = 35_000L,
                            playsLeft = 1,
                            playsUsed = 1,
                            positionMs = 0L,
                            state = AttemptAudioPlayResponse.State.PLAYING,
                            playId = playId,
                        )
                        Triple(200, "application/json; charset=utf-8", json.encodeToString(resp).toByteArray())
                    }

                    method == "GET" && path == "$prefix/assets/$childAudioAssetId" -> {
                        Triple(200, "audio/wav", wavBytes)
                    }

                    method == "GET" && path == "$prefix/assets/$parentPdfAssetId" && parentPdfBytes != null -> {
                        Triple(200, "application/pdf", parentPdfBytes)
                    }

                    else -> Triple(404, "application/json; charset=utf-8", """{"code":"NOT_FOUND"}""".toByteArray())
                }

                val out = s.getOutputStream()
                val header = "HTTP/1.1 $status OK\r\n" +
                    "Content-Type: $contentType\r\n" +
                    "Content-Length: ${body.size}\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(header.toByteArray(Charsets.US_ASCII))
                out.write(body)
                out.flush()
            }
        }

        private fun readHeaders(input: java.io.InputStream): ByteArray? {
            val out = ByteArrayOutputStream()
            var state = 0
            while (true) {
                val b = input.read()
                if (b == -1) return if (out.size() == 0) null else out.toByteArray()
                out.write(b)
                state = when {
                    state == 0 && b == '\r'.code -> 1
                    state == 1 && b == '\n'.code -> 2
                    state == 2 && b == '\r'.code -> 3
                    state == 3 && b == '\n'.code -> return out.toByteArray()
                    b == '\r'.code -> 1
                    else -> 0
                }
            }
        }
    }
}
