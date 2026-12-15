package vn.unicom.thi360.feature.account

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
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
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.LoadStateTestTags
import vn.unicom.thi360.feature.account.avatar.AvatarEditorHostViewModel
import vn.unicom.thi360.feature.account.avatar.AvatarEditorSnackbarKind
import vn.unicom.thi360.feature.account.avatar.AvatarEditorTestTags
import vn.unicom.thi360.feature.account.avatar.rememberAvatarEditorHostViewModel
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
class ProfileScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var server: ContractFakeServer

    @Before
    fun setUp() {
        server = ContractFakeServer().start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun inFlightRefreshIsDiscardedWhenReplaceFinishesFirst() = runTest {
        val gate = CompletableDeferred<ApiResult<UserProfile>>()
        val staleProfile = UserProfile("student.demo", "Stale Name", "stale@thi360.vn", false)
        val freshProfile = UserProfile("student.demo", "Fresh Name", "fresh@thi360.vn", true)
        val gateway = object : ProfileGateway {
            override suspend fun fetch(): ApiResult<UserProfile> = gate.await()
            override suspend fun update(fullName: String, phone: String?) = error("unused")
            override suspend fun uploadAvatar(avatar: PreparedAvatar) = error("unused")
            override suspend fun removeAvatar() = error("unused")
            override suspend fun sendVerification() = error("unused")
            override suspend fun verify(code: String) = error("unused")
            override suspend fun requestEmailChange(newEmail: String, currentPassword: String) = error("unused")
            override suspend fun confirmEmailChange(code: String) = error("unused")
        }
        val store = AccountProfileStore(gateway)

        val refreshJob = async { store.refresh() }
        testScheduler.advanceUntilIdle()
        store.replace(freshProfile)
        gate.complete(ApiResult.Success(staleProfile))
        refreshJob.await()

        assertEquals(LoadState.Loaded(freshProfile, stale = false), store.state.value)
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp")
    fun cachedReopenRefreshesInBackgroundKeepsDataOnErrorAndSupportsFirstOpenFailures() {
        server.respondSequence(
            "GET",
            "/api/v1/me/profile",
            { ContractFakeServer.apiFixtureResponse(200, "me-profile-200.json") },
            { MockResponse().setResponseCode(500) },
            { ContractFakeServer.apiFixtureResponse(200, "me-profile-update-200.json") },
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )

        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                startDestination = Destination.Account.route,
                profileGateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/")),
                apiBaseUrl = server.url("/"),
            )
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AccountTestTags.PROFILE_CARD).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(AccountTestTags.PROFILE_ROW).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.REFRESH_ERROR_BANNER).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).performScrollTo().assertTextContains("Nguyễn Văn An")

        composeRule.onNodeWithTag(ProfileTestTags.REFRESH_RETRY_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).performScrollTo().assertTextContains("Nguyễn Minh Anh")
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(ProfileTestTags.REFRESH_ERROR_BANNER).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp")
    fun firstOpenHttpErrorAndOfflineRenderLoadStateViewWithRetry() {
        server.respond("GET", "/api/v1/me/profile") { MockResponse().setResponseCode(500) }
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
        val store = AccountProfileStore(gateway)

        composeRule.setContent {
            vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ProfileScreen(
                    dependencies = ProfileDependencies(
                        profileStore = store,
                        profileGateway = gateway,
                        accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                        sessionManager = stack.sessionManager,
                        imageLoader = coil3.SingletonImageLoader.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()),
                        apiBaseUrl = server.url("/"),
                    ),
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(LoadStateTestTags.ERROR_CONTAINER).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithText("Không tải được hồ sơ").assertIsDisplayed()

        server.respond("GET", "/api/v1/me/profile") { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        composeRule.onNodeWithTag(LoadStateTestTags.RETRY_BUTTON).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(LoadStateTestTags.ERROR_TITLE)
                    .assertTextContains("Không có kết nối", substring = true)
                true
            }.getOrDefault(false)
        }

        server.respondApiFixture("GET", "/api/v1/me/profile", 200, "me-profile-200.json")
        composeRule.onNodeWithTag(LoadStateTestTags.RETRY_BUTTON).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.INFO_SECTION).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp")
    fun contentBlocks() {
        server.respondApiFixture("GET", "/api/v1/me/profile", 200, "me-profile-200.json")
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
        val store = AccountProfileStore(gateway)

        composeRule.setContent {
            vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ProfileScreen(
                    dependencies = ProfileDependencies(
                        profileStore = store,
                        profileGateway = gateway,
                        accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                        sessionManager = stack.sessionManager,
                        imageLoader = coil3.SingletonImageLoader.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()),
                        apiBaseUrl = server.url("/"),
                    ),
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.INTRO).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_SECTION).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(ProfileTestTags.INFO_SECTION).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(ProfileTestTags.EMAIL_SECTION).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Đổi mật khẩu").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp")
    fun emailBlockVariants() {
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
        val unverifiedProfile = UserProfile(
            username = "student.demo",
            fullName = "Nguyễn Văn An",
            email = "unverified@thi360.vn",
            emailVerified = false,
        )
        val verifiedProfile = unverifiedProfile.copy(emailVerified = true)
        val noEmailProfile = unverifiedProfile.copy(email = null, emailVerified = false)
        var currentVariant = unverifiedProfile
        val variantGateway = object : ProfileGateway by gateway {
            override suspend fun fetch(): ApiResult<UserProfile> = ApiResult.Success(currentVariant)
        }
        val store = AccountProfileStore(variantGateway).apply { replace(unverifiedProfile) }

        composeRule.setContent {
            vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ProfileScreen(
                    dependencies = ProfileDependencies(
                        profileStore = store,
                        profileGateway = variantGateway,
                        accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                        sessionManager = stack.sessionManager,
                        imageLoader = coil3.SingletonImageLoader.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()),
                        apiBaseUrl = server.url("/"),
                    ),
                )
            }
        }

        composeRule.onNodeWithTag(ProfileTestTags.UNVERIFIED_BANNER).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(ProfileTestTags.EMAIL_BADGE).performScrollTo().assertTextContains("Chưa xác minh")
        composeRule.onNodeWithTag(ProfileTestTags.CHANGE_EMAIL_TOGGLE).performScrollTo().assertTextContains("Đổi email")

        composeRule.runOnIdle {
            currentVariant = verifiedProfile
            store.replace(verifiedProfile)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ProfileTestTags.UNVERIFIED_BANNER).assertDoesNotExist()
        composeRule.onNodeWithTag(ProfileTestTags.EMAIL_BADGE).performScrollTo().assertTextContains("Đã xác minh")
        composeRule.onNodeWithTag(ProfileTestTags.CHANGE_EMAIL_TOGGLE).performScrollTo().assertTextContains("Đổi email")

        composeRule.runOnIdle {
            currentVariant = noEmailProfile
            store.replace(noEmailProfile)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ProfileTestTags.UNVERIFIED_BANNER).assertDoesNotExist()
        composeRule.onNodeWithTag(ProfileTestTags.EMAIL_NONE).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(ProfileTestTags.CHANGE_EMAIL_TOGGLE).performScrollTo().assertTextContains("Đổi email")
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp")
    fun systemBackDiscardsUnsavedDraftsAndClearsChangeEmailPasswordOnReentry() {
        server.respondApiFixture("GET", "/api/v1/me/profile", 200, "me-profile-200.json")
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        var backDispatcher: OnBackPressedDispatcher? = null

        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                startDestination = Destination.Account.route,
                profileGateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/")),
                apiBaseUrl = server.url("/"),
            )
        }

        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag(AccountTestTags.PROFILE_FULL_NAME).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AccountTestTags.PROFILE_ROW).performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).performScrollTo().performTextClearance()
        composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).performTextInput("Abandoned Draft Name")
        composeRule.onNodeWithTag(ProfileTestTags.CHANGE_EMAIL_TOGGLE).performScrollTo().performClick()
        composeRule.onNodeWithTag(ProfileTestTags.NEW_EMAIL_FIELD).performScrollTo().performTextInput("abandoned@thi360.vn")
        composeRule.onNodeWithTag(ProfileTestTags.CURRENT_PASSWORD_FIELD).performScrollTo().performTextInput("TempPass1!")

        composeRule.runOnIdle { backDispatcher?.onBackPressed() }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag(AccountTestTags.PROFILE_ROW).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(AccountTestTags.PROFILE_ROW).performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).performScrollTo().assertTextContains("Nguyễn Văn An")
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(ProfileTestTags.CHANGE_EMAIL_FORM).assertDoesNotExist()
        composeRule.onNodeWithTag(ProfileTestTags.CHANGE_EMAIL_TOGGLE).performScrollTo().performClick()
        composeRule.onNodeWithTag(ProfileTestTags.NEW_EMAIL_FIELD).performScrollTo().assertTextContains("")
        composeRule.onNodeWithTag(ProfileTestTags.CURRENT_PASSWORD_FIELD).performScrollTo().assertTextContains("")
    }

    @Test
    @Config(qualifiers = "w900dp-h720dp")
    fun twoPaneSwitchAndTabSwitchDiscardUnsavedDraftsAndResetOnReentry() {
        server.respondApiFixture("GET", "/api/v1/me/profile", 200, "me-profile-200.json")
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )

        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                startDestination = Destination.Account.route,
                profileGateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/")),
                apiBaseUrl = server.url("/"),
            )
        }

        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).performScrollTo().performTextClearance()
        composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).performTextInput("Pane Draft Name")
        composeRule.onNodeWithTag(ProfileTestTags.CHANGE_EMAIL_TOGGLE).performScrollTo().performClick()
        composeRule.onNodeWithTag(ProfileTestTags.CURRENT_PASSWORD_FIELD).performScrollTo().performTextInput("SecretPane1!")

        composeRule.onNodeWithTag(AccountTestTags.CHANGE_PASSWORD_ROW).performScrollTo().performClick()
        composeRule.onNodeWithTag(AccountTestTags.PROFILE_ROW).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).performScrollTo().assertTextContains("Nguyễn Văn An")
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(ProfileTestTags.CHANGE_EMAIL_FORM).assertDoesNotExist()

        composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).performScrollTo().performTextClearance()
        composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).performTextInput("Tab Draft Name")
        composeRule.onNodeWithTag(vn.unicom.thi360.shell.ShellTestTags.navItem(Destination.MyExams)).performClick()
        composeRule.onNodeWithTag(vn.unicom.thi360.shell.ShellTestTags.navItem(Destination.Account)).performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).performScrollTo().assertTextContains("Nguyễn Văn An")
                true
            }.getOrDefault(false)
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun adjustButtonOpensEditorAtSavedFocusCancelDoesNotWriteAndSaveUpdatesProfile() {
        val sourcePath = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002"
        val avatarPath = "/api/v1/avatars/00000000-0000-7000-8000-000000000003"
        server.respondApiFixture("GET", "/api/v1/me/profile", 200, "me-profile-200-with-avatar-source.json")
        server.respond("GET", sourcePath) {
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "image/png")
                .setBody(okio.Buffer().write(createSamplePngBytes(width = 60, height = 120)))
        }
        server.respond("GET", avatarPath) { pngMockResponse() }
        server.respondApiFixture("PUT", "/api/v1/me/avatar/focus", 200, "me-avatar-focus-200.json")

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens(accessToken = "profile-adjust-token")),
            localeProvider = { AppLocale.VI },
        )
        val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
        val store = AccountProfileStore(gateway)

        composeRule.setContent {
            vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ProfileScreen(
                    dependencies = ProfileDependencies(
                        profileStore = store,
                        profileGateway = gateway,
                        accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                        sessionManager = stack.sessionManager,
                        imageLoader = coil3.SingletonImageLoader.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()),
                        apiBaseUrl = server.url("/"),
                    ),
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertHeightIsAtLeast(48.dp)
        val hintText = composeRule.onNodeWithTag(ProfileTestTags.AVATAR_HINT)
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString("") { it.text }
        assertTrue(hintText.contains("Ảnh hiện trong khung tròn"))
        assertFalse(hintText.contains("5 MB"))
        assertFalse(hintText.contains("4.096"))

        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        val sourceReq = server.requests("GET", sourcePath).single()
        assertEquals("Bearer profile-adjust-token", sourceReq.getHeader("Authorization"))
        val stageNode = composeRule.onNodeWithTag(AvatarEditorTestTags.STAGE).fetchSemanticsNode()
        assertEquals("Ngang 25%, dọc 75%", stageNode.config[SemanticsProperties.StateDescription])

        composeRule.onNodeWithTag(AvatarEditorTestTags.CANCEL_BUTTON).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertDoesNotExist()
                true
            }.getOrDefault(false)
        }
        assertEquals(0, server.requestCount("PUT", "/api/v1/me/avatar/focus"))

        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.CENTER_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.CENTER_BUTTON).performClick()
        composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertDoesNotExist()
                true
            }.getOrDefault(false)
        }
        assertEquals(1, server.requestCount("PUT", "/api/v1/me/avatar/focus"))
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun missingOrNullAvatarSourceUrlHidesAdjustButtonWithoutCrash() {
        server.respondApiFixture("GET", "/api/v1/me/profile", 200, "me-profile-200-avatar-pending-email.json")
        server.respond("GET", "/api/v1/avatars/00000000-0000-7000-8000-000000000001") { pngMockResponse() }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
        val store = AccountProfileStore(gateway)

        composeRule.setContent {
            vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ProfileScreen(
                    dependencies = ProfileDependencies(
                        profileStore = store,
                        profileGateway = gateway,
                        accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                        sessionManager = stack.sessionManager,
                        imageLoader = coil3.SingletonImageLoader.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()),
                        apiBaseUrl = server.url("/"),
                    ),
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.AVATAR_REMOVE_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun sourceLoadErrorStaysOnProfileWithRetryAnd404HandlesAllThreeBranches() {
        val sourcePath = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002"
        val newSourcePath = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000099"
        val avatarPath = "/api/v1/avatars/00000000-0000-7000-8000-000000000003"
        val profileWithNewSourceJson = """
            {
              "username": "student.demo",
              "fullName": "Nguyễn Minh Anh",
              "email": "student.demo@thi360.vn",
              "emailVerified": true,
              "phone": "0912345678",
              "avatarAssetId": "00000000-0000-7000-8000-000000000098",
              "avatarUrl": "/api/v1/avatars/00000000-0000-7000-8000-000000000098",
              "avatarSourceUrl": "$newSourcePath",
              "avatarFocus": { "x": 0.5, "y": 0.5 },
              "pendingEmail": null
            }
        """.trimIndent()
        val profileWithoutSourceJson = """
            {
              "username": "student.demo",
              "fullName": "Nguyễn Minh Anh",
              "email": "student.demo@thi360.vn",
              "emailVerified": true,
              "phone": "0912345678",
              "avatarAssetId": "00000000-0000-7000-8000-000000000003",
              "avatarUrl": "$avatarPath",
              "avatarSourceUrl": null,
              "avatarFocus": null,
              "pendingEmail": null
            }
        """.trimIndent()

        server.respond("GET", avatarPath) { pngMockResponse() }
        server.respond("GET", "/api/v1/avatars/00000000-0000-7000-8000-000000000098") { pngMockResponse() }
        server.respondSequence(
            "GET",
            "/api/v1/me/profile",
            { ContractFakeServer.apiFixtureResponse(200, "me-profile-200-with-avatar-source.json") },
            { MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json").setBody(profileWithNewSourceJson) },
            { MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json").setBody(profileWithoutSourceJson) },
            { ContractFakeServer.apiFixtureResponse(200, "me-profile-200.json") },
        )
        server.respondSequence(
            "GET",
            sourcePath,
            { MockResponse().setResponseCode(500) },
            { ContractFakeServer.apiFixtureResponse(404, "me-avatar-source-404.json") },
            { ContractFakeServer.apiFixtureResponse(404, "me-avatar-source-404.json") },
        )
        server.respond("GET", newSourcePath) { ContractFakeServer.apiFixtureResponse(404, "me-avatar-source-404.json") }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
        val store = AccountProfileStore(gateway)

        composeRule.setContent {
            vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ProfileScreen(
                    dependencies = ProfileDependencies(
                        profileStore = store,
                        profileGateway = gateway,
                        accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                        sessionManager = stack.sessionManager,
                        imageLoader = coil3.SingletonImageLoader.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()),
                        apiBaseUrl = server.url("/"),
                    ),
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SOURCE_ERROR_BANNER).assertIsDisplayed()
                composeRule.onNodeWithText("Chưa tải được ảnh để chỉnh.").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertDoesNotExist()

        composeRule.onNodeWithTag(AvatarEditorTestTags.SOURCE_RETRY_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.CHANGED_NOTICE_BANNER)
                    .assertTextContains("Ảnh đại diện vừa được đổi ở nơi khác.", substring = true)
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertDoesNotExist()
        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertIsDisplayed()

        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertDoesNotExist()
                composeRule.onNodeWithTag(ProfileTestTags.SNACKBAR)
                    .assertTextContains("Không còn ảnh gốc để chỉnh. Bạn hãy tải ảnh lên lại.")
                true
            }.getOrDefault(false)
        }

        composeRule.runOnIdle {
            store.replace(
                UserProfile(
                    username = "student.demo",
                    fullName = "Nguyễn Minh Anh",
                    email = "student.demo@thi360.vn",
                    emailVerified = true,
                    avatarAssetId = "00000000-0000-7000-8000-000000000003",
                    avatarUrl = avatarPath,
                    avatarSourceUrl = sourcePath,
                ),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertDoesNotExist()
                composeRule.onNodeWithTag(ProfileTestTags.AVATAR_REMOVE_BUTTON).assertDoesNotExist()
                composeRule.onNodeWithTag(ProfileTestTags.AVATAR_INITIALS).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun avatarChanged409AndSourceMissing409CloseEditorAndUpdateProfile() {
        val sourcePath = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002"
        val avatarPath = "/api/v1/avatars/00000000-0000-7000-8000-000000000003"
        val profileWithoutSourceJson = """
            {
              "username": "student.demo",
              "fullName": "Nguyễn Minh Anh",
              "email": "student.demo@thi360.vn",
              "emailVerified": true,
              "phone": "0912345678",
              "avatarAssetId": "00000000-0000-7000-8000-000000000003",
              "avatarUrl": "$avatarPath",
              "avatarSourceUrl": null,
              "avatarFocus": null,
              "pendingEmail": null
            }
        """.trimIndent()

        server.respond("GET", avatarPath) { pngMockResponse() }
        server.respond("GET", sourcePath) {
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "image/png")
                .setBody(okio.Buffer().write(createSamplePngBytes(width = 60, height = 120)))
        }
        server.respondSequence(
            "GET",
            "/api/v1/me/profile",
            { ContractFakeServer.apiFixtureResponse(200, "me-profile-200-with-avatar-source.json") },
            { ContractFakeServer.apiFixtureResponse(200, "me-profile-200-with-avatar-source.json") },
            { MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json").setBody(profileWithoutSourceJson) },
        )
        server.respondSequence(
            "PUT",
            "/api/v1/me/avatar/focus",
            { ContractFakeServer.apiFixtureResponse(409, "me-avatar-focus-409-changed.json") },
            { ContractFakeServer.apiFixtureResponse(409, "me-avatar-focus-409-missing.json") },
        )

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
        val store = AccountProfileStore(gateway)

        composeRule.setContent {
            vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ProfileScreen(
                    dependencies = ProfileDependencies(
                        profileStore = store,
                        profileGateway = gateway,
                        accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                        sessionManager = stack.sessionManager,
                        imageLoader = coil3.SingletonImageLoader.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()),
                        apiBaseUrl = server.url("/"),
                    ),
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertDoesNotExist()
                composeRule.onNodeWithTag(AvatarEditorTestTags.CHANGED_NOTICE_BANNER)
                    .assertTextContains(
                        "Ảnh đại diện vừa được đổi ở nơi khác nên vị trí chưa được lưu. Bạn hãy chỉnh lại trên ảnh hiện tại.",
                        substring = true,
                    )
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertDoesNotExist()
                composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertDoesNotExist()
                composeRule.onNodeWithTag(ProfileTestTags.SNACKBAR)
                    .assertTextContains("Không còn ảnh gốc để chỉnh. Bạn hãy tải ảnh lên lại.")
                true
            }.getOrDefault(false)
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun avatarChanged409AfterRemovalElsewhereClosesEditorWithoutAdjustAgainBanner() {
        val sourcePath = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002"
        val avatarPath = "/api/v1/avatars/00000000-0000-7000-8000-000000000003"
        server.respond("GET", avatarPath) { pngMockResponse() }
        server.respond("GET", sourcePath) {
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "image/png")
                .setBody(okio.Buffer().write(createSamplePngBytes(width = 60, height = 120)))
        }
        server.respondSequence(
            "GET",
            "/api/v1/me/profile",
            { ContractFakeServer.apiFixtureResponse(200, "me-profile-200-with-avatar-source.json") },
            { ContractFakeServer.apiFixtureResponse(200, "me-profile-200.json") },
        )
        server.respondApiFixture("PUT", "/api/v1/me/avatar/focus", 409, "me-avatar-focus-409-changed.json")

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
        val store = AccountProfileStore(gateway)

        composeRule.setContent {
            vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ProfileScreen(
                    dependencies = ProfileDependencies(
                        profileStore = store,
                        profileGateway = gateway,
                        accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                        sessionManager = stack.sessionManager,
                        imageLoader = coil3.SingletonImageLoader.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()),
                        apiBaseUrl = server.url("/"),
                    ),
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertDoesNotExist()
                composeRule.onNodeWithTag(ProfileTestTags.AVATAR_INITIALS).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertDoesNotExist()
        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_REMOVE_BUTTON).assertDoesNotExist()
        composeRule.onNodeWithTag(AvatarEditorTestTags.CHANGED_NOTICE_BANNER).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun unknownOutcomeOnProfileShowsUnknownAvatarFrameHidesActionsAndRetryRestoresProfile() {
        val sourcePath = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002"
        val avatarPath = "/api/v1/avatars/00000000-0000-7000-8000-000000000003"
        server.respond("GET", avatarPath) { pngMockResponse() }
        server.respond("GET", sourcePath) {
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "image/png")
                .setBody(okio.Buffer().write(createSamplePngBytes(width = 60, height = 120)))
        }
        server.respondSequence(
            "GET",
            "/api/v1/me/profile",
            { ContractFakeServer.apiFixtureResponse(200, "me-profile-200-with-avatar-source.json") },
            { MockResponse().setResponseCode(500) },
            { ContractFakeServer.apiFixtureResponse(200, "me-profile-200-with-avatar-source.json") },
        )
        server.respond("PUT", "/api/v1/me/avatar/focus") {
            MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
        val store = AccountProfileStore(gateway)

        composeRule.setContent {
            vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ProfileScreen(
                    dependencies = ProfileDependencies(
                        profileStore = store,
                        profileGateway = gateway,
                        accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                        sessionManager = stack.sessionManager,
                        imageLoader = coil3.SingletonImageLoader.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()),
                        apiBaseUrl = server.url("/"),
                    ),
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.EDITOR_UNKNOWN_BANNER).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.CANCEL_BUTTON).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertDoesNotExist()
                composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_BANNER).performScrollTo().assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_AVATAR_FRAME).performScrollTo().assertIsDisplayed()
        val frameDesc = composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_AVATAR_FRAME)
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
        assertTrue(frameDesc.any { it.contains("Chưa rõ ảnh đã được lưu chưa.") })
        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_IMAGE).assertDoesNotExist()
        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertDoesNotExist()
        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_REMOVE_BUTTON).assertDoesNotExist()

        composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_RETRY_BUTTON)
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_BANNER).assertDoesNotExist()
                composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_AVATAR_FRAME).assertDoesNotExist()
        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_REMOVE_BUTTON).performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun systemBackThroughDialogClosesWhenIdleAndIsBlockedWhileSaving() {
        val sourcePath = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002"
        val avatarPath = "/api/v1/avatars/00000000-0000-7000-8000-000000000003"
        val releaseSave = CountDownLatch(1)
        server.respondApiFixture("GET", "/api/v1/me/profile", 200, "me-profile-200-with-avatar-source.json")
        server.respond("GET", avatarPath) { pngMockResponse() }
        server.respond("GET", sourcePath) {
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "image/png")
                .setBody(okio.Buffer().write(createSamplePngBytes(width = 60, height = 120)))
        }
        server.respondDynamic("PUT", "/api/v1/me/avatar/focus") {
            releaseSave.await(5, TimeUnit.SECONDS)
            ContractFakeServer.apiFixtureResponse(200, "me-avatar-focus-200.json")
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
        val store = AccountProfileStore(gateway)

        composeRule.setContent {
            vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ProfileScreen(
                    dependencies = ProfileDependencies(
                        profileStore = store,
                        profileGateway = gateway,
                        accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                        sessionManager = stack.sessionManager,
                        imageLoader = coil3.SingletonImageLoader.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()),
                        apiBaseUrl = server.url("/"),
                    ),
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.runOnIdle {
            val dialog = ShadowDialog.getLatestDialog() as? androidx.activity.ComponentDialog
            assertTrue("Expected Compose ComponentDialog to be shown", dialog != null && dialog.isShowing)
            dialog!!.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertDoesNotExist()
                true
            }.getOrDefault(false)
        }
        assertEquals(0, server.requestCount("PUT", "/api/v1/me/avatar/focus"))

        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_PROGRESS).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.runOnIdle {
            val dialog = ShadowDialog.getLatestDialog() as? androidx.activity.ComponentDialog
            assertTrue("Expected Compose ComponentDialog to remain shown while saving", dialog != null && dialog.isShowing)
            dialog!!.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_PROGRESS).assertIsDisplayed()

        releaseSave.countDown()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertDoesNotExist()
                true
            }.getOrDefault(false)
        }
        assertEquals(1, server.requestCount("PUT", "/api/v1/me/avatar/focus"))
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun accountASaveFinishingWhileProfileUnmountedDoesNotOverwriteAccountBStoreOrShowSnackbar() {
        val sourcePath = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002"
        val avatarPath = "/api/v1/avatars/00000000-0000-7000-8000-000000000003"
        val releaseSave = CountDownLatch(1)
        val profileBJson = """
            {
              "username": "student.beta",
              "fullName": "Trần Hoàng B",
              "email": "student.beta@thi360.vn",
              "emailVerified": true,
              "phone": "0988776655",
              "avatarAssetId": null,
              "avatarUrl": null,
              "avatarSourceUrl": null,
              "avatarFocus": null,
              "pendingEmail": null
            }
        """.trimIndent()

        server.respond("GET", avatarPath) { pngMockResponse() }
        server.respond("GET", sourcePath) {
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "image/png")
                .setBody(okio.Buffer().write(createSamplePngBytes(width = 60, height = 120)))
        }
        server.respondDynamic("GET", "/api/v1/me/profile") { req ->
            if (req.getHeader("Authorization") == "Bearer token-b") {
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/json")
                    .setBody(profileBJson)
            } else {
                ContractFakeServer.apiFixtureResponse(200, "me-profile-200-with-avatar-source.json")
            }
        }
        server.respondDynamic("PUT", "/api/v1/me/avatar/focus") {
            releaseSave.await(10, TimeUnit.SECONDS)
            ContractFakeServer.apiFixtureResponse(200, "me-avatar-focus-200.json")
        }

        val stackA = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                testSignedInTokens(
                    username = "student.demo",
                    accountId = "019320a0-0000-7000-8000-000000000001",
                    accessToken = "token-a",
                    refreshToken = "refresh-a",
                ),
            ),
            localeProvider = { AppLocale.VI },
        )
        val gatewayA = OpenApiProfileGateway.fromSessionStack(stackA, server.url("/"))
        val storeA = AccountProfileStore(gatewayA)

        val stackB = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                testSignedInTokens(
                    username = "student.beta",
                    accountId = "019320a0-0000-7000-8000-000000000002",
                    accessToken = "token-b",
                    refreshToken = "refresh-b",
                ),
            ),
            localeProvider = { AppLocale.VI },
        )
        val gatewayB = OpenApiProfileGateway.fromSessionStack(stackB, server.url("/"))
        val storeB = AccountProfileStore(gatewayB)
        val appContext = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

        var stage by mutableStateOf("A")
        var capturedHost: AvatarEditorHostViewModel? = null

        composeRule.setContent {
            capturedHost = rememberAvatarEditorHostViewModel()
            LaunchedEffect(stage) {
                if (stage == "B") {
                    ProfileDraftViewModel.clearAllActiveDrafts()
                }
            }
            vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                when (stage) {
                    "A" -> ProfileScreen(
                        dependencies = ProfileDependencies(
                            profileStore = storeA,
                            profileGateway = gatewayA,
                            accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stackA, server.url("/")),
                            sessionManager = stackA.sessionManager,
                            imageLoader = coil3.SingletonImageLoader.get(appContext),
                            apiBaseUrl = server.url("/"),
                        ),
                    )

                    "B" -> ProfileScreen(
                        dependencies = ProfileDependencies(
                            profileStore = storeB,
                            profileGateway = gatewayB,
                            accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stackB, server.url("/")),
                            sessionManager = stackB.sessionManager,
                            imageLoader = coil3.SingletonImageLoader.get(appContext),
                            apiBaseUrl = server.url("/"),
                        ),
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_PROGRESS).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        stage = "LOCKED"
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.SCREEN).assertDoesNotExist()
                true
            }.getOrDefault(false)
        }

        releaseSave.countDown()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            val state = capturedHost?.uiState?.value
            state?.pendingProfileSync != null && state.pendingSnackbar == AvatarEditorSnackbarKind.FOCUS_SAVED
        }

        stage = "B"
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.waitForIdle()

        assertEquals(
            "Account B profile store must not be overwritten with Account A profile",
            "student.beta",
            storeB.currentProfileOrNull()?.username,
        )
        assertEquals("Trần Hoàng B", storeB.currentProfileOrNull()?.fullName)
        composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD)
            .performScrollTo()
            .assertTextContains("Trần Hoàng B")
        composeRule.onNodeWithTag(ProfileTestTags.SNACKBAR).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun avatarChanged409WithInitialFetchFailureCompletesPendingRefreshAcrossFrames() {
        val sourcePath = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002"
        val avatarPath = "/api/v1/avatars/00000000-0000-7000-8000-000000000003"
        val updatedAvatarPath = "/api/v1/avatars/00000000-0000-7000-8000-000000000099"
        val pendingRefreshStarted = CountDownLatch(1)
        val releasePendingRefresh = CountDownLatch(1)
        val pendingRefreshFinished = CountDownLatch(1)
        val updatedProfileJson = """
            {
              "username": "student.demo",
              "fullName": "Nguyễn Minh Anh Mới",
              "email": "student.demo@thi360.vn",
              "emailVerified": true,
              "phone": "0912345678",
              "avatarAssetId": "00000000-0000-7000-8000-000000000099",
              "avatarUrl": "$updatedAvatarPath",
              "avatarSourceUrl": "$sourcePath",
              "avatarFocus": { "x": 0.4, "y": 0.6 },
              "pendingEmail": null
            }
        """.trimIndent()

        server.respond("GET", avatarPath) { pngMockResponse() }
        server.respond("GET", updatedAvatarPath) { pngMockResponse() }
        server.respond("GET", sourcePath) {
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "image/png")
                .setBody(okio.Buffer().write(createSamplePngBytes(width = 60, height = 120)))
        }
        server.respondSequence(
            "GET",
            "/api/v1/me/profile",
            { ContractFakeServer.apiFixtureResponse(200, "me-profile-200-with-avatar-source.json") },
            { MockResponse().setResponseCode(500) },
            {
                releasePendingRefresh.await(10, TimeUnit.SECONDS)
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/json")
                    .setBody(updatedProfileJson)
            },
        )
        server.respondApiFixture("PUT", "/api/v1/me/avatar/focus", 409, "me-avatar-focus-409-changed.json")

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val realGateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
        val fetchAttempt = AtomicInteger(0)
        val gateway = object : ProfileGateway by realGateway {
            override suspend fun fetch(): ApiResult<UserProfile> {
                val attempt = fetchAttempt.incrementAndGet()
                if (attempt == 3) {
                    pendingRefreshStarted.countDown()
                    return try {
                        realGateway.fetch()
                    } finally {
                        pendingRefreshFinished.countDown()
                    }
                }
                return realGateway.fetch()
            }
        }
        val store = AccountProfileStore(gateway)

        try {
            composeRule.setContent {
                vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                    ProfileScreen(
                        dependencies = ProfileDependencies(
                            profileStore = store,
                            profileGateway = gateway,
                            accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                            sessionManager = stack.sessionManager,
                            imageLoader = coil3.SingletonImageLoader.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()),
                            apiBaseUrl = server.url("/"),
                        ),
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                ShadowLooper.idleMainLooper()
                pendingRefreshStarted.count == 0L
            }

            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()
            ShadowLooper.idleMainLooper()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()

            releasePendingRefresh.countDown()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                ShadowLooper.idleMainLooper()
                pendingRefreshFinished.count == 0L
            }
            composeRule.waitForIdle()
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()

            assertEquals(
                "Pending refresh after 409 AVATAR_CHANGED must update profile store with new profile",
                "Nguyễn Minh Anh Mới",
                store.currentProfileOrNull()?.fullName,
            )
            assertEquals(
                "00000000-0000-7000-8000-000000000099",
                store.currentProfileOrNull()?.avatarAssetId,
            )
            composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertDoesNotExist()
            composeRule.onNodeWithTag(AvatarEditorTestTags.CHANGED_NOTICE_BANNER)
                .performScrollTo()
                .assertIsDisplayed()
            composeRule.onNodeWithTag(ProfileTestTags.FULL_NAME_FIELD)
                .performScrollTo()
                .assertTextContains("Nguyễn Minh Anh Mới")
        } finally {
            releasePendingRefresh.countDown()
        }
    }
}
