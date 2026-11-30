package vn.unicom.thi360.feature.login

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.session.SignOutReason
import vn.unicom.thi360.core.theme.Thi360Theme

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LoginHeadlineLayoutTest(
    private val screen: String,
    private val locale: AppLocale,
    private val themeMode: ThemeMode,
    private val fontScale: Float,
) {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun headlineWrapsOnlyBetweenWordsAndIsNotClipped() {
        RuntimeEnvironment.setQualifiers("+$screen-xhdpi")
        RuntimeEnvironment.setFontScale(fontScale)
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale, themeMode = themeMode)) {
                LoginScreenContent(
                    uiState = LoginUiState(),
                    signOutReason = SignOutReason.None,
                    onIdentifierChanged = {},
                    onTogglePasswordVisibility = {},
                    onSubmit = {},
                    onSelectLocale = {},
                    onForgotPasswordClick = {},
                    onRegisterClick = {},
                )
            }
        }

        val headline = HEADLINES.getValue(locale)
        val node = composeRule.onNodeWithText(headline).performScrollTo().fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        val layout = layouts.single()
        val lines = (0 until layout.lineCount).map { headline.substring(layout.getLineStart(it), layout.getLineEnd(it)) }

        assertTrue("Breaks inside a word: $lines", lines.dropLast(1).all { it.endsWith(' ') })
        assertFalse("Overflows: $lines", layout.hasVisualOverflow)
        assertEquals("Clipped: $lines", node.size.width.toFloat(), node.boundsInRoot.width, 1f)
        assertEquals("Clipped: $lines", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
    }

    companion object {
        private val HEADLINES = mapOf(
            AppLocale.VI to "Luyện thi đánh giá năng lực, tuyển sinh và tốt nghiệp THPT",
            AppLocale.EN to "Practice for aptitude, admission and high school graduation exams",
        )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-{1}-{2}-{3}")
        fun cases(): List<Array<Any>> =
            listOf("w360dp-h800dp-port", "w840dp-h720dp-land", "w1280dp-h800dp-land").flatMap { screen ->
                AppLocale.entries.flatMap { locale ->
                    listOf(ThemeMode.LIGHT, ThemeMode.DARK).flatMap { theme ->
                        listOf(1.0f, 1.3f, 2.0f).map { scale -> arrayOf<Any>(screen, locale, theme, scale) }
                    }
                }
            }
    }
}
