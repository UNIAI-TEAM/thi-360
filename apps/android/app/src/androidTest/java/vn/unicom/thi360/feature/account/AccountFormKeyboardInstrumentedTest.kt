package vn.unicom.thi360.feature.account

import android.content.ComponentName
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import vn.unicom.thi360.MainActivity
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.storage.TokenStore
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.recovery.PasswordTestTags
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.Destination

@RunWith(Parameterized::class)
class AccountFormKeyboardInstrumentedTest(
    private val locale: AppLocale,
    private val themeMode: ThemeMode,
    private val fontScale: Float,
) {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var previousShowImeWithHardKeyboard = ""

    @Before
    fun enableSoftImeWithHardKeyboard() {
        previousShowImeWithHardKeyboard = shell("settings get secure show_ime_with_hard_keyboard").trim()
        shell("settings put secure show_ime_with_hard_keyboard 1")
    }

    @After
    fun restoreSoftImeWithHardKeyboard() {
        if (previousShowImeWithHardKeyboard.isEmpty() || previousShowImeWithHardKeyboard == "null") {
            shell("settings delete secure show_ime_with_hard_keyboard")
        } else {
            shell("settings put secure show_ime_with_hard_keyboard $previousShowImeWithHardKeyboard")
        }
    }

    @Test
    fun profileFullNameKeepsTopBarAndFieldVisible() = assertVisibleAboveKeyboard(
        rowTag = AccountTestTags.PROFILE_ROW,
        topBarTag = ProfileTestTags.BACK_BUTTON,
        fieldTag = ProfileTestTags.FULL_NAME_FIELD,
    )

    @Test
    fun profilePhoneKeepsTopBarAndFieldVisible() = assertVisibleAboveKeyboard(
        rowTag = AccountTestTags.PROFILE_ROW,
        topBarTag = ProfileTestTags.BACK_BUTTON,
        fieldTag = ProfileTestTags.PHONE_FIELD,
    )

    @Test
    fun changePasswordOldKeepsTopBarAndFieldVisible() = assertVisibleAboveKeyboard(
        rowTag = AccountTestTags.CHANGE_PASSWORD_ROW,
        topBarTag = PasswordTestTags.CLOSE_BUTTON,
        fieldTag = PasswordTestTags.OLD_PASSWORD_FIELD,
    )

    @Test
    fun changePasswordConfirmKeepsTopBarAndFieldVisible() = assertVisibleAboveKeyboard(
        rowTag = AccountTestTags.CHANGE_PASSWORD_ROW,
        topBarTag = PasswordTestTags.CLOSE_BUTTON,
        fieldTag = PasswordTestTags.CONFIRM_PASSWORD_FIELD,
    )

    @Test
    fun changeEmailPasswordKeepsTopBarAndFieldVisible() = assertVisibleAboveKeyboard(
        rowTag = AccountTestTags.PROFILE_ROW,
        topBarTag = ProfileTestTags.BACK_BUTTON,
        fieldTag = ProfileTestTags.CURRENT_PASSWORD_FIELD,
        openTag = ProfileTestTags.CHANGE_EMAIL_TOGGLE,
    )

    @Test
    fun deleteAccountPasswordKeepsTopBarAndFieldVisible() = assertVisibleAboveKeyboard(
        rowTag = AccountTestTags.DELETE_ACCOUNT_ROW,
        topBarTag = DeleteAccountTestTags.BACK_BUTTON,
        fieldTag = DeleteAccountTestTags.PASSWORD_FIELD,
    )

    private fun assertVisibleAboveKeyboard(
        rowTag: String,
        topBarTag: String,
        fieldTag: String,
        openTag: String? = null,
    ) {
        mountAccount()
        (listOf(rowTag) + listOfNotNull(openTag)).forEach { tag ->
            composeRule.waitUntil(timeoutMillis = 15_000L) { exists(tag) }
            composeRule.onNodeWithTag(tag).performScrollTo().performClick()
        }
        composeRule.waitUntil(timeoutMillis = 15_000L) { exists(fieldTag) }
        val field = composeRule.onNodeWithTag(fieldTag)
        field.performScrollTo()
        composeRule.waitUntil(timeoutMillis = 15_000L) { composeRule.activity.hasWindowFocus() }
        field.performClick()
        composeRule.waitUntil(timeoutMillis = 15_000L) { imeBottom() > 0 }
        awaitStable { listOf(imeBottom(), field.boundsInWindow()) }

        val pan = composeRoot().locationInWindowY()
        val statusBarBottom = insets(WindowInsetsCompat.Type.statusBars()).top
        val keyboardTop = composeRule.activity.window.decorView.height - imeBottom()
        val fieldBounds = field.boundsInWindow()
        val topBarBounds = if (exists(topBarTag)) composeRule.onNodeWithTag(topBarTag).boundsInWindow() else null
        val state = "field=$fieldBounds topBar=$topBarBounds statusBarBottom=$statusBarBottom " +
            "keyboardTop=$keyboardTop pan=$pan"
        assertTrue("Window panned: $state", pan == 0)
        assertTrue("Top bar under status bar: $state", topBarBounds == null || topBarBounds.top >= statusBarBottom)
        assertTrue(
            "Field covered: $state",
            fieldBounds.bottom <= keyboardTop && fieldBounds.top >= (topBarBounds?.bottom ?: statusBarBottom),
        )
    }

    private fun awaitStable(read: () -> Any) {
        var last: Any? = null
        var changedAt = SystemClock.uptimeMillis()
        composeRule.waitUntil(timeoutMillis = 20_000L) {
            val current = read()
            if (current != last) {
                last = current
                changedAt = SystemClock.uptimeMillis()
            }
            SystemClock.uptimeMillis() - changedAt >= 1_000L
        }
    }

    private fun mountAccount() {
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = "http://localhost/",
            environment = Environment.DEV,
            tokenStore = SignedInTokenStore,
            localeProvider = { locale },
        )
        val store = AccountProfileStore(FixedProfileGateway)
        composeRule.activityRule.scenario.onActivity { activity ->
            activity.enableEdgeToEdge()
            activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    AppRoot(
                        preferences = AppPreferences(locale = locale, themeMode = themeMode),
                        onSelectLocale = {},
                        onSelectThemeMode = {},
                        sessionManager = stack.sessionManager,
                        validateOnLaunch = false,
                        startDestination = Destination.Account.route,
                        profileGateway = FixedProfileGateway,
                        profileStore = store,
                        accountDeletionGateway = FixedDeletionGateway,
                        apiBaseUrl = "http://localhost/",
                    )
                }
            }
        }
    }

    private fun exists(tag: String) = composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun SemanticsNodeInteraction.boundsInWindow(): Rect {
        val node = fetchSemanticsNode()
        val left = node.positionInRoot.x.toInt()
        val top = node.positionInRoot.y.toInt() + composeRoot().locationInWindowY()
        return Rect(left, top, left + node.size.width, top + node.size.height)
    }

    private fun composeRoot(): View = findComposeRoot(composeRule.activity.window.decorView)!!

    private fun findComposeRoot(view: View): View? = when (view) {
        is ViewRootForTest -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findComposeRoot(view.getChildAt(it)) }
        else -> null
    }

    // getLocationInWindow() includes the pan the window manager applies when it scrolls the whole window.
    private fun View.locationInWindowY(): Int = IntArray(2).also(::getLocationInWindow)[1]

    private fun insets(type: Int) =
        ViewCompat.getRootWindowInsets(composeRule.activity.window.decorView)!!.getInsets(type)

    private fun imeBottom(): Int = insets(WindowInsetsCompat.Type.ime()).bottom

    private fun shell(command: String): String =
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).use { pfd ->
            ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
        }

    private object SignedInTokenStore : TokenStore {
        private val tokens = Tokens(
            accessToken = "test-access-token",
            refreshToken = "test-refresh-token",
            accessExpiresIn = 300,
            refreshExpiresIn = 604_800,
            mustChangePassword = false,
            username = "minhanh.tran",
            accountId = "019320a0-0000-7000-8000-000000000001",
        )

        override fun read(): Tokens = tokens
        override fun write(tokens: Tokens) = Unit
        override fun clear() = Unit
    }

    private object FixedProfileGateway : ProfileGateway {
        private val profile = UserProfile(
            username = "minhanh.tran",
            fullName = "Trần Minh Anh",
            email = "minhanh@example.com",
            emailVerified = true,
            phone = "0912345678",
        )

        override suspend fun fetch(): ApiResult<UserProfile> = ApiResult.Success(profile)
        override suspend fun update(fullName: String, phone: String?) = error("unused")
        override suspend fun uploadAvatar(avatar: PreparedAvatar) = error("unused")
        override suspend fun removeAvatar() = error("unused")
        override suspend fun sendVerification() = error("unused")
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
        // ViewRootImpl fixes the soft input mode when the window is attached, so the mode the app declares for
        // MainActivity has to reach the host activity before that.
        private val applyMainActivitySoftInputMode = ActivityLifecycleCallback { activity, stage ->
            if (stage == Stage.PRE_ON_CREATE) {
                val main = ComponentName(activity, MainActivity::class.java)
                activity.window.setSoftInputMode(activity.packageManager.getActivityInfo(main, 0).softInputMode)
            }
        }

        @JvmStatic
        @BeforeClass
        fun hostLikeMainActivity() {
            ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(applyMainActivitySoftInputMode)
        }

        @JvmStatic
        @AfterClass
        fun stopHostingLikeMainActivity() {
            ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(applyMainActivitySoftInputMode)
        }

        @JvmStatic
        @Parameterized.Parameters(name = "{0}-{1}-{2}")
        fun cases(): List<Array<Any>> = listOf(AppLocale.VI, AppLocale.EN).flatMap { locale ->
            listOf(ThemeMode.LIGHT, ThemeMode.DARK).flatMap { theme ->
                listOf(1.0f, 2.0f).map { scale -> arrayOf<Any>(locale, theme, scale) }
            }
        }
    }
}
