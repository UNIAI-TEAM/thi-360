package vn.unicom.thi360.feature.notifications

import androidx.compose.runtime.Immutable
import java.io.Closeable
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.ConnectivityMonitor
import vn.unicom.thi360.core.network.generated.model.StudentNotificationView
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.toLoadFailed

@Immutable
data class NotificationListData(
    val items: List<StudentNotificationView>,
    val page: Int,
    val totalPages: Int,
    val totalItems: Long,
) {
    val hasMore: Boolean
        get() = page + 1 < totalPages
}

@Immutable
data class NotificationBellState(
    val unreadCount: Long = 0L,
    val listState: LoadState<NotificationListData> = LoadState.Loading,
    val isLoadingMore: Boolean = false,
    val isMarkingAllRead: Boolean = false,
) {
    val unreadBadgeText: String?
        get() = NotificationFormat.formatUnreadBadge(unreadCount)

    val hasUnread: Boolean
        get() = unreadCount > 0L ||
            ((listState as? LoadState.Loaded)?.value?.items?.any { it.readAt == null } == true)
}

class NotificationBellViewModel(
    private val repository: NotificationRepository,
    private val connectivityMonitor: ConnectivityMonitor,
    private val scope: CoroutineScope,
    private val pollIntervalMillis: Long = DEFAULT_POLL_INTERVAL_MILLIS,
    private val nowProvider: () -> OffsetDateTime = { OffsetDateTime.now(ZoneOffset.UTC) },
) : Closeable {
    private val _state = MutableStateFlow(NotificationBellState())
    val state: StateFlow<NotificationBellState> = _state.asStateFlow()

    private var pollJob: Job? = null
    private var listJob: Job? = null
    private var loadMoreJob: Job? = null
    private var markAllJob: Job? = null
    private var isForeground: Boolean = true
    private var pollingActive: Boolean = false

    fun startUnreadPolling() {
        pollingActive = true
        if (!isForeground) return
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            fetchUnreadCountOnce()
            while (pollingActive && isForeground) {
                delay(pollIntervalMillis)
                if (!pollingActive || !isForeground) return@launch
                fetchUnreadCountOnce()
            }
        }
    }

    fun stopUnreadPolling() {
        pollingActive = false
        pollJob?.cancel()
        pollJob = null
    }

    fun onBackground() {
        isForeground = false
        pollJob?.cancel()
        pollJob = null
    }

    fun onForeground() {
        isForeground = true
        if (!pollingActive) return
        pollJob?.cancel()
        pollJob = scope.launch {
            fetchUnreadCountOnce()
            while (pollingActive && isForeground) {
                delay(pollIntervalMillis)
                if (!pollingActive || !isForeground) return@launch
                fetchUnreadCountOnce()
            }
        }
    }

    fun refreshUnreadCount() {
        scope.launch {
            fetchUnreadCountOnce()
        }
    }

    fun loadNotifications() {
        listJob?.cancel()
        loadMoreJob?.cancel()
        _state.update { it.copy(listState = LoadState.Loading, isLoadingMore = false) }
        listJob = scope.launch {
            if (!connectivityMonitor.online.value) {
                _state.update {
                    it.copy(listState = LoadState.Failed(kind = LoadFailureKind.Offline, canRetry = true))
                }
                return@launch
            }
            when (val outcome = repository.list(page = 0, size = NotificationRepository.DEFAULT_PAGE_SIZE)) {
                is ApiResult.Success -> {
                    val page = outcome.data
                    val nextListState = if (page.items.isEmpty()) {
                        LoadState.Empty
                    } else {
                        LoadState.Loaded(
                            NotificationListData(
                                items = page.items,
                                page = page.page,
                                totalPages = page.totalPages,
                                totalItems = page.totalItems,
                            ),
                        )
                    }
                    _state.update { it.copy(listState = nextListState) }
                    fetchUnreadCountOnce()
                }

                is ApiResult.HttpFailure -> {
                    _state.update { it.copy(listState = outcome.toLoadFailed()) }
                }

                is ApiResult.NetworkFailure -> {
                    _state.update {
                        it.copy(listState = outcome.toLoadFailed(isOnline = connectivityMonitor.online.value))
                    }
                }
            }
        }
    }

    fun loadMore() {
        val current = (_state.value.listState as? LoadState.Loaded)?.value ?: return
        if (!current.hasMore || _state.value.isLoadingMore) return
        if (!connectivityMonitor.online.value) return

        val nextPage = current.page + 1
        _state.update { it.copy(isLoadingMore = true) }
        loadMoreJob = scope.launch {
            try {
                when (val outcome = repository.list(page = nextPage, size = NotificationRepository.DEFAULT_PAGE_SIZE)) {
                    is ApiResult.Success -> {
                        val page = outcome.data
                        val existingIds = current.items.mapTo(HashSet()) { it.id }
                        val merged = current.items + page.items.filter { it.id !in existingIds }
                        _state.update {
                            it.copy(
                                listState = LoadState.Loaded(
                                    NotificationListData(
                                        items = merged,
                                        page = page.page,
                                        totalPages = page.totalPages,
                                        totalItems = page.totalItems,
                                    ),
                                ),
                                isLoadingMore = false,
                            )
                        }
                    }

                    is ApiResult.HttpFailure,
                    is ApiResult.NetworkFailure,
                    -> {
                        _state.update { it.copy(isLoadingMore = false) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
        }
    }

    fun markRead(notification: StudentNotificationView) {
        if (notification.readAt != null) return
        val markedAt = nowProvider()
        markLocalRead(notification.id, markedAt)
        scope.launch {
            repository.markRead(notification.id)
        }
    }

    fun markAllRead() {
        if (_state.value.isMarkingAllRead || !_state.value.hasUnread) return
        if (!connectivityMonitor.online.value) return
        _state.update { it.copy(isMarkingAllRead = true) }
        markAllJob = scope.launch {
            try {
                when (repository.markAllRead()) {
                    is ApiResult.Success -> {
                        val markedAt = nowProvider()
                        _state.update { current ->
                            val updatedList = when (val load = current.listState) {
                                is LoadState.Loaded -> LoadState.Loaded(
                                    load.value.copy(
                                        items = load.value.items.map { item ->
                                            if (item.readAt == null) item.copy(readAt = markedAt) else item
                                        },
                                    ),
                                )
                                else -> load
                            }
                            current.copy(
                                unreadCount = 0L,
                                listState = updatedList,
                                isMarkingAllRead = false,
                            )
                        }
                    }

                    is ApiResult.HttpFailure,
                    is ApiResult.NetworkFailure,
                    -> {
                        _state.update { it.copy(isMarkingAllRead = false) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
        }
    }

    fun resetForAccountChange() {
        stopUnreadPolling()
        listJob?.cancel()
        loadMoreJob?.cancel()
        markAllJob?.cancel()
        _state.value = NotificationBellState()
    }

    private suspend fun fetchUnreadCountOnce() {
        if (!connectivityMonitor.online.value) return
        when (val outcome = repository.unreadCount()) {
            is ApiResult.Success -> {
                _state.update { it.copy(unreadCount = outcome.data.count.coerceAtLeast(0L)) }
            }

            is ApiResult.HttpFailure,
            is ApiResult.NetworkFailure,
            -> Unit
        }
    }

    private fun markLocalRead(id: UUID, markedAt: OffsetDateTime) {
        _state.update { current ->
            val updatedList = when (val load = current.listState) {
                is LoadState.Loaded -> LoadState.Loaded(
                    load.value.copy(
                        items = load.value.items.map { item ->
                            if (item.id == id && item.readAt == null) item.copy(readAt = markedAt) else item
                        },
                    ),
                )
                else -> load
            }
            current.copy(
                unreadCount = (current.unreadCount - 1L).coerceAtLeast(0L),
                listState = updatedList,
            )
        }
    }

    override fun close() {
        stopUnreadPolling()
        listJob?.cancel()
        loadMoreJob?.cancel()
        markAllJob?.cancel()
    }

    companion object {
        const val DEFAULT_POLL_INTERVAL_MILLIS: Long = 60_000L
    }
}
