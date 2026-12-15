package vn.unicom.thi360.feature.account.avatar

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import coil3.SingletonImageLoader
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Instant
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.account.AccountDeletionGateway
import vn.unicom.thi360.feature.account.AccountDeletionOutcome
import vn.unicom.thi360.feature.account.AccountProfileStore
import vn.unicom.thi360.feature.account.AvatarFocus
import vn.unicom.thi360.feature.account.DeletionCheck
import vn.unicom.thi360.feature.account.MutableTestClock
import vn.unicom.thi360.feature.account.PreparedAvatar
import vn.unicom.thi360.feature.account.ProfileDependencies
import vn.unicom.thi360.feature.account.ProfileGateway
import vn.unicom.thi360.feature.account.ProfileOperationResult
import vn.unicom.thi360.feature.account.ProfileScreen
import vn.unicom.thi360.feature.account.UserProfile
import vn.unicom.thi360.feature.account.testSignedInTokens
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AvatarEditorScreenshotTest {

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

    private fun portraitSubjectBitmap(): Bitmap {
        val bmp = Bitmap.createBitmap(360, 540, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.rgb(219, 238, 255)
        canvas.drawRect(0f, 0f, 360f, 540f, paint)
        paint.color = Color.rgb(241, 198, 160)
        canvas.drawCircle(180f, 185f, 72f, paint)
        paint.color = Color.rgb(24, 90, 125)
        canvas.drawCircle(180f, 410f, 145f, paint)
        return bmp
    }

    private fun squareSubjectBitmap(): Bitmap {
        val bmp = Bitmap.createBitmap(360, 360, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.rgb(220, 245, 235)
        canvas.drawRect(0f, 0f, 360f, 360f, paint)
        paint.color = Color.rgb(4, 120, 87)
        canvas.drawCircle(180f, 180f, 96f, paint)
        return bmp
    }

    private fun captureEditor(
        name: String,
        bitmap: Bitmap,
        focus: AvatarFocus,
        saveState: SaveState,
        themeMode: ThemeMode,
    ) {
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = themeMode)) {
                AvatarEditorScreen(
                    sourceBitmap = bitmap.asImageBitmap(),
                    focus = focus,
                    saveState = saveState,
                    onDrag = { _, _, _ -> },
                    onMoveAction = { _, _ -> },
                    onCenter = {},
                    onCancel = {},
                    onSave = {},
                    onRetryReconcile = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun captureProfileWithAdjust(name: String, themeMode: ThemeMode) {
        val profile = UserProfile(
            username = "minhanh.tran",
            fullName = "Trần Minh Anh",
            email = "minhanh@example.com",
            emailVerified = true,
            phone = "0912345678",
            avatarAssetId = "00000000-0000-7000-8000-000000000001",
            avatarUrl = "/api/v1/avatars/00000000-0000-7000-8000-000000000001",
            avatarSourceUrl = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002",
            avatarFocus = AvatarFocus(0.5, 0.2),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val gateway = object : ProfileGateway {
            override suspend fun fetch(): ApiResult<UserProfile> = ApiResult.Success(profile)
            override suspend fun update(fullName: String, phone: String?) = ProfileOperationResult.Success(profile)
            override suspend fun uploadAvatar(avatar: PreparedAvatar) = ProfileOperationResult.Success(profile)
            override suspend fun removeAvatar() = ProfileOperationResult.Success(Unit)
            override suspend fun sendVerification() = ProfileOperationResult.Success(Unit)
            override suspend fun verify(code: String) = ProfileOperationResult.Success(Unit)
            override suspend fun requestEmailChange(newEmail: String, currentPassword: String) =
                ProfileOperationResult.Success(Unit)
            override suspend fun confirmEmailChange(code: String) = ProfileOperationResult.Success(Unit)
        }
        val deletionGateway = object : AccountDeletionGateway {
            override suspend fun check(): ApiResult<DeletionCheck> = ApiResult.Success(
                DeletionCheck(canDelete = true, blockers = emptyList(), unusedAttempts = 0, pendingGrading = false),
            )
            override suspend fun delete(currentPassword: String) = AccountDeletionOutcome.Deleted
        }
        val store = AccountProfileStore(gateway).apply { replace(profile) }
        val deps = ProfileDependencies(
            profileStore = store,
            profileGateway = gateway,
            accountDeletionGateway = deletionGateway,
            sessionManager = stack.sessionManager,
            imageLoader = SingletonImageLoader.get(ApplicationProvider.getApplicationContext()),
            apiBaseUrl = server.url("/"),
            clock = MutableTestClock(Instant.parse("2026-04-20T10:00:00Z")),
        )
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = themeMode)) {
                ProfileScreen(dependencies = deps)
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun avatar_editor_portrait_412x915_light() =
        captureEditor("avatar_editor_portrait_412x915_light", portraitSubjectBitmap(), AvatarFocus(0.5, 0.2), SaveState.Idle(), ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun avatar_editor_portrait_412x915_dark() =
        captureEditor("avatar_editor_portrait_412x915_dark", portraitSubjectBitmap(), AvatarFocus(0.5, 0.2), SaveState.Idle(), ThemeMode.DARK)

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun avatar_editor_saving_412x915_light() =
        captureEditor("avatar_editor_saving_412x915_light", portraitSubjectBitmap(), AvatarFocus(0.5, 0.2), SaveState.Saving, ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun avatar_editor_square_412x915_light() =
        captureEditor("avatar_editor_square_412x915_light", squareSubjectBitmap(), AvatarFocus.Center, SaveState.Idle(), ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun avatar_editor_profile_adjust_412x915_light() =
        captureProfileWithAdjust("avatar_editor_profile_adjust_412x915_light", ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun avatar_editor_profile_adjust_412x915_dark() =
        captureProfileWithAdjust("avatar_editor_profile_adjust_412x915_dark", ThemeMode.DARK)
}
