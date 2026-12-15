package vn.unicom.thi360.shell.routes

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.ConnectivityMonitor
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.generated.api.AttemptsApi
import vn.unicom.thi360.core.network.generated.api.MyExamsApi
import vn.unicom.thi360.core.network.generated.model.AttemptPrepareResponse
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.StartAttemptRequest
import vn.unicom.thi360.core.network.generated.model.StartAttemptResponse
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.attachments.controller.AudioLifecycleBridge
import vn.unicom.thi360.feature.attachments.gateway.AttemptAudioGateway
import vn.unicom.thi360.feature.attachments.gateway.OpenApiAttemptAudioGateway
import vn.unicom.thi360.feature.attachments.playback.AndroidMediaPlayerEngine
import vn.unicom.thi360.feature.attachments.playback.AudioPlaybackEngine
import vn.unicom.thi360.feature.attachments.viewer.ViewerIntentLauncher
import vn.unicom.thi360.feature.attemptengine.AttemptApi
import vn.unicom.thi360.feature.attemptengine.AttemptEngineViewModel
import vn.unicom.thi360.feature.attemptengine.EditSessionState
import vn.unicom.thi360.feature.attemptengine.EngineClock
import vn.unicom.thi360.feature.attemptengine.EngineLifecycle
import vn.unicom.thi360.feature.attemptengine.EngineState
import vn.unicom.thi360.feature.attemptengine.OpenApiAttemptApi
import vn.unicom.thi360.feature.attemptengine.PartSelection
import vn.unicom.thi360.feature.attemptengine.SystemEngineClock
import vn.unicom.thi360.feature.player.GENERATION_BUSY_NOTICE_DELAY_MS
import vn.unicom.thi360.feature.player.LocalPlayerAttachmentHost
import vn.unicom.thi360.feature.player.OpenApiPartChoiceMetadataApi
import vn.unicom.thi360.feature.player.PartChoiceMetadataApi
import vn.unicom.thi360.feature.player.PartChoiceOptionsLoader
import vn.unicom.thi360.feature.player.PlayerAttachmentHost
import vn.unicom.thi360.feature.player.PlayerAttachmentHostViewModel
import vn.unicom.thi360.feature.player.PlayerHost
import vn.unicom.thi360.feature.player.PlayerLocalUi
import vn.unicom.thi360.feature.player.PlayerScreen
import vn.unicom.thi360.feature.prepare.OpenApiPrepareApi
import vn.unicom.thi360.feature.prepare.PrepareApi
import vn.unicom.thi360.feature.prepare.StartContextStore
import vn.unicom.thi360.feature.prepare.waiting.handOffAutoRetry
import vn.unicom.thi360.feature.prepare.waiting.rememberHandedOffAutoRetry
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.ui.LocalFormulaEngine
import vn.unicom.thi360.shell.Destination

data class PlayerRouteOverrides(
    val attemptApi: AttemptApi? = null,
    val prepareApi: PrepareApi? = null,
    val partChoiceMetadataApi: PartChoiceMetadataApi? = null,
    val store: AccountScopedStore? = null,
    val accountId: String? = null,
    val clock: EngineClock = SystemEngineClock,
    val connectivity: ConnectivityMonitor? = null,
    val startContextStore: StartContextStore? = null,
    val waitingClockMillis: () -> Long = System::currentTimeMillis,
    val formulaEngine: FormulaEngine? = null,
    val busyNoticeDelayMs: Long = GENERATION_BUSY_NOTICE_DELAY_MS,
    val attachmentHost: PlayerAttachmentHost? = null,
    val audioGateway: AttemptAudioGateway? = null,
    val audioPlaybackEngineFactory: ((CoroutineScope) -> AudioPlaybackEngine)? = null,
    val assetSource: AttemptAssetSource? = null,
    val viewerIntentLauncher: ViewerIntentLauncher? = null,
)

val LocalPlayerRouteOverrides = staticCompositionLocalOf<PlayerRouteOverrides?> { null }

private tailrec fun Context.findAttemptComponentActivityOrNull(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findAttemptComponentActivityOrNull()
    else -> null
}

fun NavGraphBuilder.attemptGraph(
    navigator: AppNavigator,
) {
    composable(
        route = AppRoute.ATTEMPT_PATTERN,
        arguments = listOf(
            navArgument(AppRoute.ARG_ATTEMPT_ID) { type = NavType.StringType },
        ),
    ) { backStackEntry ->
        val attemptId = AppRoute.decodeSegment(
            backStackEntry.arguments?.getString(AppRoute.ARG_ATTEMPT_ID).orEmpty(),
        ).orEmpty()
        PlayerRoute(
            backStackEntry = backStackEntry,
            attemptId = attemptId,
            navigator = navigator,
        )
    }
}

internal class ResumePlayerStoreHolderViewModel : ViewModel() {
    private val stores = HashMap<String, ViewModelStore>()

    fun storeOwnerFor(attemptId: String): ViewModelStoreOwner {
        val store = stores.getOrPut(attemptId) { ViewModelStore() }
        return object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = store
        }
    }

    fun clearAttempt(attemptId: String) {
        stores.remove(attemptId)?.clear()
    }

    override fun onCleared() {
        stores.values.forEach { it.clear() }
        stores.clear()
    }
}

private class ResumeOnlyPrepareApi(
    private val delegate: PrepareApi,
    private val onAttemptAborted: () -> Unit,
) : PrepareApi {
    private val notified = AtomicBoolean(false)

    private fun notifyOnce() {
        if (notified.compareAndSet(false, true)) {
            onAttemptAborted()
        }
    }

    override suspend fun prepare(entitlementId: UUID): ApiResult<AttemptPrepareResponse> =
        ApiResult.HttpFailure(statusCode = 403, error = null)

    override suspend fun start(
        idempotencyKey: String,
        request: StartAttemptRequest,
    ): ApiResult<StartAttemptResponse> {
        notifyOnce()
        return ApiResult.HttpFailure(statusCode = 403, error = null)
    }

    override suspend fun getAttemptState(attemptId: UUID): ApiResult<AttemptStateResponse> {
        val result = delegate.getAttemptState(attemptId)
        if (result is ApiResult.Success) {
            val state = result.data.state
            if (state == AttemptStateResponse.State.ABORTED || PartSelection.isClosedState(state)) {
                notifyOnce()
            }
        }
        return result
    }
}

@Composable
fun ResumePlayerContent(
    attemptId: String,
    onExitToRequired: () -> Unit,
    onAttemptAlreadyClosed: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findAttemptComponentActivityOrNull() }
    val hostViewModelStoreOwner = LocalViewModelStoreOwner.current
    val storeHolder = remember(hostViewModelStoreOwner) {
        hostViewModelStoreOwner?.let {
            ViewModelProvider(it)[ResumePlayerStoreHolderViewModel::class.java]
        }
    }
    val storeOwner = remember(storeHolder, attemptId) {
        storeHolder?.storeOwnerFor(attemptId) ?: object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(storeHolder, storeOwner, attemptId, activity) {
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                if (storeHolder != null) {
                    storeHolder.clearAttempt(attemptId)
                } else {
                    storeOwner.viewModelStore.clear()
                }
            }
        }
    }
    PlayerRouteContent(
        viewModelStoreOwner = storeOwner,
        attemptId = attemptId,
        onCloseAttempt = onExitToRequired,
        onBackToMyExams = onExitToRequired,
        onViewResult = onExitToRequired,
        onReplaceAttempt = { onExitToRequired() },
        onOpenPrepare = { onExitToRequired() },
        autoRetryChain = null,
        onAttemptAlreadyClosedOnInitialLoad = onAttemptAlreadyClosed,
        restrictToResumeOnly = true,
    )
}

@Composable
private fun PlayerRoute(
    backStackEntry: NavBackStackEntry,
    attemptId: String,
    navigator: AppNavigator,
) {
    val autoRetryChain = rememberHandedOffAutoRetry(backStackEntry)
    val hostActivity = LocalActivity.current
    PlayerRouteContent(
        viewModelStoreOwner = backStackEntry,
        attemptId = attemptId,
        onCloseAttempt = { navigator.closeAttempt() },
        onBackToMyExams = { navigator.switchTab(Destination.MyExams, reload = true) },
        onViewResult = { navigator.openResultFromAttempt(attemptId) },
        onReplaceAttempt = { restart ->
            navigator.replaceAttempt(restart.attemptId)
            navigator.navController.currentBackStackEntry?.let { handOffAutoRetry(it, restart.chain, hostActivity) }
        },
        onOpenPrepare = { entitlementId -> navigator.openPrepare(entitlementId) },
        autoRetryChain = autoRetryChain,
        onAttemptAlreadyClosedOnInitialLoad = null,
        restrictToResumeOnly = false,
    )
}

@Composable
private fun PlayerRouteContent(
    viewModelStoreOwner: ViewModelStoreOwner,
    attemptId: String,
    onCloseAttempt: () -> Unit,
    onBackToMyExams: () -> Unit,
    onViewResult: () -> Unit,
    onReplaceAttempt: (vn.unicom.thi360.feature.prepare.waiting.AttemptRestart) -> Unit,
    onOpenPrepare: (String) -> Unit,
    autoRetryChain: vn.unicom.thi360.feature.prepare.waiting.AutoRetryChain?,
    onAttemptAlreadyClosedOnInitialLoad: (() -> Unit)?,
    restrictToResumeOnly: Boolean,
) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val activity = remember(context) { context.findAttemptComponentActivityOrNull() }
    val app = remember(appContext) { appContext as? Thi360Application }
    val sessionStack = remember(context) { AppSessionContainer.get(context) }
    val sessionState by sessionStack.sessionManager.state.collectAsStateWithLifecycle()
    val overrides = LocalPlayerRouteOverrides.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val localFormulaEngine = LocalFormulaEngine.current
    val existingAttachmentHost = LocalPlayerAttachmentHost.current

    val parsedAttemptUuid = remember(attemptId) {
        runCatching { UUID.fromString(attemptId.trim()) }.getOrNull()
    }
    val resolvedStore = remember(overrides, app, sessionState) {
        overrides?.store ?: app?.accountScopedStoreProvider?.current()
    }
    val resolvedAccountId = remember(overrides, resolvedStore) {
        overrides?.accountId ?: resolvedStore?.accountId
    }

    if (parsedAttemptUuid == null || resolvedStore == null || resolvedAccountId.isNullOrBlank()) {
        PlayerScreen(
            attemptId = attemptId,
            engineState = EngineState(
                load = LoadState.Failed(
                    kind = LoadFailureKind.NotFound,
                    canRetry = false,
                ),
            ),
            localUi = PlayerLocalUi(),
            onCloseAttempt = onCloseAttempt,
            onBackToMyExams = onBackToMyExams,
        )
        return
    }

    val attemptsApi = remember(sessionStack) {
        sessionStack.authenticatedService(AttemptsApi::class.java)
    }
    val attemptApi = remember(overrides, attemptsApi) {
        overrides?.attemptApi ?: OpenApiAttemptApi(attemptsApi)
    }
    val basePrepareApi = remember(overrides, attemptsApi) {
        overrides?.prepareApi ?: OpenApiPrepareApi(attemptsApi)
    }
    val latestOnAttemptAlreadyClosed by rememberUpdatedState(onAttemptAlreadyClosedOnInitialLoad)
    val prepareApi = remember(basePrepareApi, restrictToResumeOnly, attemptId) {
        if (restrictToResumeOnly) {
            ResumeOnlyPrepareApi(
                delegate = basePrepareApi,
                onAttemptAborted = { latestOnAttemptAlreadyClosed?.invoke() },
            )
        } else {
            basePrepareApi
        }
    }
    val startContextStore = remember(overrides, resolvedStore) {
        overrides?.startContextStore ?: StartContextStore(resolvedStore)
    }
    val connectivity = remember(overrides, app) {
        overrides?.connectivity ?: app?.connectivityMonitor ?: MutableConnectivityMonitor(true)
    }
    val partChoiceMetadataApi = remember(overrides, sessionStack, basePrepareApi) {
        overrides?.partChoiceMetadataApi ?: OpenApiPartChoiceMetadataApi(
            myExamsApi = sessionStack.authenticatedService(MyExamsApi::class.java),
            prepareApi = basePrepareApi,
        )
    }
    val partChoiceLoader = remember(startContextStore, partChoiceMetadataApi, connectivity) {
        PartChoiceOptionsLoader(
            startContextStore = startContextStore,
            api = partChoiceMetadataApi,
            isOnlineProvider = { connectivity.online.value },
        )
    }

    val viewModel = remember(viewModelStoreOwner, parsedAttemptUuid, resolvedAccountId) {
        ViewModelProvider(
            viewModelStoreOwner,
            AttemptEngineViewModel.Factory(
                attemptId = parsedAttemptUuid,
                accountId = resolvedAccountId,
                api = attemptApi,
                store = resolvedStore,
                clock = overrides?.clock ?: SystemEngineClock,
                connectivity = connectivity,
                sessionCleanup = app?.sessionCleanup,
                storeProvider = app?.accountScopedStoreProvider,
            ),
        )[AttemptEngineViewModel::class.java]
    }
    val engine = viewModel.engine

    if (onAttemptAlreadyClosedOnInitialLoad != null) {
        var sawInProgress by rememberSaveable(attemptId) { mutableStateOf(false) }
        var notifiedClosed by rememberSaveable(attemptId) { mutableStateOf(false) }
        LaunchedEffect(engine, attemptId) {
            engine.state.collect { state ->
                val attempt = state.attempt
                val attemptState = attempt?.state
                if (attemptState == AttemptStateResponse.State.IN_PROGRESS) {
                    sawInProgress = true
                    return@collect
                }
                if (attemptState == AttemptStateResponse.State.STARTING) {
                    return@collect
                }
                if (!notifiedClosed) {
                    val aborted = attemptState == AttemptStateResponse.State.ABORTED
                    val closedBeforeOpening = !sawInProgress && (
                        (attemptState != null && PartSelection.isClosedState(attemptState)) ||
                            state.closed != null ||
                            (state.load as? LoadState.Failed)?.kind == LoadFailureKind.NotFound
                        )
                    if (aborted || closedBeforeOpening) {
                        notifiedClosed = true
                        onAttemptAlreadyClosedOnInitialLoad()
                    }
                }
            }
        }
    }

    val attachmentHostViewModel = remember(viewModelStoreOwner, parsedAttemptUuid, resolvedAccountId) {
        ViewModelProvider(
            viewModelStoreOwner,
            PlayerAttachmentHostViewModel.Factory(
                attemptId = parsedAttemptUuid,
                engine = engine,
                gatewayProvider = {
                    overrides?.audioGateway ?: OpenApiAttemptAudioGateway(
                        attemptId = parsedAttemptUuid,
                        service = attemptsApi,
                        activeSessionIdProvider = {
                            (engine.state.value.session as? EditSessionState.Editing)?.sessionId
                        },
                    )
                },
                assetSourceProvider = {
                    overrides?.assetSource ?: AttemptAssetSource.create(
                        context = appContext,
                        attemptId = parsedAttemptUuid.toString(),
                        sessionStack = sessionStack,
                        baseUrl = sessionStack.baseUrl,
                    )
                },
                ownsAssetSource = overrides?.assetSource == null,
                playbackEngineFactory = overrides?.audioPlaybackEngineFactory ?: { scope ->
                    AndroidMediaPlayerEngine(context = appContext, scope = scope)
                },
                sessionCleanup = app?.sessionCleanup,
                viewerIntentLauncher = overrides?.viewerIntentLauncher,
            ),
        )[PlayerAttachmentHostViewModel::class.java]
    }
    val liveAttachmentHost = attachmentHostViewModel.attachmentHost
    val assetSource = attachmentHostViewModel.assetSource
    val effectiveAttachmentHost = existingAttachmentHost ?: overrides?.attachmentHost ?: liveAttachmentHost

    DisposableEffect(engine, lifecycleOwner, app, activity) {
        val engineLifecycle = EngineLifecycle(
            engine = engine,
            lifecycle = lifecycleOwner.lifecycle,
            inboundLinkRouter = app?.inboundLinkRouter,
            isChangingConfigurations = { activity?.isChangingConfigurations == true },
            isSessionUnlocked = {
                sessionStack.sessionManager.state.value is SessionState.Active || overrides != null
            },
        ).attach()
        onDispose {
            engineLifecycle.close()
            if (activity?.isChangingConfigurations != true) {
                engine.setForeground(false)
            }
        }
    }

    if (effectiveAttachmentHost === liveAttachmentHost) {
        DisposableEffect(liveAttachmentHost, lifecycleOwner, appContext, activity) {
            val audioLifecycle = AudioLifecycleBridge.forContext(
                context = appContext,
                screenLifecycle = lifecycleOwner.lifecycle,
                isScreenChangingConfigurations = { activity?.isChangingConfigurations == true },
                onAppBackgrounded = { liveAttachmentHost.onAppBackgrounded() },
                onScreenStopped = { liveAttachmentHost.onLeaveScreen() },
            ).attach()
            onDispose {
                audioLifecycle.close()
                if (activity?.isChangingConfigurations != true) {
                    liveAttachmentHost.onLeaveScreen()
                }
            }
        }
    }

    CompositionLocalProvider(LocalPlayerAttachmentHost provides effectiveAttachmentHost) {
        PlayerHost(
            attemptId = attemptId,
            engine = engine,
            onCloseAttempt = onCloseAttempt,
            onBackToMyExams = onBackToMyExams,
            onViewResult = onViewResult,
            onReplaceAttempt = onReplaceAttempt,
            onOpenPrepare = onOpenPrepare,
            autoRetryChain = autoRetryChain,
            partChoiceLoader = partChoiceLoader,
            prepareApi = prepareApi,
            startContextStore = startContextStore,
            waitingClockMillis = overrides?.waitingClockMillis ?: System::currentTimeMillis,
            assets = assetSource,
            formulaEngine = overrides?.formulaEngine ?: localFormulaEngine,
            busyNoticeDelayMs = overrides?.busyNoticeDelayMs ?: GENERATION_BUSY_NOTICE_DELAY_MS,
        )
    }
}
