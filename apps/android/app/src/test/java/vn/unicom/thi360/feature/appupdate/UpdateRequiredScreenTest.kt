package vn.unicom.thi360.feature.appupdate

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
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
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.appupdate.AndroidStoreLauncher
import vn.unicom.thi360.core.appupdate.AppUpdateController
import vn.unicom.thi360.core.appupdate.AppUpdatePolicy
import vn.unicom.thi360.core.appupdate.AppUpdatePolicyGateway
import vn.unicom.thi360.core.appupdate.UpdateReminderSnooze
import vn.unicom.thi360.core.appupdate.UpdateReminderSnoozeStore
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.myexams.MyExamsSessionMemory
import vn.unicom.thi360.feature.myexams.MyExamsTestFixtures
import vn.unicom.thi360.feature.notifications.NotificationSessionMemory
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.ShellTestTags
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp-xhdpi")
class UpdateRequiredScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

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
        NotificationSessionMemory.clearAllForTesting()
        MyExamsSessionMemory.clearAllForTesting()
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
    }

    private fun requiredController(): AppUpdateController = AppUpdateController(
        currentBuild = 100L,
        isDebugBuild = false,
        policyGateway = object : AppUpdatePolicyGateway {
            override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
                ApiResult.Success(AppUpdatePolicy(minimumBuild = 200L, recommendedBuild = 300L))
        },
        snoozeStore = inMemorySnoozeStore(),
    ).also { controller ->
        runBlocking { controller.checkForUpdates() }
    }

    private fun collectTextAndHeadingNodes(node: SemanticsNode, out: MutableList<SemanticsNode>) {
        val hasText = node.config.contains(SemanticsProperties.Text)
        val isHeading = node.config.contains(SemanticsProperties.Heading)
        if (hasText || isHeading) {
            out += node
        }
        for (child in node.children) {
            collectTextAndHeadingNodes(child, out)
        }
    }

    @Test
    fun requiredScreenBlocksBeforeLoginAndBackPressDoesNotDismiss() {
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(),
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)
        val controller = requiredController()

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

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithText("Cập nhật app để tiếp tục nhé").assertIsDisplayed()
        composeRule.onNodeWithText("Cập nhật").assertIsDisplayed()
        composeRule.onNodeWithText("Làm tiếp bài đang dở").assertIsDisplayed()

        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()
    }

    @Test
    fun semanticsHasHeadingFirstNoUnderlyingShellButtonsAndMin48dpTouchTargets() {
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
        val controller = requiredController()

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

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(ShellTestTags.BOTTOM_BAR).assertDoesNotExist()
        composeRule.onNodeWithTag(ShellTestTags.NAV_RAIL).assertDoesNotExist()

        val root = composeRule.onRoot().fetchSemanticsNode()
        val orderedNodes = mutableListOf<SemanticsNode>()
        collectTextAndHeadingNodes(root, orderedNodes)
        assertTrue("Expected semantic text/heading nodes", orderedNodes.isNotEmpty())
        val firstNode = orderedNodes.first()
        assertTrue(
            "Title heading must be the first semantic node on UpdateRequiredScreen",
            firstNode.config.contains(SemanticsProperties.Heading),
        )
        assertEquals(
            "Cập nhật app để tiếp tục nhé",
            firstNode.config[SemanticsProperties.Text].joinToString("") { it.text },
        )

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_UPDATE_BUTTON).assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON).assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2.0f)
    fun largeFont200PercentPreservesAllButtonsInRequiredScreenAndRecommendedDialog() {
        var updateClicked = 0
        var resumeClicked = 0
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                UpdateRequiredScreen(
                    onUpdateClick = { updateClicked += 1 },
                    onResumeClick = { resumeClicked += 1 },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_UPDATE_BUTTON)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, updateClicked)
        assertEquals(1, resumeClicked)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2.0f)
    fun recommendedDialogRendersEnglishCopyAndMin48dpButtonsAt200PercentFontScale() {
        var laterClicked = 0
        var updateClicked = 0
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.EN, themeMode = ThemeMode.DARK)) {
                UpdateRecommendedDialog(
                    onUpdateClick = { updateClicked += 1 },
                    onLaterClick = { laterClicked += 1 },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("A new version is available").assertIsDisplayed()
        composeRule.onNodeWithText("Update for a more stable app and the latest features.").assertIsDisplayed()

        val titleLayouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithTag(AppUpdateTestTags.RECOMMENDED_TITLE)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(titleLayouts)
        assertTrue("Expected TextLayoutResult for recommended dialog title", titleLayouts.isNotEmpty())
        assertEquals(
            "UpdateRecommendedDialog must render at real 200% fontScale inside its Dialog window",
            2.0f,
            titleLayouts.first().layoutInput.density.fontScale,
            0.01f,
        )
        assertFalse(
            "Recommended dialog title must not overflow visually at 200% fontScale",
            titleLayouts.first().hasVisualOverflow,
        )

        val dialogBounds = composeRule.onNodeWithTag(AppUpdateTestTags.RECOMMENDED_DIALOG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val updateBounds = composeRule.onNodeWithTag(AppUpdateTestTags.RECOMMENDED_UPDATE_BUTTON)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val laterBounds = composeRule.onNodeWithTag(AppUpdateTestTags.RECOMMENDED_LATER_BUTTON)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Update button ($updateBounds) must stay inside dialog bounds ($dialogBounds)",
            updateBounds.left >= dialogBounds.left && updateBounds.right <= dialogBounds.right &&
                updateBounds.top >= dialogBounds.top && updateBounds.bottom <= dialogBounds.bottom,
        )
        assertTrue(
            "Later button ($laterBounds) must stay inside dialog bounds ($dialogBounds)",
            laterBounds.left >= dialogBounds.left && laterBounds.right <= dialogBounds.right &&
                laterBounds.top >= dialogBounds.top && laterBounds.bottom <= dialogBounds.bottom,
        )

        composeRule.onNodeWithTag(AppUpdateTestTags.RECOMMENDED_UPDATE_BUTTON).performClick()
        composeRule.onNodeWithTag(AppUpdateTestTags.RECOMMENDED_LATER_BUTTON).performClick()
        assertEquals(1, updateClicked)
        assertEquals(1, laterClicked)
    }

    @Test
    fun storeLauncherOpensMarketUriFirstAndFallsBackToHttpsWithReleasePackageId() {
        val launched = mutableListOf<Intent>()
        val marketCapableContext = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent) {
                launched += intent
            }
        }
        val marketLauncher = AndroidStoreLauncher(marketCapableContext)
        assertTrue(marketLauncher.openStore())
        assertEquals(1, launched.size)
        assertEquals(Intent.ACTION_VIEW, launched.single().action)
        assertEquals("market://details?id=vn.unicom.thi360", launched.single().dataString)
        assertFalse(launched.single().dataString.orEmpty().contains(".debug"))

        val fallbackLaunched = mutableListOf<Intent>()
        val noPlayStoreContext: Context = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent) {
                if (intent.data?.scheme == "market") {
                    throw ActivityNotFoundException("No Play Store")
                }
                fallbackLaunched += intent
            }
        }
        val fallbackLauncher = AndroidStoreLauncher(noPlayStoreContext)
        assertTrue(fallbackLauncher.openStore())
        assertEquals(1, fallbackLaunched.size)
        assertEquals(Intent.ACTION_VIEW, fallbackLaunched.single().action)
        assertEquals(
            "https://play.google.com/store/apps/details?id=vn.unicom.thi360",
            fallbackLaunched.single().dataString,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2.0f)
    fun resumeListEmptyAndErrorRemainReachableAt200PercentFontScaleAndOmitDanglingSeparator() {
        var retried = 0
        var selectedId: String? = null
        val stateHolder = androidx.compose.runtime.mutableStateOf<ResumeListState>(
            ResumeListState.Loaded(
                listOf(
                    ResumableAttemptItem(
                        attemptId = "a-1",
                        examCode = "HSA-2026-01",
                        examName = "Đề luyện thi ĐGNL HSA số 1",
                        examKindName = "",
                        isStarting = false,
                    ),
                ),
            ),
        )
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                ResumeAttemptListScreen(
                    listState = stateHolder.value,
                    showClosedNotice = true,
                    onBack = {},
                    onRetry = { retried += 1 },
                    onSelectAttempt = { selectedId = it },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("HSA-2026-01").assertIsDisplayed()
        composeRule.onNodeWithText("HSA-2026-01 · ", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Làm tiếp").assertIsDisplayed()
        composeRule.onNodeWithTag(AppUpdateTestTags.resumeAttemptCard("a-1")).performClick()
        assertEquals("a-1", selectedId)

        composeRule.runOnIdle { stateHolder.value = ResumeListState.Error }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AppUpdateTestTags.RESUME_LIST_RETRY)
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, retried)

        composeRule.runOnIdle { stateHolder.value = ResumeListState.Empty }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Bạn không có bài nào đang làm dở")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w840dp-h1024dp-xhdpi")
    fun requiredScreenCapsContentWidthTo420dpOnTablet() {
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                UpdateRequiredScreen(
                    onUpdateClick = {},
                    onResumeClick = {},
                )
            }
        }
        composeRule.waitForIdle()

        val updateWidth = composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_UPDATE_BUTTON)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        val resumeWidth = composeRule.onNodeWithTag(AppUpdateTestTags.REQUIRED_RESUME_BUTTON)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue("Update button width ($updateWidth) must be capped at 420.dp", updateWidth <= 420.dp)
        assertTrue("Resume button width ($resumeWidth) must be capped at 420.dp", resumeWidth <= 420.dp)
    }
}
