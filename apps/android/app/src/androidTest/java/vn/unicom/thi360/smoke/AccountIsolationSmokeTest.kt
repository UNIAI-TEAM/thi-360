package vn.unicom.thi360.smoke

import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.rememberNavController
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.image.Thi360ImageLoader
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.storage.KeystoreTokenStore
import vn.unicom.thi360.feature.account.AccountTestTags
import vn.unicom.thi360.feature.catalog.CatalogTestTags
import vn.unicom.thi360.feature.history.HistoryTestTags
import vn.unicom.thi360.feature.lock.LockTestTags
import vn.unicom.thi360.feature.login.LoginTestTags
import vn.unicom.thi360.feature.myexams.MyExamsSessionMemory
import vn.unicom.thi360.feature.myexams.MyExamsTestTags
import vn.unicom.thi360.feature.player.PlayerTestTags
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags
import vn.unicom.thi360.shell.routes.AppNavigator

@RunWith(AndroidJUnit4::class)
class AccountIsolationSmokeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var server: IsolationLoopbackServer? = null

    @Before
    fun setUp() {
        val app = composeRule.activity.applicationContext as Thi360Application
        KeystoreTokenStore.create(app).clear()
        app.biometricController.clearForSessionEnd()
        MyExamsSessionMemory.clearAllForTesting()
        runBlocking {
            app.sessionCleanup.onLogout(ACCOUNT_A_ID)
            app.sessionCleanup.onLogout(ACCOUNT_B_ID)
            app.preferencesRepository.setLocale(AppLocale.VI)
            app.preferencesRepository.setThemeMode(null)
        }
        app.setTestOverrides(connectivityMonitor = MutableConnectivityMonitor(initialOnline = true))
        server = IsolationLoopbackServer().also { it.start() }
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
            app.sessionCleanup.onLogout(ACCOUNT_A_ID)
            app.sessionCleanup.onLogout(ACCOUNT_B_ID)
        }
        server?.stop()
        server = null
    }

    @Test
    fun accountBSeesZeroCachedProfileAvatarExamsHistoryOrDraftsFromAccountA() {
        val app = composeRule.activity.applicationContext as Thi360Application
        val loopback = checkNotNull(server)
        val baseUrl = "http://127.0.0.1:${loopback.port}"

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = baseUrl,
            environment = Environment.DEV,
            tokenStore = KeystoreTokenStore.create(app),
            localeProvider = { AppLocale.VI },
            onSessionCleared = { app.biometricController.clearForSessionEnd() },
            startLocked = false,
            sessionCleanup = app.sessionCleanup,
        )
        AppSessionContainer.setTestStack(app, stack)

        val imageLoader = Thi360ImageLoader.create(
            context = app,
            apiBaseUrl = baseUrl,
            sessionStack = stack,
            sessionCleanup = app.sessionCleanup,
        )

        val navigatorRef = AtomicReference<AppNavigator?>(null)
        composeRule.setContent {
            val sessionGeneration by stack.sessionManager.sessionGeneration.collectAsStateWithLifecycle()
            val navController = key(sessionGeneration) { rememberNavController() }
            val appNavigator = remember(navController) { AppNavigator(navController) }
            SideEffect { navigatorRef.set(appNavigator) }
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                navController = navController,
                navigator = appNavigator,
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                imageLoader = imageLoader.imageLoader,
                apiBaseUrl = baseUrl,
                sessionCleanup = app.sessionCleanup,
            )
        }

        loginViaUi(ACCOUNT_A_USERNAME, "QaIsolation1!a")
        waitForAuthenticatedCatalog()

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).performClick()
        waitForTag(MyExamsTestTags.examCard(EXAM_ALPHA_CODE))
        composeRule.onAllNodesWithText(EXAM_ALPHA_NAME).assertCountEquals(1)

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).performClick()
        waitForTag(HistoryTestTags.rowCard(HISTORY_ALPHA_ID))
        composeRule.onAllNodesWithText(HISTORY_ALPHA_NAME).assertCountEquals(1)

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.Account)).performClick()
        waitForTag(AccountTestTags.PROFILE_FULL_NAME)
        composeRule.onNodeWithTag(AccountTestTags.PROFILE_FULL_NAME)
            .performScrollTo()
            .assertTextContains(ACCOUNT_A_FULL_NAME, substring = true)
        composeRule.waitUntil(timeoutMillis = TIMEOUT_MS) {
            loopback.avatarRequestsByAccountA.get() >= 1 && isTagPresent(AccountTestTags.PROFILE_AVATAR_IMAGE)
        }

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).performClick()
        waitForTag(MyExamsTestTags.examCardContinue(EXAM_ALPHA_CODE))
        composeRule.onNodeWithTag(MyExamsTestTags.examCardContinue(EXAM_ALPHA_CODE)).performClick()
        waitForTag(PlayerTestTags.TOP_BAR)
        waitForTag(QuestionTestTags.choiceOption(OPTION_A_ID))

        composeRule.onNodeWithTag(QuestionTestTags.choiceOption(OPTION_A_ID)).performClick()
        composeRule.onNodeWithTag(QuestionTestTags.choiceOption(OPTION_A_ID)).assertIsSelected()

        composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(PlayerTestTags.contentItem(ITEM_SHORT_ID)))
        waitForTagPresent(QuestionTestTags.SHORT_ANSWER_INPUT)
        setFirstVisibleEditText(ACCOUNT_A_DRAFT_TEXT)

        composeRule.waitUntil(timeoutMillis = TIMEOUT_MS) {
            val dir = AccountScopedStore.accountDirectory(AccountScopedStore.defaultRootDir(app), ACCOUNT_A_ID)
            dir.exists() && dir.walkTopDown().any { it.isFile }
        }

        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_BACK).performClick()
        waitForTag(PlayerTestTags.LEAVE_CONFIRM)
        composeRule.onNodeWithTag(PlayerTestTags.LEAVE_CONFIRM).performClick()
        waitForTag(ShellTestTags.navItem(Destination.Account))

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.Account)).performClick()
        waitForTagPresent(AccountTestTags.LOGOUT_BUTTON)
        composeRule.onNodeWithTag(AccountTestTags.LOGOUT_BUTTON).performScrollTo().performClick()
        waitForTag(AccountTestTags.LOGOUT_CONFIRM_BUTTON)
        composeRule.onNodeWithTag(AccountTestTags.LOGOUT_CONFIRM_BUTTON).performClick()

        waitForTag(LoginTestTags.IDENTIFIER_FIELD)
        assertNull("Tokens must be cleared on logout", KeystoreTokenStore.create(app).read())
        val accountADir = AccountScopedStore.accountDirectory(AccountScopedStore.defaultRootDir(app), ACCOUNT_A_ID)
        assertFalse(
            "Account A local AccountScopedStore directory must be wiped after logout",
            accountADir.exists() && accountADir.walkTopDown().any { it.isFile },
        )

        loginViaUi(ACCOUNT_B_USERNAME, "QaIsolation2!b")
        waitForAuthenticatedCatalog()

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.Account)).performClick()
        waitForTag(AccountTestTags.PROFILE_FULL_NAME)
        composeRule.onNodeWithTag(AccountTestTags.PROFILE_FULL_NAME)
            .performScrollTo()
            .assertTextContains(ACCOUNT_B_FULL_NAME, substring = true)
        composeRule.onAllNodesWithText(ACCOUNT_A_FULL_NAME).assertCountEquals(0)
        composeRule.onNodeWithTag(AccountTestTags.PROFILE_AVATAR_IMAGE).assertDoesNotExist()
        composeRule.onNodeWithTag(AccountTestTags.PROFILE_AVATAR_INITIALS).assertIsDisplayed()
        assertEquals(0, loopback.avatarRequestsByAccountB.get())

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).performClick()
        waitForTag(MyExamsTestTags.EMPTY_STATE)
        composeRule.onAllNodesWithText(EXAM_ALPHA_NAME).assertCountEquals(0)

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).performClick()
        waitForTag(HistoryTestTags.EMPTY_NO_ATTEMPTS)
        composeRule.onAllNodesWithText(HISTORY_ALPHA_NAME).assertCountEquals(0)

        val nav = checkNotNull(navigatorRef.get())
        composeRule.runOnIdle { nav.openAttempt(SHARED_ATTEMPT_ID) }
        waitForTag(PlayerTestTags.TOP_BAR)
        waitForTag(QuestionTestTags.choiceOption(OPTION_A_ID))
        composeRule.onNodeWithTag(QuestionTestTags.choiceOption(OPTION_A_ID)).assertIsNotSelected()

        composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(PlayerTestTags.contentItem(ITEM_SHORT_ID)))
        waitForTagPresent(QuestionTestTags.SHORT_ANSWER_INPUT)
        val shortAnswerValue = readFirstVisibleEditText()
        assertFalse(
            "Account B must never see Account A's local draft text",
            shortAnswerValue.contains(ACCOUNT_A_DRAFT_TEXT),
        )
        assertEquals("", shortAnswerValue)
    }

    private fun loginViaUi(username: String, password: String) {
        waitForTag(LoginTestTags.IDENTIFIER_FIELD)
        composeRule.onNodeWithTag(LoginTestTags.IDENTIFIER_FIELD).performScrollTo().performTextInput(username)
        composeRule.onNodeWithTag(LoginTestTags.PASSWORD_FIELD).performScrollTo().performTextInput(password)
        runCatching { Espresso.closeSoftKeyboard() }
        composeRule.onNodeWithTag(LoginTestTags.SUBMIT_BUTTON).performScrollTo().performClick()
    }

    private fun waitForAuthenticatedCatalog() {
        composeRule.waitUntil(timeoutMillis = TIMEOUT_MS) {
            isTagDisplayed(CatalogTestTags.SCREEN) || isTagDisplayed(LockTestTags.ENABLE_PROMPT_LATER)
        }
        if (isTagDisplayed(LockTestTags.ENABLE_PROMPT_LATER)) {
            composeRule.onNodeWithTag(LockTestTags.ENABLE_PROMPT_LATER).performClick()
        }
        waitForTag(CatalogTestTags.SCREEN)
    }

    private fun setFirstVisibleEditText(value: String) {
        var updated = false
        composeRule.activityRule.scenario.onActivity { activity ->
            val edit = findVisibleEditTexts(activity.window.decorView).firstOrNull()
            if (edit != null) {
                edit.requestFocus()
                edit.setText(value)
                edit.setSelection(value.length)
                edit.clearFocus()
                updated = true
            }
        }
        assertTrue("Expected visible EditText for short-answer input", updated)
        runCatching { Espresso.closeSoftKeyboard() }
        composeRule.waitForIdle()
    }

    private fun readFirstVisibleEditText(): String {
        var value = ""
        composeRule.activityRule.scenario.onActivity { activity ->
            value = findVisibleEditTexts(activity.window.decorView).firstOrNull()?.text?.toString().orEmpty()
        }
        return value
    }

    private fun findVisibleEditTexts(root: View): List<EditText> {
        val result = mutableListOf<EditText>()
        fun walk(view: View) {
            if (view is EditText && view.isShown) {
                result.add(view)
            } else if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    walk(view.getChildAt(i))
                }
            }
        }
        walk(root)
        return result
    }

    private fun waitForTag(tag: String) {
        composeRule.waitUntil(timeoutMillis = TIMEOUT_MS) { isTagDisplayed(tag) }
    }

    private fun waitForTagPresent(tag: String) {
        composeRule.waitUntil(timeoutMillis = TIMEOUT_MS) { isTagPresent(tag) }
    }

    private fun isTagDisplayed(tag: String): Boolean = runCatching {
        composeRule.onNodeWithTag(tag).assertIsDisplayed()
        true
    }.getOrDefault(false)

    private fun isTagPresent(tag: String): Boolean = runCatching {
        composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertExists()
        true
    }.getOrDefault(false)

    private class IsolationLoopbackServer {
        private val running = AtomicBoolean(false)
        private lateinit var serverSocket: ServerSocket
        private var acceptThread: Thread? = null

        val avatarRequestsByAccountA = AtomicInteger(0)
        val avatarRequestsByAccountB = AtomicInteger(0)

        val port: Int
            get() = serverSocket.localPort

        fun start() {
            serverSocket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
            running.set(true)
            acceptThread = Thread({
                while (running.get()) {
                    try {
                        val client = serverSocket.accept()
                        Thread({ handleClient(client) }, "qa-iso-conn").apply {
                            isDaemon = true
                            start()
                        }
                    } catch (_: SocketException) {
                        if (!running.get()) break
                    } catch (_: Exception) {
                        if (!running.get()) break
                    }
                }
            }, "qa-iso-accept").apply {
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
                conn.soTimeout = 5_000
                val input = BufferedInputStream(conn.getInputStream())
                val headerText = readHeaders(input) ?: return
                val lines = headerText.split("\r\n")
                val parts = lines.firstOrNull().orEmpty().split(" ")
                val method = parts.getOrNull(0).orEmpty().uppercase()
                val rawTarget = parts.getOrNull(1).orEmpty()
                val path = rawTarget.substringBefore('?')
                val query = rawTarget.substringAfter('?', "")

                var contentLength = 0
                var authHeader = ""
                for (line in lines.drop(1)) {
                    val colon = line.indexOf(':')
                    if (colon <= 0) continue
                    val name = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    if (name == "content-length") contentLength = value.toIntOrNull() ?: 0
                    if (name == "authorization") authHeader = value
                }
                val body = if (contentLength > 0) readExactBytes(input, contentLength) else ByteArray(0)
                val bodyString = body.toString(StandardCharsets.UTF_8)

                val isAccountB = authHeader.contains(TOKEN_B)
                val response = route(method, path, query, bodyString, isAccountB)

                val headerBuilder = StringBuilder()
                headerBuilder.append("HTTP/1.1 ").append(response.status).append("\r\n")
                if (response.statusCode != 204) {
                    headerBuilder.append("Content-Type: ").append(response.contentType).append("\r\n")
                    headerBuilder.append("Content-Length: ").append(response.body.size).append("\r\n")
                }
                headerBuilder.append("Connection: close\r\n\r\n")
                val out = conn.getOutputStream()
                out.write(headerBuilder.toString().toByteArray(StandardCharsets.UTF_8))
                if (response.statusCode != 204) {
                    out.write(response.body)
                }
                out.flush()
            }
        }

        private fun route(
            method: String,
            path: String,
            query: String,
            body: String,
            isAccountB: Boolean,
        ): HttpResp {
            val nowIso = OffsetDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            val deadlineIso = OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(60).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

            return when {
                method == "POST" && path == "/api/v1/auth/mobile/login" -> {
                    val token = if (body.contains(ACCOUNT_B_USERNAME)) TOKEN_B else TOKEN_A
                    val refresh = if (body.contains(ACCOUNT_B_USERNAME)) REFRESH_B else REFRESH_A
                    jsonResp(
                        200,
                        """{"accessToken":"$token","refreshToken":"$refresh","accessExpiresIn":300,"refreshExpiresIn":604800,"mustChangePassword":false}""",
                    )
                }

                method == "POST" && path == "/api/v1/auth/mobile/refresh" -> {
                    val token = if (body.contains(REFRESH_B)) TOKEN_B else TOKEN_A
                    val refresh = if (body.contains(REFRESH_B)) REFRESH_B else REFRESH_A
                    jsonResp(
                        200,
                        """{"accessToken":"$token","refreshToken":"$refresh","accessExpiresIn":300,"refreshExpiresIn":604800,"mustChangePassword":false}""",
                    )
                }

                method == "POST" && path == "/api/v1/auth/mobile/logout" -> HttpResp(204, "204 No Content", "text/plain", ByteArray(0))

                method == "GET" && path == "/api/v1/me" -> {
                    if (isAccountB) {
                        jsonResp(
                            200,
                            """{"id":"$ACCOUNT_B_ID","username":"$ACCOUNT_B_USERNAME","fullName":"$ACCOUNT_B_FULL_NAME","realm":"APP","access":"EXAM","permissions":[],"homeUrl":"http://localhost:3000/home"}""",
                        )
                    } else {
                        jsonResp(
                            200,
                            """{"id":"$ACCOUNT_A_ID","username":"$ACCOUNT_A_USERNAME","fullName":"$ACCOUNT_A_FULL_NAME","realm":"APP","access":"EXAM","permissions":[],"homeUrl":"http://localhost:3000/home"}""",
                        )
                    }
                }

                method == "GET" && path == "/api/v1/me/profile" -> {
                    if (isAccountB) {
                        jsonResp(
                            200,
                            """{"username":"$ACCOUNT_B_USERNAME","fullName":"$ACCOUNT_B_FULL_NAME","email":"beta@thi360.local","emailVerified":true,"phone":null,"avatarAssetId":null,"avatarUrl":null,"pendingEmail":null}""",
                        )
                    } else {
                        jsonResp(
                            200,
                            """{"username":"$ACCOUNT_A_USERNAME","fullName":"$ACCOUNT_A_FULL_NAME","email":"alpha@thi360.local","emailVerified":true,"phone":null,"avatarAssetId":"$AVATAR_A_ID","avatarUrl":"/api/v1/avatars/$AVATAR_A_ID","pendingEmail":null}""",
                        )
                    }
                }

                method == "GET" && path == "/api/v1/avatars/$AVATAR_A_ID" -> {
                    if (isAccountB) {
                        avatarRequestsByAccountB.incrementAndGet()
                        jsonResp(403, """{"code":"FORBIDDEN","message":"Forbidden","fieldErrors":[],"traceId":"iso"}""")
                    } else {
                        avatarRequestsByAccountA.incrementAndGet()
                        HttpResp(200, "200 OK", "image/png", PNG_1X1_BYTES)
                    }
                }

                method == "GET" && path == "/api/v1/public/storefront/filters" -> jsonResp(
                    200,
                    """{"kinds":[{"code":"HSA","nameVi":"HSA","nameEn":"HSA","count":1}],"formats":[{"code":"FULL","count":1}],"subjects":[],"parts":[],"catalogKinds":[{"code":"HSA","nameVi":"HSA","nameEn":"HSA"}]}""",
                )

                method == "GET" && path == "/api/v1/public/storefront/products" -> jsonResp(
                    200,
                    """{"items":[{"code":"$EXAM_ALPHA_CODE","name":"$EXAM_ALPHA_NAME","summary":"Isolation exam","coverUrl":null,"examKind":{"code":"HSA","nameVi":"HSA","nameEn":"HSA"},"format":"FULL","scopeLabel":null,"buildMode":"STANDARD","questionCount":{"min":2,"max":2},"durationMinutes":{"min":30,"max":30},"attemptsGranted":2,"listPrice":50000,"price":50000,"promotion":null,"versionNo":1,"productType":"EXAM"}],"page":0,"size":12,"totalItems":1,"totalPages":1}""",
                )

                method == "POST" && path == "/api/v1/me/exam-access/query" -> jsonResp(200, """{"items":[]}""")

                method == "GET" && path == "/api/v1/catalog/options" -> {
                    if (query.contains("SUBJECT")) {
                        jsonResp(200, """[{"id":"00000000-0000-7000-8000-000000000201","code":"TOAN","value":1,"nameVi":"Toán học","nameEn":"Mathematics","description":null,"displayOrder":0}]""")
                    } else {
                        jsonResp(200, """[{"id":"00000000-0000-7000-8000-000000000101","code":"HSA","value":1,"nameVi":"HSA","nameEn":"HSA","description":null,"displayOrder":0}]""")
                    }
                }

                method == "GET" && path == "/api/v1/me/exams" -> {
                    if (isAccountB) {
                        jsonResp(200, """{"items":[]}""")
                    } else {
                        jsonResp(
                            200,
                            """{"items":[{"entitlementId":"00000000-0000-7000-8000-000000000301","code":"$EXAM_ALPHA_CODE","name":"$EXAM_ALPHA_NAME","examKind":{"code":"HSA","nameVi":"HSA","nameEn":"HSA"},"format":"FULL","scopeLabel":null,"buildMode":"STANDARD","coverUrl":null,"questionCount":{"min":2,"max":2},"durationMinutes":{"min":30,"max":30},"attemptsLeft":1,"attemptsTotal":2,"saleState":"ON_SALE","state":"IN_PROGRESS","activeAttemptId":"$SHARED_ATTEMPT_ID","activeAttemptState":"IN_PROGRESS","resultAttemptId":null,"hasPendingFulfillment":false,"pendingOrderCode":null,"actions":["CONTINUE"],"bundles":[],"entitlementSource":"PURCHASE","classId":null,"className":null}]}""",
                        )
                    }
                }

                method == "GET" && path == "/api/v1/me/attempts" -> {
                    if (isAccountB) {
                        jsonResp(200, """{"items":[],"page":0,"size":20,"totalItems":0,"totalPages":0}""")
                    } else {
                        jsonResp(
                            200,
                            """{"items":[{"attemptId":"$HISTORY_ALPHA_ID","examId":"00000000-0000-7000-8000-000000000401","examVersionNo":1,"examName":"$HISTORY_ALPHA_NAME","examKindCode":"HSA","scope":"FULL","partCode":null,"subjectCode":null,"choices":{},"attemptNo":1,"startedAt":"$nowIso","finishedAt":"$nowIso","gradedAt":"$nowIso","state":"SCORED","regrading":false,"regradingLabel":null,"practiceScoring":"RAW","rawScore":90.0,"displayScore":90.0,"maxScore":100.0,"scaleMax":100.0,"action":"VIEW_RESULT","resultView":"FULL_SOLUTION","faultFlag":null,"faultReason":null,"compensated":false}],"page":0,"size":20,"totalItems":1,"totalPages":1}""",
                        )
                    }
                }

                method == "GET" && path == "/api/v1/me/attempts/$SHARED_ATTEMPT_ID" -> jsonResp(
                    200,
                    """{
                      "serverNow":"$nowIso",
                      "attemptId":"$SHARED_ATTEMPT_ID",
                      "state":"IN_PROGRESS",
                      "examId":"00000000-0000-7000-8000-000000000401",
                      "examVersionNo":1,
                      "examName":"Bài thi cách ly tài khoản",
                      "examKindCode":"HSA",
                      "scope":"FULL",
                      "timing":"PER_PART",
                      "navigationMode":"SEQUENTIAL",
                      "attemptNo":1,
                      "choices":{},
                      "startedAt":"$nowIso",
                      "deadlineAt":"$deadlineIso",
                      "lastPosition":{"partId":"$PART_ID","itemId":"$ITEM_CHOICE_ID"},
                      "maxScore":10,
                      "audioPolicy":null,
                      "audioPlays":[],
                      "parts":[{
                        "partId":"$PART_ID",
                        "partCode":"P1",
                        "partName":"Phần 1",
                        "ord":0,
                        "state":"OPEN",
                        "durationMinutes":60,
                        "questionCount":2,
                        "maxPoints":10,
                        "startedAt":"$nowIso",
                        "deadlineAt":"$deadlineIso",
                        "closedAt":null,
                        "choice":null,
                        "choiceDeadlineAt":null,
                        "items":[
                          {
                            "itemId":"$ITEM_CHOICE_ID",
                            "parentItemId":null,
                            "displayNo":1,
                            "unitCount":1,
                            "questionType":"SINGLE_CHOICE",
                            "points":5,
                            "sectionId":"s1",
                            "componentCode":null,
                            "blockId":"b1",
                            "optionOrder":["$OPTION_A_ID","$OPTION_B_ID"],
                            "flagged":false,
                            "answerSeq":0,
                            "answer":null,
                            "content":"<p>Câu trắc nghiệm kiểm thử cách ly</p>",
                            "questionBody":{"type":"SINGLE_CHOICE","options":[
                              {"id":"$OPTION_A_ID","content":"<p>Phương án Alpha</p>"},
                              {"id":"$OPTION_B_ID","content":"<p>Phương án Beta</p>"}
                            ]},
                            "attachments":[]
                          },
                          {
                            "itemId":"$ITEM_SHORT_ID",
                            "parentItemId":null,
                            "displayNo":2,
                            "unitCount":1,
                            "questionType":"SHORT_ANSWER",
                            "points":5,
                            "sectionId":"s1",
                            "componentCode":null,
                            "blockId":"b2",
                            "optionOrder":null,
                            "flagged":false,
                            "answerSeq":0,
                            "answer":null,
                            "content":"<p>Câu trả lời ngắn kiểm thử cách ly</p>",
                            "questionBody":{"type":"SHORT_ANSWER","answerFormat":"TEXT","inputHint":null},
                            "attachments":[]
                          }
                        ]
                      }]
                    }""",
                )

                method == "POST" && path == "/api/v1/me/attempts/$SHARED_ATTEMPT_ID/session" -> {
                    val sessionId = if (isAccountB) "00000000-0000-7000-8000-000000000902" else "00000000-0000-7000-8000-000000000901"
                    jsonResp(200, """{"sessionId":"$sessionId","serverNow":"$nowIso"}""")
                }

                method == "POST" && path == "/api/v1/me/attempts/$SHARED_ATTEMPT_ID/heartbeat" ->
                    jsonResp(200, """{"serverNow":"$nowIso","state":"IN_PROGRESS"}""")

                method == "PUT" && path == "/api/v1/me/attempts/$SHARED_ATTEMPT_ID/answers" ->
                    // Return 503 so Account A's edits remain unsynced local drafts in AccountScopedStore.
                    jsonResp(503, """{"code":"SERVICE_UNAVAILABLE","message":"Offline draft test","fieldErrors":[],"traceId":"iso-503"}""")

                else -> jsonResp(404, """{"code":"NOT_FOUND","message":"Not found","fieldErrors":[],"traceId":"iso-404"}""")
            }
        }

        private fun jsonResp(code: Int, jsonBody: String): HttpResp {
            val reason = when (code) {
                200 -> "200 OK"
                403 -> "403 Forbidden"
                503 -> "503 Service Unavailable"
                else -> "$code Not Found"
            }
            return HttpResp(code, reason, "application/json; charset=utf-8", jsonBody.toByteArray(StandardCharsets.UTF_8))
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

        private data class HttpResp(
            val statusCode: Int,
            val status: String,
            val contentType: String,
            val body: ByteArray,
        )
    }

    companion object {
        private const val TIMEOUT_MS = 15_000L
        private const val ACCOUNT_A_USERNAME = "account-a"
        private const val ACCOUNT_B_USERNAME = "account-b"
        private const val ACCOUNT_A_ID = "00000000-0000-7000-8000-0000000000a1"
        private const val ACCOUNT_B_ID = "00000000-0000-7000-8000-0000000000b2"
        private const val ACCOUNT_A_FULL_NAME = "Học Viên Alpha"
        private const val ACCOUNT_B_FULL_NAME = "Học Viên Beta"
        private const val AVATAR_A_ID = "00000000-0000-7000-8000-000000000aa1"
        private const val TOKEN_A = "iso-access-token-a"
        private const val TOKEN_B = "iso-access-token-b"
        private const val REFRESH_A = "iso-refresh-token-a"
        private const val REFRESH_B = "iso-refresh-token-b"
        private const val EXAM_ALPHA_CODE = "EXAM-ALPHA"
        private const val EXAM_ALPHA_NAME = "Bài thi riêng của Alpha"
        private const val HISTORY_ALPHA_ID = "00000000-0000-7000-8000-000000000501"
        private const val HISTORY_ALPHA_NAME = "Lượt thi riêng của Alpha"
        private const val SHARED_ATTEMPT_ID = "00000000-0000-7000-8000-000000000777"
        private const val PART_ID = "00000000-0000-7000-8000-000000000701"
        private const val ITEM_CHOICE_ID = "00000000-0000-7000-8000-000000000711"
        private const val ITEM_SHORT_ID = "00000000-0000-7000-8000-000000000712"
        private const val OPTION_A_ID = "iso-opt-a"
        private const val OPTION_B_ID = "iso-opt-b"
        private const val ACCOUNT_A_DRAFT_TEXT = "Draft only for Account A"

        private val PNG_1X1_BYTES: ByteArray = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
        )
    }
}
