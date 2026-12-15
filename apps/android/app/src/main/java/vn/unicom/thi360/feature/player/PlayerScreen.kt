package vn.unicom.thi360.feature.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import vn.unicom.thi360.R
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.network.generated.model.AnswerValue
import vn.unicom.thi360.core.network.generated.model.AttemptPartStateView
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.attemptengine.AttemptClosedReason
import vn.unicom.thi360.feature.attemptengine.AttemptEngine
import vn.unicom.thi360.feature.attemptengine.CommandState
import vn.unicom.thi360.feature.attemptengine.Countdown
import vn.unicom.thi360.feature.attemptengine.CountdownTarget
import vn.unicom.thi360.feature.attemptengine.EngineEvent
import vn.unicom.thi360.feature.attemptengine.EnginePosition
import vn.unicom.thi360.feature.attemptengine.EngineState
import vn.unicom.thi360.feature.attemptengine.ItemId
import vn.unicom.thi360.feature.attemptengine.NetworkStatus
import vn.unicom.thi360.feature.attemptengine.PartId
import vn.unicom.thi360.feature.attemptengine.PartSelection
import vn.unicom.thi360.feature.attemptengine.SaveStatus
import vn.unicom.thi360.feature.prepare.PrepareApi
import vn.unicom.thi360.feature.prepare.StartContext
import vn.unicom.thi360.feature.prepare.StartContextStore
import vn.unicom.thi360.feature.prepare.WaitingOrigin
import vn.unicom.thi360.feature.prepare.waiting.AttemptRestart
import vn.unicom.thi360.feature.prepare.waiting.AttemptWaitingScreen
import vn.unicom.thi360.feature.prepare.waiting.AutoRetryChain
import vn.unicom.thi360.feature.result.GradingPoller
import vn.unicom.thi360.feature.result.ResultRepository
import vn.unicom.thi360.feature.result.ResultSessionMemory
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine

private val WIDE_LAYOUT_BREAKPOINT_DP = 840.dp
private val TABLET_SIDEBAR_BREAKPOINT_DP = 1100.dp
private val FOLD_SIDEBAR_WIDTH_DP = 236.dp
private val TABLET_SIDEBAR_WIDTH_DP = 320.dp
private const val POSITION_PERSIST_DEBOUNCE_MS = 250L

@Composable
fun PlayerHost(
    attemptId: String,
    engine: AttemptEngine,
    onCloseAttempt: () -> Unit,
    onBackToMyExams: () -> Unit,
    onViewResult: () -> Unit,
    onReplaceAttempt: (AttemptRestart) -> Unit,
    onOpenPrepare: (String) -> Unit,
    modifier: Modifier = Modifier,
    autoRetryChain: AutoRetryChain? = null,
    partChoiceLoader: PartChoiceOptionsLoader? = null,
    prepareApi: PrepareApi? = null,
    startContextStore: StartContextStore? = null,
    waitingClockMillis: () -> Long = System::currentTimeMillis,
    assets: AttemptAssetSource? = null,
    formulaEngine: FormulaEngine? = null,
    busyNoticeDelayMs: Long = GENERATION_BUSY_NOTICE_DELAY_MS,
    resultRepository: ResultRepository? = null,
    gradingPollerFactory: (() -> GradingPoller)? = null,
    isOnlineProvider: (() -> Boolean)? = null,
) {
    val clockState = remember(engine) { mutableStateOf(engine.state.value.clock) }
    val positionState = remember(engine) { mutableStateOf(engine.state.value.position) }
    val saveState = remember(engine) { mutableStateOf(engine.state.value.save) }
    val nonClockEngineState = remember(engine) { mutableStateOf(engine.state.value) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(engine, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            engine.state.collect { next ->
                if (clockState.value != next.clock) {
                    clockState.value = next.clock
                }
                if (positionState.value != next.position) {
                    positionState.value = next.position
                }
                if (saveState.value != next.save) {
                    saveState.value = next.save
                }
                val prev = nonClockEngineState.value
                val sameCoreState = prev.load == next.load &&
                    prev.attempt == next.attempt &&
                    prev.answers == next.answers &&
                    prev.position?.partId == next.position?.partId &&
                    prev.session == next.session &&
                    prev.network == next.network &&
                    prev.command == next.command &&
                    prev.closed == next.closed &&
                    prev.closedFinishedAt == next.closedFinishedAt
                val choiceNeedsClock = next.clock.target is CountdownTarget.Choice ||
                    prev.clock.target is CountdownTarget.Choice ||
                    (next.attempt?.navigationMode == AttemptStateResponse.NavigationMode.FREE &&
                        next.attempt.parts.orEmpty().any {
                            it.state == AttemptPartStateView.State.AWAITING_CHOICE && it.choiceDeadlineAt != null
                        })
                if (!sameCoreState || choiceNeedsClock) {
                    nonClockEngineState.value = next
                }
            }
        }
    }
    val engineState = nonClockEngineState.value
    val attachmentHost = LocalPlayerAttachmentHost.current

    val localUiState = rememberSaveable(attemptId, stateSaver = PlayerLocalUi.Saver) {
        mutableStateOf(PlayerLocalUi())
    }
    var partChoiceLoad by remember(attemptId) {
        mutableStateOf<LoadState<PartChoiceMetadata>>(LoadState.Loading)
    }
    val choiceLoadRetryNonceState = remember(attemptId) { mutableLongStateOf(0L) }
    val dismissedRefusalState = remember(attemptId) { mutableStateOf<CommandState.Refused?>(null) }
    val scrollRequestState = remember(attemptId) { mutableStateOf<ScrollToItemRequest?>(null) }
    val pendingVisiblePosition = remember(engine) { MutableStateFlow<EnginePosition?>(null) }

    LaunchedEffect(engine, attachmentHost) {
        if (attachmentHost == null) return@LaunchedEffect
        withContext(Dispatchers.Unconfined) {
            engine.events.collect { event ->
                if (event is EngineEvent.BeforeClose) {
                    attachmentHost.onBeforeClose(event.target)
                }
            }
        }
    }

    LaunchedEffect(engine, pendingVisiblePosition) {
        engine.events.collect { event ->
            if (event is EngineEvent.PartClosed || event is EngineEvent.AttemptClosed) {
                pendingVisiblePosition.value = null
                localUiState.value = localUiState.value.copy(dialog = PlayerDialog.None, gridSheetOpen = false)
            }
        }
    }

    LaunchedEffect(engineState.attempt) {
        val attempt = engineState.attempt ?: return@LaunchedEffect
        val awaitingPartIds = attempt.parts.orEmpty()
            .filter { it.state == AttemptPartStateView.State.AWAITING_CHOICE }
            .mapNotNullTo(HashSet()) { it.partId?.toString() }
        val pruned = localUiState.value.retainChoiceDraftsFor(awaitingPartIds)
        if (pruned !== localUiState.value) {
            localUiState.value = pruned
        }
    }

    val needsChoiceMetadata = remember(engineState.attempt) {
        engineState.attempt?.parts.orEmpty().any { part ->
            part.state == AttemptPartStateView.State.AWAITING_CHOICE ||
                part.state == AttemptPartStateView.State.GENERATING ||
                part.state == AttemptPartStateView.State.GENERATION_FAILED ||
                !part.choice.isNullOrEmpty()
        }
    }

    val choiceLoadRetryNonce = choiceLoadRetryNonceState.longValue
    LaunchedEffect(attemptId, needsChoiceMetadata, partChoiceLoader, choiceLoadRetryNonce) {
        if (!needsChoiceMetadata) return@LaunchedEffect
        val loader = partChoiceLoader ?: run {
            partChoiceLoad = LoadState.Failed(kind = LoadFailureKind.Server, canRetry = true)
            return@LaunchedEffect
        }
        if (choiceLoadRetryNonce > 0L || partChoiceLoad !is LoadState.Loaded) {
            partChoiceLoad = LoadState.Loading
            partChoiceLoad = loader.load(engine.attemptId)
        }
    }

    val startContext = remember(attemptId, startContextStore) {
        startContextStore?.read(attemptId)
    }

    val isClosedSurface = engineState.attempt != null &&
        engineState.attempt.state != AttemptStateResponse.State.STARTING &&
        engineState.attempt.state != AttemptStateResponse.State.ABORTED &&
        (engineState.closed != null || PartSelection.isClosedState(engineState.attempt.state))

    val context = LocalContext.current
    val resolvedResultRepository = remember(resultRepository, context, isClosedSurface) {
        if (!isClosedSurface) {
            null
        } else if (resultRepository != null) {
            resultRepository
        } else {
            runCatching {
                val app = context.applicationContext as? Thi360Application
                val stack = AppSessionContainer.get(context)
                ResultSessionMemory.forSession(
                    sessionStack = stack,
                    sessionCleanup = app?.sessionCleanup,
                ).repository
            }.getOrNull()
        }
    }
    val closedGradingScope = rememberCoroutineScope()
    val effectiveIsOnline: () -> Boolean = remember(isOnlineProvider, engine) {
        isOnlineProvider ?: { engine.state.value.network == NetworkStatus.Online }
    }
    val closedGradingController = remember(attemptId, resolvedResultRepository, gradingPollerFactory) {
        resolvedResultRepository?.let { repo ->
            ClosedGradingController(
                attemptId = attemptId,
                repository = repo,
                scope = closedGradingScope,
                poller = gradingPollerFactory?.invoke() ?: GradingPoller(),
                isOnline = effectiveIsOnline,
            )
        }
    }
    DisposableEffect(closedGradingController) {
        onDispose {
            closedGradingController?.close()
        }
    }
    LaunchedEffect(closedGradingController, isClosedSurface, engineState.attempt?.state) {
        if (isClosedSurface) {
            closedGradingController?.onClosedAttemptState(engineState.attempt.state)
        }
    }
    DisposableEffect(lifecycleOwner, closedGradingController) {
        if (closedGradingController == null) {
            onDispose { }
        } else {
            var wasStopped = false
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> {
                        wasStopped = true
                        closedGradingController.onBackground()
                    }
                    Lifecycle.Event.ON_RESUME -> {
                        if (wasStopped) {
                            wasStopped = false
                            closedGradingController.onForeground()
                        }
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }
    }
    val closedGradingState = if (closedGradingController != null) {
        closedGradingController.state.collectAsState().value
    } else {
        ClosedGradingUiState()
    }
    val onReloadGrading = remember(closedGradingController) {
        {
            closedGradingController?.reloadFromTimeout()
            Unit
        }
    }

    val onRetryLoad = remember(engine) { engine::refresh }
    val onWaitingReady = remember(engine) { engine::refresh }
    val onAnswer = remember(engine) { engine::answer }
    val onFlag = remember(engine) { engine::flag }
    val onReconcile = remember(engine) { engine::reconcile }
    val onToggleCollapse = remember(localUiState) {
        { localUiState.value = localUiState.value.copy(headerCollapsed = !localUiState.value.headerCollapsed) }
    }
    LaunchedEffect(engine, pendingVisiblePosition) {
        pendingVisiblePosition.collectLatest { pending ->
            if (pending == null) return@collectLatest
            delay(POSITION_PERSIST_DEBOUNCE_MS)
            val currentState = engine.state.value
            val currentPos = currentState.position
            val isFreeNav = currentState.attempt?.navigationMode == AttemptStateResponse.NavigationMode.FREE
            val canUpdatePart = isFreeNav || currentPos == null || currentPos.partId == pending.partId
            if (canUpdatePart && (currentPos?.partId != pending.partId || currentPos.itemId != pending.itemId)) {
                engine.position(pending.partId, pending.itemId)
            }
            pendingVisiblePosition.compareAndSet(pending, null)
        }
    }
    DisposableEffect(engine, pendingVisiblePosition) {
        onDispose {
            val pending = pendingVisiblePosition.value
            if (pending != null) {
                pendingVisiblePosition.value = null
                val currentState = engine.state.value
                val currentPos = currentState.position
                val isFreeNav = currentState.attempt?.navigationMode == AttemptStateResponse.NavigationMode.FREE
                val canUpdatePart = isFreeNav || currentPos == null || currentPos.partId == pending.partId
                if (canUpdatePart && (currentPos?.partId != pending.partId || currentPos.itemId != pending.itemId)) {
                    engine.position(pending.partId, pending.itemId)
                }
            }
        }
    }
    val onVisibleItemChanged = remember(pendingVisiblePosition) {
        { partId: PartId, itemId: ItemId? ->
            pendingVisiblePosition.value = EnginePosition(partId = partId, itemId = itemId)
        }
    }
    val onOpenGridSheet = remember(localUiState) {
        { localUiState.value = localUiState.value.copy(gridSheetOpen = true) }
    }
    val onCloseGridSheet = remember(localUiState) {
        { localUiState.value = localUiState.value.copy(gridSheetOpen = false) }
    }
    val onSelectGridFilter = remember(localUiState) {
        { filter: GridFilter -> localUiState.value = localUiState.value.copy(gridFilter = filter) }
    }
    val onSelectGridItem = remember(engine, scrollRequestState, pendingVisiblePosition) {
        { itemId: ItemId ->
            pendingVisiblePosition.value = null
            val currentState = engine.state.value
            val partId = currentState.attempt?.parts.orEmpty()
                .firstOrNull { p -> p.items.orEmpty().any { it.itemId == itemId } }
                ?.partId
                ?: currentState.position?.partId
            if (partId != null) {
                engine.position(partId, itemId)
            }
            scrollRequestState.value = ScrollToItemRequest(
                itemId = itemId,
                nonce = (scrollRequestState.value?.nonce ?: 0L) + 1L,
            )
        }
    }
    val onOpenDialog = remember(engine, dismissedRefusalState, localUiState) {
        { dialog: PlayerDialog ->
            dismissedRefusalState.value = engine.state.value.command as? CommandState.Refused
            localUiState.value = localUiState.value.copy(dialog = dialog)
        }
    }
    val onDismissDialog = remember(engine, dismissedRefusalState, localUiState) {
        {
            dismissedRefusalState.value = engine.state.value.command as? CommandState.Refused
            localUiState.value = localUiState.value.copy(dialog = PlayerDialog.None)
        }
    }
    val onConfirmFinishPart = remember(engine, dismissedRefusalState) {
        { partId: PartId ->
            dismissedRefusalState.value = null
            engine.finishPart(partId)
        }
    }
    val onConfirmSubmit = remember(engine, dismissedRefusalState) {
        {
            dismissedRefusalState.value = null
            engine.submit()
        }
    }
    val onTakeover = remember(engine, dismissedRefusalState) {
        {
            dismissedRefusalState.value = null
            engine.takeover()
        }
    }
    val onSelectChoiceOption = remember(engine, dismissedRefusalState, localUiState) {
        { partId: PartId, optionCode: String ->
            dismissedRefusalState.value = engine.state.value.command as? CommandState.Refused
            localUiState.value = localUiState.value.withChoiceOption(partId.toString(), optionCode)
        }
    }
    val onToggleChoiceSubject = remember(engine, dismissedRefusalState, localUiState) {
        { partId: PartId, subjectCode: String, maxSelect: Int ->
            dismissedRefusalState.value = engine.state.value.command as? CommandState.Refused
            localUiState.value = localUiState.value.withToggledChoiceSubject(
                partId = partId.toString(),
                subjectCode = subjectCode,
                maxSelect = maxSelect,
            )
        }
    }
    val onConfirmPartChoice = remember(engine, dismissedRefusalState) {
        { partId: PartId, optionCode: String, subjects: List<String> ->
            dismissedRefusalState.value = null
            engine.choosePart(
                partId = partId,
                optionCode = optionCode,
                subjectCodes = subjects.takeIf { it.isNotEmpty() },
            )
        }
    }
    val onRetryLoadChoiceOptions = remember(choiceLoadRetryNonceState) {
        { choiceLoadRetryNonceState.longValue += 1L }
    }
    val onRetryGeneration = remember(engine, dismissedRefusalState) {
        { partId: PartId ->
            dismissedRefusalState.value = null
            engine.retryGeneration(partId)
        }
    }

    PlayerScreen(
        attemptId = attemptId,
        engineState = engineState,
        localUi = localUiState.value,
        partChoiceLoad = partChoiceLoad,
        dismissedRefusal = dismissedRefusalState.value,
        scrollRequest = scrollRequestState.value,
        startContext = startContext,
        prepareApi = prepareApi,
        startContextStore = startContextStore,
        waitingClockMillis = waitingClockMillis,
        assets = assets,
        formulaEngine = formulaEngine,
        busyNoticeDelayMs = busyNoticeDelayMs,
        onRetryLoad = onRetryLoad,
        onWaitingReady = onWaitingReady,
        onCloseAttempt = onCloseAttempt,
        onBackToMyExams = onBackToMyExams,
        onViewResult = onViewResult,
        onReplaceAttempt = onReplaceAttempt,
        onOpenPrepare = onOpenPrepare,
        autoRetryChain = autoRetryChain,
        onToggleCollapse = onToggleCollapse,
        onAnswer = onAnswer,
        onFlag = onFlag,
        onVisibleItemChanged = onVisibleItemChanged,
        onOpenGridSheet = onOpenGridSheet,
        onCloseGridSheet = onCloseGridSheet,
        onSelectGridFilter = onSelectGridFilter,
        onSelectGridItem = onSelectGridItem,
        onOpenDialog = onOpenDialog,
        onDismissDialog = onDismissDialog,
        onConfirmFinishPart = onConfirmFinishPart,
        onConfirmSubmit = onConfirmSubmit,
        onReconcile = onReconcile,
        onTakeover = onTakeover,
        onSelectChoiceOption = onSelectChoiceOption,
        onToggleChoiceSubject = onToggleChoiceSubject,
        onConfirmPartChoice = onConfirmPartChoice,
        onRetryLoadChoiceOptions = onRetryLoadChoiceOptions,
        onRetryGeneration = onRetryGeneration,
        closedGrading = closedGradingState,
        onReloadGrading = onReloadGrading,
        clockStateOverride = clockState,
        positionStateOverride = positionState,
        saveStateOverride = saveState,
        modifier = modifier,
    )
}

@Composable
fun PlayerScreen(
    attemptId: String,
    engineState: EngineState,
    localUi: PlayerLocalUi,
    modifier: Modifier = Modifier,
    partChoiceLoad: LoadState<PartChoiceMetadata> = LoadState.Loading,
    dismissedRefusal: CommandState.Refused? = null,
    scrollRequest: ScrollToItemRequest? = null,
    startContext: StartContext? = null,
    prepareApi: PrepareApi? = null,
    startContextStore: StartContextStore? = null,
    waitingClockMillis: () -> Long = System::currentTimeMillis,
    assets: AttemptAssetSource? = null,
    formulaEngine: FormulaEngine? = null,
    busyNoticeDelayMs: Long = GENERATION_BUSY_NOTICE_DELAY_MS,
    onRetryLoad: () -> Unit = {},
    onWaitingReady: () -> Unit = {},
    onCloseAttempt: () -> Unit = {},
    onBackToMyExams: () -> Unit = {},
    onViewResult: () -> Unit = {},
    onReplaceAttempt: (AttemptRestart) -> Unit = {},
    onOpenPrepare: (String) -> Unit = {},
    autoRetryChain: AutoRetryChain? = null,
    onToggleCollapse: () -> Unit = {},
    onAnswer: (ItemId, AnswerValue) -> Unit = { _, _ -> },
    onFlag: (ItemId, Boolean) -> Unit = { _, _ -> },
    onVisibleItemChanged: (PartId, ItemId?) -> Unit = { _, _ -> },
    onOpenGridSheet: () -> Unit = {},
    onCloseGridSheet: () -> Unit = {},
    onSelectGridFilter: (GridFilter) -> Unit = {},
    onSelectGridItem: (ItemId) -> Unit = {},
    onOpenDialog: (PlayerDialog) -> Unit = {},
    onDismissDialog: () -> Unit = {},
    onConfirmFinishPart: (PartId) -> Unit = {},
    onConfirmSubmit: () -> Unit = {},
    onReconcile: () -> Unit = {},
    onTakeover: () -> Unit = {},
    onSelectChoiceOption: (PartId, String) -> Unit = { _, _ -> },
    onToggleChoiceSubject: (PartId, String, Int) -> Unit = { _, _, _ -> },
    onConfirmPartChoice: (PartId, String, List<String>) -> Unit = { _, _, _ -> },
    onRetryLoadChoiceOptions: () -> Unit = {},
    onRetryGeneration: (PartId) -> Unit = {},
    closedGrading: ClosedGradingUiState = ClosedGradingUiState(),
    onReloadGrading: () -> Unit = {},
    clockStateOverride: State<Countdown>? = null,
    positionStateOverride: State<EnginePosition?>? = null,
    saveStateOverride: State<SaveStatus>? = null,
) {
    val colors = Thi360Theme.colors
    val pageTitle = stringResource(R.string.attempt_player_pageTitle)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgPage)
            .semantics { paneTitle = pageTitle }
            .testTag(PlayerTestTags.SCREEN),
    ) {
        val layout = if (maxWidth >= WIDE_LAYOUT_BREAKPOINT_DP) {
            PlayerLayout.Wide
        } else {
            PlayerLayout.Compact
        }
        val sidebarWidth = if (maxWidth >= TABLET_SIDEBAR_BREAKPOINT_DP) {
            TABLET_SIDEBAR_WIDTH_DP
        } else {
            FOLD_SIDEBAR_WIDTH_DP
        }

        val isFreeMultiPart = PlayerUi.isFreeMultiPart(engineState.attempt)
        val activePart = remember(engineState.attempt, engineState.position?.partId) {
            PlayerUi.resolveActivePart(engineState)
        }
        val loadedMetadata = (partChoiceLoad as? LoadState.Loaded)?.value
        val unitGroupsKey: Any? = if (isFreeMultiPart) engineState.attempt else activePart
        val unitGroups = remember(unitGroupsKey, loadedMetadata) {
            PlayerUi.buildUnitGroups(
                attempt = engineState.attempt,
                activePart = activePart,
                metadata = loadedMetadata,
            )
        }
        val clockAffectsChoicePanel = if (isFreeMultiPart) {
            engineState.attempt?.parts.orEmpty().any {
                it.state == AttemptPartStateView.State.AWAITING_CHOICE && it.choiceDeadlineAt != null
            }
        } else {
            activePart?.state == AttemptPartStateView.State.AWAITING_CHOICE
        }
        val clockKey: Any = if (clockAffectsChoicePanel) engineState.clock else Unit
        val positionAffectsGrid = positionStateOverride == null && (layout == PlayerLayout.Wide || localUi.gridSheetOpen)
        val positionKey: Any? = if (positionAffectsGrid) engineState.position else engineState.position?.partId
        val ui = remember(
            engineState.load,
            engineState.attempt,
            engineState.answers,
            positionKey,
            engineState.session,
            engineState.network,
            engineState.command,
            engineState.closed,
            engineState.closedFinishedAt,
            clockKey,
            layout,
            localUi,
            partChoiceLoad,
            dismissedRefusal,
            unitGroups,
            closedGrading,
        ) {
            PlayerUi.of(
                state = engineState,
                layout = layout,
                local = localUi,
                partChoiceLoad = partChoiceLoad,
                dismissedRefusal = dismissedRefusal,
                precomputedUnitGroups = unitGroups,
                closedGrading = closedGrading,
            )
        }
        val engineSaveState = rememberUpdatedState(engineState.save)
        val saveStatusProvider = remember(saveStateOverride, engineSaveState) {
            { saveStateOverride?.value ?: engineSaveState.value }
        }
        val enginePositionState = rememberUpdatedState(engineState.position)
        val latestGridCellsState = rememberUpdatedState(ui.allGridCells)
        val positionProvider = remember(positionStateOverride, enginePositionState) {
            { positionStateOverride?.value ?: enginePositionState.value }
        }
        val positionItemIdProvider = remember(positionProvider) {
            { positionProvider()?.itemId }
        }
        val currentItemIdProvider = remember(positionItemIdProvider, latestGridCellsState) {
            {
                PlayerUi.resolveCurrentItemId(latestGridCellsState.value, positionItemIdProvider())
            }
        }
        val activePartDisplayOrd = remember(engineState.attempt, ui.activePart) {
            PlayerUi.resolvePartDisplayOrd(engineState.attempt, ui.activePart)
        }
        val activePartIsOpen = ui.activePart?.state == AttemptPartStateView.State.OPEN
        val timerUi = remember(engineState.clock, activePartIsOpen, activePartDisplayOrd) {
            PlayerUi.buildTimerUi(
                clock = engineState.clock,
                isActivePartOpen = activePartIsOpen,
                partDisplayOrd = activePartDisplayOrd,
            )
        }
        val timerState = rememberUpdatedState(timerUi)
        val timerProvider = remember(clockStateOverride, timerState, activePartIsOpen, activePartDisplayOrd) {
            if (clockStateOverride != null) {
                {
                    PlayerUi.buildTimerUi(
                        clock = clockStateOverride.value,
                        isActivePartOpen = activePartIsOpen,
                        partDisplayOrd = activePartDisplayOrd,
                    )
                }
            } else {
                { timerState.value }
            }
        }
        val topBarUi = remember(ui) { ui.toTopBarUi() }
        val contentUi = remember(ui) { ui.toContentUi() }
        val answersSnapshot = remember(engineState.answers) { AnswerMapSnapshot(engineState.answers) }

        val attachmentHost = LocalPlayerAttachmentHost.current
        val activePartId = ui.activePart?.partId
        LaunchedEffect(attachmentHost, activePartId, ui.isFreeMultiPart) {
            if (!ui.isFreeMultiPart && activePartId != null) {
                attachmentHost?.onActivePartChanged(activePartId)
            }
        }

        val latestUiState = rememberUpdatedState(ui)
        val latestSaveStatusProvider = rememberUpdatedState(saveStatusProvider)
        val latestAnswers = rememberUpdatedState(engineState.answers)
        val latestOnCloseGridSheet = rememberUpdatedState(onCloseGridSheet)
        val latestOnDismissDialog = rememberUpdatedState(onDismissDialog)
        val latestOnBackToMyExams = rememberUpdatedState(onBackToMyExams)
        val latestOnOpenDialog = rememberUpdatedState(onOpenDialog)
        val latestOnCloseAttempt = rememberUpdatedState(onCloseAttempt)
        val handleBackNavigation = remember {
            {
                val current = latestUiState.value
                val hasUnsavedChanges = PlayerUi.hasUnsavedChanges(
                    save = latestSaveStatusProvider.value(),
                    answers = latestAnswers.value,
                )
                when {
                    current.gridSheetOpen -> latestOnCloseGridSheet.value()
                    current.activeDialog != PlayerDialog.None -> {
                        val isBusy = current.commandState is CommandState.Sending
                        if (!isBusy) latestOnDismissDialog.value()
                    }
                    current.showTakeoverDialog -> {
                        if (!current.isTakeoverSending) latestOnBackToMyExams.value()
                    }
                    current.surface == PlayerPrimarySurface.Active && hasUnsavedChanges -> {
                        latestOnOpenDialog.value(PlayerDialog.LeaveConfirm)
                    }
                    else -> latestOnCloseAttempt.value()
                }
            }
        }
        val handleTopActionClick = remember {
            {
                when (latestUiState.value.topAction) {
                    is PlayerTopAction.FinishPart -> latestOnOpenDialog.value(PlayerDialog.FinishPart)
                    PlayerTopAction.Submit -> latestOnOpenDialog.value(PlayerDialog.Submit)
                    PlayerTopAction.None -> Unit
                }
            }
        }

        if (ui.surface != PlayerPrimarySurface.Waiting) {
            BackHandler(onBack = handleBackNavigation)
        }

        when (ui.surface) {
            PlayerPrimarySurface.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .semantics(mergeDescendants = true) {}
                        .testTag(PlayerTestTags.LOADING),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        CircularProgressIndicator(color = colors.primaryFill)
                        Text(
                            text = stringResource(R.string.attempt_waiting_title),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.text,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            PlayerPrimarySurface.LoadError -> {
                PlayerLoadErrorScreen(
                    isNotFound = ui.loadFailureKind == LoadFailureKind.NotFound,
                    canRetry = ui.canRetryLoad,
                    onRetry = onRetryLoad,
                    onBackToMyExams = onBackToMyExams,
                )
            }

            PlayerPrimarySurface.UnsupportedAttemptState -> {
                PlayerUnsupportedAttemptStateScreen(
                    examTitle = ui.examTitle,
                    onReload = onRetryLoad,
                    onBackToMyExams = onBackToMyExams,
                )
            }

            PlayerPrimarySurface.Waiting -> {
                AttemptWaitingScreen(
                    attemptId = attemptId,
                    examTitle = ui.examTitle,
                    context = startContext,
                    origin = WaitingOrigin.Player,
                    onReady = { onWaitingReady() },
                    onRestarted = onReplaceAttempt,
                    onOpenPrepare = onOpenPrepare,
                    onMyExams = onBackToMyExams,
                    initialState = ui.waitingInitialState ?: AttemptStateResponse.State.STARTING,
                    initialAbortReason = ui.waitingAbortReason,
                    autoRetryChain = autoRetryChain,
                    prepareApi = prepareApi,
                    startContextStore = startContextStore,
                    clockMillis = waitingClockMillis,
                    onBack = onCloseAttempt,
                    modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
                )
            }

            PlayerPrimarySurface.Closed -> {
                PlayerClosedScreen(
                    reason = ui.closedReason,
                    summary = ui.closedSummary,
                    examTitle = ui.examTitle,
                    subjectsByCode = ui.subjectsByCode,
                    onViewResult = onViewResult,
                    onBackToMyExams = onBackToMyExams,
                    onReloadGrading = onReloadGrading,
                )
            }

            PlayerPrimarySurface.Evicted -> {
                PlayerEvictedScreen(
                    examTitle = ui.examTitle,
                    isSending = ui.isTakeoverSending,
                    errorCode = ui.takeoverErrorCode,
                    onTakeover = onTakeover,
                    onBackToMyExams = onBackToMyExams,
                )
            }

            PlayerPrimarySurface.Active -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.statusBars),
                ) {
                    PlayerTopBar(
                        ui = topBarUi,
                        timerProvider = timerProvider,
                        saveStatusProvider = saveStatusProvider,
                        onBack = handleBackNavigation,
                        onToggleCollapse = onToggleCollapse,
                        onActionClick = handleTopActionClick,
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        when {
                            ui.choicePanel != null -> {
                                val panel = ui.choicePanel
                                PartChoicePanel(
                                    panel = panel,
                                    onSelectOption = { code ->
                                        if (!panel.isLocked) {
                                            onSelectChoiceOption(panel.partId, code)
                                        }
                                    },
                                    onToggleSubject = { code ->
                                        if (!panel.isLocked) {
                                            onToggleChoiceSubject(panel.partId, code, panel.requiredSubjectCount)
                                        }
                                    },
                                    onConfirm = {
                                        val code = panel.selectedOptionCode
                                        if (!code.isNullOrBlank()) {
                                            onConfirmPartChoice(
                                                panel.partId,
                                                code,
                                                panel.selectedSubjectCodes,
                                            )
                                        }
                                    },
                                    onRetryLoadOptions = onRetryLoadChoiceOptions,
                                    onBackToMyExams = onBackToMyExams,
                                )
                            }

                            ui.generationPanel != null -> {
                                val panel = ui.generationPanel
                                GenerationPanel(
                                    panel = panel,
                                    onRetry = { onRetryGeneration(panel.partId) },
                                    busyNoticeDelayMs = busyNoticeDelayMs,
                                )
                            }

                            layout == PlayerLayout.Wide -> {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    PlayerContent(
                                        ui = contentUi,
                                        answersSnapshot = answersSnapshot,
                                        positionProvider = positionProvider,
                                        currentItemIdProvider = currentItemIdProvider,
                                        scrollRequest = scrollRequest,
                                        assets = assets,
                                        formulaEngine = formulaEngine,
                                        busyNoticeDelayMs = busyNoticeDelayMs,
                                        onAnswer = onAnswer,
                                        onFlag = onFlag,
                                        onVisibleItemChanged = onVisibleItemChanged,
                                        onSelectChoiceOption = onSelectChoiceOption,
                                        onToggleChoiceSubject = onToggleChoiceSubject,
                                        onConfirmPartChoice = onConfirmPartChoice,
                                        onRetryLoadChoiceOptions = onRetryLoadChoiceOptions,
                                        onBackToMyExams = onBackToMyExams,
                                        onRetryGeneration = onRetryGeneration,
                                        modifier = Modifier.weight(1f),
                                    )
                                    QuestionGridSidebarSlot(
                                        ui = ui,
                                        positionItemIdProvider = positionItemIdProvider,
                                        sidebarWidth = sidebarWidth,
                                        onSelectFilter = onSelectGridFilter,
                                        onSelectItem = onSelectGridItem,
                                    )
                                }
                            }

                            else -> {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    PlayerContent(
                                        ui = contentUi,
                                        answersSnapshot = answersSnapshot,
                                        positionProvider = positionProvider,
                                        currentItemIdProvider = currentItemIdProvider,
                                        scrollRequest = scrollRequest,
                                        assets = assets,
                                        formulaEngine = formulaEngine,
                                        busyNoticeDelayMs = busyNoticeDelayMs,
                                        onAnswer = onAnswer,
                                        onFlag = onFlag,
                                        onVisibleItemChanged = onVisibleItemChanged,
                                        onSelectChoiceOption = onSelectChoiceOption,
                                        onToggleChoiceSubject = onToggleChoiceSubject,
                                        onConfirmPartChoice = onConfirmPartChoice,
                                        onRetryLoadChoiceOptions = onRetryLoadChoiceOptions,
                                        onBackToMyExams = onBackToMyExams,
                                        onRetryGeneration = onRetryGeneration,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (ui.totalInActivePart > 0) {
                                        PlayerNarrowBottomBarSlot(
                                            allGridCells = ui.allGridCells,
                                            positionItemIdProvider = positionItemIdProvider,
                                            answeredCount = ui.answeredInActivePart,
                                            totalCount = ui.totalInActivePart,
                                            onOpenGrid = onOpenGridSheet,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (ui.gridSheetOpen) {
                    QuestionGridSheetSlot(
                        ui = ui,
                        positionItemIdProvider = positionItemIdProvider,
                        onDismiss = onCloseGridSheet,
                        onSelectFilter = onSelectGridFilter,
                        onSelectItem = onSelectGridItem,
                    )
                }

                if (ui.showTakeoverDialog) {
                    TakeoverDialog(
                        examTitle = ui.examTitle,
                        lastSeenAt = ui.takeoverLastSeenAt,
                        isSending = ui.isTakeoverSending,
                        errorCode = ui.takeoverErrorCode,
                        onConfirm = onTakeover,
                        onCancel = onBackToMyExams,
                    )
                }

                val dialogRefusal = (ui.commandState as? CommandState.Refused)
                    ?.takeUnless { it == dismissedRefusal }

                when (ui.activeDialog) {
                    PlayerDialog.FinishPart -> {
                        val summary = ui.finishPartSummary
                        if (summary != null) {
                            FinishPartDialog(
                                summary = summary,
                                commandState = ui.commandState,
                                refusalError = dialogRefusal,
                                onConfirm = { onConfirmFinishPart(summary.partId) },
                                onReconcile = onReconcile,
                                onDismiss = onDismissDialog,
                            )
                        }
                    }

                    PlayerDialog.Submit -> {
                        val summary = ui.submitSummary
                        if (summary != null) {
                            SubmitDialog(
                                summary = summary,
                                commandState = ui.commandState,
                                refusalError = dialogRefusal,
                                onConfirm = onConfirmSubmit,
                                onReconcile = onReconcile,
                                onDismiss = onDismissDialog,
                            )
                        }
                    }

                    PlayerDialog.LeaveConfirm -> {
                        LeaveConfirmDialog(
                            onStay = onDismissDialog,
                            onLeave = {
                                onDismissDialog()
                                onCloseAttempt()
                            },
                        )
                    }

                    PlayerDialog.None -> Unit
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerLoadErrorScreen(
    isNotFound: Boolean,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onBackToMyExams: () -> Unit,
) {
    val colors = Thi360Theme.colors

    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
            .testTag(PlayerTestTags.ERROR),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.bgSurface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(colors.dangerBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = PlayerIcons.Warning,
                        contentDescription = null,
                        tint = colors.dangerText,
                        modifier = Modifier.size(28.dp),
                    )
                }

                Text(
                    text = stringResource(
                        if (isNotFound) R.string.attempt_errors_notFoundTitle else R.string.attempt_errors_loadTitle,
                    ),
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.text,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .semantics { heading() }
                        .testTag(PlayerTestTags.ERROR_TITLE),
                )

                Text(
                    text = stringResource(
                        if (isNotFound) {
                            R.string.attempt_errors_notFoundDescription
                        } else {
                            R.string.attempt_errors_loadDescription
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (canRetry && !isNotFound) {
                        Button(
                            onClick = onRetry,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.primaryFill,
                                contentColor = colors.onPrimary,
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag(PlayerTestTags.ERROR_RETRY),
                        ) {
                            Text(text = stringResource(R.string.attempt_errors_retry))
                        }
                    }
                    OutlinedButton(
                        onClick = onBackToMyExams,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.borderStrong),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(PlayerTestTags.ERROR_MY_EXAMS),
                    ) {
                        Text(
                            text = stringResource(R.string.attempt_errors_loadBackToMyExams),
                            color = colors.text,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerUnsupportedAttemptStateScreen(
    examTitle: String,
    onReload: () -> Unit,
    onBackToMyExams: () -> Unit,
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors

    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
            .testTag(PlayerTestTags.UNSUPPORTED_STATE_SCREEN),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.bgSurface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .widthIn(max = 500.dp)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(statusColors.warningBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = PlayerIcons.Warning,
                        contentDescription = null,
                        tint = statusColors.warning,
                        modifier = Modifier.size(28.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.unknown_attempt_state_title),
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.text,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )

                if (examTitle.isNotBlank()) {
                    Text(
                        text = examTitle,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                }

                Text(
                    text = stringResource(R.string.unknown_attempt_state_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onReload,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primaryFill,
                            contentColor = colors.onPrimary,
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(PlayerTestTags.UNSUPPORTED_STATE_RELOAD),
                    ) {
                        Text(text = stringResource(R.string.unknown_attempt_state_reload))
                    }
                    OutlinedButton(
                        onClick = onBackToMyExams,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.borderStrong),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(PlayerTestTags.ERROR_MY_EXAMS),
                    ) {
                        Text(
                            text = stringResource(R.string.attempt_errors_loadBackToMyExams),
                            color = colors.text,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerEvictedScreen(
    examTitle: String,
    isSending: Boolean,
    errorCode: String?,
    onTakeover: () -> Unit,
    onBackToMyExams: () -> Unit,
) {
    val colors = Thi360Theme.colors
    val statusColors = Thi360Theme.statusColors

    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
            .testTag(PlayerTestTags.EVICTED_SCREEN),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.bgSurface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .widthIn(max = 500.dp)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(statusColors.warningBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = PlayerIcons.Warning,
                        contentDescription = null,
                        tint = statusColors.warning,
                        modifier = Modifier.size(28.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.attempt_evicted_heading),
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.text,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .semantics {
                            heading()
                            liveRegion = LiveRegionMode.Assertive
                        }
                        .testTag(PlayerTestTags.EVICTED_HEADING),
                )

                if (examTitle.isNotBlank()) {
                    Text(
                        text = examTitle,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                }

                Text(
                    text = stringResource(R.string.attempt_evicted_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )

                if (errorCode != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.dangerBg,
                        border = BorderStroke(1.dp, colors.dangerText),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(PlayerTestTags.TAKEOVER_ERROR),
                    ) {
                        Text(
                            text = stringResource(R.string.attempt_takeover_error),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.dangerText,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onTakeover,
                        enabled = !isSending,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primaryFill,
                            contentColor = colors.onPrimary,
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(PlayerTestTags.EVICTED_TAKEOVER),
                    ) {
                        if (isSending) {
                            CircularProgressIndicator(
                                color = colors.onPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(text = stringResource(R.string.attempt_evicted_takeoverHere))
                    }
                    OutlinedButton(
                        onClick = onBackToMyExams,
                        enabled = !isSending,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.borderStrong),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(PlayerTestTags.EVICTED_MY_EXAMS),
                    ) {
                        Text(
                            text = stringResource(R.string.attempt_evicted_backToMyExams),
                            color = colors.text,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerNarrowBottomBarSlot(
    allGridCells: List<GridCellUi>,
    positionItemIdProvider: () -> ItemId?,
    answeredCount: Int,
    totalCount: Int,
    onOpenGrid: () -> Unit,
) {
    val currentIndex = PlayerUi.resolveDisplayIndex(allGridCells, positionItemIdProvider())
    PlayerNarrowBottomBar(
        currentIndex = currentIndex,
        answeredCount = answeredCount,
        totalCount = totalCount,
        onOpenGrid = onOpenGrid,
    )
}

@Composable
private fun QuestionGridSidebarSlot(
    ui: PlayerUi,
    positionItemIdProvider: () -> ItemId?,
    sidebarWidth: Dp,
    onSelectFilter: (GridFilter) -> Unit,
    onSelectItem: (ItemId) -> Unit,
) {
    val currentItemId = positionItemIdProvider()
    val effectiveUi = remember(ui, currentItemId) {
        PlayerUi.withCurrentItem(ui, currentItemId)
    }
    QuestionGridSidebar(
        ui = effectiveUi,
        sidebarWidth = sidebarWidth,
        onSelectFilter = onSelectFilter,
        onSelectItem = onSelectItem,
    )
}

@Composable
private fun QuestionGridSheetSlot(
    ui: PlayerUi,
    positionItemIdProvider: () -> ItemId?,
    onDismiss: () -> Unit,
    onSelectFilter: (GridFilter) -> Unit,
    onSelectItem: (ItemId) -> Unit,
) {
    val currentItemId = positionItemIdProvider()
    val effectiveUi = remember(ui, currentItemId) {
        PlayerUi.withCurrentItem(ui, currentItemId)
    }
    QuestionGridSheet(
        ui = effectiveUi,
        onDismiss = onDismiss,
        onSelectFilter = onSelectFilter,
        onSelectItem = onSelectItem,
    )
}
