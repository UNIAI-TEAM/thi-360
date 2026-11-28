package vn.unicom.thi360.smoke

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.Thi360SessionStack
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.KeystoreTokenStore
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.catalog.CatalogTestTags
import vn.unicom.thi360.feature.myexams.MyExamsSessionMemory
import vn.unicom.thi360.feature.player.PlayerTestTags
import vn.unicom.thi360.feature.prepare.PrepareTestTags
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.routes.AppNavigator

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class PortalPerformanceBenchmarkTest {

    private var server: PerformanceLoopbackServer? = null

    @Before
    fun setUp() {
        val app = targetApplication()
        KeystoreTokenStore.create(app).clear()
        app.biometricController.clearForSessionEnd()
        MyExamsSessionMemory.clearAllForTesting()
        runBlocking {
            app.sessionCleanup.onLogout(PERF_ACCOUNT_ID)
            app.preferencesRepository.setLocale(AppLocale.VI)
            app.preferencesRepository.setThemeMode(null)
        }
        app.setTestOverrides(connectivityMonitor = MutableConnectivityMonitor(initialOnline = true))

        val rawAttempt50 = loadAttempt50FixtureText()
        server = PerformanceLoopbackServer(rawAttempt50).also { it.start() }
    }

    @After
    fun tearDown() {
        val app = targetApplication()
        KeystoreTokenStore.create(app).clear()
        app.biometricController.clearForSessionEnd()
        MyExamsSessionMemory.clearAllForTesting()
        AppSessionContainer.setTestStack(app, null)
        app.setTestOverrides()
        runBlocking {
            app.sessionCleanup.onLogout(PERF_ACCOUNT_ID)
        }
        server?.stop()
        server = null
    }

    @Test
    fun openFiftyItemPartMedianWithinTwoSeconds() = runAndroidComposeUiTest<ComponentActivity> {
        val loopback = checkNotNull(server)
        val navigator = launchAuthenticatedApp(loopback)
        val runsMs = mutableListOf<Long>()

        repeat(OPEN50_RUN_COUNT) {
            runOnIdle { navigator.openPrepare(PERF_ENTITLEMENT_ID) }
            waitForTag(PrepareTestTags.SCREEN)
            waitUntil(timeoutMillis = TIMEOUT_MS) {
                isTagPresent(PrepareTestTags.START_BUTTON)
            }
            runCatching {
                onNodeWithTag(PrepareTestTags.LIST)
                    .performScrollToNode(hasTestTag(PrepareTestTags.START_BUTTON))
            }

            val startMs = SystemClock.elapsedRealtime()
            onNodeWithTag(PrepareTestTags.START_BUTTON).performClick()
            waitUntil(timeoutMillis = TIMEOUT_MS) {
                isTagDisplayed(PlayerTestTags.contentItem(FIRST_ITEM_ID)) &&
                    isTagDisplayed(QuestionTestTags.choiceOption(FIRST_OPTION_ID))
            }
            val elapsedMs = SystemClock.elapsedRealtime() - startMs
            runsMs.add(elapsedMs)

            onNodeWithTag(PlayerTestTags.TOP_BAR_BACK).performClick()
            waitUntil(timeoutMillis = TIMEOUT_MS) {
                if (isTagDisplayed(PlayerTestTags.LEAVE_CONFIRM)) {
                    onNodeWithTag(PlayerTestTags.LEAVE_CONFIRM).performClick()
                    false
                } else {
                    !isTagPresent(PlayerTestTags.TOP_BAR)
                }
            }
        }

        val sorted = runsMs.sorted()
        val medianMs = sorted[sorted.size / 2]
        val summary = "QA_ANDROID_OPEN50_MS runs=$runsMs median=$medianMs"
        Log.i(LOG_TAG, summary)
        println(summary)

        assertTrue(
            "Expected median open-50-item part <= ${MAX_OPEN50_MEDIAN_MS}ms, got ${medianMs}ms (runs=$runsMs)",
            medianMs <= MAX_OPEN50_MEDIAN_MS,
        )
    }

    @Test
    fun slowThreeSecondNetworkOptionSelectShowsSelectedImmediately() = runAndroidComposeUiTest<ComponentActivity> {
        val loopback = checkNotNull(server)
        loopback.putDelayMs.set(3_000L)
        loopback.putStarted.set(false)
        loopback.putResponded.set(false)

        val navigator = launchAuthenticatedApp(loopback)
        runOnIdle { navigator.openAttempt(ATTEMPT_50_ID) }
        waitForTag(PlayerTestTags.TOP_BAR)
        waitForTag(QuestionTestTags.choiceOption(FIRST_OPTION_ID))

        val tapStartMs = SystemClock.elapsedRealtime()
        onNodeWithTag(QuestionTestTags.choiceOption(FIRST_OPTION_ID)).performClick()
        waitUntil(timeoutMillis = 3_000L) {
            runCatching {
                onNodeWithTag(QuestionTestTags.choiceOption(FIRST_OPTION_ID)).assertIsSelected()
                true
            }.getOrDefault(false)
        }
        val elapsedMs = SystemClock.elapsedRealtime() - tapStartMs
        val respondedAtSelect = loopback.putResponded.get()

        val summary = "QA_ANDROID_SLOW3S_SELECT_MS=$elapsedMs putRespondedAtSelect=$respondedAtSelect"
        Log.i(LOG_TAG, summary)
        println(summary)

        assertTrue("Expected option select to render in < 1000ms, got ${elapsedMs}ms", elapsedMs < 1_000L)
        assertFalse(
            "Option must render selected immediately before delayed 3s PUT responds",
            respondedAtSelect,
        )

        waitUntil(timeoutMillis = 12_000L) {
            loopback.putStarted.get() && loopback.putResponded.get()
        }
    }

    @Test
    fun scrollSixtyCardCatalogForGfxInfo() {
        val loopback = checkNotNull(server)
        val (scenario, _) = launchLiveAuthenticatedActivity(loopback)
        try {
            waitForWindowText("Đề thi đánh giá năng lực HSA #1")

            val summary = measureRealScrollGfxInfo(
                scenario = scenario,
                metricPrefix = "QA_ANDROID_GFXINFO_CATALOG60",
                swipeCycles = CATALOG_SWIPE_CYCLES,
            )
            assertGfxInfoWithinBudget("catalog60", summary)
            assertTrue(
                "Expected 60-card catalog to remain displayed after scrolling",
                windowContainsText("Đề thi đánh giá năng lực HSA #"),
            )
        } finally {
            scenario.close()
        }
    }

    @Test
    fun scrollFiftyItemSheetForGfxInfo() {
        val loopback = checkNotNull(server)
        val (scenario, navigatorRef) = launchLiveAuthenticatedActivity(loopback)
        try {
            waitForWindowText("Đề thi đánh giá năng lực HSA #1")
            scenario.onActivity { checkNotNull(navigatorRef.get()).openAttempt(ATTEMPT_50_ID) }
            waitForWindowText("Không tồn tại")

            val summary = measureRealScrollGfxInfo(
                scenario = scenario,
                metricPrefix = "QA_ANDROID_GFXINFO_SHEET50",
                swipeCycles = SHEET_SWIPE_CYCLES,
            )
            assertGfxInfoWithinBudget("sheet50", summary)
            assertTrue(
                "Expected 50-item exam sheet to remain displayed after scrolling",
                windowContainsText("Đề mẫu tổng hợp Thi360"),
            )
        } finally {
            scenario.close()
        }
    }

    private fun measureRealScrollGfxInfo(
        scenario: ActivityScenario<ComponentActivity>,
        metricPrefix: String,
        swipeCycles: Int,
    ): GfxInfoSummary {
        val app = targetApplication()
        val packageName = app.packageName
        var widthPixels = 0
        var heightPixels = 0
        scenario.onActivity { activity ->
            val metrics = activity.resources.displayMetrics
            widthPixels = metrics.widthPixels
            heightPixels = metrics.heightPixels
        }
        val x = widthPixels / 2
        val bottomY = (heightPixels * 0.72f).toInt()
        val topY = (heightPixels * 0.32f).toInt()

        runShellCommand("input swipe $x $bottomY $x $topY $SWIPE_DURATION_MS")
        SystemClock.sleep(400L)
        runShellCommand("input swipe $x $topY $x $bottomY $SWIPE_DURATION_MS")
        SystemClock.sleep(WARMUP_SETTLE_MS)

        runShellCommand("dumpsys gfxinfo $packageName reset")

        repeat(swipeCycles) {
            runShellCommand("input swipe $x $bottomY $x $topY $SWIPE_DURATION_MS")
            SystemClock.sleep(SWIPE_SETTLE_MS)
        }
        repeat(swipeCycles) {
            runShellCommand("input swipe $x $topY $x $bottomY $SWIPE_DURATION_MS")
            SystemClock.sleep(SWIPE_SETTLE_MS)
        }
        SystemClock.sleep(FINAL_SETTLE_MS)

        val rawGfxInfo = runShellCommand("dumpsys gfxinfo $packageName framestats")
        val summary = parseGfxInfo(rawGfxInfo)
        val line = String.format(
            Locale.US,
            "%s total=%d janky=%d pct=%.2f%%",
            metricPrefix,
            summary.totalFrames,
            summary.jankyFrames,
            summary.jankyPercent,
        )
        Log.i(LOG_TAG, line)
        println(line)
        summary.metricsLines.forEach { metricLine ->
            Log.i(LOG_TAG, "$metricPrefix $metricLine")
            println("$metricPrefix $metricLine")
        }
        summary.profileBreakdown?.let { breakdown ->
            Log.i(LOG_TAG, "$metricPrefix PROFILEDATA $breakdown")
            println("$metricPrefix PROFILEDATA $breakdown")
        }
        return summary
    }

    private fun assertGfxInfoWithinBudget(label: String, summary: GfxInfoSummary) {
        val diagnostic = buildString {
            append(summary.metricsLines.joinToString("\n"))
            summary.profileBreakdown?.let {
                append("\nPROFILEDATA: ")
                append(it)
            }
        }
        assertTrue(
            "Expected >= $MIN_SCROLL_FRAMES rendered frames during $label scroll, got ${summary.totalFrames}\n$diagnostic",
            summary.totalFrames >= MIN_SCROLL_FRAMES,
        )
        assertTrue(
            String.format(
                Locale.US,
                "Expected <= %.1f%% janky frames during %s scroll, got %.2f%% (%d/%d)\n%s",
                MAX_JANKY_PERCENT,
                label,
                summary.jankyPercent,
                summary.jankyFrames,
                summary.totalFrames,
                diagnostic,
            ),
            summary.jankyPercent <= MAX_JANKY_PERCENT,
        )
    }

    private fun runShellCommand(command: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    }

    private fun parseGfxInfo(raw: String): GfxInfoSummary {
        val totalMatch = TOTAL_FRAMES_REGEX.find(raw)
        val jankyMatch = JANKY_FRAMES_REGEX.find(raw)
        check(totalMatch != null && jankyMatch != null) {
            "Could not parse dumpsys gfxinfo output:\n${raw.take(1_200)}"
        }
        val totalFrames = totalMatch.groupValues[1].toInt()
        val jankyFrames = jankyMatch.groupValues[1].toInt()
        val jankyPercent = jankyMatch.groupValues[2].toDouble()
        val summarySection = raw.substringBefore("Pipeline=")
        val metricsLines = summarySection
            .lineSequence()
            .map { it.trim() }
            .filter { line ->
                line.startsWith("Stats since:") ||
                    line.startsWith("Total frames rendered:") ||
                    line.startsWith("Janky frames") ||
                    line.contains("percentile:") ||
                    line.startsWith("Number ")
            }
            .toList()
        return GfxInfoSummary(
            totalFrames = totalFrames,
            jankyFrames = jankyFrames,
            jankyPercent = jankyPercent,
            metricsLines = metricsLines,
            profileBreakdown = summarizeProfileData(raw),
        )
    }

    private fun summarizeProfileData(raw: String): String? {
        val marker = "---PROFILEDATA---"
        val startIdx = raw.indexOf(marker)
        if (startIdx < 0) return null
        val afterStart = raw.substring(startIdx + marker.length)
        val endIdx = afterStart.indexOf(marker)
        val block = if (endIdx >= 0) afterStart.substring(0, endIdx) else afterStart
        val lines = block.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.size < 2) return null

        val header = lines.first().split(',')
        fun col(name: String): Int = header.indexOf(name)
        val idxIntended = col("IntendedVsync")
        val idxVsync = col("Vsync")
        val idxInput = col("HandleInputStart")
        val idxTraversal = col("PerformTraversalsStart")
        val idxDraw = col("DrawStart")
        val idxSyncQueued = col("SyncQueued")
        val idxSyncStart = col("SyncStart")
        val idxIssueDraw = col("IssueDrawCommandsStart")
        val idxSwap = col("SwapBuffers")
        val idxCompleted = col("FrameCompleted")
        val idxDequeue = col("DequeueBufferDuration")
        val requiredIndices = listOf(
            idxIntended,
            idxVsync,
            idxInput,
            idxTraversal,
            idxDraw,
            idxSyncQueued,
            idxSyncStart,
            idxIssueDraw,
            idxSwap,
            idxCompleted,
            idxDequeue,
        )
        if (requiredIndices.any { it < 0 }) return null
        val maxRequiredIndex = requiredIndices.max()

        val vsyncDelay = mutableListOf<Double>()
        val uiThread = mutableListOf<Double>()
        val measureLayout = mutableListOf<Double>()
        val recordDraw = mutableListOf<Double>()
        val syncWait = mutableListOf<Double>()
        val issueDraw = mutableListOf<Double>()
        val swapComplete = mutableListOf<Double>()
        val dequeue = mutableListOf<Double>()
        val total = mutableListOf<Double>()

        for (line in lines.drop(1)) {
            val cols = line.split(',')
            if (cols.size <= maxRequiredIndex) continue
            val intended = cols[idxIntended].toLongOrNull() ?: continue
            val vsync = cols[idxVsync].toLongOrNull() ?: continue
            val input = cols[idxInput].toLongOrNull() ?: continue
            val traversal = cols[idxTraversal].toLongOrNull() ?: continue
            val draw = cols[idxDraw].toLongOrNull() ?: continue
            val syncQ = cols[idxSyncQueued].toLongOrNull() ?: continue
            val syncS = cols[idxSyncStart].toLongOrNull() ?: continue
            val issueD = cols[idxIssueDraw].toLongOrNull() ?: continue
            val swap = cols[idxSwap].toLongOrNull() ?: continue
            val completed = cols[idxCompleted].toLongOrNull() ?: continue
            val deq = cols[idxDequeue].toLongOrNull() ?: continue
            if (intended <= 0L || completed <= intended) continue

            vsyncDelay.add((vsync - intended) / 1_000_000.0)
            uiThread.add((syncQ - input) / 1_000_000.0)
            measureLayout.add((draw - traversal) / 1_000_000.0)
            recordDraw.add((syncQ - draw) / 1_000_000.0)
            syncWait.add((syncS - syncQ) / 1_000_000.0)
            issueDraw.add((swap - issueD) / 1_000_000.0)
            swapComplete.add((completed - swap) / 1_000_000.0)
            dequeue.add(deq / 1_000_000.0)
            total.add((completed - intended) / 1_000_000.0)
        }
        if (total.isEmpty()) return null

        fun p50(values: List<Double>): Double {
            val s = values.sorted()
            return s[s.size / 2]
        }
        return String.format(
            Locale.US,
            "frames=%d p50_ms(total=%.1f vsyncDelay=%.1f ui=%.1f[layout=%.1f draw=%.1f] syncWait=%.1f issueDraw=%.1f swapComplete=%.1f dequeue=%.1f)",
            total.size,
            p50(total),
            p50(vsyncDelay),
            p50(uiThread),
            p50(measureLayout),
            p50(recordDraw),
            p50(syncWait),
            p50(issueDraw),
            p50(swapComplete),
            p50(dequeue),
        )
    }

    private data class GfxInfoSummary(
        val totalFrames: Int,
        val jankyFrames: Int,
        val jankyPercent: Double,
        val metricsLines: List<String>,
        val profileBreakdown: String?,
    )

    private fun targetApplication(): Thi360Application =
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Thi360Application

    private fun prepareAuthenticatedSession(
        app: Thi360Application,
        loopback: PerformanceLoopbackServer,
    ): Pair<String, Thi360SessionStack> {
        val baseUrl = "http://127.0.0.1:${loopback.port}"
        val tokenStore = KeystoreTokenStore.create(app)
        tokenStore.write(
            Tokens(
                accessToken = "perf-access-token",
                refreshToken = "perf-refresh-token",
                accessExpiresIn = 300,
                refreshExpiresIn = 604_800,
                mustChangePassword = false,
                username = "qa.perf",
                accountId = PERF_ACCOUNT_ID,
            ),
        )

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = baseUrl,
            environment = Environment.DEV,
            tokenStore = tokenStore,
            localeProvider = { AppLocale.VI },
            onSessionCleared = { app.biometricController.clearForSessionEnd() },
            startLocked = false,
            sessionCleanup = app.sessionCleanup,
        )
        AppSessionContainer.setTestStack(app, stack)
        return baseUrl to stack
    }

    // Launches outside ComposeTestRule so Recomposer uses Android's real Choreographer frame clock rather than TestMonotonicFrameClock.
    private fun launchLiveAuthenticatedActivity(
        loopback: PerformanceLoopbackServer,
    ): Pair<ActivityScenario<ComponentActivity>, AtomicReference<AppNavigator?>> {
        val app = targetApplication()
        val (baseUrl, stack) = prepareAuthenticatedSession(app, loopback)
        val navigatorRef = AtomicReference<AppNavigator?>(null)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        SystemClock.sleep(ACTIVITY_TRANSITION_SETTLE_MS)
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenario.onActivity { activity ->
            activity.setContent {
                val navController = rememberNavController()
                val appNavigator = AppNavigator(navController)
                navigatorRef.set(appNavigator)
                AppRoot(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    navController = navController,
                    navigator = appNavigator,
                    sessionManager = stack.sessionManager,
                    validateOnLaunch = false,
                    apiBaseUrl = baseUrl,
                    sessionCleanup = app.sessionCleanup,
                )
            }
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        return scenario to navigatorRef
    }

    private fun AndroidComposeUiTest<ComponentActivity>.launchAuthenticatedApp(
        loopback: PerformanceLoopbackServer,
    ): AppNavigator {
        val app = targetApplication()
        val (baseUrl, stack) = prepareAuthenticatedSession(app, loopback)

        val navigatorRef = AtomicReference<AppNavigator?>(null)
        setContent {
            val navController = rememberNavController()
            val appNavigator = AppNavigator(navController)
            navigatorRef.set(appNavigator)
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                navController = navController,
                navigator = appNavigator,
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                apiBaseUrl = baseUrl,
                sessionCleanup = app.sessionCleanup,
            )
        }
        waitForTag(CatalogTestTags.SCREEN)
        return checkNotNull(navigatorRef.get())
    }

    private fun waitForWindowText(expectedSubstring: String, timeoutMs: Long = TIMEOUT_MS) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (windowContainsText(expectedSubstring)) return
            SystemClock.sleep(100L)
        }
        error("Timed out waiting for window text containing '$expectedSubstring'")
    }

    private fun windowContainsText(expectedSubstring: String): Boolean {
        val root = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow ?: return false
        return nodeContainsText(root, expectedSubstring)
    }

    private fun nodeContainsText(node: AccessibilityNodeInfo, needle: String): Boolean {
        if (node.text?.toString()?.contains(needle) == true ||
            node.contentDescription?.toString()?.contains(needle) == true
        ) {
            return true
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (nodeContainsText(child, needle)) return true
        }
        return false
    }

    private fun loadAttempt50FixtureText(): String {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val candidates = listOf("rich-text/attempt-50.json", "smoke/attempt-50.json")
        for (path in candidates) {
            val content = runCatching {
                assets.open(path).bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            }.getOrNull()
            if (content != null) return content
        }
        error("Missing attempt-50.json in androidTest assets (checked $candidates)")
    }

    private fun AndroidComposeUiTest<ComponentActivity>.waitForTag(tag: String) {
        waitUntil(timeoutMillis = TIMEOUT_MS) { isTagDisplayed(tag) }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.isTagDisplayed(tag: String): Boolean = runCatching {
        onNodeWithTag(tag).assertIsDisplayed()
        true
    }.getOrDefault(false)

    private fun AndroidComposeUiTest<ComponentActivity>.isTagPresent(tag: String): Boolean = runCatching {
        onNodeWithTag(tag, useUnmergedTree = true).assertExists()
        true
    }.getOrDefault(false)

    private class PerformanceLoopbackServer(rawAttempt50: String) {
        private val running = AtomicBoolean(false)
        private lateinit var serverSocket: ServerSocket
        private var acceptThread: Thread? = null
        private val json = Json { ignoreUnknownKeys = true }
        private val attempt50Root: JsonObject = json.parseToJsonElement(rawAttempt50).jsonObject
        private val catalog60Json: String = buildSixtyCardCatalogJson()
        private val access60Json: String = buildSixtyCardAccessJson()

        val putDelayMs = AtomicLong(0L)
        val putStarted = AtomicBoolean(false)
        val putResponded = AtomicBoolean(false)

        val port: Int
            get() = serverSocket.localPort

        fun start() {
            serverSocket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
            running.set(true)
            acceptThread = Thread({
                while (running.get()) {
                    try {
                        val client = serverSocket.accept()
                        Thread({ handleClient(client) }, "qa-perf-conn").apply {
                            isDaemon = true
                            start()
                        }
                    } catch (_: SocketException) {
                        if (!running.get()) break
                    } catch (_: Exception) {
                        if (!running.get()) break
                    }
                }
            }, "qa-perf-accept").apply {
                isDaemon = true
                start()
            }
        }

        fun stop() {
            running.set(false)
            runCatching { serverSocket.close() }
            acceptThread?.join(1_000)
            acceptThread = null
        }

        private fun handleClient(socket: Socket) {
            socket.use { conn ->
                conn.soTimeout = 10_000
                val input = BufferedInputStream(conn.getInputStream())
                val headerText = readHeaders(input) ?: return
                val lines = headerText.split("\r\n")
                val parts = lines.firstOrNull().orEmpty().split(" ")
                val method = parts.getOrNull(0).orEmpty().uppercase()
                val rawTarget = parts.getOrNull(1).orEmpty()
                val path = rawTarget.substringBefore('?')

                var contentLength = 0
                for (line in lines.drop(1)) {
                    if (line.lowercase().startsWith("content-length:")) {
                        contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                }
                val body = if (contentLength > 0) readExactBytes(input, contentLength) else ByteArray(0)
                val bodyText = body.toString(StandardCharsets.UTF_8)

                val (statusLine, responseBody) = route(method, path, bodyText)
                val responseBytes = responseBody.toByteArray(StandardCharsets.UTF_8)
                val headers = (
                    "HTTP/1.1 $statusLine\r\n" +
                        "Content-Type: application/json; charset=utf-8\r\n" +
                        "Content-Length: ${responseBytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    ).toByteArray(StandardCharsets.UTF_8)
                val out = conn.getOutputStream()
                out.write(headers)
                out.write(responseBytes)
                out.flush()
            }
        }

        private fun route(method: String, path: String, bodyText: String): Pair<String, String> {
            val nowIso = OffsetDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            val deadlineIso = OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(90).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

            return when {
                method == "POST" && path == "/api/v1/auth/mobile/refresh" ->
                    "200 OK" to """{"accessToken":"perf-access-token","refreshToken":"perf-refresh-token","accessExpiresIn":300,"refreshExpiresIn":604800,"mustChangePassword":false}"""

                method == "GET" && path == "/api/v1/me" ->
                    "200 OK" to """{"id":"$PERF_ACCOUNT_ID","username":"qa.perf","fullName":"QA Perf","realm":"APP","access":"EXAM","permissions":[],"homeUrl":"http://localhost:3000/home"}"""

                method == "GET" && path == "/api/v1/public/storefront/filters" ->
                    "200 OK" to """{"kinds":[{"code":"HSA","nameVi":"HSA","nameEn":"HSA","count":60}],"formats":[{"code":"FULL","count":60}],"subjects":[],"parts":[],"catalogKinds":[{"code":"HSA","nameVi":"HSA","nameEn":"HSA"}]}"""

                method == "GET" && path == "/api/v1/public/storefront/products" ->
                    "200 OK" to catalog60Json

                method == "POST" && path == "/api/v1/me/exam-access/query" ->
                    "200 OK" to access60Json

                method == "GET" && path == "/api/v1/me/entitlements/$PERF_ENTITLEMENT_ID/prepare" ->
                    "200 OK" to """{
                      "entitlementId":"$PERF_ENTITLEMENT_ID",
                      "examId":"20000000-0000-4000-8000-000000000001",
                      "examCode":"PERF-EXAM-50",
                      "examName":"Đề mẫu tổng hợp Thi360 · 50 câu",
                      "examKind":{"id":"00000000-0000-7000-8400-000000000101","code":"HSA","nameVi":"HSA","nameEn":"HSA"},
                      "scope":"FULL",
                      "partCode":null,
                      "subject":null,
                      "buildMode":"STANDARD",
                      "grantSource":{"source":"PURCHASE","orderCode":"DH261128000001","grantedAt":"$nowIso"},
                      "instructions":null,
                      "timing":"PER_PART",
                      "durationMinutes":90,
                      "navigationMode":"FREE",
                      "attemptsLeft":5,
                      "servingStatus":"PUBLISHED",
                      "openAttempt":null,
                      "omittedGroups":[],
                      "parts":[{"partCode":"P1","ord":0,"name":"Phần 1 · Tổng hợp 50 câu","required":true,"choiceTiming":"NONE","durationMinutes":90,"questionCount":50,"maxPoints":100}],
                      "preChoice":null,
                      "afterStartChoices":[],
                      "answerFormats":["SINGLE_CHOICE","MULTIPLE_CHOICE","TRUE_FALSE","CLOZE","SHORT_ANSWER","MATCHING","ESSAY"],
                      "listeningPolicy":null
                    }"""

                method == "POST" && path == "/api/v1/me/attempts" ->
                    "200 OK" to """{"attemptId":"$ATTEMPT_50_ID","state":"IN_PROGRESS","resumed":true,"abortReason":null,"retryable":false}"""

                method == "GET" && path == "/api/v1/me/attempts/$ATTEMPT_50_ID" ->
                    "200 OK" to rewriteAttemptDeadlines(nowIso, deadlineIso)

                method == "POST" && path == "/api/v1/me/attempts/$ATTEMPT_50_ID/session" ->
                    "200 OK" to """{"sessionId":"${UUID.randomUUID()}","serverNow":"$nowIso"}"""

                method == "POST" && path == "/api/v1/me/attempts/$ATTEMPT_50_ID/heartbeat" ->
                    "200 OK" to """{"serverNow":"$nowIso","state":"IN_PROGRESS"}"""

                method == "PUT" && path == "/api/v1/me/attempts/$ATTEMPT_50_ID/answers" -> {
                    putStarted.set(true)
                    val delay = putDelayMs.get()
                    if (delay > 0L) {
                        Thread.sleep(delay)
                    }
                    val req = runCatching { json.parseToJsonElement(bodyText).jsonObject }.getOrNull()
                    val results = buildJsonArray {
                        (req?.get("changes") as? JsonArray).orEmpty().forEach { change ->
                            val obj = change.jsonObject
                            val itemId = obj["itemId"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                            val seq = obj["seq"]?.jsonPrimitive?.longOrNull ?: 1L
                            add(
                                buildJsonObject {
                                    put("itemId", itemId)
                                    put("seq", seq)
                                    put("status", "SAVED")
                                    put("reason", JsonPrimitive(null as String?))
                                },
                            )
                        }
                    }
                    val respJson = buildJsonObject {
                        put("results", results)
                        put("serverNow", OffsetDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                    }.toString()
                    putResponded.set(true)
                    "200 OK" to respJson
                }

                else -> "404 Not Found" to """{"code":"NOT_FOUND","message":"Not found","fieldErrors":[],"traceId":"perf-404"}"""
            }
        }

        private fun rewriteAttemptDeadlines(nowIso: String, deadlineIso: String): String {
            val updatedParts = attempt50Root["parts"]?.jsonArray?.map { partEl ->
                val partObj = partEl.jsonObject
                JsonObject(
                    partObj.toMutableMap().apply {
                        put("startedAt", JsonPrimitive(nowIso))
                        put("deadlineAt", JsonPrimitive(deadlineIso))
                    },
                )
            }.orEmpty()
            val updatedRoot = JsonObject(
                attempt50Root.toMutableMap().apply {
                    put("serverNow", JsonPrimitive(nowIso))
                    put("startedAt", JsonPrimitive(nowIso))
                    put("deadlineAt", JsonPrimitive(deadlineIso))
                    put("parts", JsonArray(updatedParts))
                },
            )
            return updatedRoot.toString()
        }

        private fun buildSixtyCardCatalogJson(): String {
            val items = buildJsonArray {
                for (i in 1..60) {
                    val code = String.format(Locale.US, "PERF-EXAM-%02d", i)
                    add(
                        buildJsonObject {
                            put("code", code)
                            put("name", "Đề thi đánh giá năng lực HSA #$i")
                            put("summary", "Đề chuẩn cấu trúc 50 câu phục vụ đo hiệu năng cuộn danh mục #$i")
                            put("coverUrl", JsonPrimitive(null as String?))
                            put(
                                "examKind",
                                buildJsonObject {
                                    put("code", "HSA")
                                    put("nameVi", "Đánh giá năng lực ĐHQGHN")
                                    put("nameEn", "HSA")
                                },
                            )
                            put("format", "FULL")
                            put("scopeLabel", JsonPrimitive(null as String?))
                            put("buildMode", "STANDARD")
                            put("questionCount", buildJsonObject { put("min", 50); put("max", 50) })
                            put("durationMinutes", buildJsonObject { put("min", 75); put("max", 75) })
                            put("attemptsGranted", 3)
                            put("listPrice", 200_000)
                            put("price", 150_000)
                            put("promotion", JsonPrimitive(null as String?))
                            put("versionNo", 1)
                            put("productType", "EXAM")
                        },
                    )
                }
            }
            return buildJsonObject {
                put("items", items)
                put("page", 0)
                put("size", 60)
                put("totalItems", 60)
                put("totalPages", 1)
            }.toString()
        }

        private fun buildSixtyCardAccessJson(): String {
            val items = buildJsonArray {
                for (i in 1..60) {
                    val code = String.format(Locale.US, "PERF-EXAM-%02d", i)
                    add(
                        buildJsonObject {
                            put("code", code)
                            put("state", "NONE")
                            put("attemptsLeft", 0)
                            put("entitlementId", JsonPrimitive(null as String?))
                            put("activeAttemptId", JsonPrimitive(null as String?))
                            put("hasPendingFulfillment", false)
                            put("pendingOrderCode", JsonPrimitive(null as String?))
                            put("items", JsonPrimitive(null as String?))
                        },
                    )
                }
            }
            return buildJsonObject { put("items", items) }.toString()
        }

        private fun readHeaders(input: BufferedInputStream): String? {
            val out = ByteArrayOutputStream()
            var state = 0
            while (true) {
                val b = input.read()
                if (b == -1) break
                out.write(b)
                state = when {
                    b == '\r'.code && (state == 0 || state == 2) -> state + 1
                    b == '\n'.code && (state == 1 || state == 3) -> state + 1
                    else -> 0
                }
                if (state == 4) break
            }
            if (out.size() == 0) return null
            return out.toString(StandardCharsets.UTF_8.name())
        }

        private fun readExactBytes(input: BufferedInputStream, count: Int): ByteArray {
            val buf = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = input.read(buf, offset, count - offset)
                if (read == -1) break
                offset += read
            }
            return buf
        }
    }

    companion object {
        private const val LOG_TAG = "PortalPerformanceBench"
        private const val OPEN50_RUN_COUNT = 5
        private const val MAX_OPEN50_MEDIAN_MS = 2_000L
        private const val CATALOG_SWIPE_CYCLES = 5
        private const val SHEET_SWIPE_CYCLES = 6
        private const val SWIPE_DURATION_MS = 350L
        private const val ACTIVITY_TRANSITION_SETTLE_MS = 400L
        private const val WARMUP_SETTLE_MS = 500L
        private const val SWIPE_SETTLE_MS = 500L
        private const val FINAL_SETTLE_MS = 400L
        private const val MIN_SCROLL_FRAMES = 30
        private const val MAX_JANKY_PERCENT = 5.0
        private const val TIMEOUT_MS = 15_000L
        private val TOTAL_FRAMES_REGEX = Regex("""Total frames rendered:\s*(\d+)""")
        private val JANKY_FRAMES_REGEX = Regex("""Janky frames:\s*(\d+)\s*\(([0-9.]+)%\)""")
        private const val PERF_ACCOUNT_ID = "00000000-0000-7000-8000-0000000000f1"
        private const val PERF_ENTITLEMENT_ID = "00000000-0000-7000-8000-0000000000e1"
        private const val ATTEMPT_50_ID = "10000000-0000-4000-8000-000000000001"
        private const val FIRST_ITEM_ID = "40000000-0000-4000-8000-000000000001"
        private const val FIRST_OPTION_ID = "o1"
    }
}
