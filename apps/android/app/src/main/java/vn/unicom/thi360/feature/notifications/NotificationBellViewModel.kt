package vn.unicom.thi360.feature.notifications

import androidx.compose.runtime.Immutable
import java.io.Closeable
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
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
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.RealtimeHub
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.realtime.SyncGate
import vn.unicom.thi360.core.realtime.SyncReason
import vn.unicom.thi360.core.realtime.effectiveIntervalMillis
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.toLoadFailed

@Immutable
data class NotificationListData(
    val items: List<NotificationItem>,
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
    private val realtimeHub: RealtimeHub? = AppSessionContainer.currentRealtimeHubOrNull(),
) : Closeable {
    private val _state = MutableStateFlow(NotificationBellState())
    val state: StateFlow<NotificationBellState> = _state.asStateFlow()

    private var pollJob: Job? = null
    private var listJob: Job? = null
    private var loadMoreJob: Job? = null
    private var markAllJob: Job? = null
    private var hubObserverJob: Job? = null
    private var hubSubscription: Closeable? = null
    private var unreadSyncGate: SyncGate? = null
    private val mutationJobs = Collections.synchronizedSet(mutableSetOf<Job>())
    private val readIdsLock = Any()
    private val inFlightReadIds = mutableSetOf<UUID>()
    private val confirmedReadIds = mutableSetOf<UUID>()
    private val unreadMutationVersion = AtomicLong(0L)
    private val lastMarkAllVersion = AtomicLong(0L)
    private val accountEpoch = AtomicLong(0L)
    private val syncSeq = AtomicLong(0L)
    private val unreadResponseSeq = AtomicLong(0L)
    private val inFlightMarkReads = AtomicInteger(0)
    private val pendingUnreadSync = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private var isForeground: Boolean = true
    private var pollingActive: Boolean = false

    fun startUnreadPolling() {
        pollingActive = true
        if (!isForeground) return
        if (realtimeHub?.sessionStopped?.value == true) {
            stopUnreadPolling()
            return
        }
        if (pollJob?.isActive == true) return
        attachHubIfNeeded()
        launchUnreadLoop()
    }

    fun stopUnreadPolling() {
        pollingActive = false
        detachHub()
        pollJob?.cancel()
        pollJob = null
    }

    fun onBackground() {
        isForeground = false
        detachHub()
        pollJob?.cancel()
        pollJob = null
    }

    fun onForeground() {
        isForeground = true
        if (!pollingActive) return
        if (realtimeHub?.sessionStopped?.value == true) {
            stopUnreadPolling()
            return
        }
        detachHub()
        pollJob?.cancel()
        attachHubIfNeeded()
        launchUnreadLoop()
    }

    private fun ensureUnreadSyncGate(): SyncGate {
        val existing = unreadSyncGate
        if (existing != null) return existing
        return SyncGate(
            scope = scope,
            isActive = { !closed.get() },
            onLoad = { _, _ -> fetchUnreadCountOnce(recordPendingIfBusy = true) },
        ).also { unreadSyncGate = it }
    }

    private fun attachHubIfNeeded() {
        val hub = realtimeHub ?: return
        if (hubSubscription != null) return
        val gate = ensureUnreadSyncGate()
        hubSubscription = hub.subscribe(
            topic = RealtimeTopic.LEARNER_BELL,
            key = null,
        ) { reasons ->
            if (!closed.get() && pollingActive && isForeground) {
                gate.request(reasons)
            }
        }
        hubObserverJob = scope.launch {
            hub.sessionStopped.collect { stopped ->
                if (stopped) {
                    stopUnreadPolling()
                }
            }
        }
    }

    private fun detachHub() {
        hubSubscription?.close()
        hubSubscription = null
        hubObserverJob?.cancel()
        hubObserverJob = null
    }

    private fun launchUnreadLoop() {
        pollJob = scope.launch {
            fetchUnreadCountOnce()
            while (pollingActive && isForeground && !closed.get()) {
                val health = realtimeHub?.health?.value ?: Health.Idle
                val delayMs = effectiveIntervalMillis(pollIntervalMillis, health)
                delay(delayMs)
                if (!pollingActive || !isForeground || closed.get()) return@launch
                fetchUnreadCountOnce()
            }
        }
    }

    fun refreshUnreadCount() {
        if (closed.get()) return
        ensureUnreadSyncGate().request(SyncReason.PUSH)
    }

    fun loadNotifications() {
        listJob?.cancel()
        loadMoreJob?.cancel()
        val epoch = accountEpoch.get()
        val loadVersion = unreadMutationVersion.get()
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
                    if (accountEpoch.get() != epoch) return@launch
                    syncSeq.incrementAndGet()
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
                    fetchUnreadCountOnce(expectedVersion = loadVersion)
                }

                is ApiResult.HttpFailure -> {
                    if (accountEpoch.get() == epoch) {
                        _state.update { it.copy(listState = outcome.toLoadFailed()) }
                    }
                }

                is ApiResult.NetworkFailure -> {
                    if (accountEpoch.get() == epoch) {
                        _state.update {
                            it.copy(listState = outcome.toLoadFailed(isOnline = connectivityMonitor.online.value))
                        }
                    }
                }
            }
        }
    }

    fun loadMore() {
        val current = (_state.value.listState as? LoadState.Loaded)?.value ?: return
        if (!current.hasMore || _state.value.isLoadingMore) return
        if (!connectivityMonitor.online.value) return

        val epoch = accountEpoch.get()
        val nextPage = current.page + 1
        _state.update { it.copy(isLoadingMore = true) }
        loadMoreJob = scope.launch {
            try {
                when (val outcome = repository.list(page = nextPage, size = NotificationRepository.DEFAULT_PAGE_SIZE)) {
                    is ApiResult.Success -> {
                        if (accountEpoch.get() != epoch) return@launch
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
                        if (accountEpoch.get() == epoch) {
                            _state.update { it.copy(isLoadingMore = false) }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
        }
    }

    fun markRead(notification: NotificationItem) {
        if (notification.readAt != null) return
        val epoch = accountEpoch.get()
        val accepted = synchronized(readIdsLock) {
            if (accountEpoch.get() != epoch ||
                notification.id in confirmedReadIds ||
                notification.id in inFlightReadIds
            ) {
                false
            } else {
                inFlightReadIds.add(notification.id)
                true
            }
        }
        if (!accepted) return

        val markedAt = nowProvider()
        val myVersion = unreadMutationVersion.incrementAndGet()
        inFlightMarkReads.incrementAndGet()
        val decrementedUnread = markLocalRead(notification.id, markedAt)

        val job = scope.launch {
            try {
                when (repository.markRead(notification.id)) {
                    is ApiResult.Success -> {
                        synchronized(readIdsLock) {
                            if (accountEpoch.get() == epoch) {
                                inFlightReadIds.remove(notification.id)
                                confirmedReadIds.add(notification.id)
                            }
                        }
                    }

                    is ApiResult.HttpFailure,
                    is ApiResult.NetworkFailure,
                    -> {
                        synchronized(readIdsLock) {
                            if (accountEpoch.get() == epoch) {
                                inFlightReadIds.remove(notification.id)
                            }
                        }
                        if (accountEpoch.get() == epoch) {
                            unreadMutationVersion.incrementAndGet()
                            if (lastMarkAllVersion.get() < myVersion) {
                                revertLocalRead(
                                    id = notification.id,
                                    expectedMarkedAt = markedAt,
                                    restoreUnread = decrementedUnread,
                                )
                            }
                            pendingUnreadSync.set(true)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
        }
        mutationJobs.add(job)
        job.invokeOnCompletion {
            mutationJobs.remove(job)
            synchronized(readIdsLock) {
                if (accountEpoch.get() == epoch) {
                    inFlightReadIds.remove(notification.id)
                }
            }
            onMarkReadCompleted()
        }
    }

    fun markAllRead() {
        if (_state.value.isMarkingAllRead || !_state.value.hasUnread) return
        if (!connectivityMonitor.online.value) return
        val epoch = accountEpoch.get()
        val startSyncSeq = syncSeq.get()
        unreadMutationVersion.incrementAndGet()
        _state.update { it.copy(isMarkingAllRead = true) }
        val job = scope.launch {
            try {
                when (repository.markAllRead()) {
                    is ApiResult.Success -> {
                        if (accountEpoch.get() != epoch) return@launch
                        if (syncSeq.get() != startSyncSeq) {
                            _state.update { it.copy(isMarkingAllRead = false) }
                            return@launch
                        }
                        val markAllVersion = unreadMutationVersion.incrementAndGet()
                        lastMarkAllVersion.set(markAllVersion)
                        val markedAt = nowProvider()
                        _state.update { current ->
                            val updatedList = when (val load = current.listState) {
                                is LoadState.Loaded -> LoadState.Loaded(
                                    load.value.copy(
                                        items = load.value.items.map { item ->
                                            if (item.readAt == null) item.withReadAt(markedAt) else item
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
                        if (accountEpoch.get() == epoch) {
                            _state.update { it.copy(isMarkingAllRead = false) }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
        }
        markAllJob = job
    }

    fun resetForAccountChange() {
        unreadMutationVersion.incrementAndGet()
        syncSeq.incrementAndGet()
        unreadResponseSeq.incrementAndGet()
        pendingUnreadSync.set(false)
        synchronized(readIdsLock) {
            accountEpoch.incrementAndGet()
            inFlightReadIds.clear()
            confirmedReadIds.clear()
        }
        unreadSyncGate?.close()
        unreadSyncGate = null
        stopUnreadPolling()
        listJob?.cancel()
        loadMoreJob?.cancel()
        markAllJob?.cancel()
        cancelMutationJobs()
        _state.value = NotificationBellState()
    }

    private fun onMarkReadCompleted() {
        val remaining = inFlightMarkReads.decrementAndGet()
        if (remaining == 0 && !closed.get() && pendingUnreadSync.compareAndSet(true, false)) {
            ensureUnreadSyncGate().request(SyncReason.PUSH)
        }
    }

    private suspend fun fetchUnreadCountOnce(
        expectedVersion: Long = unreadMutationVersion.get(),
        recordPendingIfBusy: Boolean = false,
    ) {
        if (!connectivityMonitor.online.value) return
        val epoch = accountEpoch.get()
        if (inFlightMarkReads.get() > 0 || unreadMutationVersion.get() != expectedVersion) {
            if (recordPendingIfBusy) {
                pendingUnreadSync.set(true)
            }
            return
        }
        val requestSeq = unreadResponseSeq.incrementAndGet()
        when (val outcome = repository.unreadCount()) {
            is ApiResult.Success -> {
                if (accountEpoch.get() != epoch || requestSeq != unreadResponseSeq.get()) {
                    return
                }
                if (inFlightMarkReads.get() == 0 && unreadMutationVersion.get() == expectedVersion) {
                    syncSeq.incrementAndGet()
                    _state.update { it.copy(unreadCount = outcome.data.count.coerceAtLeast(0L)) }
                } else if (recordPendingIfBusy) {
                    if (inFlightMarkReads.get() > 0) {
                        pendingUnreadSync.set(true)
                    } else {
                        fetchUnreadCountOnce(
                            expectedVersion = unreadMutationVersion.get(),
                            recordPendingIfBusy = false,
                        )
                    }
                }
            }

            is ApiResult.HttpFailure,
            is ApiResult.NetworkFailure,
            -> Unit
        }
    }

    private fun cancelMutationJobs() {
        val snapshot = synchronized(mutationJobs) { mutationJobs.toList() }
        snapshot.forEach { it.cancel() }
    }

    private fun markLocalRead(id: UUID, markedAt: OffsetDateTime): Boolean {
        var decrementedUnread = false
        _state.update { current ->
            val updatedList = when (val load = current.listState) {
                is LoadState.Loaded -> LoadState.Loaded(
                    load.value.copy(
                        items = load.value.items.map { item ->
                            if (item.id == id && item.readAt == null) item.withReadAt(markedAt) else item
                        },
                    ),
                )
                else -> load
            }
            decrementedUnread = current.unreadCount > 0L
            current.copy(
                unreadCount = (current.unreadCount - 1L).coerceAtLeast(0L),
                listState = updatedList,
            )
        }
        return decrementedUnread
    }

    private fun revertLocalRead(
        id: UUID,
        expectedMarkedAt: OffsetDateTime,
        restoreUnread: Boolean,
    ) {
        _state.update { current ->
            val updatedList = when (val load = current.listState) {
                is LoadState.Loaded -> LoadState.Loaded(
                    load.value.copy(
                        items = load.value.items.map { item ->
                            if (item.id == id && item.readAt == expectedMarkedAt) item.withReadAt(null) else item
                        },
                    ),
                )
                else -> load
            }
            current.copy(
                unreadCount = if (restoreUnread) current.unreadCount + 1L else current.unreadCount,
                listState = updatedList,
            )
        }
    }

    override fun close() {
        closed.set(true)
        pendingUnreadSync.set(false)
        unreadSyncGate?.close()
        unreadSyncGate = null
        stopUnreadPolling()
        listJob?.cancel()
        loadMoreJob?.cancel()
        markAllJob?.cancel()
        cancelMutationJobs()
    }

    companion object {
        const val DEFAULT_POLL_INTERVAL_MILLIS: Long = 60_000L
    }
}
