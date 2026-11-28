package vn.unicom.thi360.smoke

import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.navigation.compose.rememberNavController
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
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

@RunWith(AndroidJUnit4::class)
class PortalPerformanceBenchmarkTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var server: PerformanceLoopbackServer? = null

    @Before
    fun setUp() {
        val app = composeRule.activity.applicationContext as Thi360Application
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
        val app = composeRule.activity.applicationContext as Thi360Application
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
    fun openFiftyItemPartMedianWithinTwoSeconds() {
        val loopback = checkNotNull(server)
        val navigator = launchAuthenticatedApp(loopback)
        val runsMs = mutableListOf<Long>()

        repeat(OPEN50_RUN_COUNT) {
            composeRule.runOnIdle { navigator.openPrepare(PERF_ENTITLEMENT_ID) }
            waitForTag(PrepareTestTags.SCREEN)
            composeRule.waitUntil(timeoutMillis = TIMEOUT_MS) {
                isTagPresent(PrepareTestTags.START_BUTTON)
            }
            runCatching {
                composeRule.onNodeWithTag(PrepareTestTags.LIST)
                    .performScrollToNode(hasTestTag(PrepareTestTags.START_BUTTON))
            }

            val startMs = SystemClock.elapsedRealtime()
            composeRule.onNodeWithTag(PrepareTestTags.START_BUTTON).performClick()
            composeRule.waitUntil(timeoutMillis = TIMEOUT_MS) {
                isTagDisplayed(PlayerTestTags.contentItem(FIRST_ITEM_ID)) &&
                    isTagDisplayed(QuestionTestTags.choiceOption(FIRST_OPTION_ID))
            }
            val elapsedMs = SystemClock.elapsedRealtime() - startMs
            runsMs.add(elapsedMs)

            composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_BACK).performClick()
            composeRule.waitUntil(timeoutMillis = TIMEOUT_MS) {
                if (isTagDisplayed(PlayerTestTags.LEAVE_CONFIRM)) {
                    composeRule.onNodeWithTag(PlayerTestTags.LEAVE_CONFIRM).performClick()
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
    fun slowThreeSecondNetworkOptionSelectShowsSelectedImmediately() {
        val loopback = checkNotNull(server)
        loopback.putDelayMs.set(3_000L)
        loopback.putStarted.set(false)
        loopback.putResponded.set(false)

        val navigator = launchAuthenticatedApp(loopback)
        composeRule.runOnIdle { navigator.openAttempt(ATTEMPT_50_ID) }
        waitForTag(PlayerTestTags.TOP_BAR)
        waitForTag(QuestionTestTags.choiceOption(FIRST_OPTION_ID))

        val tapStartMs = SystemClock.elapsedRealtime()
        composeRule.onNodeWithTag(QuestionTestTags.choiceOption(FIRST_OPTION_ID)).performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            runCatching {
                composeRule.onNodeWithTag(QuestionTestTags.choiceOption(FIRST_OPTION_ID)).assertIsSelected()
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

        composeRule.waitUntil(timeoutMillis = 12_000L) {
            loopback.putStarted.get() && loopback.putResponded.get()
        }
    }

    @Test
    fun scrollSixtyCardCatalogForGfxInfo() {
        val loopback = checkNotNull(server)
        launchAuthenticatedApp(loopback)

        waitForTag(CatalogTestTags.LIST)
        waitForTag(CatalogTestTags.productCard("PERF-EXAM-01"))

        repeat(5) {
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performTouchInput {
                swipeUp(startY = bottom * 0.85f, endY = top + height * 0.15f, durationMillis = 350L)
            }
            composeRule.waitForIdle()
        }
        repeat(5) {
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performTouchInput {
                swipeDown(startY = top + height * 0.15f, endY = bottom * 0.85f, durationMillis = 350L)
            }
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithTag(CatalogTestTags.LIST).assertIsDisplayed()
    }

    @Test
    fun scrollFiftyItemSheetForGfxInfo() {
        val loopback = checkNotNull(server)
        val navigator = launchAuthenticatedApp(loopback)

        composeRule.runOnIdle { navigator.openAttempt(ATTEMPT_50_ID) }
        waitForTag(PlayerTestTags.CONTENT_LIST)
        waitForTag(QuestionTestTags.choiceOption(FIRST_OPTION_ID))

        repeat(6) {
            composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).performTouchInput {
                swipeUp(startY = bottom * 0.85f, endY = top + height * 0.15f, durationMillis = 350L)
            }
            composeRule.waitForIdle()
        }
        repeat(6) {
            composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).performTouchInput {
                swipeDown(startY = top + height * 0.15f, endY = bottom * 0.85f, durationMillis = 350L)
            }
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).assertIsDisplayed()
    }

    private fun launchAuthenticatedApp(loopback: PerformanceLoopbackServer): AppNavigator {
        val app = composeRule.activity.applicationContext as Thi360Application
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

        val navigatorRef = AtomicReference<AppNavigator?>(null)
        composeRule.setContent {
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

    private fun waitForTag(tag: String) {
        composeRule.waitUntil(timeoutMillis = TIMEOUT_MS) { isTagDisplayed(tag) }
    }

    private fun isTagDisplayed(tag: String): Boolean = runCatching {
        composeRule.onNodeWithTag(tag).assertIsDisplayed()
        true
    }.getOrDefault(false)

    private fun isTagPresent(tag: String): Boolean = runCatching {
        composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertExists()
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
        private const val TIMEOUT_MS = 15_000L
        private const val PERF_ACCOUNT_ID = "00000000-0000-7000-8000-0000000000f1"
        private const val PERF_ENTITLEMENT_ID = "00000000-0000-7000-8000-0000000000e1"
        private const val ATTEMPT_50_ID = "10000000-0000-4000-8000-000000000001"
        private const val FIRST_ITEM_ID = "40000000-0000-4000-8000-000000000001"
        private const val FIRST_OPTION_ID = "o1"
    }
}
