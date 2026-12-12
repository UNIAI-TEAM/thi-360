package vn.unicom.thi360.smoke

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.EditText
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.intent.IntentCallback
import androidx.test.runner.intent.IntentMonitorRegistry
import androidx.test.runner.intent.IntentStubber
import androidx.test.runner.intent.IntentStubberRegistry
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import vn.unicom.thi360.MainActivity
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.AppEnvironment
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.KeystoreTokenStore
import vn.unicom.thi360.feature.account.AccountTestTags
import vn.unicom.thi360.feature.account.DeleteAccountTestTags
import vn.unicom.thi360.feature.account.ProfileTestTags
import vn.unicom.thi360.feature.history.HistoryTestTags
import vn.unicom.thi360.feature.lock.LockTestTags
import vn.unicom.thi360.feature.login.LoginTestTags
import vn.unicom.thi360.feature.myexams.MoreExamsLink
import vn.unicom.thi360.feature.myexams.MyExamsTestTags
import vn.unicom.thi360.feature.orders.ui.PaymentTestTags
import vn.unicom.thi360.feature.player.PlayerTestTags
import vn.unicom.thi360.feature.prepare.PrepareTestTags
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.feature.recovery.RegisterTestTags
import vn.unicom.thi360.feature.result.ResultTestTags
import vn.unicom.thi360.feature.result.review.ReviewTestTags
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags

@RunWith(AndroidJUnit4::class)
class PortalSmokeTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var apiBaseUrl: String
    private lateinit var mailpitBaseUrl: String
    private lateinit var examCode: String
    private lateinit var adminUsername: String
    private lateinit var adminPassword: String
    private var scenario: ActivityScenario<MainActivity>? = null

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val noRedirectClient = httpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        val args = InstrumentationRegistry.getArguments()
        apiBaseUrl = readArg(args, "thi360.smoke.apiBaseUrl", "apiBaseUrl") ?: AppEnvironment.apiBaseUrl
        mailpitBaseUrl = readArg(args, "thi360.smoke.mailpitBaseUrl", "mailpitBaseUrl") ?: DEFAULT_MAILPIT_URL
        examCode = readArg(args, "thi360.smoke.examCode", "examCode") ?: DEFAULT_EXAM_CODE
        adminUsername = readArg(args, "thi360.smoke.adminUsername", "adminUsername") ?: DEFAULT_ADMIN_USERNAME
        adminPassword = readArg(args, "thi360.smoke.adminPassword", "adminPassword") ?: DEFAULT_ADMIN_PASSWORD

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as Thi360Application

        KeystoreTokenStore.create(context).clear()
        app.biometricController.clearForSessionEnd()
        runBlocking {
            app.preferencesRepository.setLocale(AppLocale.VI)
            app.preferencesRepository.setThemeMode(null)
        }

        if (apiBaseUrl == AppEnvironment.apiBaseUrl) {
            AppSessionContainer.setTestStack(context, null)
        } else {
            val stack = Thi360ApiFactory.createSessionStack(
                baseUrl = apiBaseUrl,
                environment = AppEnvironment.environment,
                tokenStore = KeystoreTokenStore.create(context),
                localeProvider = { AppLocale.VI },
                onSessionCleared = { app.biometricController.clearForSessionEnd() },
                startLocked = false,
                sessionCleanup = app.sessionCleanup,
            )
            AppSessionContainer.setTestStack(context, stack)
        }
    }

    @After
    fun tearDown() {
        if (IntentStubberRegistry.isLoaded()) {
            IntentStubberRegistry.reset()
        }
        scenario?.close()
        scenario = null
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as Thi360Application
        KeystoreTokenStore.create(context).clear()
        app.biometricController.clearForSessionEnd()
        AppSessionContainer.setTestStack(context, null)
    }

    @Test
    fun endToEndPortalPurchaseAttemptReviewProfileAndSelfDelete() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val epochSeconds = System.currentTimeMillis() / 1_000L
        val initialFullName = "QA Android Portal"
        val editedFullName = "QA Android Edited"
        val username = "qaandp$epochSeconds"
        val email = "qaandp$epochSeconds@thi360.local"
        val password = "QaPortal1!a"
        val seenMessageIds = mutableSetOf<String>()

        val activeScenario = ActivityScenario.launch(MainActivity::class.java)
        scenario = activeScenario

        registerAndVerifyViaOtp(
            fullName = initialFullName,
            username = username,
            email = email,
            password = password,
            seenMessageIds = seenMessageIds,
        )

        verifyMoreExamsOpensExternalBrowser()

        val orderCode = purchaseExamViaWebApiAndMockVnpay(username = username, password = password)

        refreshMyExamsAndStartAttempt()

        val answeredTypes = linkedSetOf<String>()
        var audioPlayedCount = 0

        val part1Items = collectCurrentPartItemIds()
        assertTrue("Expected Part 1 items to be non-empty", part1Items.isNotEmpty())
        audioPlayedCount += answerAllItemsInCurrentPart(part1Items, answeredTypes)
        waitForSavedStatus()

        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON).performClick()
        waitForTag(PlayerTestTags.FINISH_PART_CONFIRM)
        composeRule.onNodeWithTag(PlayerTestTags.FINISH_PART_CONFIRM).performClick()

        val part1Set = part1Items.toSet()
        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            val visibleItems = findVisibleContentItemIds()
            visibleItems.isNotEmpty() && visibleItems.none { it in part1Set }
        }

        val part2Items = collectCurrentPartItemIds()
        assertTrue("Expected Part 2 items to be non-empty", part2Items.isNotEmpty())
        audioPlayedCount += answerAllItemsInCurrentPart(part2Items, answeredTypes)
        waitForSavedStatus()

        assertTrue(
            "Expected all 7 question types answered across Part 1 & Part 2, got $answeredTypes",
            answeredTypes.containsAll(REQUIRED_QUESTION_TYPES),
        )
        assertTrue("Expected at least 1 audio attachment played, got $audioPlayedCount", audioPlayedCount >= 1)

        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON).performClick()
        waitForTag(PlayerTestTags.SUBMIT_CONFIRM)
        composeRule.onNodeWithTag(PlayerTestTags.SUBMIT_CONFIRM).performClick()

        verifyResultReviewAndHistory()

        verifyMyOrdersContainsPurchasedOrder(orderCode)

        editProfileAndVerifyPersistence(editedFullName)

        selfDeleteAndVerifyReloginRejected(context, username, password)

        verifyAdminPreservationAfterSelfDelete(username = username, orderCode = orderCode)
    }

    private fun registerAndVerifyViaOtp(
        fullName: String,
        username: String,
        email: String,
        password: String,
        seenMessageIds: MutableSet<String>,
    ) {
        waitForTag(LoginTestTags.IDENTIFIER_FIELD)
        composeRule.onNodeWithTag(LoginTestTags.REGISTER_LINK).performScrollTo().performClick()
        waitForTag(RegisterTestTags.SCREEN_FORM)

        inputText(RegisterTestTags.FULL_NAME_FIELD, fullName)
        inputText(RegisterTestTags.USERNAME_FIELD, username)
        inputText(RegisterTestTags.EMAIL_FIELD, email)
        inputText(RegisterTestTags.PASSWORD_FIELD, password)
        closeKeyboardIfOpen()
        composeRule.onNodeWithTag(RegisterTestTags.TERMS_CHECKBOX).performScrollTo().performClick()
        composeRule.onNodeWithTag(RegisterTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

        waitForTag(RegisterTestTags.SCREEN_OTP)

        val otpMail = awaitMailpitMessage(recipientEmail = email, excludeIds = seenMessageIds) { detail ->
            extractOtpCode(detail) != null
        }
        seenMessageIds.add(otpMail.id)
        val otpCode = checkNotNull(extractOtpCode(otpMail)) {
            "Failed to parse 6-digit OTP code from Mailpit message"
        }

        inputText(RegisterTestTags.OTP_CODE_FIELD, otpCode)
        closeKeyboardIfOpen()
        composeRule.onNodeWithTag(RegisterTestTags.OTP_SUBMIT_BUTTON).performScrollTo().performClick()

        waitForAuthenticatedMyExams()
    }

    private fun verifyMoreExamsOpensExternalBrowser() {
        val expectedUrl = MoreExamsLink.url(AppEnvironment.webBaseUrl)
        val capturedIntents = CopyOnWriteArrayList<Intent>()
        val callback = IntentCallback { intent -> capturedIntents.add(Intent(intent)) }
        if (IntentStubberRegistry.isLoaded()) {
            IntentStubberRegistry.reset()
        }
        IntentStubberRegistry.load(
            IntentStubber { intent ->
                if (intent.action == Intent.ACTION_VIEW && intent.dataString == expectedUrl) {
                    Instrumentation.ActivityResult(Activity.RESULT_OK, null)
                } else {
                    null
                }
            },
        )
        IntentMonitorRegistry.getInstance().addIntentCallback(callback)
        try {
            runCatching {
                composeRule.onNodeWithTag(MyExamsTestTags.LIST)
                    .performScrollToNode(hasTestTag(MyExamsTestTags.MORE_EXAMS_BUTTON))
            }
            composeRule.onNodeWithTag(MyExamsTestTags.MORE_EXAMS_BUTTON)
                .assertIsDisplayed()
                .performClick()
            composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
                capturedIntents.isNotEmpty()
            }
            composeRule.waitForIdle()
        } finally {
            IntentMonitorRegistry.getInstance().removeIntentCallback(callback)
            IntentStubberRegistry.reset()
        }

        assertEquals("AC-792: tapping See more exams must emit exactly 1 intent", 1, capturedIntents.size)
        val intent = capturedIntents.single()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(expectedUrl, intent.dataString)
        assertNull("External browser intent must not pin a package", intent.`package`)
        assertNull("External browser intent must not pin a component", intent.component)
        assertFalse(
            "AC-792: must not open Custom Tab",
            intent.hasExtra("android.support.customtabs.extra.SESSION"),
        )
        assertNull(intent.data?.query)
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).assertIsSelected()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.MyExams)).assertIsDisplayed()
        assertNoWebViewInWindow()
    }

    private fun purchaseExamViaWebApiAndMockVnpay(username: String, password: String): String {
        val base = apiBaseUrl.trimEnd('/')
        val webSession = loginWebSession(base = base, identifier = username, password = password)
        val meJson = webGetJson(base = base, pathAndQuery = "/api/v1/me", session = webSession)
        val accountId = checkNotNull(meJson["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }) {
            "Web GET /api/v1/me missing id"
        }

        val quoteJson = webPostJson(
            base = base,
            path = "/api/v1/me/cart-quote",
            payload = buildJsonObject {
                putJsonArray("lines") {
                    addJsonObject {
                        put("code", examCode)
                        put("quantity", 1)
                    }
                }
            }.toString(),
            session = webSession,
        )
        val quoteFingerprint = checkNotNull(
            quoteJson["quoteFingerprint"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() },
        ) {
            "Cart quote missing quoteFingerprint"
        }
        val expectedAmountDue = checkNotNull(
            quoteJson["totals"]?.jsonObject?.get("amountDueVnd")?.jsonPrimitive?.longOrNull,
        ) {
            "Cart quote missing totals.amountDueVnd"
        }

        val createOrderPayload = buildJsonObject {
            putJsonArray("lines") {
                addJsonObject {
                    put("code", examCode)
                    put("quantity", 1)
                }
            }
            put("quoteFingerprint", quoteFingerprint)
            put("expectedAccountId", accountId)
            put("expectedAmountDue", expectedAmountDue)
        }.toString()
        val createOrderJson = webPostJson(
            base = base,
            path = "/api/v1/me/orders",
            payload = createOrderPayload,
            session = webSession,
            idempotencyKey = UUID.randomUUID().toString(),
            expectedStatusCode = 201,
        )
        assertEquals("REDIRECT", createOrderJson["next"]?.jsonPrimitive?.contentOrNull)
        val orderObj = checkNotNull(createOrderJson["order"]?.jsonObject) {
            "Create order response missing order"
        }
        val orderCode = checkNotNull(orderObj["code"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }) {
            "Create order response missing order.code"
        }
        val paymentUrl = checkNotNull(createOrderJson["paymentUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }) {
            "Create order response missing paymentUrl"
        }

        val resolvedPayUrl = resolveAgainstApiBase(paymentUrl)
        val vnpReturnUrl = Uri.parse(resolvedPayUrl).getQueryParameter("vnp_ReturnUrl").orEmpty()
        assertTrue(
            "WEB channel order must target /checkout/result, got vnp_ReturnUrl=$vnpReturnUrl",
            vnpReturnUrl.contains("/checkout/result") && !vnpReturnUrl.contains("/checkout/result/app"),
        )

        val mockPageHtml = httpClient.newCall(Request.Builder().url(resolvedPayUrl).get().build()).execute().use { resp ->
            assertTrue("GET /mock-vnpay failed with HTTP ${resp.code}", resp.isSuccessful)
            resp.body.string()
        }
        val successHref = extractMockSuccessHref(mockPageHtml)
            ?: error("Failed to find data-mock-action=\"success\" link on /mock-vnpay page")
        val actionUrl = resolveAgainstApiBase(successHref)

        val redirectLocation = noRedirectClient.newCall(Request.Builder().url(actionUrl).get().build()).execute().use { resp ->
            assertEquals("Expected HTTP 302 from /mock-vnpay/action", 302, resp.code)
            resp.header("Location") ?: error("Missing Location header on 302 response")
        }
        val locationUri = URI(redirectLocation)
        val locationPath = locationUri.path.orEmpty()
        assertTrue(
            "Expected WEB redirect path to contain /checkout/result (not /app), got: $locationPath",
            locationPath.contains("/checkout/result") && !locationPath.contains("/checkout/result/app"),
        )
        val rawQuery = locationUri.rawQuery.orEmpty()
        assertTrue("Expected redirect query to contain vnp_ResponseCode=00", rawQuery.contains("vnp_ResponseCode=00"))

        val returnJson = webGetJson(
            base = base,
            pathAndQuery = "/api/v1/public/payments/vnpay/return?$rawQuery",
            session = null,
        )
        assertEquals(orderCode, returnJson["orderCode"]?.jsonPrimitive?.contentOrNull)
        assertEquals("SUCCEEDED", returnJson["paymentState"]?.jsonPrimitive?.contentOrNull)

        awaitWebOrderFulfilled(base = base, orderCode = orderCode, session = webSession)
        return orderCode
    }

    private fun refreshMyExamsAndStartAttempt() {
        composeRule.onNodeWithTag(MyExamsTestTags.LIST).performTouchInput {
            swipeDown(startY = top + height * 0.2f, endY = top + height * 0.85f, durationMillis = 350L)
        }
        val startTag = MyExamsTestTags.examCardStart(examCode)
        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            isTagPresent(startTag)
        }
        assertFalse("Purchased exam must replace empty state after pull-to-refresh", isTagPresent(MyExamsTestTags.EMPTY_STATE))
        openExamFromMyExamsAndStartAttempt()
    }

    private fun openExamFromMyExamsAndStartAttempt() {
        val startTag = MyExamsTestTags.examCardStart(examCode)
        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            isTagPresent(startTag)
        }
        runCatching {
            composeRule.onNodeWithTag(MyExamsTestTags.LIST)
                .performScrollToNode(hasTestTag(startTag))
        }
        composeRule.onNodeWithTag(startTag).performClick()

        waitForTag(PrepareTestTags.SCREEN)
        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            isTagPresent(PrepareTestTags.START_BUTTON) || isTagPresent(PrepareTestTags.CONTINUE_BUTTON)
        }
        val actionTag = if (isTagPresent(PrepareTestTags.START_BUTTON)) {
            PrepareTestTags.START_BUTTON
        } else {
            PrepareTestTags.CONTINUE_BUTTON
        }
        runCatching {
            composeRule.onNodeWithTag(PrepareTestTags.LIST)
                .performScrollToNode(hasTestTag(actionTag))
        }
        composeRule.onNodeWithTag(actionTag).performClick()

        composeRule.waitUntil(timeoutMillis = ATTEMPT_START_TIMEOUT_MS) {
            isTagPresent(PlayerTestTags.TOP_BAR)
        }
    }

    private fun collectCurrentPartItemIds(): List<String> {
        val openedSheet = openQuestionGridIfNarrow()
        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            findGridCellNodes().isNotEmpty()
        }
        val ids = findGridCellNodes().mapNotNull { node ->
            val tag = node.config.getOrNull(SemanticsProperties.TestTag) ?: return@mapNotNull null
            tag.removePrefix(GRID_CELL_PREFIX)
        }.distinct()
        if (openedSheet && isTagPresent(PlayerTestTags.GRID_CLOSE)) {
            composeRule.onNodeWithTag(PlayerTestTags.GRID_CLOSE).performClick()
            composeRule.waitForIdle()
        }
        return ids
    }

    private fun answerAllItemsInCurrentPart(
        itemIds: List<String>,
        answeredTypes: MutableSet<String>,
    ): Int {
        var audioPlayed = 0
        for (itemId in itemIds) {
            navigateToItem(itemId)
            val containerTag = PlayerTestTags.contentItem(itemId)
            composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
                isTagPresent(containerTag)
            }

            val descendants = composeRule.onAllNodes(
                hasAnyAncestor(hasTestTag(containerTag)),
                useUnmergedTree = true,
            ).fetchSemanticsNodes()

            val audioButtons = findTaggedDescendants(descendants, AUDIO_BUTTON_PREFIX)
            for (audioTag in audioButtons) {
                val assetId = audioTag.removePrefix(AUDIO_BUTTON_PREFIX)
                playAndVerifyAudio(containerTag, assetId)
                audioPlayed += 1
            }

            val choiceTags = findTaggedDescendants(descendants, CHOICE_OPTION_PREFIX)
            val tfTrueTags = findTaggedDescendants(descendants, TF_TRUE_PREFIX)
            val clozeBlankTags = findTaggedDescendants(descendants, CLOZE_BLANK_PREFIX)
            val matchSelectorTags = findTaggedDescendants(descendants, MATCH_SELECTOR_PREFIX)
            val hasShortAnswer = descendants.any {
                it.config.getOrNull(SemanticsProperties.TestTag) == QuestionTestTags.SHORT_ANSWER_INPUT
            }
            val hasEssay = descendants.any {
                it.config.getOrNull(SemanticsProperties.TestTag) == QuestionTestTags.ESSAY_EDITOR
            }

            when {
                choiceTags.isNotEmpty() -> {
                    val firstNode = nodeInItem(containerTag, choiceTags.first()).fetchSemanticsNode()
                    val role = firstNode.config.getOrNull(SemanticsProperties.Role)
                    if (role == Role.Checkbox) {
                        clickInItem(containerTag, choiceTags[0])
                        if (choiceTags.size >= 2) {
                            clickInItem(containerTag, choiceTags[1])
                        }
                        answeredTypes.add("MULTIPLE_CHOICE")
                    } else {
                        clickInItem(containerTag, choiceTags[0])
                        answeredTypes.add("SINGLE_CHOICE")
                    }
                }

                tfTrueTags.isNotEmpty() -> {
                    tfTrueTags.forEachIndexed { idx, tag ->
                        val stmtId = tag.removePrefix(TF_TRUE_PREFIX)
                        val pickTag = if (idx % 2 == 0) {
                            QuestionTestTags.tfTrue(stmtId)
                        } else {
                            QuestionTestTags.tfFalse(stmtId)
                        }
                        clickInItem(containerTag, pickTag)
                    }
                    answeredTypes.add("TRUE_FALSE")
                }

                clozeBlankTags.isNotEmpty() -> {
                    clozeBlankTags.forEachIndexed { idx, blankTag ->
                        setEditTextForComposeTag(containerTag, blankTag, "qa${idx + 1}")
                    }
                    answeredTypes.add("CLOZE")
                }

                hasShortAnswer -> {
                    setEditTextForComposeTag(containerTag, QuestionTestTags.SHORT_ANSWER_INPUT, "42")
                    answeredTypes.add("SHORT_ANSWER")
                }

                matchSelectorTags.isNotEmpty() -> {
                    matchSelectorTags.forEach { slotTag ->
                        val cardTags = findTaggedDescendants(
                            composeRule.onAllNodes(
                                hasAnyAncestor(hasTestTag(containerTag)),
                                useUnmergedTree = true,
                            ).fetchSemanticsNodes(),
                            MATCH_CARD_PREFIX,
                        )
                        assertTrue("Expected matching tray cards", cardTags.isNotEmpty())
                        val cardTag = cardTags.first()
                        scrollNodeIntoPlayerViewport(containerTag, cardTag)
                        nodeInItem(containerTag, cardTag).performSemanticsAction(SemanticsActions.OnClick)
                        composeRule.waitForIdle()
                        scrollNodeIntoPlayerViewport(containerTag, slotTag)
                        nodeInItem(containerTag, slotTag).performSemanticsAction(SemanticsActions.OnClick)
                        composeRule.waitForIdle()
                    }
                    answeredTypes.add("MATCHING")
                }

                hasEssay -> {
                    setEditTextForComposeTag(
                        containerTag,
                        QuestionTestTags.ESSAY_EDITOR,
                        "Đây là bài làm tự luận kiểm thử đầu cuối tự động trên Android.",
                    )
                    answeredTypes.add("ESSAY")
                }
            }
            composeRule.waitForIdle()
        }
        return audioPlayed
    }

    private fun playAndVerifyAudio(containerTag: String, assetId: String) {
        val buttonTag = "audio_player_button_$assetId"
        val timeTag = "audio_player_time_$assetId"
        val badgeTag = "audio_player_badge_$assetId"

        val badgeBefore = readNodeText(badgeTag)
        clickInItem(containerTag, buttonTag)

        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            val btnText = readNodeText(buttonTag)
            val timeText = readNodeText(timeTag)
            val badgeNow = readNodeText(badgeTag)
            btnText.contains("Đang phát", ignoreCase = true) ||
                btnText.contains("Playing", ignoreCase = true) ||
                (badgeBefore.isNotEmpty() && badgeNow.isNotEmpty() && badgeNow != badgeBefore) ||
                (timeText.isNotEmpty() && !timeText.startsWith("00:00"))
        }
    }

    private fun waitForSavedStatus() {
        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            val status = readNodeText(PlayerTestTags.TOP_BAR_SAVE_STATUS)
            status.contains("Đã lưu", ignoreCase = true) || status.contains("Saved", ignoreCase = true)
        }
    }

    private fun navigateToItem(itemId: String) {
        val openedSheet = openQuestionGridIfNarrow()
        val cellTag = PlayerTestTags.gridCell(itemId)
        if (isTagPresent(PlayerTestTags.GRID_LIST)) {
            runCatching {
                composeRule.onNodeWithTag(PlayerTestTags.GRID_LIST)
                    .performScrollToNode(hasTestTag(cellTag))
            }
        }
        composeRule.onNodeWithTag(cellTag).performClick()
        composeRule.waitForIdle()
        if (openedSheet && isTagPresent(PlayerTestTags.GRID_CLOSE)) {
            runCatching { composeRule.onNodeWithTag(PlayerTestTags.GRID_CLOSE).performClick() }
        }
        if (isTagPresent(PlayerTestTags.CONTENT_LIST)) {
            runCatching {
                composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST)
                    .performScrollToNode(hasTestTag(PlayerTestTags.contentItem(itemId)))
            }
        }
    }

    private fun openQuestionGridIfNarrow(): Boolean {
        if (isTagPresent(PlayerTestTags.GRID_SIDEBAR)) return false
        if (isTagPresent(PlayerTestTags.GRID_SHEET)) return true
        if (isTagPresent(PlayerTestTags.NARROW_GRID_BUTTON)) {
            composeRule.onNodeWithTag(PlayerTestTags.NARROW_GRID_BUTTON).performClick()
            waitForTag(PlayerTestTags.GRID_SHEET)
            return true
        }
        return false
    }

    private fun findGridCellNodes(): List<SemanticsNode> = composeRule.onAllNodes(
        SemanticsMatcher("player grid cell") { node ->
            val tag = node.config.getOrNull(SemanticsProperties.TestTag) ?: return@SemanticsMatcher false
            tag.startsWith(GRID_CELL_PREFIX) &&
                !tag.startsWith(GRID_CELL_FLAG_PREFIX) &&
                !tag.startsWith(GRID_CELL_UNSAVED_PREFIX)
        },
    ).fetchSemanticsNodes()

    private fun findTaggedDescendants(nodes: List<SemanticsNode>, prefix: String): List<String> =
        nodes.mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
            .filter { it.startsWith(prefix) }
            .distinct()

    private fun findVisibleContentItemIds(): List<String> = composeRule.onAllNodes(
        SemanticsMatcher("player content item") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(CONTENT_ITEM_PREFIX) == true
        },
        useUnmergedTree = true,
    ).fetchSemanticsNodes().mapNotNull { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.removePrefix(CONTENT_ITEM_PREFIX)
    }.distinct()

    private fun nodeInItem(containerTag: String, tag: String, useUnmergedTree: Boolean = false) =
        composeRule.onNode(
            hasTestTag(tag) and hasAnyAncestor(hasTestTag(containerTag)),
            useUnmergedTree = useUnmergedTree,
        )

    private fun scrollNodeIntoPlayerViewport(containerTag: String, tag: String, useUnmergedTree: Boolean = false) {
        if (!isTagPresent(PlayerTestTags.CONTENT_LIST)) return
        repeat(6) {
            val listBounds = runCatching {
                composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).fetchSemanticsNode().boundsInWindow
            }.getOrNull() ?: return
            val nodeBounds = runCatching {
                nodeInItem(containerTag, tag, useUnmergedTree = useUnmergedTree).fetchSemanticsNode().boundsInWindow
            }.getOrNull() ?: return
            val margin = 24f
            if (nodeBounds.top >= listBounds.top + margin && nodeBounds.bottom <= listBounds.bottom - margin) {
                return
            }
            if (nodeBounds.bottom > listBounds.bottom - margin) {
                composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).performTouchInput {
                    swipeUp(startY = bottom * 0.72f, endY = top + height * 0.28f, durationMillis = 200L)
                }
            } else {
                composeRule.onNodeWithTag(PlayerTestTags.CONTENT_LIST).performTouchInput {
                    swipeDown(startY = top + height * 0.28f, endY = bottom * 0.72f, durationMillis = 200L)
                }
            }
            composeRule.waitForIdle()
        }
    }

    private fun clickInItem(containerTag: String, tag: String) {
        scrollNodeIntoPlayerViewport(containerTag, tag)
        nodeInItem(containerTag, tag).performClick()
    }

    private fun setEditTextForComposeTag(containerTag: String, tag: String, value: String) {
        scrollNodeIntoPlayerViewport(containerTag, tag, useUnmergedTree = true)
        val targetNode = nodeInItem(containerTag, tag, useUnmergedTree = true).fetchSemanticsNode()
        val targetBounds = targetNode.boundsInWindow
        val targetCenterX = (targetBounds.left + targetBounds.right) / 2f
        val targetCenterY = (targetBounds.top + targetBounds.bottom) / 2f

        val activeScenario = checkNotNull(scenario)
        var updated = false
        activeScenario.onActivity { activity ->
            val editTexts = collectEditTexts(activity.window.decorView)
            val best = editTexts.minByOrNull { edit ->
                val loc = IntArray(2)
                edit.getLocationInWindow(loc)
                val cx = loc[0] + edit.width / 2f
                val cy = loc[1] + edit.height / 2f
                val dx = cx - targetCenterX
                val dy = cy - targetCenterY
                dx * dx + dy * dy
            }
            if (best != null) {
                best.requestFocus()
                best.setText(value)
                best.setSelection(value.length)
                best.clearFocus()
                updated = true
            }
        }
        assertTrue("Expected native EditText for Compose tag $tag", updated)
        closeKeyboardIfOpen()
        composeRule.waitForIdle()
    }

    private fun collectEditTexts(root: View): List<EditText> {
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

    private fun verifyResultReviewAndHistory() {
        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            isTagPresent(PlayerTestTags.CLOSED_VIEW_RESULT) || isTagPresent(ResultTestTags.SCREEN)
        }
        if (isTagPresent(PlayerTestTags.CLOSED_VIEW_RESULT)) {
            runCatching { composeRule.onNodeWithTag(PlayerTestTags.CLOSED_VIEW_RESULT).performScrollTo() }
            composeRule.onNodeWithTag(PlayerTestTags.CLOSED_VIEW_RESULT).performClick()
        }

        composeRule.waitUntil(timeoutMillis = GRADING_TIMEOUT_MS) {
            isTagPresent(ResultTestTags.SCREEN) &&
                (isTagPresent(ResultTestTags.TOTAL_SCORE_CARD) || isTagPresent(ResultTestTags.REVIEW_BUTTON))
        }
        runCatching {
            composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
                .performScrollToNode(hasTestTag(ResultTestTags.REVIEW_BUTTON))
        }
        waitForTag(ResultTestTags.REVIEW_BUTTON)
        composeRule.onNodeWithTag(ResultTestTags.REVIEW_BUTTON).performClick()

        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            isTagPresent(ReviewTestTags.SCREEN) && isTagPresent(ReviewTestTags.questionCard(0))
        }
        composeRule.onNodeWithTag(ReviewTestTags.questionCard(0)).assertIsDisplayed()

        composeRule.onNodeWithTag(ReviewTestTags.BACK_BUTTON).performClick()
        waitForTag(ResultTestTags.SCREEN)

        runCatching {
            composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
                .performScrollToNode(hasTestTag(ResultTestTags.HISTORY_BUTTON))
        }
        if (isTagPresent(ResultTestTags.HISTORY_BUTTON)) {
            composeRule.onNodeWithTag(ResultTestTags.HISTORY_BUTTON).performClick()
        } else {
            composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).performClick()
        }

        val historyRowMatcher = SemanticsMatcher("history row") { node ->
            val tag = node.config.getOrNull(SemanticsProperties.TestTag) ?: return@SemanticsMatcher false
            tag.startsWith("history_row_") && !tag.startsWith("history_row_title_") &&
                !tag.startsWith("history_row_continue_") && !tag.startsWith("history_row_view_result_") &&
                !tag.startsWith("history_row_score_") && !tag.startsWith("history_row_choices_") &&
                !tag.startsWith("history_row_attempt_started_") && !tag.startsWith("history_row_fault_")
        }
        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            isTagPresent(HistoryTestTags.LIST) && !isTagPresent(HistoryTestTags.LOADING_SKELETON)
        }
        runCatching {
            composeRule.onNodeWithTag(HistoryTestTags.LIST)
                .performScrollToNode(historyRowMatcher)
        }
        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            composeRule.onAllNodes(historyRowMatcher).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun verifyMyOrdersContainsPurchasedOrder(orderCode: String) {
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.Account)).performClick()
        waitForTag(AccountTestTags.PROFILE_FULL_NAME)

        composeRule.onNodeWithTag(AccountTestTags.ORDERS_ROW).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            isTagPresent(PaymentTestTags.ORDERS_LIST) && !isTagPresent(PaymentTestTags.ORDERS_SKELETON)
        }

        val rowTag = PaymentTestTags.orderRow(orderCode)
        runCatching {
            composeRule.onNodeWithTag(PaymentTestTags.ORDERS_LIST).performScrollToNode(hasTestTag(rowTag))
        }
        waitForTag(rowTag)
        composeRule.onNodeWithTag(rowTag).assertTextContains(orderCode, substring = true)
        composeRule.onNodeWithTag(PaymentTestTags.orderGoMyExamsButton(orderCode)).assertIsDisplayed()

        composeRule.onNodeWithTag(rowTag).performClick()
        waitForTag(PaymentTestTags.ORDER_DETAIL_HEADING)
        composeRule.onNodeWithTag(PaymentTestTags.ORDER_DETAIL_HEADING)
            .assertTextContains(orderCode, substring = true)
        composeRule.onNodeWithTag(PaymentTestTags.ORDER_DETAIL_STATE_CHIP).assertIsDisplayed()

        if (isTagPresent(PaymentTestTags.ORDER_DETAIL_BACK_BUTTON)) {
            composeRule.onNodeWithTag(PaymentTestTags.ORDER_DETAIL_BACK_BUTTON).performClick()
            waitForTag(PaymentTestTags.ORDERS_SCREEN)
        }
        if (!isTagDisplayed(AccountTestTags.PROFILE_FULL_NAME)) {
            Espresso.pressBack()
            waitForTag(AccountTestTags.PROFILE_FULL_NAME)
        }
    }

    private fun editProfileAndVerifyPersistence(editedFullName: String) {
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.Account)).performClick()
        waitForTag(AccountTestTags.PROFILE_FULL_NAME)

        if (isTagPresent(AccountTestTags.PROFILE_ROW)) {
            composeRule.onNodeWithTag(AccountTestTags.PROFILE_ROW).performScrollTo().performClick()
        } else {
            composeRule.onNodeWithTag(AccountTestTags.PROFILE_CARD).performScrollTo().performClick()
        }

        waitForTagPresent(ProfileTestTags.FULL_NAME_FIELD)
        composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).performScrollTo().performTextClearance()
        composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).performTextInput(editedFullName)
        closeKeyboardIfOpen()
        composeRule.onNodeWithTag(ProfileTestTags.INFO_SAVE_BUTTON).performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            isTagPresent(ProfileTestTags.SNACKBAR)
        }
        if (isTagPresent(ProfileTestTags.BACK_BUTTON)) {
            composeRule.onNodeWithTag(ProfileTestTags.BACK_BUTTON).performClick()
        }

        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            readNodeText(AccountTestTags.PROFILE_FULL_NAME).contains(editedFullName)
        }
        composeRule.onNodeWithTag(AccountTestTags.PROFILE_FULL_NAME)
            .performScrollTo()
            .assertTextContains(editedFullName, substring = true)
    }

    private fun selfDeleteAndVerifyReloginRejected(
        context: android.content.Context,
        username: String,
        password: String,
    ) {
        waitForTagPresent(AccountTestTags.DELETE_ACCOUNT_ROW)
        composeRule.onNodeWithTag(AccountTestTags.DELETE_ACCOUNT_ROW).performScrollTo().performClick()
        waitForTagPresent(DeleteAccountTestTags.PASSWORD_FIELD)

        inputText(DeleteAccountTestTags.PASSWORD_FIELD, password)
        closeKeyboardIfOpen()
        composeRule.onNodeWithTag(DeleteAccountTestTags.ACKNOWLEDGE_ROW).performScrollTo().performClick()
        composeRule.onNodeWithTag(DeleteAccountTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

        waitForTag(DeleteAccountTestTags.CONFIRM_ACTION_BUTTON)
        composeRule.onNodeWithTag(DeleteAccountTestTags.CONFIRM_ACTION_BUTTON).performClick()

        waitForTag(LoginTestTags.IDENTIFIER_FIELD)
        waitForTag(LoginTestTags.NOTICE_BANNER)
        assertNull(
            "KeystoreTokenStore must be cleared after self-deletion",
            KeystoreTokenStore.create(context).read(),
        )

        inputText(LoginTestTags.IDENTIFIER_FIELD, username)
        inputText(LoginTestTags.PASSWORD_FIELD, password)
        closeKeyboardIfOpen()
        composeRule.onNodeWithTag(LoginTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

        waitForTag(LoginTestTags.ERROR_BANNER)
        composeRule.onNodeWithTag(LoginTestTags.IDENTIFIER_FIELD).assertIsDisplayed()
        assertNull(
            "Deleted student re-login must fail and never persist tokens",
            KeystoreTokenStore.create(context).read(),
        )
    }

    private fun verifyAdminPreservationAfterSelfDelete(username: String, orderCode: String) {
        val base = apiBaseUrl.trimEnd('/')
        val adminToken = obtainAdminAccessToken(base)

        val encodedOrder = URLEncoder.encode(orderCode, StandardCharsets.UTF_8.name())
        val ordersJson = adminGetJson(base, "/api/v1/admin/orders?q=$encodedOrder", adminToken)
        val matchingOrder = ordersJson["items"]?.jsonArray
            ?.map { it.jsonObject }
            ?.firstOrNull {
                it["code"]?.jsonPrimitive?.contentOrNull == orderCode &&
                    it["buyerUsername"]?.jsonPrimitive?.contentOrNull.equals(username, ignoreCase = true)
            }
        assertNotNull("Admin orders must preserve student's order $orderCode", matchingOrder)
        assertEquals("FULFILLED", matchingOrder!!["orderState"]?.jsonPrimitive?.contentOrNull)
        val userId = checkNotNull(matchingOrder["buyerUserId"]?.jsonPrimitive?.contentOrNull) {
            "Admin order $orderCode missing buyerUserId"
        }

        val encodedUserId = URLEncoder.encode(userId, StandardCharsets.UTF_8.name())
        val usersJson = adminGetJson(base, "/api/v1/admin/users?includeDeleted=true&q=$encodedUserId", adminToken)
        val userSummary = usersJson["items"]?.jsonArray
            ?.map { it.jsonObject }
            ?.firstOrNull { it["id"]?.jsonPrimitive?.contentOrNull == userId }
        assertNotNull("Admin users search with includeDeleted=true must return deleted user $userId", userSummary)
        assertEquals("deleted-$userId", userSummary!!["username"]?.jsonPrimitive?.contentOrNull)
        assertFalse(
            "User summary deletedAt must be non-null",
            userSummary["deletedAt"] == null || userSummary["deletedAt"] is JsonNull,
        )

        val userDetail = adminGetJson(base, "/api/v1/admin/users/$userId", adminToken)
        assertEquals("SELF_DELETED", userDetail["deleteReason"]?.jsonPrimitive?.contentOrNull)
        assertFalse(
            "User detail deletedAt must be non-null",
            userDetail["deletedAt"] == null || userDetail["deletedAt"] is JsonNull,
        )

        val attemptsJson = adminGetJson(base, "/api/v1/admin/attempts?user=$encodedUserId", adminToken)
        val attempts = attemptsJson["items"]?.jsonArray.orEmpty()
        assertTrue("Admin attempts must preserve student's attempt after self-delete", attempts.isNotEmpty())
    }

    private data class WebSessionCookies(
        val accessToken: String,
        val xsrfToken: String,
    ) {
        val cookieHeader: String
            get() = "thi360_at=$accessToken; thi360_xsrf=$xsrfToken"
    }

    private fun loginWebSession(base: String, identifier: String, password: String): WebSessionCookies {
        val payload = buildJsonObject {
            put("identifier", identifier)
            put("password", password)
        }.toString()
        val request = Request.Builder()
            .url("$base/api/v1/auth/login")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        httpClient.newCall(request).execute().use { response ->
            assertTrue("Web login must return 2xx, got HTTP ${response.code}", response.isSuccessful)
            val cookies = response.headers("Set-Cookie")
            val accessToken = checkNotNull(extractCookieValue(cookies, "thi360_at")) {
                "Web login response missing thi360_at cookie"
            }
            val xsrfToken = checkNotNull(extractCookieValue(cookies, "thi360_xsrf")) {
                "Web login response missing thi360_xsrf cookie"
            }
            return WebSessionCookies(accessToken = accessToken, xsrfToken = xsrfToken)
        }
    }

    private fun webGetJson(base: String, pathAndQuery: String, session: WebSessionCookies?): JsonObject {
        val builder = Request.Builder().url("$base$pathAndQuery").get()
        if (session != null) {
            builder.header("Cookie", session.cookieHeader)
        }
        httpClient.newCall(builder.build()).execute().use { response ->
            assertTrue("Web GET $pathAndQuery failed with HTTP ${response.code}", response.isSuccessful)
            return json.parseToJsonElement(response.body.string()).jsonObject
        }
    }

    private fun webPostJson(
        base: String,
        path: String,
        payload: String,
        session: WebSessionCookies,
        idempotencyKey: String? = null,
        expectedStatusCode: Int? = null,
    ): JsonObject {
        val builder = Request.Builder()
            .url("$base$path")
            .header("Cookie", session.cookieHeader)
            .header("X-XSRF-TOKEN", session.xsrfToken)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey)
        }
        httpClient.newCall(builder.build()).execute().use { response ->
            if (expectedStatusCode != null) {
                assertEquals("Web POST $path expected HTTP $expectedStatusCode", expectedStatusCode, response.code)
            } else {
                assertTrue("Web POST $path failed with HTTP ${response.code}", response.isSuccessful)
            }
            return json.parseToJsonElement(response.body.string()).jsonObject
        }
    }

    private fun awaitWebOrderFulfilled(base: String, orderCode: String, session: WebSessionCookies) {
        val encodedOrder = URLEncoder.encode(orderCode, StandardCharsets.UTF_8.name())
        val deadline = System.currentTimeMillis() + PAYMENT_TIMEOUT_MS
        var lastState: String? = null
        while (System.currentTimeMillis() < deadline) {
            val detail = webGetJson(base = base, pathAndQuery = "/api/v1/me/orders/$encodedOrder", session = session)
            lastState = detail["state"]?.jsonPrimitive?.contentOrNull
            if (lastState == "FULFILLED") {
                return
            }
            Thread.sleep(300L)
        }
        fail("Timed out waiting for order $orderCode to reach FULFILLED via web API (lastState=$lastState)")
    }

    private fun obtainAdminAccessToken(base: String): String =
        loginWebSession(base = base, identifier = adminUsername, password = adminPassword).accessToken

    private fun extractCookieValue(setCookieHeaders: List<String>, cookieName: String): String? =
        setCookieHeaders.firstNotNullOfOrNull { header ->
            val firstPart = header.substringBefore(';').trim()
            val prefix = "$cookieName="
            if (firstPart.startsWith(prefix)) {
                firstPart.removePrefix(prefix).trim().takeIf { it.isNotEmpty() }
            } else {
                null
            }
        }

    private fun adminGetJson(base: String, pathAndQuery: String, accessToken: String): JsonObject {
        val request = Request.Builder()
            .url("$base$pathAndQuery")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            assertTrue("Admin GET $pathAndQuery failed with HTTP ${response.code}", response.isSuccessful)
            val body = response.body.string()
            return json.parseToJsonElement(body).jsonObject
        }
    }

    private fun resolveAgainstApiBase(rawUrl: String): String {
        val baseUri = URI(apiBaseUrl.trimEnd('/'))
        val trimmed = rawUrl.trim()
        val resolved = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            URI(trimmed)
        } else {
            val cleanPath = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
            URI("${baseUri.scheme}://${baseUri.authority}$cleanPath")
        }
        val host = resolved.host?.lowercase()
        return if (host == "localhost" || host == "127.0.0.1") {
            val querySuffix = resolved.rawQuery?.let { "?$it" }.orEmpty()
            "${baseUri.scheme}://${baseUri.authority}${resolved.rawPath}$querySuffix"
        } else {
            resolved.toString()
        }
    }

    private fun extractMockSuccessHref(html: String): String? {
        val anchorMatch = ANCHOR_TAG_REGEX.findAll(html).firstOrNull { match ->
            match.value.contains("""data-mock-action="success"""") ||
                match.value.contains("""data-mock-action='success'""")
        } ?: return null
        val rawHref = HREF_ATTR_REGEX.find(anchorMatch.value)?.groupValues?.get(1) ?: return null
        return rawHref
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }

    private fun assertNoWebViewInWindow() {
        val activeScenario = checkNotNull(scenario)
        var foundWebView = false
        activeScenario.onActivity { activity ->
            fun walk(view: View) {
                if (view is WebView) {
                    foundWebView = true
                    return
                }
                if (view is ViewGroup) {
                    for (i in 0 until view.childCount) {
                        walk(view.getChildAt(i))
                        if (foundWebView) return
                    }
                }
            }
            walk(activity.window.decorView)
        }
        assertFalse("AC-792: app must not mount any WebView", foundWebView)
    }

    private fun waitForAuthenticatedMyExams() {
        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            isTagDisplayed(ShellTestTags.screenTitle(Destination.MyExams)) ||
                isTagDisplayed(LockTestTags.ENABLE_PROMPT_LATER)
        }
        if (isTagDisplayed(LockTestTags.ENABLE_PROMPT_LATER)) {
            composeRule.onNodeWithTag(LockTestTags.ENABLE_PROMPT_LATER).performClick()
        }
        waitForTag(ShellTestTags.screenTitle(Destination.MyExams))
        waitForTagPresent(MyExamsTestTags.EMPTY_STATE)
    }

    private fun readArg(args: android.os.Bundle, vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key -> args.getString(key)?.trim()?.takeIf { it.isNotEmpty() } }

    private fun inputText(tag: String, value: String) {
        composeRule.onNodeWithTag(tag).performScrollTo().performTextInput(value)
    }

    private fun closeKeyboardIfOpen() {
        runCatching { Espresso.closeSoftKeyboard() }
    }

    private fun waitForTag(tag: String, timeoutMillis: Long = NETWORK_TIMEOUT_MS) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            isTagDisplayed(tag)
        }
    }

    private fun waitForTagPresent(tag: String, timeoutMillis: Long = NETWORK_TIMEOUT_MS) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            isTagPresent(tag)
        }
    }

    private fun isTagDisplayed(tag: String): Boolean = runCatching {
        composeRule.onNodeWithTag(tag).assertIsDisplayed()
        true
    }.getOrDefault(false)

    private fun isTagPresent(tag: String): Boolean = runCatching {
        composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertExists()
        true
    }.getOrDefault(false)

    private fun readNodeText(tag: String): String = runCatching {
        val node = runCatching {
            composeRule.onNodeWithTag(tag, useUnmergedTree = false).fetchSemanticsNode()
        }.getOrElse {
            composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        }
        val parts = mutableListOf<String>()
        node.config.getOrNull(SemanticsProperties.Text)?.forEach { parts.add(it.text) }
        node.config.getOrNull(SemanticsProperties.EditableText)?.let { parts.add(it.text) }
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { parts.add(it) }
        parts.joinToString(" ")
    }.getOrDefault("")

    private data class MailpitMessage(
        val id: String,
        val text: String,
        val html: String,
    )

    private fun awaitMailpitMessage(
        recipientEmail: String,
        excludeIds: Set<String>,
        matcher: (MailpitMessage) -> Boolean,
    ): MailpitMessage {
        val deadline = System.currentTimeMillis() + MAILPIT_TIMEOUT_MS
        val normalizedBase = mailpitBaseUrl.trimEnd('/')
        var lastError: String? = null

        while (System.currentTimeMillis() < deadline) {
            try {
                val listRequest = Request.Builder()
                    .url("$normalizedBase/api/v1/messages?limit=50")
                    .get()
                    .build()
                val listBody = httpClient.newCall(listRequest).execute().use { response ->
                    if (!response.isSuccessful) {
                        lastError = "Mailpit list returned HTTP ${response.code}"
                        null
                    } else {
                        response.body.string()
                    }
                }
                if (listBody != null) {
                    val root = json.parseToJsonElement(listBody).jsonObject
                    val messages = root["messages"]?.jsonArray.orEmpty()
                    for (entry in messages) {
                        val obj = entry.jsonObject
                        val id = obj["ID"]?.jsonPrimitive?.contentOrNull ?: continue
                        if (id in excludeIds) continue
                        if (!hasRecipient(obj, recipientEmail)) continue
                        val detail = fetchMailpitMessage(normalizedBase, id) ?: continue
                        if (matcher(detail)) return detail
                    }
                }
            } catch (error: Exception) {
                lastError = "${error::class.java.simpleName}: ${error.message}"
            }
            Thread.sleep(MAILPIT_POLL_INTERVAL_MS)
        }
        fail("Timed out waiting for Mailpit email to $recipientEmail (lastError=${lastError ?: "none"})")
        error("unreachable")
    }

    private fun hasRecipient(messageObj: JsonObject, recipientEmail: String): Boolean {
        val recipients = messageObj["To"]?.jsonArray ?: return false
        return recipients.any { recipient ->
            recipient.jsonObject["Address"]?.jsonPrimitive?.contentOrNull
                .equals(recipientEmail, ignoreCase = true)
        }
    }

    private fun fetchMailpitMessage(normalizedBase: String, id: String): MailpitMessage? {
        val request = Request.Builder()
            .url("$normalizedBase/api/v1/message/$id")
            .get()
            .build()
        val body = httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            response.body.string()
        }
        val obj = json.parseToJsonElement(body).jsonObject
        return MailpitMessage(
            id = id,
            text = obj["Text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            html = obj["HTML"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
    }

    private fun extractOtpCode(message: MailpitMessage): String? {
        OTP_REGEX.find(message.text)?.groupValues?.get(1)?.let { return it }
        val strippedHtml = HTML_TAG_REGEX.replace(message.html, " ")
        return OTP_REGEX.find(strippedHtml)?.groupValues?.get(1)
    }

    companion object {
        private const val DEFAULT_MAILPIT_URL = "http://10.0.2.2:8361"
        private const val DEFAULT_EXAM_CODE = "QA-SMOKE-ALL7"
        private const val DEFAULT_ADMIN_USERNAME = "platform"
        private const val DEFAULT_ADMIN_PASSWORD = "platform-dev-only"

        private const val NETWORK_TIMEOUT_MS = 25_000L
        private const val PAYMENT_TIMEOUT_MS = 35_000L
        private const val ATTEMPT_START_TIMEOUT_MS = 45_000L
        private const val GRADING_TIMEOUT_MS = 45_000L
        private const val MAILPIT_TIMEOUT_MS = 30_000L
        private const val MAILPIT_POLL_INTERVAL_MS = 500L

        private const val CONTENT_ITEM_PREFIX = "player_content_item_"
        private const val GRID_CELL_PREFIX = "player_grid_cell_"
        private const val GRID_CELL_FLAG_PREFIX = "player_grid_cell_flag_"
        private const val GRID_CELL_UNSAVED_PREFIX = "player_grid_cell_unsaved_"
        private const val AUDIO_BUTTON_PREFIX = "audio_player_button_"
        private const val CHOICE_OPTION_PREFIX = "question_choice_option_"
        private const val TF_TRUE_PREFIX = "question_tf_true_"
        private const val CLOZE_BLANK_PREFIX = "question_cloze_blank_"
        private const val MATCH_SELECTOR_PREFIX = "question_match_slot_"
        private const val MATCH_CARD_PREFIX = "question_match_card_"

        private val REQUIRED_QUESTION_TYPES = setOf(
            "SINGLE_CHOICE",
            "MULTIPLE_CHOICE",
            "TRUE_FALSE",
            "CLOZE",
            "SHORT_ANSWER",
            "MATCHING",
            "ESSAY",
        )

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val OTP_REGEX = Regex("""(?<![#\d])(\d{6})(?!\d)""")
        private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
        private val ANCHOR_TAG_REGEX = Regex("""<a\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val HREF_ATTR_REGEX = Regex("""href\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    }
}
