package vn.unicom.thi360.core.session

import android.content.Context
import androidx.annotation.VisibleForTesting
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicReference
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.AppEnvironment
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.Thi360SessionStack
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.realtime.RealtimeHub
import vn.unicom.thi360.core.storage.KeystoreTokenStore

object AppSessionContainer {
    private class OwnerEntry(
        val ref: WeakReference<Any>,
        val hub: RealtimeHub,
    )

    private val currentLocale = AtomicReference(AppLocale.Default)
    private val attachedActivityHubs = ArrayList<OwnerEntry>()
    private val foregroundActivityHubs = ArrayList<OwnerEntry>()

    @Volatile
    private var cachedAppContext: Context? = null

    @Volatile
    private var stack: Thi360SessionStack? = null

    fun setLocale(locale: AppLocale) {
        currentLocale.set(locale)
    }

    fun currentRealtimeHubOrNull(): RealtimeHub? {
        val hubsToBackground: List<RealtimeHub>
        val result = synchronized(this) {
            hubsToBackground = pruneDeadOwnersLocked()
            val currentHub = stack?.realtimeHub ?: return@synchronized null
            if (hasLiveOwnerLocked(attachedActivityHubs, currentHub)) currentHub else null
        }
        hubsToBackground.forEach { it.onBackground() }
        return result
    }

    internal fun onActivityAttached(owner: Any, hub: RealtimeHub) {
        val hubsToBackground = synchronized(this) {
            val pruned = pruneDeadOwnersLocked()
            putOwnerLocked(attachedActivityHubs, owner, hub)
            pruned
        }
        hubsToBackground.forEach { it.onBackground() }
    }

    internal fun onActivityStarted(owner: Any, hub: RealtimeHub) {
        val becameForeground: Boolean
        val hubsToBackground: List<RealtimeHub>
        synchronized(this) {
            hubsToBackground = pruneDeadOwnersLocked().filter { it !== hub }
            putOwnerLocked(attachedActivityHubs, owner, hub)
            val wasForeground = hasLiveOwnerLocked(foregroundActivityHubs, hub)
            putOwnerLocked(foregroundActivityHubs, owner, hub)
            becameForeground = !wasForeground
        }
        hubsToBackground.forEach { it.onBackground() }
        if (becameForeground) {
            hub.onForeground()
        }
    }

    internal fun onActivityStopped(owner: Any) {
        val hubsToBackground = synchronized(this) {
            val toBackground = pruneDeadOwnersLocked().toMutableList()
            val hub = removeOwnerLocked(foregroundActivityHubs, owner)
                ?: findHubLocked(attachedActivityHubs, owner)
            if (hub != null && !hasLiveOwnerLocked(foregroundActivityHubs, hub) && toBackground.none { it === hub }) {
                toBackground.add(hub)
            }
            toBackground
        }
        hubsToBackground.forEach { it.onBackground() }
    }

    internal fun onActivityDetached(owner: Any, notifyBackground: Boolean = true) {
        val hubsToBackground = synchronized(this) {
            val toBackground = pruneDeadOwnersLocked().toMutableList()
            val removedAttachedHub = removeOwnerLocked(attachedActivityHubs, owner)
            val removedForegroundHub = removeOwnerLocked(foregroundActivityHubs, owner)
            if (notifyBackground) {
                val targetHub = removedForegroundHub ?: removedAttachedHub
                val shouldBackground = targetHub != null &&
                    !hasLiveOwnerLocked(foregroundActivityHubs, targetHub)
                if (shouldBackground && toBackground.none { it === targetHub }) {
                    toBackground.add(targetHub)
                }
            }
            toBackground
        }
        hubsToBackground.forEach { it.onBackground() }
    }

    private fun pruneDeadOwnersLocked(): List<RealtimeHub> {
        attachedActivityHubs.removeAll { it.ref.get() == null }
        val orphanedForegroundHubs = ArrayList<RealtimeHub>()
        val iter = foregroundActivityHubs.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.ref.get() == null) {
                iter.remove()
                if (orphanedForegroundHubs.none { it === entry.hub }) {
                    orphanedForegroundHubs.add(entry.hub)
                }
            }
        }
        return orphanedForegroundHubs.filter { hub -> !hasLiveOwnerLocked(foregroundActivityHubs, hub) }
    }

    private fun putOwnerLocked(entries: MutableList<OwnerEntry>, owner: Any, hub: RealtimeHub) {
        entries.removeAll { it.ref.get() === owner }
        entries.add(OwnerEntry(WeakReference(owner), hub))
    }

    private fun removeOwnerLocked(entries: MutableList<OwnerEntry>, owner: Any): RealtimeHub? {
        var removed: RealtimeHub? = null
        val iter = entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.ref.get() === owner) {
                removed = entry.hub
                iter.remove()
            }
        }
        return removed
    }

    private fun findHubLocked(entries: List<OwnerEntry>, owner: Any): RealtimeHub? =
        entries.firstOrNull { it.ref.get() === owner }?.hub

    private fun hasLiveOwnerLocked(entries: List<OwnerEntry>, hub: RealtimeHub): Boolean =
        entries.any { it.hub === hub && it.ref.get() != null }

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
                    attachedActivityHubs.removeAll { it.hub === previousHub }
                    foregroundActivityHubs.removeAll { it.hub === previousHub }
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
                    realtimeInitiallyForeground = false,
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
                attachedActivityHubs.removeAll { it.hub === previousHub }
                foregroundActivityHubs.removeAll { it.hub === previousHub }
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
