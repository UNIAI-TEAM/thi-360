package vn.unicom.thi360.core.session

import android.content.Context
import androidx.annotation.VisibleForTesting
import java.util.concurrent.atomic.AtomicReference
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.AppEnvironment
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.Thi360SessionStack
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.realtime.RealtimeHub
import vn.unicom.thi360.core.storage.KeystoreTokenStore

object AppSessionContainer {
    private val currentLocale = AtomicReference(AppLocale.Default)
    private val attachedActivityHubs = LinkedHashMap<String, RealtimeHub>()
    private val foregroundActivityHubs = LinkedHashMap<String, RealtimeHub>()

    @Volatile
    private var cachedAppContext: Context? = null

    @Volatile
    private var stack: Thi360SessionStack? = null

    fun setLocale(locale: AppLocale) {
        currentLocale.set(locale)
    }

    fun currentRealtimeHubOrNull(): RealtimeHub? = synchronized(this) {
        val currentHub = stack?.realtimeHub ?: return@synchronized null
        if (attachedActivityHubs.values.any { it === currentHub }) currentHub else null
    }

    internal fun onActivityAttached(ownerId: String, hub: RealtimeHub) {
        synchronized(this) {
            attachedActivityHubs[ownerId] = hub
        }
    }

    internal fun onActivityStarted(ownerId: String, hub: RealtimeHub) {
        val becameForeground = synchronized(this) {
            attachedActivityHubs[ownerId] = hub
            val wasForeground = foregroundActivityHubs.values.any { it === hub }
            foregroundActivityHubs[ownerId] = hub
            !wasForeground
        }
        if (becameForeground) {
            hub.onForeground()
        }
    }

    internal fun onActivityStopped(ownerId: String) {
        val hubToBackground = synchronized(this) {
            val hub = foregroundActivityHubs.remove(ownerId) ?: return@synchronized null
            if (foregroundActivityHubs.values.none { it === hub }) hub else null
        }
        hubToBackground?.onBackground()
    }

    internal fun onActivityDetached(ownerId: String, notifyBackground: Boolean = true) {
        val hubToBackground = synchronized(this) {
            attachedActivityHubs.remove(ownerId)
            val hub = foregroundActivityHubs.remove(ownerId) ?: return@synchronized null
            if (notifyBackground && foregroundActivityHubs.values.none { it === hub }) hub else null
        }
        hubToBackground?.onBackground()
    }

    fun get(context: Context): Thi360SessionStack {
        val appContext = context.applicationContext
        val existing = stack
        if (existing != null && cachedAppContext === appContext) {
            return existing
        }
        return synchronized(this) {
            val current = stack
            if (current != null && cachedAppContext === appContext) {
                current
            } else {
                val previousHub = current?.realtimeHub
                if (previousHub != null) {
                    attachedActivityHubs.entries.removeAll { it.value === previousHub }
                    foregroundActivityHubs.entries.removeAll { it.value === previousHub }
                }
                val tokenStore = KeystoreTokenStore.create(appContext)
                val app = appContext as? Thi360Application
                val biometricController = app?.biometricController
                val sessionCleanup = app?.sessionCleanup
                val startLocked = biometricController?.shouldStartLocked(
                    hasStoredSession = tokenStore.read() != null,
                ) ?: false
                Thi360ApiFactory.createSessionStack(
                    baseUrl = AppEnvironment.apiBaseUrl,
                    environment = AppEnvironment.environment,
                    tokenStore = tokenStore,
                    localeProvider = { currentLocale.get() },
                    onSessionCleared = { biometricController?.clearForSessionEnd() },
                    startLocked = startLocked,
                    sessionCleanup = sessionCleanup,
                ).also {
                    cachedAppContext = appContext
                    stack = it
                }
            }
        }
    }

    @VisibleForTesting
    internal fun setTestStack(context: Context, testStack: Thi360SessionStack?) {
        synchronized(this) {
            val previousHub = stack?.realtimeHub
            if (previousHub != null && previousHub !== testStack?.realtimeHub) {
                attachedActivityHubs.entries.removeAll { it.value === previousHub }
                foregroundActivityHubs.entries.removeAll { it.value === previousHub }
            }
            if (testStack == null) {
                attachedActivityHubs.clear()
                foregroundActivityHubs.clear()
            }
            cachedAppContext = if (testStack != null) context.applicationContext else null
            stack = testStack
        }
    }
}
