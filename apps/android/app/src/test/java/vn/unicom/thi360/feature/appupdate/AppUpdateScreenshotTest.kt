package vn.unicom.thi360.feature.appupdate

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppUpdateScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleItems = listOf(
        ResumableAttemptItem(
            attemptId = "00000000-0000-4000-8000-000000000101",
            examCode = "HSA-2026-01",
            examName = "Đề luyện thi ĐGNL HSA số 1",
            examKindName = "ĐGNL HSA",
            isStarting = false,
        ),
        ResumableAttemptItem(
            attemptId = "00000000-0000-4000-8000-000000000102",
            examCode = "TSA-2026-02",
            examName = "Đề luyện thi ĐGTD TSA số 2",
            examKindName = "ĐGTD TSA",
            isStarting = true,
        ),
    )

    private fun captureRequired(
        name: String,
        locale: AppLocale,
        themeMode: ThemeMode,
        fontScale: Float = 1.0f,
    ) {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                Thi360Theme(preferences = AppPreferences(locale = locale, themeMode = themeMode)) {
                    UpdateRequiredScreen(
                        onUpdateClick = {},
                        onResumeClick = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun captureRecommended(
        name: String,
        locale: AppLocale,
        themeMode: ThemeMode,
        fontScale: Float = 1.0f,
    ) {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                Thi360Theme(preferences = AppPreferences(locale = locale, themeMode = themeMode)) {
                    UpdateRecommendedDialog(
                        onUpdateClick = {},
                        onLaterClick = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun captureResumeList(
        name: String,
        locale: AppLocale,
        themeMode: ThemeMode,
        fontScale: Float = 1.0f,
        listState: ResumeListState = ResumeListState.Loaded(sampleItems),
        showClosedNotice: Boolean = false,
    ) {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                Thi360Theme(preferences = AppPreferences(locale = locale, themeMode = themeMode)) {
                    ResumeAttemptListScreen(
                        listState = listState,
                        showClosedNotice = showClosedNotice,
                        onBack = {},
                        onRetry = {},
                        onSelectAttempt = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun app_update_required_390x844_light_vi() =
        captureRequired("app_update_required_390x844_light_vi", AppLocale.VI, ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun app_update_required_390x844_dark_en() =
        captureRequired("app_update_required_390x844_dark_en", AppLocale.EN, ThemeMode.DARK)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun app_update_required_360x640_fs200_light_vi() =
        captureRequired("app_update_required_360x640_fs200_light_vi", AppLocale.VI, ThemeMode.LIGHT, fontScale = 2.0f)

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun app_update_recommended_390x844_light_vi() =
        captureRecommended("app_update_recommended_390x844_light_vi", AppLocale.VI, ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun app_update_recommended_390x844_dark_en() =
        captureRecommended("app_update_recommended_390x844_dark_en", AppLocale.EN, ThemeMode.DARK)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun app_update_recommended_360x640_fs200_light_vi() =
        captureRecommended("app_update_recommended_360x640_fs200_light_vi", AppLocale.VI, ThemeMode.LIGHT, fontScale = 2.0f)

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun app_update_resume_list_390x844_light_vi() =
        captureResumeList("app_update_resume_list_390x844_light_vi", AppLocale.VI, ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun app_update_resume_list_390x844_dark_en() =
        captureResumeList("app_update_resume_list_390x844_dark_en", AppLocale.EN, ThemeMode.DARK)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun app_update_resume_list_360x640_fs200_light_vi() =
        captureResumeList("app_update_resume_list_360x640_fs200_light_vi", AppLocale.VI, ThemeMode.LIGHT, fontScale = 2.0f)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun app_update_resume_empty_closed_360x640_fs200_light_vi() =
        captureResumeList(
            name = "app_update_resume_empty_closed_360x640_fs200_light_vi",
            locale = AppLocale.VI,
            themeMode = ThemeMode.LIGHT,
            fontScale = 2.0f,
            listState = ResumeListState.Empty,
            showClosedNotice = true,
        )
}
