package vn.unicom.thi360.core.push

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import vn.unicom.thi360.BuildConfig
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SessionManager

class AndroidFcmTokenProvider(
    private val context: Context,
    private val firebaseInitializer: FirebaseInitializer,
) : PushTokenProvider {
    override suspend fun currentToken(): String? {
        if (!firebaseInitializer.initializeIfEnabled(context)) {
            return null
        }
        return suspendCancellableCoroutine { cont ->
            runCatching {
                FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                    if (!cont.isActive) return@addOnCompleteListener
                    val token = if (task.isSuccessful) task.result else null
                    cont.resume(token)
                }
            }.onFailure {
                if (cont.isActive) {
                    cont.resume(null)
                }
            }
        }
    }
}

class PushRuntime(
    val firebaseInitializer: FirebaseInitializer,
    val installationIdStore: InstallationIdStore,
    val permissionController: PushPermissionController,
    val registrationCoordinator: PushRegistrationCoordinator,
    private val onForegroundPushToHub: (() -> Unit)? = null,
) {
    private val _foregroundPushEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val foregroundPushEvents: SharedFlow<Unit> = _foregroundPushEvents.asSharedFlow()

    fun notifyForegroundPushReceived() {
        val hubNotifier = onForegroundPushToHub
        if (hubNotifier != null) {
            hubNotifier()
        } else {
            _foregroundPushEvents.tryEmit(Unit)
        }
    }

    suspend fun onNewToken(token: String) {
        registrationCoordinator.onNewToken(token)
    }

    suspend fun onColdStartOrForeground() {
        val result = permissionController.refresh()
        if (!firebaseInitializer.isPushEnabled) return
        if (result.wasGranted != result.isGranted) {
            registrationCoordinator.onPermissionChanged(result.isGranted)
        } else {
            registrationCoordinator.syncOnColdStartOrForeground()
        }
    }

    suspend fun onSessionActivated() {
        permissionController.refresh()
        if (!firebaseInitializer.isPushEnabled) return
        registrationCoordinator.onSessionActivated()
    }

    suspend fun onOsPermissionResult(granted: Boolean) {
        val result = permissionController.onOsPermissionResult(granted)
        if (!firebaseInitializer.isPushEnabled) return
        registrationCoordinator.onPermissionChanged(result.isGranted)
    }

    fun attachToSessionManager(sessionManager: SessionManager) {
        sessionManager.setBeforeLogoutHook {
            registrationCoordinator.unregisterForLogout()
        }
    }

    companion object {
        fun create(
            context: Context,
            localeProvider: () -> AppLocale,
        ): PushRuntime {
            val appContext = context.applicationContext
            val firebaseInitializer = FirebaseInitializer()
            val store = SharedPreferencesInstallationIdStore.create(appContext)
            val osAdapter = AndroidPushPermissionOsAdapter(appContext)
            val permissionController = PushPermissionController(
                pushEnabled = { firebaseInitializer.isPushEnabled },
                store = store,
                osAdapter = osAdapter,
            )
            val tokenProvider = AndroidFcmTokenProvider(
                context = appContext,
                firebaseInitializer = firebaseInitializer,
            )
            val coordinator = PushRegistrationCoordinator(
                pushEnabled = { firebaseInitializer.isPushEnabled },
                store = store,
                gateway = OpenApiPushDeviceGateway.fromSessionStack(AppSessionContainer.get(appContext)),
                tokenProvider = tokenProvider,
                sessionProvider = {
                    val stack = AppSessionContainer.get(appContext)
                    SessionIdentityResolver.fromTokens(stack.tokenStore.read())
                },
                permissionGrantedProvider = { permissionController.refresh().isGranted },
                appLocaleProvider = {
                    when (localeProvider()) {
                        AppLocale.VI -> "vi"
                        AppLocale.EN -> "en"
                    }
                },
                appVersionProvider = { BuildConfig.VERSION_NAME },
            )
            return PushRuntime(
                firebaseInitializer = firebaseInitializer,
                installationIdStore = store,
                permissionController = permissionController,
                registrationCoordinator = coordinator,
                onForegroundPushToHub = { AppSessionContainer.get(appContext).realtimeHub.notifyPush() },
            )
        }
    }
}
