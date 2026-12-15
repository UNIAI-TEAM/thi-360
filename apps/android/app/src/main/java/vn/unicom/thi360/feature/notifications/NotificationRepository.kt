package vn.unicom.thi360.feature.notifications

import java.io.IOException
import java.util.UUID
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.ConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360SessionStack
import vn.unicom.thi360.core.network.generated.api.MyNotificationsApi
import vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView
import vn.unicom.thi360.core.network.generated.model.UnreadNotificationCountResponse
import vn.unicom.thi360.core.network.safeApiCall
import vn.unicom.thi360.core.network.safeEmptyApiCall
import vn.unicom.thi360.core.session.SessionCleanup
import vn.unicom.thi360.core.session.SessionManager
import vn.unicom.thi360.core.session.SessionState

interface NotificationGateway {
    suspend fun getUnreadCount(): ApiResult<UnreadNotificationCountResponse>
    suspend fun list(page: Int, size: Int): ApiResult<PageResponseStudentNotificationView>
    suspend fun getById(id: UUID): ApiResult<NotificationItem>
    suspend fun markRead(id: UUID): ApiResult<Unit>
    suspend fun markAllRead(): ApiResult<Unit>
}

class MissingPrincipalException : IOException("Missing expected principal for mark-all-read")

class OpenApiNotificationGateway(
    private val api: MyNotificationsApi,
    private val principalProvider: suspend () -> String? = { null },
) : NotificationGateway {
    override suspend fun getUnreadCount(): ApiResult<UnreadNotificationCountResponse> =
        safeApiCall { api.getMyUnreadNotificationCount(supports = SUPPORTED_KINDS) }

    override suspend fun list(page: Int, size: Int): ApiResult<PageResponseStudentNotificationView> =
        safeApiCall { api.listMyNotifications(page = page, size = size, supports = SUPPORTED_KINDS) }

    override suspend fun getById(id: UUID): ApiResult<NotificationItem> =
        safeApiCall { api.getMyNotification(id) }

    override suspend fun markRead(id: UUID): ApiResult<Unit> =
        safeEmptyApiCall { api.markMyNotificationRead(id) }

    override suspend fun markAllRead(): ApiResult<Unit> {
        val principal = principalProvider()?.trim()?.takeIf { it.isNotEmpty() }
            ?: return ApiResult.NetworkFailure(MissingPrincipalException())
        return safeEmptyApiCall {
            api.markAllMyNotificationsRead(
                supports = SUPPORTED_KINDS,
                expectedPrincipal = principal,
            )
        }
    }

    companion object {
        val SUPPORTED_KINDS: List<String> = listOf("ANNOUNCEMENT")
    }
}

class NotificationRepository(
    private val gateway: NotificationGateway,
) {
    suspend fun unreadCount(): ApiResult<UnreadNotificationCountResponse> =
        gateway.getUnreadCount()

    suspend fun list(page: Int = 0, size: Int = DEFAULT_PAGE_SIZE): ApiResult<PageResponseStudentNotificationView> =
        gateway.list(page = page, size = size)

    suspend fun getById(id: UUID): ApiResult<NotificationItem> =
        gateway.getById(id)

    suspend fun markRead(id: UUID): ApiResult<Unit> =
        gateway.markRead(id)

    suspend fun markAllRead(): ApiResult<Unit> =
        gateway.markAllRead()

    companion object {
        const val DEFAULT_PAGE_SIZE: Int = 20

        fun fromSessionStack(sessionStack: Thi360SessionStack): NotificationRepository =
            NotificationRepository(
                gateway = OpenApiNotificationGateway(
                    api = sessionStack.authenticatedService(MyNotificationsApi::class.java),
                    principalProvider = {
                        sessionStack.principalStore.current()
                            ?: sessionStack.sessionManager.ensurePrincipalResolved()
                    },
                ),
            )
    }
}

class NotificationSessionMemory(
    sessionStack: Thi360SessionStack,
    connectivityMonitor: ConnectivityMonitor,
) {
    private val sessionManager = sessionStack.sessionManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val repository: NotificationRepository = NotificationRepository.fromSessionStack(sessionStack)
    val viewModel: NotificationBellViewModel = NotificationBellViewModel(
        repository = repository,
        connectivityMonitor = connectivityMonitor,
        scope = scope,
        realtimeHub = sessionStack.realtimeHub,
    )

    private val cachedAnnouncements = ConcurrentHashMap<UUID, NotificationItem.Announcement>()
    private val _showUnavailableBanner = MutableStateFlow(false)
    val showUnavailableBanner: StateFlow<Boolean> = _showUnavailableBanner.asStateFlow()

    private var lastGeneration: Long = sessionManager.sessionGeneration.value
    private var lastAccountId: String? = sessionManager.currentAccountIdOrNull()

    fun cacheAnnouncement(item: NotificationItem.Announcement) {
        cachedAnnouncements[item.id] = item
    }

    fun getCachedAnnouncement(id: UUID): NotificationItem.Announcement? =
        cachedAnnouncements[id]

    fun triggerUnavailableBanner() {
        _showUnavailableBanner.value = true
    }

    fun dismissUnavailableBanner() {
        _showUnavailableBanner.value = false
    }

    fun syncAccountScope() {
        val currentGeneration = sessionManager.sessionGeneration.value
        val currentAccount = sessionManager.currentAccountIdOrNull()
        val isSignedOut = sessionManager.state.value is SessionState.SignedOut
        if (isSignedOut || currentGeneration != lastGeneration || currentAccount != lastAccountId) {
            lastGeneration = currentGeneration
            lastAccountId = currentAccount
            cachedAnnouncements.clear()
            _showUnavailableBanner.value = false
            viewModel.resetForAccountChange()
        }
    }

    fun close() {
        cachedAnnouncements.clear()
        viewModel.close()
        scope.cancel()
    }

    companion object {
        private val cache = WeakHashMap<SessionManager, NotificationSessionMemory>()
        private val registeredCleanups = WeakHashMap<SessionCleanup, Boolean>()

        fun forSession(
            sessionStack: Thi360SessionStack,
            connectivityMonitor: ConnectivityMonitor,
            sessionCleanup: SessionCleanup? = null,
        ): NotificationSessionMemory = synchronized(cache) {
            val manager = sessionStack.sessionManager
            val existing = cache[manager]
            if (existing != null) {
                existing.syncAccountScope()
                return@synchronized existing
            }
            val created = NotificationSessionMemory(
                sessionStack = sessionStack,
                connectivityMonitor = connectivityMonitor,
            )
            cache[manager] = created
            if (sessionCleanup != null && registeredCleanups[sessionCleanup] != true) {
                registeredCleanups[sessionCleanup] = true
                sessionCleanup.register {
                    synchronized(cache) {
                        cache.values.forEach {
                            it.cachedAnnouncements.clear()
                            it._showUnavailableBanner.value = false
                            it.viewModel.resetForAccountChange()
                        }
                    }
                }
            }
            created
        }

        internal fun clearAllForTesting() {
            synchronized(cache) {
                cache.values.forEach { it.close() }
                cache.clear()
            }
        }
    }
}
