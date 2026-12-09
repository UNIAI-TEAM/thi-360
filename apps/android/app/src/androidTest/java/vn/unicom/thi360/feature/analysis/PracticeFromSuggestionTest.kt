package vn.unicom.thi360.feature.analysis

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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
import vn.unicom.thi360.feature.lock.LockTestTags
import vn.unicom.thi360.feature.login.LoginTestTags
import vn.unicom.thi360.feature.player.PlayerTestTags
import vn.unicom.thi360.feature.prepare.PrepareTestTags
import vn.unicom.thi360.feature.result.ResultTestTags
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags

@RunWith(AndroidJUnit4::class)
class PracticeFromSuggestionTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var apiBaseUrl: String
    private lateinit var username: String
    private lateinit var password: String
    private lateinit var expectedEntitlementId: String
    private var scenario: ActivityScenario<MainActivity>? = null

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        val args = InstrumentationRegistry.getArguments()
        apiBaseUrl = args.getString("apiBaseUrl")?.trim().takeUnless { it.isNullOrEmpty() }
            ?: AppEnvironment.apiBaseUrl
        username = args.getString("analysisUsername")?.trim().orEmpty()
        password = args.getString("analysisPassword")?.trim().orEmpty()
        expectedEntitlementId = args.getString("suggestionEntitlementId")?.trim().orEmpty()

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
            )
            AppSessionContainer.setTestStack(context, stack)
        }
    }

    @After
    fun tearDown() {
        scenario?.close()
        scenario = null
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as Thi360Application
        KeystoreTokenStore.create(context).clear()
        app.biometricController.clearForSessionEnd()
        AppSessionContainer.setTestStack(context, null)
    }

    @Test
    fun startAndSubmitPracticeAttemptFromAnalysisSuggestion() {
        assumeTrue(
            "Seeded analysis credentials must be supplied via instrumentation args (analysisUsername, analysisPassword, suggestionEntitlementId)",
            username.isNotBlank() && password.isNotBlank() && expectedEntitlementId.isNotBlank(),
        )

        scenario = ActivityScenario.launch(MainActivity::class.java)

        waitForTag(LoginTestTags.IDENTIFIER_FIELD)
        composeRule.onNodeWithTag(LoginTestTags.IDENTIFIER_FIELD).performScrollTo().performTextInput(username)
        composeRule.onNodeWithTag(LoginTestTags.PASSWORD_FIELD).performScrollTo().performTextInput(password)
        runCatching { Espresso.closeSoftKeyboard() }
        composeRule.onNodeWithTag(LoginTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = NETWORK_TIMEOUT_MS) {
            isTagDisplayed(ShellTestTags.screenTitle(Destination.MyExams)) ||
                isTagDisplayed(LockTestTags.ENABLE_PROMPT_LATER)
        }
        if (isTagDisplayed(LockTestTags.ENABLE_PROMPT_LATER)) {
            composeRule.onNodeWithTag(LockTestTags.ENABLE_PROMPT_LATER).performClick()
        }
        waitForTag(ShellTestTags.screenTitle(Destination.MyExams))

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val accessToken = checkNotNull(KeystoreTokenStore.create(context).read()?.accessToken) {
            "Expected valid access token after student sign-in"
        }
        val attemptsBefore = fetchAttemptCount(accessToken)

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).performClick()
        waitForTag(AnalysisTestTags.TAB_ANALYSIS)
        composeRule.onNodeWithTag(AnalysisTestTags.TAB_ANALYSIS).performClick()
        waitForTag(AnalysisTestTags.FOCUS_SECTION)

        val suggestionTag = AnalysisTestTags.suggestionExamButton(expectedEntitlementId)
        composeRule.onNodeWithTag(AnalysisTestTags.LIST)
            .performScrollToNode(hasTestTag(suggestionTag))
        composeRule.onNodeWithTag(suggestionTag).performClick()

        waitForTag(PrepareTestTags.START_BUTTON)
        composeRule.onNodeWithTag(PrepareTestTags.START_BUTTON).performScrollTo().performClick()

        waitForTag(PlayerTestTags.SCREEN, timeoutMillis = PLAYER_TIMEOUT_MS)
        waitForTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON, timeoutMillis = PLAYER_TIMEOUT_MS)
        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON).performClick()
        waitForTag(PlayerTestTags.SUBMIT_CONFIRM)
        composeRule.onNodeWithTag(PlayerTestTags.SUBMIT_CONFIRM).performClick()

        composeRule.waitUntil(timeoutMillis = PLAYER_TIMEOUT_MS) {
            isTagDisplayed(ResultTestTags.TOTAL_SCORE_CARD) || isTagDisplayed(PlayerTestTags.CLOSED_VIEW_RESULT)
        }
        if (isTagDisplayed(PlayerTestTags.CLOSED_VIEW_RESULT)) {
            composeRule.onNodeWithTag(PlayerTestTags.CLOSED_VIEW_RESULT).performClick()
            waitForTag(ResultTestTags.TOTAL_SCORE_CARD, timeoutMillis = PLAYER_TIMEOUT_MS)
        }
        val attemptsAfter = fetchAttemptCount(accessToken)
        assertTrue(
            "Expected practice attempt submitted from suggestion to appear in learner history ($attemptsBefore -> $attemptsAfter)",
            attemptsAfter > attemptsBefore,
        )
    }

    private fun fetchAttemptCount(accessToken: String): Int {
        val request = Request.Builder()
            .url("${apiBaseUrl.trimEnd('/')}/api/v1/me/practice-analysis")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            assertTrue("Expected 200 from practice-analysis, got ${response.code}", response.isSuccessful)
            val body = response.body.string()
            val root = json.parseToJsonElement(body).jsonObject
            return root["summary"]?.jsonObject?.get("attemptCount")?.jsonPrimitive?.intOrNull ?: 0
        }
    }

    private fun waitForTag(tag: String, timeoutMillis: Long = NETWORK_TIMEOUT_MS) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            isTagDisplayed(tag)
        }
    }

    private fun isTagDisplayed(tag: String): Boolean = runCatching {
        composeRule.onNodeWithTag(tag).assertIsDisplayed()
        true
    }.getOrDefault(false)

    companion object {
        private const val NETWORK_TIMEOUT_MS = 25_000L
        private const val PLAYER_TIMEOUT_MS = 45_000L
    }
}
