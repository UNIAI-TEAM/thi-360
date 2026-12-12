package vn.unicom.thi360.feature.result

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.LocalShellWidth
import vn.unicom.thi360.core.ui.ShellWidth

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResultScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val examCatalog by lazy { ResultTestFixtures.loadCatalogOptions("exam") }
    private val subjectCatalog by lazy { ResultTestFixtures.loadCatalogOptions("subject") }

    private fun capture(
        name: String,
        themeMode: ThemeMode,
        shellWidth: ShellWidth,
        uiState: ResultUiState,
        locale: AppLocale = AppLocale.VI,
    ) {
        composeRule.setContent {
            Thi360Theme(
                preferences = AppPreferences(locale = locale, themeMode = themeMode),
            ) {
                CompositionLocalProvider(LocalShellWidth provides shellWidth) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Thi360Theme.colors.bgPage),
                    ) {
                        ResultScreen(
                            uiState = uiState,
                            onBack = {},
                            onRetry = {},
                            onReloadFromTimeout = {},
                            onOpenReview = {},
                            onContinueAttempt = {},
                            onGoToMyExams = {},
                            onGoToHistory = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun loadedState(
        result: AttemptResultResponse,
        pollPhase: PollPhase = PollPhase.Idle,
    ) = ResultUiState(
        attemptId = ResultTestFixtures.ATTEMPT_UUID_1,
        loadState = LoadState.Loaded(result),
        pollPhase = pollPhase,
        examKinds = examCatalog,
        subjects = subjectCatalog,
    )

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun result_scored_360x640_light() =
        capture("result_scored_360x640_light", ThemeMode.LIGHT, ShellWidth.Narrow, loadedState(ResultTestFixtures.loadResult("scored")))

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun result_scored_360x640_dark() =
        capture("result_scored_360x640_dark", ThemeMode.DARK, ShellWidth.Narrow, loadedState(ResultTestFixtures.loadResult("scored")))

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun result_scored_412x915_light() =
        capture("result_scored_412x915_light", ThemeMode.LIGHT, ShellWidth.Narrow, loadedState(ResultTestFixtures.loadResult("scored")))

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun result_scored_412x915_dark() =
        capture("result_scored_412x915_dark", ThemeMode.DARK, ShellWidth.Narrow, loadedState(ResultTestFixtures.loadResult("scored")))

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun result_vact_412x915_light() =
        capture("result_vact_412x915_light", ThemeMode.LIGHT, ShellWidth.Narrow, loadedState(ResultTestFixtures.loadResult("vact")))

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun result_vact_412x915_dark() =
        capture("result_vact_412x915_dark", ThemeMode.DARK, ShellWidth.Narrow, loadedState(ResultTestFixtures.loadResult("vact")))

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun result_pending_review_412x915_light() =
        capture("result_pending_review_412x915_light", ThemeMode.LIGHT, ShellWidth.Narrow, loadedState(ResultTestFixtures.loadResult("pending-review")))

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun result_regrading_412x915_light() =
        capture("result_regrading_412x915_light", ThemeMode.LIGHT, ShellWidth.Narrow, loadedState(ResultTestFixtures.loadResult("regrading")))

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun result_grading_412x915_light() =
        capture("result_grading_412x915_light", ThemeMode.LIGHT, ShellWidth.Narrow, loadedState(ResultTestFixtures.loadResult("grading")))

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun result_grading_timeout_412x915_light() =
        capture(
            "result_grading_timeout_412x915_light",
            ThemeMode.LIGHT,
            ShellWidth.Narrow,
            loadedState(ResultTestFixtures.loadResult("grading"), pollPhase = PollPhase.TimedOut),
        )

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun result_grading_error_412x915_light() =
        capture("result_grading_error_412x915_light", ThemeMode.LIGHT, ShellWidth.Narrow, loadedState(ResultTestFixtures.loadResult("grading-error")))

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun result_fault_compensated_412x915_light() =
        capture("result_fault_compensated_412x915_light", ThemeMode.LIGHT, ShellWidth.Narrow, loadedState(ResultTestFixtures.loadResult("compensated")))

    @Test
    @Config(qualifiers = "w840dp-h720dp-xhdpi")
    fun result_scored_840x720_light() =
        capture("result_scored_840x720_light", ThemeMode.LIGHT, ShellWidth.TwoColumn, loadedState(ResultTestFixtures.loadResult("scored")))

    @Test
    @Config(qualifiers = "w840dp-h720dp-xhdpi")
    fun result_scored_840x720_dark() =
        capture("result_scored_840x720_dark", ThemeMode.DARK, ShellWidth.TwoColumn, loadedState(ResultTestFixtures.loadResult("scored")))

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun result_vact_1280x800_light() =
        capture("result_vact_1280x800_light", ThemeMode.LIGHT, ShellWidth.TwoColumn, loadedState(ResultTestFixtures.loadResult("vact")))

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun result_vact_1280x800_dark() =
        capture("result_vact_1280x800_dark", ThemeMode.DARK, ShellWidth.TwoColumn, loadedState(ResultTestFixtures.loadResult("vact")))

    private fun loadCr1Result(name: String): AttemptResultResponse {
        val contractsDir = checkNotNull(ContractFixtureLoader.openApiSpecFile().parentFile?.parentFile)
        val raw = File(contractsDir, "fixtures/cr1/$name").readText(Charsets.UTF_8)
        return ResultTestFixtures.json.decodeFromString(AttemptResultResponse.serializer(), raw)
    }

    @Test
    @Config(qualifiers = "w412dp-h1600dp-xhdpi")
    fun result_cr1_evaluation_full_vi_light() {
        capture(
            name = "result_cr1_evaluation_full_vi_light",
            themeMode = ThemeMode.LIGHT,
            shellWidth = ShellWidth.Narrow,
            uiState = loadedState(loadCr1Result("result-evaluation-full.json")),
            locale = AppLocale.VI,
        )
        composeRule.onNodeWithTag(ResultTestTags.EVALUATION_LEVEL_CHIP).assertTextContains("Rất yếu · 6%")
    }

    @Test
    @Config(qualifiers = "w412dp-h1600dp-xhdpi")
    fun result_cr1_evaluation_full_en_dark() {
        capture(
            name = "result_cr1_evaluation_full_en_dark",
            themeMode = ThemeMode.DARK,
            shellWidth = ShellWidth.Narrow,
            uiState = loadedState(loadCr1Result("result-evaluation-full.json")),
            locale = AppLocale.EN,
        )
        composeRule.onNodeWithTag(ResultTestTags.EVALUATION_LEVEL_CHIP).assertTextContains("Very weak · 6%")
    }

    @Test
    @Config(qualifiers = "w412dp-h1600dp-xhdpi")
    fun result_cr1_evaluation_pending_vi_light() {
        capture(
            name = "result_cr1_evaluation_pending_vi_light",
            themeMode = ThemeMode.LIGHT,
            shellWidth = ShellWidth.Narrow,
            uiState = loadedState(loadCr1Result("result-evaluation-pending.json")),
            locale = AppLocale.VI,
        )
        composeRule.onNodeWithTag(ResultTestTags.EVALUATION_LEVEL_CHIP).assertTextContains("Khá · 67%")
        composeRule.onNodeWithTag(ResultTestTags.EVALUATION_PROVISIONAL_NOTE)
            .assertTextContains("Tạm tính, còn 2 câu chờ chấm")
    }

    @Test
    @Config(qualifiers = "w412dp-h1600dp-xhdpi")
    fun result_cr1_evaluation_pending_en_dark() {
        capture(
            name = "result_cr1_evaluation_pending_en_dark",
            themeMode = ThemeMode.DARK,
            shellWidth = ShellWidth.Narrow,
            uiState = loadedState(loadCr1Result("result-evaluation-pending.json")),
            locale = AppLocale.EN,
        )
        composeRule.onNodeWithTag(ResultTestTags.EVALUATION_LEVEL_CHIP).assertTextContains("Fair · 67%")
        composeRule.onNodeWithTag(ResultTestTags.EVALUATION_PROVISIONAL_NOTE)
            .assertTextContains("Provisional, 2 questions pending review")
    }

    @Test
    @Config(qualifiers = "w412dp-h1200dp-xhdpi")
    fun result_preliminary_412x1200_light() =
        capture(
            "result_preliminary_412x1200_light",
            ThemeMode.LIGHT,
            ShellWidth.Narrow,
            loadedState(ResultTestFixtures.loadResult("preliminary")),
        )

    @Test
    @Config(qualifiers = "w412dp-h1200dp-xhdpi")
    fun result_preliminary_412x1200_dark() =
        capture(
            "result_preliminary_412x1200_dark",
            ThemeMode.DARK,
            ShellWidth.Narrow,
            loadedState(ResultTestFixtures.loadResult("preliminary")),
        )

    @Test
    @Config(qualifiers = "w412dp-h1200dp-xhdpi")
    fun result_appeal_412x1200_light() {
        composeRule.setContent {
            Thi360Theme(
                preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT),
            ) {
                CompositionLocalProvider(LocalShellWidth provides ShellWidth.Narrow) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Thi360Theme.colors.bgPage),
                    ) {
                        ResultScreen(
                            uiState = loadedState(ResultTestFixtures.loadResult("appeal")),
                            onBack = {},
                            onRetry = {},
                            onReloadFromTimeout = {},
                            onOpenReview = {},
                            onContinueAttempt = {},
                            onGoToMyExams = {},
                            onGoToHistory = {},
                            onOpenAppeal = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(ResultTestTags.APPEAL_CARD))
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/result_appeal_412x1200_light.png")
    }

    @Test
    @Config(qualifiers = "w412dp-h1200dp-xhdpi")
    fun result_appeal_412x1200_dark() {
        composeRule.setContent {
            Thi360Theme(
                preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.DARK),
            ) {
                CompositionLocalProvider(LocalShellWidth provides ShellWidth.Narrow) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Thi360Theme.colors.bgPage),
                    ) {
                        ResultScreen(
                            uiState = loadedState(ResultTestFixtures.loadResult("appeal")),
                            onBack = {},
                            onRetry = {},
                            onReloadFromTimeout = {},
                            onOpenReview = {},
                            onContinueAttempt = {},
                            onGoToMyExams = {},
                            onGoToHistory = {},
                            onOpenAppeal = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(ResultTestTags.APPEAL_CARD))
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/result_appeal_412x1200_dark.png")
    }

    private fun captureBellAndNotifications(name: String, themeMode: ThemeMode) {
        val rawPage = ResultTestFixtures.readIndexedRaw("listMyNotifications", 200, "")
        val page = ResultTestFixtures.json.decodeFromString(
            vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView.serializer(),
            rawPage,
        )
        composeRule.setContent {
            Thi360Theme(
                preferences = AppPreferences(locale = AppLocale.VI, themeMode = themeMode),
            ) {
                CompositionLocalProvider(LocalShellWidth provides ShellWidth.Narrow) {
                    androidx.compose.foundation.layout.Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Thi360Theme.colors.bgPage),
                    ) {
                        vn.unicom.thi360.feature.notifications.NotificationBell(
                            unreadCount = 3L,
                            onClick = {},
                        )
                        vn.unicom.thi360.feature.notifications.NotificationsScreen(
                            uiState = vn.unicom.thi360.feature.notifications.NotificationBellState(
                                unreadCount = 4L,
                                listState = LoadState.Loaded(
                                    vn.unicom.thi360.feature.notifications.NotificationListData(
                                        items = page.items,
                                        page = page.page,
                                        totalPages = page.totalPages,
                                        totalItems = page.totalItems,
                                    ),
                                ),
                            ),
                            onBack = {},
                            onRetry = {},
                            onLoadMore = {},
                            onMarkAllRead = {},
                            onNotificationClick = {},
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun notifications_bell_412x915_light() =
        captureBellAndNotifications("notifications_bell_412x915_light", ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun notifications_bell_412x915_dark() =
        captureBellAndNotifications("notifications_bell_412x915_dark", ThemeMode.DARK)
}
