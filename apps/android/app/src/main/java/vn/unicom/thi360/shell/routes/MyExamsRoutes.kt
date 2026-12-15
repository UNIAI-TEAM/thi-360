package vn.unicom.thi360.shell.routes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import vn.unicom.thi360.R
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.AppEnvironment
import vn.unicom.thi360.core.config.SupportContact
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.ui.Thi360AnimatedSnackbarHost
import vn.unicom.thi360.feature.history.HistoryScreen
import vn.unicom.thi360.feature.myexams.MoreExamsLink
import vn.unicom.thi360.feature.myexams.MoreExamsOpenResult
import vn.unicom.thi360.feature.myexams.MyExamsScreen
import vn.unicom.thi360.feature.myexams.MyExamsSessionMemory
import vn.unicom.thi360.feature.myexams.NavigationClickGuard
import vn.unicom.thi360.feature.myexams.resolveGreetingName
import vn.unicom.thi360.feature.notifications.AndroidExternalBrowserOpener
import vn.unicom.thi360.feature.notifications.AnnouncementDetailScreen
import vn.unicom.thi360.feature.notifications.AnnouncementDetailUiState
import vn.unicom.thi360.feature.notifications.AnnouncementExamLink
import vn.unicom.thi360.feature.notifications.ExternalBrowserOpener
import vn.unicom.thi360.feature.notifications.NotificationBellViewModel
import vn.unicom.thi360.feature.notifications.NotificationItem
import vn.unicom.thi360.feature.notifications.NotificationSessionMemory
import vn.unicom.thi360.feature.notifications.NotificationsScreen
import vn.unicom.thi360.shell.Destination

internal val LocalSupportContactOverride = staticCompositionLocalOf<SupportContact?> { null }
internal val LocalMyExamsClockOverride = staticCompositionLocalOf<(() -> Long)?> { null }
val LocalNotificationsViewModelOverride = staticCompositionLocalOf<NotificationBellViewModel?> { null }
val LocalExternalBrowserOpenerOverride = staticCompositionLocalOf<ExternalBrowserOpener?> { null }

fun NavGraphBuilder.myExamsGraph(
    tab: Destination,
    navigator: AppNavigator,
    showCompactBrandHeader: Boolean = false,
) {
    if (tab == Destination.MyExams) {
        composable(AppRoute.tabRoute(tab, AppRoute.MY_EXAMS_PATH)) {
            MyExamsRoute(
                navigator = navigator,
                showCompactBrandHeader = showCompactBrandHeader,
            )
        }
        composable(AppRoute.tabRoute(tab, AppRoute.NOTIFICATIONS_PATH)) {
            NotificationsRoute(navigator = navigator)
        }
        composable(
            route = AppRoute.tabRoute(tab, AppRoute.ANNOUNCEMENT_DETAIL_PATTERN),
            arguments = listOf(
                navArgument(AppRoute.ARG_NOTIFICATION_ID) {
                    type = NavType.StringType
                },
            ),
        ) { backStackEntry ->
            val rawId = backStackEntry.arguments?.getString(AppRoute.ARG_NOTIFICATION_ID).orEmpty()
            val notificationId = AppRoute.decodeSegment(rawId) ?: rawId
            AnnouncementDetailRoute(
                notificationId = notificationId,
                navigator = navigator,
            )
        }
    }

    if (tab == Destination.History) {
        composable(
            route = AppRoute.tabRoute(tab, AppRoute.HISTORY_PATTERN),
            arguments = listOf(
                navArgument(AppRoute.ARG_RESET_FILTERS) {
                    type = NavType.BoolType
                    defaultValue = false
                },
            ),
        ) { backStackEntry ->
            HistoryRoute(
                backStackEntry = backStackEntry,
                navigator = navigator,
                showCompactBrandHeader = showCompactBrandHeader,
            )
        }
    }
}

@Composable
private fun MyExamsRoute(
    navigator: AppNavigator,
    showCompactBrandHeader: Boolean,
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? Thi360Application }
    val sessionStack = remember(context) { AppSessionContainer.get(context) }
    val connectivityMonitor = remember(app) {
        app?.connectivityMonitor ?: MutableConnectivityMonitor(initialOnline = true)
    }
    val clockOverride = LocalMyExamsClockOverride.current
    val memory = remember(sessionStack, connectivityMonitor, clockOverride) {
        MyExamsSessionMemory.forSession(
            sessionStack = sessionStack,
            connectivityMonitor = connectivityMonitor,
            sessionCleanup = app?.sessionCleanup,
            wallClockMillis = clockOverride ?: System::currentTimeMillis,
        )
    }
    val supportContact = LocalSupportContactOverride.current ?: AppEnvironment.supportContact

    val sessionState by sessionStack.sessionManager.state.collectAsStateWithLifecycle()
    val isActiveSession = sessionState is SessionState.Active
    val sessionGeneration by sessionStack.sessionManager.sessionGeneration.collectAsStateWithLifecycle()
    val reloadCounters by navigator.reloadCounters.collectAsStateWithLifecycle()
    val myExamsReloadCounter = reloadCounters[Destination.MyExams] ?: 0L
    val feedState by memory.myExamsFeed.state.collectAsStateWithLifecycle()
    val greetingIdentity by memory.greetingIdentity.collectAsStateWithLifecycle()
    val notificationsOverride = LocalNotificationsViewModelOverride.current
    val notificationsMemory = remember(sessionStack, connectivityMonitor, app, notificationsOverride) {
        if (notificationsOverride == null) {
            NotificationSessionMemory.forSession(
                sessionStack = sessionStack,
                connectivityMonitor = connectivityMonitor,
                sessionCleanup = app?.sessionCleanup,
            )
        } else {
            null
        }
    }
    val notificationsVm = notificationsOverride ?: notificationsMemory?.viewModel
    val notificationsState = notificationsVm?.state?.collectAsStateWithLifecycle()?.value
    val clickGuard = remember(clockOverride) {
        clockOverride?.let { NavigationClickGuard(clockMillis = it) } ?: NavigationClickGuard()
    }
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var messageJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(memory, notificationsMemory, notificationsVm, isActiveSession, sessionGeneration, myExamsReloadCounter) {
        memory.syncAccountScope()
        notificationsMemory?.syncAccountScope()
        if (isActiveSession) {
            memory.ensureGreetingIdentityLoaded()
            memory.myExamsFeed.onAppear()
            notificationsVm?.startUnreadPolling()
        } else {
            notificationsVm?.stopUnreadPolling()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, notificationsVm) {
        if (notificationsVm == null) {
            onDispose {}
        } else {
            var wasStopped = false
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> {
                        wasStopped = true
                        notificationsVm.onBackground()
                    }
                    Lifecycle.Event.ON_START -> {
                        if (wasStopped) {
                            wasStopped = false
                            notificationsVm.onForeground()
                        }
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                notificationsVm.stopUnreadPolling()
            }
        }
    }

    val greetingName = resolveGreetingName(
        fullName = greetingIdentity.fullName,
        username = greetingIdentity.username ?: (sessionState as? SessionState.Active)?.username,
    )

    val openMoreExams: () -> Unit = {
        val messageRes = when (
            MoreExamsLink.open(
                context = context,
                webBaseUrl = AppEnvironment.webBaseUrl,
                online = connectivityMonitor.online.value,
            )
        ) {
            MoreExamsOpenResult.Opened -> null
            MoreExamsOpenResult.Offline -> R.string.home_moreExams_offline
            MoreExamsOpenResult.OpenFailed -> R.string.home_moreExams_openFailed
        }
        if (messageRes != null) {
            messageJob?.cancel()
            messageJob = scope.launch { snackbarHostState.showSnackbar(resources.getString(messageRes)) }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        MyExamsScreen(
            feedState = feedState,
            greetingName = greetingName,
            supportContact = supportContact,
            showCompactBrandHeader = showCompactBrandHeader,
            onPullToRefresh = {
                if (sessionState is SessionState.Active) {
                    memory.myExamsFeed.pullToRefresh()
                }
            },
            onRetry = {
                if (sessionState is SessionState.Active) {
                    memory.myExamsFeed.retry()
                }
            },
            onOpenMoreExams = openMoreExams,
            onOpenOrder = { orderCode -> navigator.openOrder(orderCode) },
            onContinueAttempt = { attemptId -> navigator.openAttempt(attemptId) },
            onStartPrepare = { entitlementId -> navigator.openPrepare(entitlementId) },
            onOpenResult = { attemptId -> navigator.openResult(attemptId) },
            onOpenHistoryReset = {
                memory.historyFeed.requestFilterReset()
                navigator.switchTab(Destination.History, reload = true)
            },
            clickGuard = clickGuard,
            unreadNotificationCount = notificationsState?.unreadCount ?: 0L,
            onOpenNotifications = if (isActiveSession) {
                { navigator.openNotifications() }
            } else {
                null
            },
        )
        Thi360AnimatedSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun NotificationsRoute(
    navigator: AppNavigator,
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? Thi360Application }
    val sessionStack = remember(context) { AppSessionContainer.get(context) }
    val connectivityMonitor = remember(app) {
        app?.connectivityMonitor ?: MutableConnectivityMonitor(initialOnline = true)
    }
    val notificationsOverride = LocalNotificationsViewModelOverride.current
    val notificationsMemory = remember(sessionStack, connectivityMonitor, app, notificationsOverride) {
        if (notificationsOverride == null) {
            NotificationSessionMemory.forSession(
                sessionStack = sessionStack,
                connectivityMonitor = connectivityMonitor,
                sessionCleanup = app?.sessionCleanup,
            )
        } else {
            null
        }
    }
    val notificationsVm = notificationsOverride ?: checkNotNull(notificationsMemory).viewModel
    val uiState by notificationsVm.state.collectAsStateWithLifecycle()
    val showUnavailable = notificationsMemory?.showUnavailableBanner?.collectAsStateWithLifecycle()?.value ?: false
    val unavailableMessage = if (showUnavailable) {
        LocalResources.current.getString(R.string.notifications_unavailable)
    } else {
        null
    }

    LaunchedEffect(notificationsVm, notificationsMemory) {
        notificationsMemory?.syncAccountScope()
        notificationsVm.loadNotifications()
    }

    DisposableEffect(notificationsMemory) {
        onDispose {
            notificationsMemory?.dismissUnavailableBanner()
        }
    }

    NotificationsScreen(
        uiState = uiState,
        onBack = { navigator.back() },
        onRetry = notificationsVm::loadNotifications,
        onLoadMore = notificationsVm::loadMore,
        onMarkAllRead = notificationsVm::markAllRead,
        onNotificationClick = { notification ->
            notificationsVm.markRead(notification)
            when (notification) {
                is NotificationItem.System -> navigator.openResult(notification.attemptId.toString())
                is NotificationItem.Announcement -> {
                    notificationsMemory?.cacheAnnouncement(notification)
                    navigator.openAnnouncementDetail(notification.id.toString())
                }
                is NotificationItem.Unknown -> Unit
            }
        },
        unavailableMessage = unavailableMessage,
    )
}

@Composable
private fun AnnouncementDetailRoute(
    notificationId: String,
    navigator: AppNavigator,
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? Thi360Application }
    val sessionStack = remember(context) { AppSessionContainer.get(context) }
    val connectivityMonitor = remember(app) {
        app?.connectivityMonitor ?: MutableConnectivityMonitor(initialOnline = true)
    }
    val notificationsOverride = LocalNotificationsViewModelOverride.current
    val notificationsMemory = remember(sessionStack, connectivityMonitor, app) {
        NotificationSessionMemory.forSession(
            sessionStack = sessionStack,
            connectivityMonitor = connectivityMonitor,
            sessionCleanup = app?.sessionCleanup,
        )
    }
    val notificationsVm = notificationsOverride ?: notificationsMemory.viewModel
    val browserOpener = LocalExternalBrowserOpenerOverride.current
        ?: remember(context) { AndroidExternalBrowserOpener(context) }
    val parsedId = remember(notificationId) { runCatching { UUID.fromString(notificationId) }.getOrNull() }
    var reloadTick by remember(notificationId) { mutableStateOf(0) }
    var uiState by remember(notificationId) {
        val cached = parsedId?.let { notificationsMemory.getCachedAnnouncement(it) }
        mutableStateOf<AnnouncementDetailUiState>(
            if (cached != null) AnnouncementDetailUiState.Loaded(cached) else AnnouncementDetailUiState.Loading,
        )
    }

    LaunchedEffect(parsedId, reloadTick, notificationsMemory) {
        val id = parsedId
        if (id == null) {
            notificationsMemory.triggerUnavailableBanner()
            navigator.back()
            return@LaunchedEffect
        }
        val cached = notificationsMemory.getCachedAnnouncement(id)
        if (cached != null && reloadTick == 0) {
            uiState = AnnouncementDetailUiState.Loaded(cached)
            return@LaunchedEffect
        }
        uiState = AnnouncementDetailUiState.Loading
        when (val result = notificationsMemory.repository.getById(id)) {
            is ApiResult.Success -> {
                val item = result.data
                notificationsVm.markRead(item)
                when (item) {
                    is NotificationItem.Announcement -> {
                        notificationsMemory.cacheAnnouncement(item)
                        uiState = AnnouncementDetailUiState.Loaded(item)
                    }
                    is NotificationItem.System -> {
                        navigator.openResult(item.attemptId.toString())
                    }
                    is NotificationItem.Unknown -> {
                        navigator.openNotifications()
                    }
                }
            }
            is ApiResult.HttpFailure -> {
                if (result.statusCode == 404) {
                    notificationsMemory.triggerUnavailableBanner()
                    navigator.openNotifications()
                } else {
                    uiState = AnnouncementDetailUiState.Error
                }
            }
            is ApiResult.NetworkFailure -> {
                uiState = AnnouncementDetailUiState.Error
            }
        }
    }

    AnnouncementDetailScreen(
        uiState = uiState,
        onBack = { navigator.back() },
        onRetry = { reloadTick++ },
        onViewExamClick = { link ->
            val url = AnnouncementExamLink.buildUrl(AppEnvironment.webBaseUrl, link.code)
            val opened = browserOpener.open(url)
            val current = uiState
            if (current is AnnouncementDetailUiState.Loaded) {
                uiState = current.copy(browserOpenFailed = !opened)
            }
        },
    )
}

@Composable
private fun HistoryRoute(
    backStackEntry: NavBackStackEntry,
    navigator: AppNavigator,
    showCompactBrandHeader: Boolean,
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? Thi360Application }
    val sessionStack = remember(context) { AppSessionContainer.get(context) }
    val connectivityMonitor = remember(app) {
        app?.connectivityMonitor ?: MutableConnectivityMonitor(initialOnline = true)
    }
    val clockOverride = LocalMyExamsClockOverride.current
    val memory = remember(sessionStack, connectivityMonitor, clockOverride) {
        MyExamsSessionMemory.forSession(
            sessionStack = sessionStack,
            connectivityMonitor = connectivityMonitor,
            sessionCleanup = app?.sessionCleanup,
            wallClockMillis = clockOverride ?: System::currentTimeMillis,
        )
    }

    val sessionState by sessionStack.sessionManager.state.collectAsStateWithLifecycle()
    val isActiveSession = sessionState is SessionState.Active
    val sessionGeneration by sessionStack.sessionManager.sessionGeneration.collectAsStateWithLifecycle()
    val reloadCounters by navigator.reloadCounters.collectAsStateWithLifecycle()
    val historyReloadCounter = reloadCounters[Destination.History] ?: 0L
    val resetFilters = backStackEntry.arguments?.getBoolean(AppRoute.ARG_RESET_FILTERS) ?: false
    val feedState by memory.historyFeed.state.collectAsStateWithLifecycle()
    val clickGuard = remember { NavigationClickGuard() }

    LaunchedEffect(
        memory,
        isActiveSession,
        sessionGeneration,
        backStackEntry.id,
        resetFilters,
        historyReloadCounter,
    ) {
        memory.syncAccountScope()
        if (isActiveSession) {
            memory.historyFeed.onAppear(
                resetFilters = resetFilters,
                backStackEntryId = backStackEntry.id,
                reloadCounter = historyReloadCounter,
            )
        }
    }

    HistoryScreen(
        feedState = feedState,
        showCompactBrandHeader = showCompactBrandHeader,
        onSearchInputChanged = memory.historyFeed::onSearchInputChanged,
        onSearchSubmit = memory.historyFeed::onSearchSubmit,
        onSelectKind = memory.historyFeed::selectExamKind,
        onSelectScope = memory.historyFeed::selectScope,
        onSelectFromDate = memory.historyFeed::selectFromDate,
        onSelectToDate = memory.historyFeed::selectToDate,
        onClearAllFilters = memory.historyFeed::clearAllFilters,
        onLoadNextPage = memory.historyFeed::loadNextPage,
        onRetry = {
            if (sessionState is SessionState.Active) {
                memory.historyFeed.retry()
            }
        },
        onGoToMyExams = { navigator.switchTab(Destination.MyExams, reload = false) },
        onContinueAttempt = { attemptId -> navigator.openAttempt(attemptId) },
        onOpenResult = { attemptId -> navigator.openResult(attemptId) },
        clickGuard = clickGuard,
    )
}
