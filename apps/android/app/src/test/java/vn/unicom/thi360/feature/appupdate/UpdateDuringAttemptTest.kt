package vn.unicom.thi360.feature.appupdate

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.appupdate.AppUpdateController
import vn.unicom.thi360.core.appupdate.AppUpdatePolicy
import vn.unicom.thi360.core.appupdate.AppUpdatePolicyGateway
import vn.unicom.thi360.core.appupdate.UpdateReminderSnooze
import vn.unicom.thi360.core.appupdate.UpdateReminderSnoozeStore
import vn.unicom.thi360.core.appupdate.UpdateState
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.myexams.MyExamsTestFixtures
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h844dp")
class UpdateDuringAttemptTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Thi360Application
    private lateinit var server: ContractFakeServer

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = ContractFakeServer().start()
        server.respondJson("GET", "/api/v1/me/exams", 200, MyExamsTestFixtures.encodeResponse(emptyList()))
        server.respondAuthFixture("POST", "/api/v1/auth/mobile/refresh", 200, "refresh-200.json")
    }

    @After
    fun tearDown() {
        AppSessionContainer.setTestStack(app, null)
        app.setTestOverrides()
        server.shutdown()
    }

    private fun inMemorySnoozeStore(): UpdateReminderSnoozeStore = object : UpdateReminderSnoozeStore {
        private var stored: UpdateReminderSnooze? = null
        override suspend fun read(): UpdateReminderSnooze? = stored
        override suspend fun save(snooze: UpdateReminderSnooze) {
            stored = snooze
        }
        override suspend fun clear() {
            stored = null
        }
    }

    @Test
    fun requiredUpdateDoesNotInterruptActiveAttempt() {
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-1", "refresh-1", 300, 604800, false, "student.active"),
            ),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)

        val controller = AppUpdateController(
            currentBuild = 100L,
            isDebugBuild = false,
            policyGateway = object : AppUpdatePolicyGateway {
                override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                    ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L))
            },
            snoozeStore = inMemorySnoozeStore(),
        )
        controller.setInAttemptScreen(true)

        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                appUpdateController = controller,
            )
        }
        composeRule.waitForIdle()

        runBlocking {
            controller.checkForUpdates()
        }
        composeRule.waitForIdle()

        assertEquals(
            "Required update must stay hidden while learner is on attempt screen",
            UpdateState.None,
            controller.visibleState.value,
        )
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertDoesNotExist()
    }
}
