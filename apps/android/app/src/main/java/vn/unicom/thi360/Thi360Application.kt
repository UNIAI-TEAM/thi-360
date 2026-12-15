package vn.unicom.thi360

import android.app.Application
import androidx.annotation.VisibleForTesting
import androidx.core.content.pm.PackageInfoCompat
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import vn.unicom.thi360.core.appearance.AppearanceRepository
import vn.unicom.thi360.core.appupdate.AppPreferencesUpdateSnoozeStore
import vn.unicom.thi360.core.appupdate.AppUpdateController
import vn.unicom.thi360.core.appupdate.OpenApiAppUpdatePolicyGateway
import vn.unicom.thi360.core.biometric.AndroidBiometricAvailabilityChecker
import vn.unicom.thi360.core.biometric.BiometricController
import vn.unicom.thi360.core.biometric.DataStoreBiometricPromptMemoryStore
import vn.unicom.thi360.core.biometric.KeystoreBiometricVault
import vn.unicom.thi360.core.catalog.CatalogOptionsCache
import vn.unicom.thi360.core.config.AppEnvironment
import vn.unicom.thi360.core.image.Thi360ImageLoader
import vn.unicom.thi360.core.legal.LegalRepository
import vn.unicom.thi360.core.network.AndroidConnectivityMonitor
import vn.unicom.thi360.core.network.ConnectivityMonitor
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferencesRepository
import vn.unicom.thi360.core.preferences.DataStoreAppPreferencesRepository
import vn.unicom.thi360.core.push.FirebaseInitializer
import vn.unicom.thi360.core.push.PushNotificationChannel
import vn.unicom.thi360.core.push.PushRuntime
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SessionCleanup
import vn.unicom.thi360.core.storage.AccountScopedStoreProvider
import vn.unicom.thi360.feature.recovery.ResetLink
import vn.unicom.thi360.shell.routes.InboundLinkRouter

class Thi360Application : Application(), SingletonImageLoader.Factory {
    val preferencesRepository: AppPreferencesRepository by lazy {
        DataStoreAppPreferencesRepository.create(this)
    }

    val sessionCleanup: SessionCleanup by lazy {
        SessionCleanup.create(this)
    }

    val accountScopedStoreProvider: AccountScopedStoreProvider by lazy {
        AccountScopedStoreProvider.create(
            context = this,
            accountIdProvider = { AppSessionContainer.get(this).sessionManager.currentAccountIdOrNull() },
        )
    }

    private var testConnectivityMonitor: ConnectivityMonitor? = null
    private val defaultConnectivityMonitor: ConnectivityMonitor by lazy {
        AndroidConnectivityMonitor(this)
    }
    val connectivityMonitor: ConnectivityMonitor
        get() = testConnectivityMonitor ?: defaultConnectivityMonitor

    private var testInboundLinkRouter: InboundLinkRouter? = null
    private val defaultInboundLinkRouter: InboundLinkRouter by lazy {
        InboundLinkRouter(
            allowedHostProvider = { ResetLink.allowedHostFromWebBaseUrl(AppEnvironment.webBaseUrl) },
        )
    }
    val inboundLinkRouter: InboundLinkRouter
        get() = testInboundLinkRouter ?: defaultInboundLinkRouter

    private var testLegalRepository: LegalRepository? = null
    private val defaultLegalRepository: LegalRepository by lazy {
        LegalRepository.create(this)
    }
    val legalRepository: LegalRepository
        get() = testLegalRepository ?: defaultLegalRepository

    val imageLoader: Thi360ImageLoader by lazy {
        Thi360ImageLoader.create(
            context = this,
            apiBaseUrl = AppEnvironment.apiBaseUrl,
            sessionStack = AppSessionContainer.get(this),
            sessionCleanup = sessionCleanup,
        )
    }

    val catalogOptionsCache: CatalogOptionsCache
        get() = AppSessionContainer.get(this).catalogOptionsCache

    override fun newImageLoader(context: PlatformContext): ImageLoader = imageLoader.imageLoader

    private var testAppearanceRepository: AppearanceRepository? = null
    private val defaultAppearanceRepository: AppearanceRepository by lazy {
        AppearanceRepository.create(
            context = this,
            apiErrorCodes = AppSessionContainer.get(this).apiErrorCodes,
        )
    }
    val appearanceRepository: AppearanceRepository
        get() = testAppearanceRepository ?: defaultAppearanceRepository

    private var testAppUpdateController: AppUpdateController? = null
    private val defaultAppUpdateController: AppUpdateController by lazy {
        val stack = AppSessionContainer.get(this)
        AppUpdateController(
            currentBuild = resolveCurrentBuildCode(),
            isDebugBuild = BuildConfig.DEBUG,
            policyGateway = OpenApiAppUpdatePolicyGateway.fromSessionStack(stack),
            snoozeStore = AppPreferencesUpdateSnoozeStore(preferencesRepository),
            errorCodes = stack.apiErrorCodes.events,
        )
    }
    val appUpdateController: AppUpdateController
        get() = testAppUpdateController ?: defaultAppUpdateController

    private var testBiometricController: BiometricController? = null
    private val defaultBiometricController: BiometricController by lazy {
        BiometricController(
            availabilityChecker = AndroidBiometricAvailabilityChecker(this),
            vault = KeystoreBiometricVault.create(this),
            promptMemoryStore = DataStoreBiometricPromptMemoryStore.create(this),
        )
    }
    val biometricController: BiometricController
        get() = testBiometricController ?: defaultBiometricController

    @Volatile
    private var currentLocaleForPush: AppLocale = AppLocale.Default

    private var testPushRuntime: PushRuntime? = null
    private val defaultPushRuntime: PushRuntime by lazy {
        PushRuntime.create(
            context = this,
            localeProvider = { currentLocaleForPush },
        )
    }
    val pushRuntime: PushRuntime
        get() = testPushRuntime ?: defaultPushRuntime

    fun updateLocaleForPush(locale: AppLocale) {
        currentLocaleForPush = locale
    }

    override fun onCreate() {
        super.onCreate()
        PushNotificationChannel.ensureCreated(this)
        FirebaseInitializer().initializeIfEnabled(this)
        runBlocking(Dispatchers.IO) {
            sessionCleanup.onAppStart()
        }
    }

    private fun resolveCurrentBuildCode(): Long = runCatching {
        val packageInfo = packageManager.getPackageInfo(packageName, 0)
        PackageInfoCompat.getLongVersionCode(packageInfo)
    }.getOrElse { BuildConfig.VERSION_CODE.toLong() }

    @VisibleForTesting
    internal fun setTestOverrides(
        appearanceRepository: AppearanceRepository? = null,
        biometricController: BiometricController? = null,
        connectivityMonitor: ConnectivityMonitor? = null,
        inboundLinkRouter: InboundLinkRouter? = null,
        legalRepository: LegalRepository? = null,
        pushRuntime: PushRuntime? = null,
        appUpdateController: AppUpdateController? = null,
    ) {
        testAppearanceRepository = appearanceRepository
        testBiometricController = biometricController
        testConnectivityMonitor = connectivityMonitor
        testInboundLinkRouter = inboundLinkRouter
        testLegalRepository = legalRepository
        testPushRuntime = pushRuntime
        testAppUpdateController = appUpdateController
    }
}
