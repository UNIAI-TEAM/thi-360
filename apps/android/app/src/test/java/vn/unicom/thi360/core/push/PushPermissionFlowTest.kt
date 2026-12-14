package vn.unicom.thi360.core.push

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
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
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.model.RegisterPushDeviceRequest
import vn.unicom.thi360.core.network.generated.model.RegisterPushDeviceResponse
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.lock.LockTestTags
import vn.unicom.thi360.feature.recovery.PasswordTestTags
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.routes.InboundLinkRouter
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32, 34], qualifiers = "w390dp-h844dp")
class PushPermissionFlowTest {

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

    private class FakeOsAdapter(
        override val sdkInt: Int = Build.VERSION.SDK_INT,
        var postPermissionGranted: Boolean = false,
        var notificationsEnabled: Boolean = false,
    ) : PushPermissionOsAdapter {
        var openSettingsCalls = 0
        override fun hasPostNotificationsPermission(): Boolean = postPermissionGranted
        override fun areNotificationsEnabled(): Boolean = notificationsEnabled
        override fun openNotificationSettings(): Boolean {
            openSettingsCalls++
            return true
        }
    }

    private class RecordingGateway : PushDeviceGateway {
        val puts = AtomicInteger(0)
        val deletes = AtomicInteger(0)
        override suspend fun register(
            installationId: UUID,
            request: RegisterPushDeviceRequest,
        ): ApiResult<RegisterPushDeviceResponse> {
            puts.incrementAndGet()
            return ApiResult.Success(RegisterPushDeviceResponse(puts.get()))
        }

        override suspend fun unregister(
            installationId: UUID,
            registrationVersion: Int,
            sequence: Long,
        ): ApiResult<Unit> {
            deletes.incrementAndGet()
            return ApiResult.Success(Unit)
        }
    }

    private fun buildRuntime(
        store: InstallationIdStore,
        osAdapter: FakeOsAdapter,
        gateway: RecordingGateway,
        session: () -> PushActiveSession?,
    ): PushRuntime {
        val initializer = FirebaseInitializer(
            config = FirebaseConfig(
                pushEnabled = true,
                projectId = "thi360-gia",
                applicationId = "1:000000000000:android:0000000000000000",
                apiKey = "gia-khong-phai-khoa",
                gcmSenderId = "000000000000",
            ),
            sdkAdapter = object : FirebaseSdkAdapter {
                override fun hasInitializedApp(context: android.content.Context): Boolean = true
                override fun initializeApp(context: android.content.Context, config: FirebaseConfig) = Unit
            },
        )
        val controller = PushPermissionController(
            pushEnabled = { true },
            store = store,
            osAdapter = osAdapter,
        )
        val coordinator = PushRegistrationCoordinator(
            pushEnabled = { true },
            store = store,
            gateway = gateway,
            tokenProvider = { "test-token-${UUID.randomUUID()}" },
            sessionProvider = session,
            permissionGrantedProvider = { controller.refresh().isGranted },
        )
        return PushRuntime(initializer, store, controller, coordinator)
    }

    @Test
    fun android13PlusShowsPrimeOnceAfterGatesAndHandlesEnableLaterDeferredAndDenied() = runTest {
        val store = InMemoryInstallationIdStore()
        val osAdapter = FakeOsAdapter(
            sdkInt = Build.VERSION.SDK_INT,
            postPermissionGranted = false,
            notificationsEnabled = Build.VERSION.SDK_INT < 33,
        )
        val gateway = RecordingGateway()
        val activeSession = PushActiveSession("sid-1", "acc-1")
        val runtime = buildRuntime(store, osAdapter, gateway) { activeSession }

        if (Build.VERSION.SDK_INT < 33) {
            assertFalse(runtime.permissionController.shouldShowPrimePrompt.value)
            assertEquals(PushPermissionState.Granted, runtime.permissionController.state.value)
            runtime.onColdStartOrForeground()
            assertEquals(1, gateway.puts.get())

            osAdapter.notificationsEnabled = false
            runtime.onColdStartOrForeground()
            assertEquals(PushPermissionState.Denied, runtime.permissionController.state.value)
            assertEquals(1, gateway.deletes.get())
            return@runTest
        }

        val tokenStore = InMemoryTokenStore(
            Tokens("acc", "ref", 300, 604800, mustChangePassword = true, username = "student.a", accountId = "acc-1"),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = tokenStore,
            localeProvider = { AppLocale.VI },
            resolveAccountIdOnAuth = false,
        )
        val osPromptCalls = AtomicInteger(0)
        var pendingOsCallback: ((Boolean) -> Unit)? = null

        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                pushRuntime = runtime,
                pushPermissionRequester = { cb ->
                    osPromptCalls.incrementAndGet()
                    pendingOsCallback = cb
                },
            )
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PasswordTestTags.LOGOUT_BUTTON).assertIsDisplayed()
        composeRule.onNodeWithTag(PushTestTags.PRIME_SCREEN).assertDoesNotExist()

        stack.sessionManager.markPasswordChanged()
        composeRule.waitUntil(5_000L) {
            stack.sessionManager.state.value is SessionState.Active
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PushTestTags.PRIME_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithText("Bật thông báo để biết khi có điểm và tin mới").assertIsDisplayed()

        composeRule.onNodeWithTag(PushTestTags.PRIME_LATER_BUTTON).performClick()
        composeRule.waitForIdle()
        assertEquals(PushPermissionState.Deferred, runtime.permissionController.state.value)
        assertFalse(runtime.permissionController.shouldShowPrimePrompt.value)
        assertTrue(store.hasPromptedPermission())

        val actionWhenDeferred = runtime.permissionController.onAccountRowClicked {
            osPromptCalls.incrementAndGet()
            pendingOsCallback = { granted ->
                osAdapter.postPermissionGranted = granted
                osAdapter.notificationsEnabled = granted
                runtime.permissionController.onOsPermissionResult(granted)
            }
        }
        assertEquals(AccountNotificationAction.RequestedOsPermission, actionWhenDeferred)
        assertEquals(1, osPromptCalls.get())

        pendingOsCallback?.invoke(false)
        assertEquals(PushPermissionState.Denied, runtime.permissionController.state.value)

        val actionWhenDenied = runtime.permissionController.onAccountRowClicked {
            osPromptCalls.incrementAndGet()
        }
        assertEquals(AccountNotificationAction.OpenedSettings, actionWhenDenied)
        assertEquals(1, osAdapter.openSettingsCalls)

        osAdapter.postPermissionGranted = true
        osAdapter.notificationsEnabled = true
        runtime.onColdStartOrForeground()
        assertEquals(PushPermissionState.Granted, runtime.permissionController.state.value)
        assertEquals(1, gateway.puts.get())

        osAdapter.notificationsEnabled = false
        runtime.onColdStartOrForeground()
        assertEquals(PushPermissionState.Denied, runtime.permissionController.state.value)
        assertEquals(1, gateway.deletes.get())
    }

    @Test
    fun android13PlusPrimeDoesNotOverlapLockAndConfirmTriggersOsAdapterAndRegisters() = runTest {
        if (Build.VERSION.SDK_INT < 33) return@runTest

        val store = InMemoryInstallationIdStore()
        val osAdapter = FakeOsAdapter(
            sdkInt = Build.VERSION.SDK_INT,
            postPermissionGranted = false,
            notificationsEnabled = false,
        )
        val gateway = RecordingGateway()
        val activeSession = PushActiveSession("sid-lock", "acc-lock")
        val runtime = buildRuntime(store, osAdapter, gateway) { activeSession }
        val router = InboundLinkRouter { "10.0.2.2" }

        val tokenStore = InMemoryTokenStore(
            Tokens("acc", "ref", 300, 604800, mustChangePassword = false, username = "student.lock", accountId = "acc-lock"),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = tokenStore,
            localeProvider = { AppLocale.VI },
            startLocked = true,
            resolveAccountIdOnAuth = false,
        )

        val osAdapterCalls = AtomicInteger(0)
        composeRule.setContent {
            AppRoot(
                preferences = AppPreferences(locale = AppLocale.VI),
                onSelectLocale = {},
                onSelectThemeMode = {},
                sessionManager = stack.sessionManager,
                validateOnLaunch = false,
                inboundLinkRouter = router,
                pushRuntime = runtime,
                pushPermissionRequester = { onResult ->
                    osAdapterCalls.incrementAndGet()
                    osAdapter.postPermissionGranted = true
                    osAdapter.notificationsEnabled = true
                    onResult(true)
                },
            )
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(LockTestTags.OTHER_ACCOUNT_BUTTON).assertIsDisplayed()
        composeRule.onNodeWithTag(PushTestTags.PRIME_SCREEN).assertDoesNotExist()

        stack.sessionManager.adoptSession(
            Tokens("acc2", "ref2", 300, 604800, mustChangePassword = false, username = "student.lock", accountId = "acc-lock"),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PushTestTags.PRIME_SCREEN).assertIsDisplayed()

        composeRule.onNodeWithTag(PushTestTags.PRIME_ENABLE_BUTTON).performClick()
        composeRule.waitUntil(5_000L) { gateway.puts.get() >= 1 }
        assertEquals(1, osAdapterCalls.get())
        assertEquals(PushPermissionState.Granted, runtime.permissionController.state.value)
        assertFalse(runtime.permissionController.shouldShowPrimePrompt.value)
    }
}
