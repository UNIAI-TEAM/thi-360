package vn.unicom.thi360.core.push

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import vn.unicom.thi360.BuildConfig
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.generated.model.RegisterPushDeviceRequest
import vn.unicom.thi360.core.network.generated.model.RegisterPushDeviceResponse

@RunWith(RobolectricTestRunner::class)
class FirebaseConfigTest {

    @Test
    fun mergedManifestDoesNotContainFirebaseInitProvider() {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PROVIDERS,
        )
        val providerNames = packageInfo.providers?.map { it.name }.orEmpty()
        assertFalse(
            "Merged manifest must remove com.google.firebase.provider.FirebaseInitProvider",
            providerNames.any { it.contains("FirebaseInitProvider") },
        )

        val mergedManifestCandidates = listOf(
            File("build/intermediates/merged_manifests/devDebug/processDevDebugManifest/AndroidManifest.xml"),
            File("app/build/intermediates/merged_manifests/devDebug/processDevDebugManifest/AndroidManifest.xml"),
            File("build/intermediates/merged_manifests/devDebug/processDevDebugMainManifest/AndroidManifest.xml"),
            File("app/build/intermediates/merged_manifests/devDebug/processDevDebugMainManifest/AndroidManifest.xml"),
        )
        val mergedManifest = mergedManifestCandidates.firstOrNull { it.isFile }
        if (mergedManifest != null) {
            val xml = mergedManifest.readText(Charsets.UTF_8)
            assertFalse(
                "Merged AndroidManifest.xml file must not contain FirebaseInitProvider",
                xml.contains("FirebaseInitProvider"),
            )
        }
    }

    @Test
    fun buildConfigMatchesCurrentBuildModeAndInitializesSafely() = runTest {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val config = FirebaseConfig.fromBuildConfig()
        val sdkInitCalls = AtomicInteger(0)
        val fakeSdk = object : FirebaseSdkAdapter {
            private var hasApp = false
            override fun hasInitializedApp(context: Context): Boolean = hasApp
            override fun initializeApp(context: Context, config: FirebaseConfig) {
                sdkInitCalls.incrementAndGet()
                hasApp = true
            }
        }
        val initializer = FirebaseInitializer(config = config, sdkAdapter = fakeSdk)

        if (BuildConfig.PUSH_ENABLED) {
            assertTrue(config.isComplete)
            assertEquals("thi360-gia", BuildConfig.FIREBASE_PROJECT_ID)
            assertEquals("1:000000000000:android:0000000000000000", BuildConfig.FIREBASE_APPLICATION_ID)
            assertEquals("gia-khong-phai-khoa", BuildConfig.FIREBASE_API_KEY)
            assertEquals("000000000000", BuildConfig.FIREBASE_GCM_SENDER_ID)

            assertTrue(initializer.initializeIfEnabled(context))
            assertTrue(initializer.initializeIfEnabled(context))
            assertEquals("FirebaseApp must initialize exactly once", 1, sdkInitCalls.get())
        } else {
            assertFalse(config.isComplete)
            assertEquals("", BuildConfig.FIREBASE_PROJECT_ID)
            assertEquals("", BuildConfig.FIREBASE_APPLICATION_ID)
            assertEquals("", BuildConfig.FIREBASE_API_KEY)
            assertEquals("", BuildConfig.FIREBASE_GCM_SENDER_ID)

            assertFalse(initializer.initializeIfEnabled(context))
            assertEquals("FirebaseApp must not initialize when push is disabled", 0, sdkInitCalls.get())

            val tokenFetches = AtomicInteger(0)
            val putCalls = AtomicInteger(0)
            val store = InMemoryInstallationIdStore()
            val coordinator = PushRegistrationCoordinator(
                pushEnabled = { initializer.isPushEnabled },
                store = store,
                gateway = object : PushDeviceGateway {
                    override suspend fun register(
                        installationId: UUID,
                        request: RegisterPushDeviceRequest,
                    ): ApiResult<RegisterPushDeviceResponse> {
                        putCalls.incrementAndGet()
                        return ApiResult.Success(RegisterPushDeviceResponse(1))
                    }

                    override suspend fun unregister(
                        installationId: UUID,
                        registrationVersion: Int,
                        sequence: Long,
                    ): ApiResult<Unit> = ApiResult.Success(Unit)
                },
                tokenProvider = {
                    tokenFetches.incrementAndGet()
                    "test-token-${UUID.randomUUID()}"
                },
                sessionProvider = { PushActiveSession("sid-1", "acc-1") },
                permissionGrantedProvider = { true },
            )
            coordinator.syncOnColdStartOrForeground()
            coordinator.onSessionActivated()
            coordinator.onNewToken("test-token-${UUID.randomUUID()}")
            assertEquals(0, tokenFetches.get())
            assertEquals(0, putCalls.get())

            val permController = PushPermissionController(
                pushEnabled = { initializer.isPushEnabled },
                store = store,
                osAdapter = object : PushPermissionOsAdapter {
                    override val sdkInt: Int = 34
                    override fun hasPostNotificationsPermission(): Boolean = false
                    override fun areNotificationsEnabled(): Boolean = false
                    override fun openNotificationSettings(): Boolean = false
                },
            )
            assertFalse("Must not prompt permission when push is disabled", permController.shouldShowPrimePrompt.value)
            assertEquals(AccountNotificationRowState.Unavailable, permController.accountRowState.value)
        }
    }
}

internal class InMemoryInstallationIdStore(
    private val id: UUID = UUID.randomUUID(),
) : InstallationIdStore {
    private var prompted = false
    private var deferred = false
    private var requestedOs = false
    private var seq = 0L
    private var state = PersistedPushState()

    override fun installationId(): UUID = id
    override fun hasPromptedPermission(): Boolean = prompted
    override fun markPromptedPermission() { prompted = true }
    override fun isPermissionDeferred(): Boolean = deferred
    override fun setPermissionDeferred(deferred: Boolean) { this.deferred = deferred }
    override fun hasRequestedOsPermission(): Boolean = requestedOs
    override fun markRequestedOsPermission() { requestedOs = true }
    override fun currentSequence(): Long = seq
    override fun nextSequence(): Long = ++seq
    override fun readState(): PersistedPushState = state
    override fun writeState(state: PersistedPushState) { this.state = state }
}
