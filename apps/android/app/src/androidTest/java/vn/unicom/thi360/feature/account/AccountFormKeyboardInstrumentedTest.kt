package vn.unicom.thi360.feature.account

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.storage.TokenStore
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.core.ui.KeyboardInstrumentedTest
import vn.unicom.thi360.feature.recovery.PasswordTestTags
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.routes.InboundLinkRouter

@RunWith(Parameterized::class)
class AccountFormKeyboardInstrumentedTest(
    private val locale: AppLocale,
    private val themeMode: ThemeMode,
    private val fontScale: Float,
) : KeyboardInstrumentedTest() {
    @Test
    fun profileFullNameAndSave() = assertFormAboveKeyboard(
        open = listOf(AccountTestTags.PROFILE_ROW),
        topBarTag = ProfileTestTags.BACK_BUTTON,
        fieldTag = ProfileTestTags.FULL_NAME_FIELD,
        actionTag = ProfileTestTags.INFO_SAVE_BUTTON,
    )

    @Test
    fun profilePhoneAndSave() = assertFormAboveKeyboard(
        open = listOf(AccountTestTags.PROFILE_ROW),
        topBarTag = ProfileTestTags.BACK_BUTTON,
        fieldTag = ProfileTestTags.PHONE_FIELD,
        actionTag = ProfileTestTags.INFO_SAVE_BUTTON,
    )

    @Test
    fun changeEmailPasswordAndSend() = assertFormAboveKeyboard(
        open = listOf(AccountTestTags.PROFILE_ROW, ProfileTestTags.CHANGE_EMAIL_TOGGLE),
        topBarTag = ProfileTestTags.BACK_BUTTON,
        fieldTag = ProfileTestTags.CURRENT_PASSWORD_FIELD,
        actionTag = ProfileTestTags.CHANGE_EMAIL_SEND,
    )

    @Test
    fun verifyEmailCodeAndSubmit() = assertFormAboveKeyboard(
        open = listOf(AccountTestTags.PROFILE_ROW, ProfileTestTags.VERIFY_EMAIL_BUTTON),
        topBarTag = VerifyEmailTestTags.BACK_BUTTON,
        fieldTag = VerifyEmailTestTags.CODE_FIELD,
        actionTag = VerifyEmailTestTags.SUBMIT_BUTTON,
        emailVerified = false,
    )

    // On a 411dp screen the code field is above the keyboard even if the form does not shrink with it.
    @Test
    fun verifyEmailCodeAndSubmitOnSmallScreen() = assertFormAboveKeyboard(
        open = listOf(AccountTestTags.PROFILE_ROW, ProfileTestTags.VERIFY_EMAIL_BUTTON),
        topBarTag = VerifyEmailTestTags.BACK_BUTTON,
        fieldTag = VerifyEmailTestTags.CODE_FIELD,
        actionTag = VerifyEmailTestTags.SUBMIT_BUTTON,
        emailVerified = false,
        widthDp = 320,
    )

    @Test
    fun deleteAccountPasswordAndSubmit() = assertFormAboveKeyboard(
        open = listOf(AccountTestTags.DELETE_ACCOUNT_ROW),
        topBarTag = DeleteAccountTestTags.BACK_BUTTON,
        fieldTag = DeleteAccountTestTags.PASSWORD_FIELD,
        actionTag = DeleteAccountTestTags.SUBMIT_BUTTON,
    )

    @Test
    fun changePasswordOldAndSubmit() = assertNewPasswordAboveKeyboard(
        PasswordTestTags.OLD_PASSWORD_FIELD,
        open = listOf(AccountTestTags.CHANGE_PASSWORD_ROW),
    )

    @Test
    fun changePasswordConfirmAndSubmit() = assertNewPasswordAboveKeyboard(
        PasswordTestTags.CONFIRM_PASSWORD_FIELD,
        open = listOf(AccountTestTags.CHANGE_PASSWORD_ROW),
    )

    @Test
    fun forcedPasswordOldAndSubmit() = assertNewPasswordAboveKeyboard(
        PasswordTestTags.OLD_PASSWORD_FIELD,
        tokens = TOKENS.copy(mustChangePassword = true),
        topBarTag = null,
    )

    @Test
    fun forcedPasswordConfirmAndSubmit() = assertNewPasswordAboveKeyboard(
        PasswordTestTags.CONFIRM_PASSWORD_FIELD,
        tokens = TOKENS.copy(mustChangePassword = true),
        topBarTag = null,
    )

    @Test
    fun resetLinkNewPasswordAndSubmit() = assertNewPasswordAboveKeyboard(
        PasswordTestTags.NEW_PASSWORD_FIELD,
        tokens = null,
        intent = resetLink(),
    )

    @Test
    fun resetLinkConfirmAndSubmit() = assertNewPasswordAboveKeyboard(
        PasswordTestTags.CONFIRM_PASSWORD_FIELD,
        tokens = null,
        intent = resetLink(),
    )

    private fun assertNewPasswordAboveKeyboard(
        fieldTag: String,
        open: List<String> = emptyList(),
        tokens: Tokens? = TOKENS,
        intent: Intent? = null,
        topBarTag: String? = PasswordTestTags.CLOSE_BUTTON,
    ) = assertFormAboveKeyboard(
        open = open,
        topBarTag = topBarTag,
        fieldTag = fieldTag,
        actionTag = PasswordTestTags.SUBMIT_BUTTON,
        tokens = tokens,
        intent = intent,
    )

    private fun assertFormAboveKeyboard(
        open: List<String>,
        topBarTag: String?,
        fieldTag: String,
        actionTag: String,
        tokens: Tokens? = TOKENS,
        intent: Intent? = null,
        emailVerified: Boolean = true,
        widthDp: Int? = null,
    ) {
        mount(tokens, intent, emailVerified, widthDp)
        open.forEach { tag ->
            awaitTag(tag)
            composeRule.onNodeWithTag(tag).performScrollTo().performClick()
        }
        awaitTag(fieldTag)
        // Change password has no top bar when it is the detail pane of a wide screen.
        val topBar = topBarTag?.takeIf(::exists)?.let { composeRule.onNodeWithTag(it) }
        val field = composeRule.onNodeWithTag(fieldTag)
        focus(field)
        assertAboveKeyboard("field", field, topBar)

        val action = composeRule.onNodeWithTag(actionTag)
        action.performScrollTo()
        assertAboveKeyboard("action", action, topBar)
    }

    private fun awaitTag(tag: String) = composeRule.waitUntil(timeoutMillis = 15_000L) { exists(tag) }

    private fun mount(tokens: Tokens?, intent: Intent?, emailVerified: Boolean, widthDp: Int?) {
        val profileGateway = FixedProfileGateway(emailVerified)
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = "http://localhost/",
            environment = Environment.DEV,
            tokenStore = FixedTokenStore(tokens),
            localeProvider = { locale },
        )
        val store = AccountProfileStore(profileGateway)
        composeRule.activityRule.scenario.onActivity { activity ->
            activity.enableEdgeToEdge()
            activity.setContent {
                val density = widthDp?.let { activity.resources.displayMetrics.widthPixels.toFloat() / it }
                    ?: LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                    AppRoot(
                        preferences = AppPreferences(locale = locale, themeMode = themeMode),
                        onSelectLocale = {},
                        onSelectThemeMode = {},
                        sessionManager = stack.sessionManager,
                        validateOnLaunch = false,
                        startDestination = Destination.Account.route,
                        initialIntent = intent,
                        inboundLinkRouter = InboundLinkRouter { RESET_HOST },
                        profileGateway = profileGateway,
                        profileStore = store,
                        accountDeletionGateway = FixedDeletionGateway,
                        apiBaseUrl = "http://localhost/",
                    )
                }
            }
        }
    }

    private fun exists(tag: String) = composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private class FixedTokenStore(private val tokens: Tokens?) : TokenStore {
        override fun read(): Tokens? = tokens
        override fun write(tokens: Tokens) = Unit
        override fun clear() = Unit
    }

    private class FixedProfileGateway(emailVerified: Boolean) : ProfileGateway {
        private val profile = UserProfile(
            username = "minhanh.tran",
            fullName = "Trần Minh Anh",
            email = "minhanh@example.com",
            emailVerified = emailVerified,
            phone = "0912345678",
        )

        override suspend fun fetch(): ApiResult<UserProfile> = ApiResult.Success(profile)
        override suspend fun update(fullName: String, phone: String?) = error("unused")
        override suspend fun uploadAvatar(avatar: PreparedAvatar) = error("unused")
        override suspend fun removeAvatar() = error("unused")
        override suspend fun sendVerification() = ProfileOperationResult.Success(Unit)
        override suspend fun verify(code: String) = error("unused")
        override suspend fun requestEmailChange(newEmail: String, currentPassword: String) = error("unused")
        override suspend fun confirmEmailChange(code: String) = error("unused")
    }

    private object FixedDeletionGateway : AccountDeletionGateway {
        override suspend fun check(): ApiResult<DeletionCheck> = ApiResult.Success(
            DeletionCheck(canDelete = true, blockers = emptyList(), unusedAttempts = 0, pendingGrading = false),
        )
        override suspend fun delete(currentPassword: String): AccountDeletionOutcome = error("unused")
    }

    companion object {
        private const val RESET_HOST = "thi360.test"

        // The app marks a link intent as consumed, so every test needs its own.
        private fun resetLink() =
            Intent(Intent.ACTION_VIEW, Uri.parse("https://$RESET_HOST/reset-password?token=test-token"))

        private val TOKENS = Tokens(
            accessToken = "test-access-token",
            refreshToken = "test-refresh-token",
            accessExpiresIn = 300,
            refreshExpiresIn = 604_800,
            mustChangePassword = false,
            username = "minhanh.tran",
            accountId = "019320a0-0000-7000-8000-000000000001",
        )

        @JvmStatic
        @Parameterized.Parameters(name = "{0}-{1}-{2}")
        fun cases(): List<Array<Any>> = listOf(AppLocale.VI, AppLocale.EN).flatMap { locale ->
            listOf(ThemeMode.LIGHT, ThemeMode.DARK).flatMap { theme ->
                listOf(1.0f, 2.0f).map { scale -> arrayOf<Any>(locale, theme, scale) }
            }
        }
    }
}
