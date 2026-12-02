package vn.unicom.thi360.feature.question.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import java.math.BigDecimal
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.AnswerValue
import vn.unicom.thi360.core.network.generated.model.MatchingAnswer
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.theme.LocalAppLocale
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.question.logic.AnswerValues
import vn.unicom.thi360.feature.question.logic.Lifted
import vn.unicom.thi360.feature.question.logic.MatchingDragEvent
import vn.unicom.thi360.feature.question.logic.MatchingDragState
import vn.unicom.thi360.feature.question.logic.MatchingReducer
import vn.unicom.thi360.feature.question.logic.OptionOrdering
import vn.unicom.thi360.feature.question.model.ItemReview
import vn.unicom.thi360.feature.question.model.ItemReviewKey
import vn.unicom.thi360.feature.question.model.MatchingSideItem
import vn.unicom.thi360.feature.question.model.QuestionItem
import vn.unicom.thi360.feature.question.model.QuestionMode
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.model.RichContentMode
import vn.unicom.thi360.feature.richcontent.parser.RichHtmlParser
import vn.unicom.thi360.feature.richcontent.ui.RichContentView

private val MATCHING_WIDE_BREAKPOINT_DP = 600.dp
private const val DRAG_HOLD_TIMEOUT_MS = 150L
private const val AUTO_SCROLL_FRAME_MS = 16L
private val AUTO_SCROLL_EDGE_DP = 56.dp
private val AUTO_SCROLL_MAX_STEP_DP = 14.dp
private const val PHONE_TRAY_STICKY_MAX_FRACTION = 0.55f
private const val SINGLE_COLUMN_TRAY_FONT_SCALE = 1.75f
private const val MAX_PENDING_EMITTED_PAIRS = 16

private sealed interface DropTarget {
    data class Slot(val leftId: String) : DropTarget

    data object Tray : DropTarget

    data object Outside : DropTarget
}

private data class ActiveDrag(
    val source: Lifted,
    val optionId: String,
    val startPointerInWindow: Offset,
    val pointerInWindow: Offset,
    val grabOffset: Offset,
    val cardSize: IntSize,
)

private data class DragAnnouncementStrings(
    val lifted: String,
    val placed: String,
    val swapped: String,
    val unpaired: String,
    val cancelled: String,
    val returned: String,
)

@Stable
private class MatchingDragController(
    initialItem: QuestionItem.Matching,
    initialPairs: Map<String, String?>,
    initialLifted: Lifted?,
    initialLocked: Boolean,
    initialExternalPairs: Map<String, String>,
) {
    private var item: QuestionItem.Matching = initialItem
    private var lastExternalPairs: Map<String, String> = initialExternalPairs
    private val pendingEmittedPairs = ArrayDeque<Map<String, String>>()
    private var letterByOptionId: Map<String, String> = emptyMap()
    private var leftIndexById: Map<String, Int> = emptyMap()
    private var locale: AppLocale = AppLocale.VI
    private var announcementStrings: DragAnnouncementStrings = DragAnnouncementStrings("", "", "", "", "", "")
    private var onAnswerCallback: (AnswerValue) -> Unit = {}
    private var onSaveLiftedCallback: (String?) -> Unit = {}

    var currentReducerState: MatchingDragState = MatchingDragState(
        pairs = initialPairs,
        lifted = if (initialLocked) null else initialLifted,
        locked = initialLocked,
        reuseRight = initialItem.reuseRight,
    )
        private set

    var uiRevision by mutableIntStateOf(0)
    var activeDrag by mutableStateOf<ActiveDrag?>(null)
    var liveAnnouncement by mutableStateOf("")
    var activePointerId: PointerId? = null

    var boardOriginInWindow by mutableStateOf(Offset.Zero)
    var trayBoundsInWindow: Rect = Rect.Zero
    val slotBoundsInWindow = HashMap<String, Rect>()
    var viewportWindowBounds: Rect = Rect.Zero
    private var cachedScrollParentCoords: LayoutCoordinates? = null
    private var cachedScrollNode: SemanticsNode? = null
    private var hasResolvedScrollNode: Boolean = false

    fun resolveScrollViewportBounds(
        boardCoords: LayoutCoordinates,
        semanticsOwner: SemanticsOwner?,
    ): Rect? {
        if (!boardCoords.isAttached || semanticsOwner == null) return null
        val parentCoords = boardCoords.parentLayoutCoordinates
        val cached = cachedScrollNode
        val cacheValid = hasResolvedScrollNode &&
            parentCoords === cachedScrollParentCoords &&
            (cached == null || cached.layoutInfo.isAttached)
        if (!cacheValid) {
            cachedScrollParentCoords = parentCoords
            cachedScrollNode = findScrollViewportNode(boardCoords, semanticsOwner)
            hasResolvedScrollNode = true
        }
        val rect = cachedScrollNode?.boundsInWindow ?: return null
        return rect.takeIf { it.width > 0f && it.height > 0f }
    }

    val isDragActive: Boolean
        get() = activePointerId != null || activeDrag != null

    val hoveredTarget: DropTarget
        get() = activeDrag?.let { findDropTarget(it.pointerInWindow) } ?: DropTarget.Outside

    fun sync(
        item: QuestionItem.Matching,
        externalPairs: Map<String, String>,
        fullPairs: Map<String, String?>,
        validRightIds: Set<String>,
        locked: Boolean,
        letterByOptionId: Map<String, String>,
        leftIndexById: Map<String, Int>,
        locale: AppLocale,
        announcementStrings: DragAnnouncementStrings,
        onAnswer: (AnswerValue) -> Unit,
        onSaveLifted: (String?) -> Unit,
    ) {
        this.item = item
        this.letterByOptionId = letterByOptionId
        this.leftIndexById = leftIndexById
        this.locale = locale
        this.announcementStrings = announcementStrings
        this.onAnswerCallback = onAnswer
        this.onSaveLiftedCallback = onSaveLifted

        if (locked) {
            pendingEmittedPairs.clear()
            lastExternalPairs = externalPairs
            // Run Lock synchronously during composition so late pointer/click events in the same frame see locked = true.
            if (!currentReducerState.locked) {
                val lockedState = MatchingReducer.reduce(currentReducerState, MatchingDragEvent.Lock).state
                currentReducerState = lockedState.copy(
                    pairs = fullPairs,
                    reuseRight = item.reuseRight,
                )
                activePointerId = null
                activeDrag = null
                if (liveAnnouncement.isNotEmpty()) {
                    liveAnnouncement = ""
                }
            } else if (
                currentReducerState.pairs != fullPairs ||
                currentReducerState.reuseRight != item.reuseRight ||
                currentReducerState.lifted != null
            ) {
                currentReducerState = MatchingDragState(
                    pairs = fullPairs,
                    lifted = null,
                    locked = true,
                    reuseRight = item.reuseRight,
                )
                activePointerId = null
                activeDrag = null
            }
            return
        }

        if (currentReducerState.locked) {
            pendingEmittedPairs.clear()
            lastExternalPairs = externalPairs
            currentReducerState = MatchingDragState(
                pairs = fullPairs,
                lifted = null,
                locked = false,
                reuseRight = item.reuseRight,
            )
            activePointerId = null
            activeDrag = null
            if (liveAnnouncement.isNotEmpty()) {
                liveAnnouncement = ""
            }
            return
        }

        val structureChanged = currentReducerState.reuseRight != item.reuseRight ||
            currentReducerState.pairs.keys != fullPairs.keys
        if (structureChanged) {
            pendingEmittedPairs.clear()
            lastExternalPairs = externalPairs
            currentReducerState = currentReducerState.copy(
                pairs = fullPairs,
                lifted = sanitizeLifted(currentReducerState.lifted, fullPairs, item.reuseRight, validRightIds),
                reuseRight = item.reuseRight,
            )
            return
        }

        if (externalPairs != lastExternalPairs) {
            lastExternalPairs = externalPairs
            // Match the latest emission so conflated A -> B -> A round-trips clear stale prefixes.
            val matchIndex = pendingEmittedPairs.indexOfLast { it == externalPairs }
            if (matchIndex >= 0) {
                repeat(matchIndex + 1) { pendingEmittedPairs.removeFirst() }
                if (pendingEmittedPairs.isEmpty() && currentReducerState.pairs != fullPairs) {
                    currentReducerState = currentReducerState.copy(
                        pairs = fullPairs,
                        lifted = sanitizeLifted(currentReducerState.lifted, fullPairs, item.reuseRight, validRightIds),
                    )
                }
            } else {
                pendingEmittedPairs.clear()
                currentReducerState = currentReducerState.copy(
                    pairs = fullPairs,
                    lifted = sanitizeLifted(currentReducerState.lifted, fullPairs, item.reuseRight, validRightIds),
                )
            }
        }
    }

    fun dispatch(event: MatchingDragEvent) {
        val prev = currentReducerState
        if (prev.locked) return
        val result = MatchingReducer.reduce(prev, event)
        currentReducerState = result.state
        uiRevision += 1
        onSaveLiftedCallback(encodeLifted(result.state.lifted))
        if (result.change != null) {
            val emittedAnswer = AnswerValues.matching(item, result.change)
            while (pendingEmittedPairs.size >= MAX_PENDING_EMITTED_PAIRS) {
                pendingEmittedPairs.removeFirst()
            }
            pendingEmittedPairs.addLast(emittedAnswer.pairs.orEmpty())
            onAnswerCallback(emittedAnswer)
        }
        val announcement = buildAnnouncement(prev, event, result.state, result.change != null)
        if (announcement != null) {
            liveAnnouncement = announcement
        }
    }

    fun startDrag(
        pointerId: PointerId,
        source: Lifted,
        optionId: String,
        startPointerInWindow: Offset,
        pointerInWindow: Offset,
        grabOffset: Offset,
        cardSize: IntSize,
    ): Boolean {
        if (currentReducerState.locked || activePointerId != null) return false
        if (currentReducerState.lifted != source) {
            dispatch(MatchingDragEvent.Lift(source))
            if (currentReducerState.lifted != source) return false
        }
        activePointerId = pointerId
        activeDrag = ActiveDrag(
            source = source,
            optionId = optionId,
            startPointerInWindow = startPointerInWindow,
            pointerInWindow = pointerInWindow,
            grabOffset = grabOffset,
            cardSize = cardSize,
        )
        return true
    }

    fun updateDragPointer(pointerInWindow: Offset) {
        val drag = activeDrag ?: return
        activeDrag = drag.copy(pointerInWindow = pointerInWindow)
    }

    fun finishDrag(pointerInWindow: Offset) {
        val wasActive = activeDrag != null
        activeDrag = null
        activePointerId = null
        if (!wasActive || currentReducerState.locked) return
        when (val target = findDropTarget(pointerInWindow)) {
            is DropTarget.Slot -> dispatch(MatchingDragEvent.DropOnSlot(target.leftId))
            DropTarget.Tray -> dispatch(MatchingDragEvent.DropOnTray)
            DropTarget.Outside -> dispatch(MatchingDragEvent.DropOutside)
        }
    }

    fun cancelDrag() {
        val wasActive = activeDrag != null
        activeDrag = null
        activePointerId = null
        if (wasActive && !currentReducerState.locked) {
            dispatch(MatchingDragEvent.Cancel)
        }
    }

    fun clearDragUiWithoutDrop() {
        activeDrag = null
        activePointerId = null
    }

    fun findDropTarget(windowPos: Offset): DropTarget {
        // Check the pinned tray before underlying slots so dropping on the tray never falls through.
        if (trayBoundsInWindow.width > 0f && trayBoundsInWindow.height > 0f && trayBoundsInWindow.contains(windowPos)) {
            return DropTarget.Tray
        }
        for ((leftId, rect) in slotBoundsInWindow) {
            if (rect.width > 0f && rect.height > 0f && rect.contains(windowPos)) {
                return DropTarget.Slot(leftId)
            }
        }
        return DropTarget.Outside
    }

    private fun letterForLifted(target: Lifted?, pairs: Map<String, String?>): String? {
        if (target == null) return null
        val optionId = when (target) {
            is Lifted.Tray -> target.optionId
            is Lifted.Slot -> pairs[target.leftId]
        } ?: return null
        return letterByOptionId[optionId]
    }

    private fun buildAnnouncement(
        prev: MatchingDragState,
        event: MatchingDragEvent,
        next: MatchingDragState,
        changed: Boolean,
    ): String? {
        val doneFmt = OptionOrdering.formatInteger(next.pairs.values.count { it != null }, locale)
        val totalFmt = OptionOrdering.formatInteger(item.left.size, locale)
        return when (event) {
            is MatchingDragEvent.Lift -> {
                if (next.lifted != null) {
                    val letter = letterForLifted(next.lifted, next.pairs) ?: return null
                    String.format(announcementStrings.lifted, letter)
                } else if (prev.lifted != null) {
                    announcementStrings.cancelled
                } else {
                    null
                }
            }
            is MatchingDragEvent.DropOnSlot -> {
                val placedOptionId = next.pairs[event.leftId]
                val placedLetter = placedOptionId?.let { letterByOptionId[it] }
                val targetNoFmt = OptionOrdering.formatInteger((leftIndexById[event.leftId] ?: 0) + 1, locale)
                if (!changed) {
                    val prevLetter = letterForLifted(prev.lifted, prev.pairs) ?: return null
                    return String.format(announcementStrings.returned, prevLetter)
                }
                val prevLifted = prev.lifted
                if (prevLifted is Lifted.Slot && !prev.reuseRight) {
                    val displacedOptionId = next.pairs[prevLifted.leftId]
                    val displacedLetter = displacedOptionId?.let { letterByOptionId[it] }
                    val sourceNoFmt = OptionOrdering.formatInteger((leftIndexById[prevLifted.leftId] ?: 0) + 1, locale)
                    if (placedLetter != null && displacedLetter != null) {
                        return String.format(
                            announcementStrings.swapped,
                            placedLetter,
                            targetNoFmt,
                            displacedLetter,
                            sourceNoFmt,
                            doneFmt,
                            totalFmt,
                        )
                    }
                }
                placedLetter?.let {
                    String.format(announcementStrings.placed, it, targetNoFmt, doneFmt, totalFmt)
                }
            }
            MatchingDragEvent.DropOnTray -> {
                val prevLifted = prev.lifted
                if (changed && prevLifted is Lifted.Slot) {
                    val fromNoFmt = OptionOrdering.formatInteger((leftIndexById[prevLifted.leftId] ?: 0) + 1, locale)
                    String.format(announcementStrings.unpaired, fromNoFmt, doneFmt, totalFmt)
                } else {
                    val prevLetter = letterForLifted(prevLifted, prev.pairs) ?: return null
                    String.format(announcementStrings.returned, prevLetter)
                }
            }
            is MatchingDragEvent.Unpair -> {
                if (!changed) return null
                val leftNoFmt = OptionOrdering.formatInteger((leftIndexById[event.leftId] ?: 0) + 1, locale)
                String.format(announcementStrings.unpaired, leftNoFmt, doneFmt, totalFmt)
            }
            MatchingDragEvent.Cancel -> if (prev.lifted != null) announcementStrings.cancelled else null
            MatchingDragEvent.DropOutside -> {
                val prevLetter = letterForLifted(prev.lifted, prev.pairs) ?: return null
                String.format(announcementStrings.returned, prevLetter)
            }
            MatchingDragEvent.Lock -> null
        }
    }
}

private fun buildFullPairs(
    left: List<MatchingSideItem>,
    rawPairs: Map<String, String>?,
    validRightIds: Set<String>,
): LinkedHashMap<String, String?> = LinkedHashMap<String, String?>(left.size).apply {
    for (leftItem in left) {
        val rawRight = rawPairs?.get(leftItem.id)
        put(leftItem.id, rawRight?.takeIf { it in validRightIds })
    }
}

private fun sanitizeLifted(
    lifted: Lifted?,
    pairs: Map<String, String?>,
    reuseRight: Boolean,
    validRightIds: Set<String>,
): Lifted? = when (lifted) {
    null -> null
    is Lifted.Slot -> if (pairs[lifted.leftId] != null) lifted else null
    is Lifted.Tray -> if (lifted.optionId in validRightIds && (reuseRight || lifted.optionId !in pairs.values)) {
        lifted
    } else {
        null
    }
}

private fun encodeLifted(lifted: Lifted?): String? = when (lifted) {
    null -> null
    is Lifted.Tray -> "tray:${lifted.optionId}"
    is Lifted.Slot -> "slot:${lifted.leftId}"
}

private fun decodeLifted(raw: String?): Lifted? {
    if (raw == null) return null
    return when {
        raw.startsWith("tray:") -> Lifted.Tray(raw.removePrefix("tray:"))
        raw.startsWith("slot:") -> Lifted.Slot(raw.removePrefix("slot:"))
        else -> null
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MatchingQuestionView(
    item: QuestionItem.Matching,
    answer: MatchingAnswer?,
    mode: QuestionMode,
    flagged: Boolean,
    onAnswer: (AnswerValue) -> Unit,
    onFlag: (() -> Unit)?,
    assets: AttemptAssetSource?,
    formulaEngine: FormulaEngine?,
    attachments: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val brand = Thi360Theme.colors
    val status = Thi360Theme.statusColors
    val locale = LocalAppLocale.current
    val density = LocalDensity.current
    val semanticsOwner = (LocalView.current as? RootForTest)?.semanticsOwner

    val orderedRight = remember(item.right, item.optionOrder) {
        OptionOrdering.orderById(item.right, item.optionOrder) { it.id }
    }
    val rightById = remember(orderedRight) {
        orderedRight.mapIndexed { index, rightItem ->
            rightItem.id to (OptionOrdering.matchLetter(index) to rightItem)
        }.toMap()
    }
    val validRightIds = remember(orderedRight) { orderedRight.mapTo(HashSet()) { it.id } }
    val letterByOptionId = remember(rightById) { rightById.mapValues { it.value.first } }
    val leftIndexById = remember(item.left) {
        item.left.mapIndexed { index, leftItem -> leftItem.id to index }.toMap()
    }
    val isLocked = mode !is QuestionMode.Answering

    val announcementStrings = DragAnnouncementStrings(
        lifted = stringResource(R.string.question_drag_announcedLifted),
        placed = stringResource(R.string.question_drag_announcedPlaced),
        swapped = stringResource(R.string.question_drag_announcedSwapped),
        unpaired = stringResource(R.string.question_drag_announcedUnpaired),
        cancelled = stringResource(R.string.question_drag_announcedCancelled),
        returned = stringResource(R.string.question_drag_announcedReturned),
    )

    QuestionFrame(
        item = item,
        mode = mode,
        flagged = flagged,
        onFlag = onFlag,
        assets = assets,
        formulaEngine = formulaEngine,
        attachments = attachments,
        modifier = modifier,
    ) {
        if (mode is QuestionMode.Review) {
            MatchingReviewTable(
                item = item,
                orderedRight = orderedRight,
                pairs = answer?.pairs.orEmpty(),
                review = mode.review,
                assets = assets,
                formulaEngine = formulaEngine,
            )
            return@QuestionFrame
        }

        val externalPairs: Map<String, String> = answer?.pairs.orEmpty()
        val fullPairs = remember(item.left, externalPairs, validRightIds) {
            buildFullPairs(item.left, answer?.pairs, validRightIds)
        }
        var savedLiftedRaw by rememberSaveable(item.id) { mutableStateOf<String?>(null) }

        val controller = remember(item.id) {
            val restoredLifted = sanitizeLifted(
                lifted = decodeLifted(savedLiftedRaw),
                pairs = fullPairs,
                reuseRight = item.reuseRight,
                validRightIds = validRightIds,
            )
            MatchingDragController(
                initialItem = item,
                initialPairs = fullPairs,
                initialLifted = restoredLifted,
                initialLocked = isLocked,
                initialExternalPairs = externalPairs,
            )
        }

        controller.sync(
            item = item,
            externalPairs = externalPairs,
            fullPairs = fullPairs,
            validRightIds = validRightIds,
            locked = isLocked,
            letterByOptionId = letterByOptionId,
            leftIndexById = leftIndexById,
            locale = locale,
            announcementStrings = announcementStrings,
            onAnswer = onAnswer,
            onSaveLifted = { savedLiftedRaw = it },
        )

        SideEffect {
            val encoded = encodeLifted(controller.currentReducerState.lifted)
            if (savedLiftedRaw != encoded) {
                savedLiftedRaw = encoded
            }
            if (isLocked && controller.activeDrag != null) {
                controller.clearDragUiWithoutDrop()
            }
        }

        @Suppress("UNUSED_VARIABLE")
        val rev = controller.uiRevision
        val state = controller.currentReducerState
        val activeDrag = if (isLocked) null else controller.activeDrag
        val lifted = if (isLocked) null else state.lifted
        val liftedLetter = when (lifted) {
            is Lifted.Tray -> letterByOptionId[lifted.optionId]
            is Lifted.Slot -> state.pairs[lifted.leftId]?.let { letterByOptionId[it] }
            null -> null
        }
        val usedRightIds = state.pairs.values.filterNotNull().toSet()
        val doneCount = state.pairs.values.count { it != null }
        val doneFmt = OptionOrdering.formatInteger(doneCount, locale)
        val totalFmt = OptionOrdering.formatInteger(item.left.size, locale)

        val nestedScrollDispatcher = remember { NestedScrollDispatcher() }
        val noOpNestedConnection = remember { object : NestedScrollConnection {} }
        val edgeThresholdPx = with(density) { AUTO_SCROLL_EDGE_DP.toPx() }
        val maxScrollStepPx = with(density) { AUTO_SCROLL_MAX_STEP_DP.toPx() }
        val touchSlopPx = LocalViewConfiguration.current.touchSlop

        LaunchedEffect(activeDrag != null, isLocked) {
            if (activeDrag == null || isLocked) return@LaunchedEffect
            while (controller.activeDrag != null && !controller.currentReducerState.locked) {
                val drag = controller.activeDrag ?: break
                val viewport = controller.viewportWindowBounds
                if (viewport.height > 0f) {
                    val pointerY = drag.pointerInWindow.y
                    val startY = drag.startPointerInWindow.y
                    val scrollDelta = when {
                        pointerY < viewport.top + edgeThresholdPx && pointerY < startY - touchSlopPx -> {
                            val ratio = ((viewport.top + edgeThresholdPx - pointerY) / edgeThresholdPx).coerceIn(0f, 1f)
                            maxScrollStepPx * ratio
                        }
                        pointerY > viewport.bottom - edgeThresholdPx && pointerY > startY + touchSlopPx -> {
                            val ratio = ((pointerY - (viewport.bottom - edgeThresholdPx)) / edgeThresholdPx).coerceIn(0f, 1f)
                            -maxScrollStepPx * ratio
                        }
                        else -> 0f
                    }
                    if (scrollDelta != 0f) {
                        val available = Offset(0f, scrollDelta)
                        val preConsumed = nestedScrollDispatcher.dispatchPreScroll(available, NestedScrollSource.UserInput)
                        val remaining = available - preConsumed
                        nestedScrollDispatcher.dispatchPostScroll(Offset.Zero, remaining, NestedScrollSource.UserInput)
                    }
                }
                delay(AUTO_SCROLL_FRAME_MS)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .nestedScroll(noOpNestedConnection, nestedScrollDispatcher),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val counterChipText = stringResource(R.string.question_matchDone, doneFmt, totalFmt)
            val carryingStatusText = when {
                activeDrag != null && liftedLetter != null ->
                    stringResource(R.string.question_drag_draggingHint, liftedLetter)
                liftedLetter != null ->
                    stringResource(R.string.question_drag_carryingHint, liftedLetter)
                else -> null
            }
            val liveTextForSemantics = if (isLocked) "" else (carryingStatusText ?: controller.liveAnnouncement)

            if (!isLocked) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(
                            if (item.reuseRight) {
                                R.string.question_matchReusable
                            } else {
                                R.string.question_matchExclusive
                            },
                        ),
                        color = brand.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier
                            .alpha(if (carryingStatusText == null) 1f else 0f)
                            .then(if (carryingStatusText != null) Modifier.clearAndSetSemantics {} else Modifier),
                    )
                    if (carryingStatusText != null) {
                        Text(
                            text = carryingStatusText,
                            color = brand.primaryText,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .semantics {
                                    liveRegion = LiveRegionMode.Polite
                                    contentDescription = liveTextForSemantics
                                }
                                .testTag(QuestionTestTags.MATCH_LIVE_STATUS),
                        )
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(status.infoBg)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = counterChipText,
                        color = status.info,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.testTag(QuestionTestTags.MATCH_COUNTER),
                    )
                }

                if (!isLocked && carryingStatusText == null) {
                    Box(
                        modifier = Modifier
                            .size(1.dp)
                            .semantics {
                                liveRegion = LiveRegionMode.Polite
                                if (liveTextForSemantics.isNotEmpty()) {
                                    contentDescription = liveTextForSemantics
                                }
                            }
                            .testTag(QuestionTestTags.MATCH_LIVE_STATUS),
                    )
                }
            }

            var boardHeightPx by remember(item.id) { mutableIntStateOf(0) }
            var trayHeightPx by remember(item.id) { mutableIntStateOf(0) }
            var stickyRawOffsetPx by remember(item.id) { mutableIntStateOf(0) }
            var visibleViewportHeightPx by remember(item.id) { mutableIntStateOf(0) }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        controller.boardOriginInWindow = coords.positionInWindow()
                        val rawTop = coords.positionInWindow().y
                        val clipped = coords.boundsInWindow()
                        boardHeightPx = coords.size.height

                        val viewportRect = controller.resolveScrollViewportBounds(coords, semanticsOwner)
                        if (viewportRect != null) {
                            controller.viewportWindowBounds = viewportRect
                            visibleViewportHeightPx = viewportRect.height.roundToInt()
                            if (clipped.height > 0f) {
                                stickyRawOffsetPx = (maxOf(clipped.top, viewportRect.top) - rawTop)
                                    .roundToInt()
                                    .coerceAtLeast(0)
                            } else if (rawTop >= viewportRect.top) {
                                stickyRawOffsetPx = 0
                            }
                        } else {
                            controller.viewportWindowBounds = Rect.Zero
                            visibleViewportHeightPx = 0
                            stickyRawOffsetPx = 0
                        }
                    },
            ) {
                val isWide = maxWidth >= MATCHING_WIDE_BREAKPOINT_DP
                val trayTitle = if (isLocked) {
                    stringResource(R.string.question_drag_trayTitleLocked, doneFmt, totalFmt)
                } else {
                    stringResource(R.string.question_drag_trayTitleActive, doneFmt, totalFmt)
                }
                val canPinPhoneTray = visibleViewportHeightPx > 0 &&
                    trayHeightPx <= (visibleViewportHeightPx * PHONE_TRAY_STICKY_MAX_FRACTION).roundToInt()
                val stickyMaxPx = (boardHeightPx - trayHeightPx).coerceAtLeast(0)
                val stickyOffsetY = if (isWide || canPinPhoneTray) {
                    stickyRawOffsetPx.coerceIn(0, stickyMaxPx)
                } else {
                    0
                }

                val trayContent: @Composable (Modifier, Int, Boolean) -> Unit = { trayModifier, columnCount, isPinned ->
                    MatchingTraySection(
                        title = trayTitle,
                        orderedRight = orderedRight,
                        usedRightIds = usedRightIds,
                        reuseRight = item.reuseRight,
                        isLocked = isLocked,
                        lifted = lifted,
                        activeDrag = activeDrag,
                        columnCount = columnCount,
                        isPinned = isPinned,
                        controller = controller,
                        assets = assets,
                        formulaEngine = formulaEngine,
                        mode = mode,
                        modifier = trayModifier,
                    )
                }

                val slotsContent: @Composable (Modifier) -> Unit = { slotsModifier ->
                    MatchingSlotsColumn(
                        item = item,
                        state = state,
                        rightById = rightById,
                        isLocked = isLocked,
                        lifted = lifted,
                        liftedLetter = liftedLetter,
                        activeDrag = activeDrag,
                        hoveredTarget = controller.hoveredTarget,
                        controller = controller,
                        locale = locale,
                        assets = assets,
                        formulaEngine = formulaEngine,
                        mode = mode,
                        modifier = slotsModifier,
                    )
                }

                if (isWide) {
                    val trayWidth = (maxWidth * 0.36f).coerceIn(220.dp, 400.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        slotsContent(Modifier.weight(1f))
                        trayContent(
                            Modifier
                                .width(trayWidth)
                                .zIndex(2f)
                                .offset { IntOffset(0, stickyOffsetY) }
                                .onSizeChanged { trayHeightPx = it.height }
                                .onGloballyPositioned { coords ->
                                    controller.trayBoundsInWindow = coords.boundsInWindow()
                                },
                            1,
                            false,
                        )
                    }
                } else {
                    val phoneTrayCols = if (density.fontScale >= SINGLE_COLUMN_TRAY_FONT_SCALE) 1 else 2
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        trayContent(
                            Modifier
                                .fillMaxWidth()
                                .zIndex(2f)
                                .offset { IntOffset(0, stickyOffsetY) }
                                .onSizeChanged { trayHeightPx = it.height }
                                .onGloballyPositioned { coords ->
                                    controller.trayBoundsInWindow = coords.boundsInWindow()
                                },
                            phoneTrayCols,
                            stickyOffsetY > 0,
                        )
                        slotsContent(Modifier.fillMaxWidth())
                    }
                }

                if (activeDrag != null) {
                    val draggedEntry = rightById[activeDrag.optionId]
                    if (draggedEntry != null) {
                        val localOffset = activeDrag.pointerInWindow -
                            controller.boardOriginInWindow -
                            activeDrag.grabOffset
                        val overlayWidthDp = with(density) {
                            activeDrag.cardSize.width.coerceAtLeast(1).toDp()
                        }
                        Box(
                            modifier = Modifier
                                .zIndex(10f)
                                .offset {
                                    IntOffset(
                                        x = localOffset.x.roundToInt(),
                                        y = localOffset.y.roundToInt(),
                                    )
                                }
                                .width(overlayWidthDp)
                                .graphicsLayer { rotationZ = -2f }
                                .testTag(QuestionTestTags.MATCH_DRAG_OVERLAY),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = brand.bgSurface,
                                shadowElevation = 12.dp,
                                border = BorderStroke(2.dp, brand.primaryFill),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                MatchOptionCardBody(
                                    letter = draggedEntry.first,
                                    html = draggedEntry.second.content,
                                    showGrip = true,
                                    gripTint = brand.primaryText,
                                    assets = assets,
                                    mode = mode.toRichContentMode(),
                                    formulaEngine = formulaEngine,
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.question_matchDoneNote),
                color = brand.textMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
        }
    }
}

@Composable
private fun MatchingTraySection(
    title: String,
    orderedRight: List<MatchingSideItem>,
    usedRightIds: Set<String>,
    reuseRight: Boolean,
    isLocked: Boolean,
    lifted: Lifted?,
    activeDrag: ActiveDrag?,
    columnCount: Int,
    isPinned: Boolean,
    controller: MatchingDragController,
    assets: AttemptAssetSource?,
    formulaEngine: FormulaEngine?,
    mode: QuestionMode,
    modifier: Modifier = Modifier,
) {
    val brand = Thi360Theme.colors
    val trayShape = RoundedCornerShape(16.dp)
    val trayLabel = stringResource(R.string.question_drag_trayLabel)
    val isTrayTargetHighlighted = !isLocked &&
        activeDrag != null &&
        activeDrag.source is Lifted.Slot &&
        controller.hoveredTarget == DropTarget.Tray

    Surface(
        shape = trayShape,
        color = if (isTrayTargetHighlighted) brand.primaryContainer else brand.bgSubtle,
        shadowElevation = if (isPinned) 4.dp else 0.dp,
        border = BorderStroke(
            width = if (isTrayTargetHighlighted) 2.dp else 1.dp,
            color = if (isTrayTargetHighlighted) brand.primaryFill else brand.border,
        ),
        modifier = modifier
            .semantics { contentDescription = trayLabel }
            .testTag(QuestionTestTags.MATCH_TRAY),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                color = brand.textSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            )

            val rows = remember(orderedRight, columnCount) {
                if (columnCount <= 1) {
                    orderedRight.mapIndexed { idx, item -> listOf(idx to item) }
                } else {
                    orderedRight.mapIndexed { idx, item -> idx to item }.chunked(columnCount)
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rows.forEach { rowEntries ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        rowEntries.forEach { (optIndex, rightItem) ->
                            Box(modifier = Modifier.weight(1f)) {
                                val isUsedElsewhere = !reuseRight && rightItem.id in usedRightIds
                                if (isUsedElsewhere) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 56.dp)
                                            .dashedBorder(
                                                color = brand.border,
                                                strokeWidth = 1.dp,
                                                cornerRadius = 12.dp,
                                            )
                                            .testTag(QuestionTestTags.matchTrayPlaceholder(rightItem.id)),
                                    )
                                } else {
                                    val letter = OptionOrdering.matchLetter(optIndex)
                                    val source = Lifted.Tray(rightItem.id)
                                    val isDraggingThis = activeDrag?.source == source
                                    val isLiftedThis = !isDraggingThis && lifted == source
                                    TrayOptionCard(
                                        rightItem = rightItem,
                                        letter = letter,
                                        isLocked = isLocked,
                                        isLifted = isLiftedThis,
                                        isDragging = isDraggingThis,
                                        hasAnyLifted = lifted != null,
                                        controller = controller,
                                        assets = assets,
                                        formulaEngine = formulaEngine,
                                        mode = mode,
                                    )
                                }
                            }
                        }
                        if (columnCount > 1 && rowEntries.size < columnCount) {
                            repeat(columnCount - rowEntries.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrayOptionCard(
    rightItem: MatchingSideItem,
    letter: String,
    isLocked: Boolean,
    isLifted: Boolean,
    isDragging: Boolean,
    hasAnyLifted: Boolean,
    controller: MatchingDragController,
    assets: AttemptAssetSource?,
    formulaEngine: FormulaEngine?,
    mode: QuestionMode,
) {
    val brand = Thi360Theme.colors
    val shape = RoundedCornerShape(12.dp)
    val source = Lifted.Tray(rightItem.id)
    var cardCoords by remember(rightItem.id) { mutableStateOf<LayoutCoordinates?>(null) }
    var cardBounds by remember(rightItem.id) { mutableStateOf(Rect.Zero) }
    var cardSize by remember(rightItem.id) { mutableStateOf(IntSize.Zero) }

    val cardBaseDesc = stringResource(R.string.question_drag_cardLabel, letter)
    val cardHint = when {
        isLocked -> ""
        isLifted -> stringResource(R.string.question_drag_cardLiftedHint)
        else -> stringResource(R.string.question_drag_cardHint)
    }
    val cardDesc = if (cardHint.isEmpty()) cardBaseDesc else "$cardBaseDesc. $cardHint"
    val liftedStateDesc = stringResource(R.string.question_drag_cardStateLifted)
    val cancelLabel = stringResource(R.string.question_drag_cancelLift)

    val bgColor = when {
        isLifted -> brand.primaryContainer
        isDragging -> Color.Transparent
        else -> brand.bgSurface
    }
    val borderMod = when {
        isLifted -> Modifier.border(2.dp, brand.primaryFill, shape)
        isDragging -> Modifier.dashedBorder(brand.borderStrong, 1.dp, 12.dp)
        else -> Modifier.border(1.dp, brand.border, shape)
    }

    Surface(
        shape = shape,
        color = bgColor,
        shadowElevation = if (isLifted) 4.dp else 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .onGloballyPositioned { coords ->
                cardCoords = coords
                cardBounds = coords.boundsInWindow()
                cardSize = coords.size
            }
            .clip(shape)
            .then(borderMod)
            .then(
                if (!isLocked) {
                    Modifier
                        .dragAfterHold(
                            key = source,
                            isLocked = isLocked,
                            controller = controller,
                            getWindowPos = { local ->
                                cardCoords?.takeIf { it.isAttached }?.localToWindow(local)
                                    ?: (cardBounds.topLeft + local)
                            },
                            getSize = { cardSize },
                            optionId = rightItem.id,
                        )
                        .clickable(
                            role = Role.Button,
                            onClick = {
                                if (!controller.isDragActive && !controller.currentReducerState.locked) {
                                    controller.dispatch(MatchingDragEvent.Lift(source))
                                }
                            },
                        )
                } else {
                    Modifier.semantics { disabled() }
                },
            )
            .semantics(mergeDescendants = true) {
                contentDescription = cardDesc
                role = Role.Button
                selected = isLifted
                if (isLifted) {
                    stateDescription = liftedStateDesc
                }
                if (!isLocked && hasAnyLifted) {
                    customActions = listOf(
                        CustomAccessibilityAction(cancelLabel) {
                            controller.dispatch(MatchingDragEvent.Cancel)
                            true
                        },
                    )
                }
            }
            .testTag(QuestionTestTags.matchCard(rightItem.id)),
    ) {
        MatchOptionCardBody(
            letter = letter,
            html = rightItem.content,
            showGrip = !isLocked,
            gripTint = if (isLifted) brand.primaryText else brand.textMuted,
            letterColor = if (isLifted) brand.primaryText else brand.text,
            assets = assets,
            mode = mode.toRichContentMode(),
            formulaEngine = formulaEngine,
            modifier = if (isDragging) Modifier.alpha(0.38f) else Modifier,
        )
    }
}

@Composable
private fun MatchingSlotsColumn(
    item: QuestionItem.Matching,
    state: MatchingDragState,
    rightById: Map<String, Pair<String, MatchingSideItem>>,
    isLocked: Boolean,
    lifted: Lifted?,
    liftedLetter: String?,
    activeDrag: ActiveDrag?,
    hoveredTarget: DropTarget,
    controller: MatchingDragController,
    locale: AppLocale,
    assets: AttemptAssetSource?,
    formulaEngine: FormulaEngine?,
    mode: QuestionMode,
    modifier: Modifier = Modifier,
) {
    val slotsLabel = stringResource(R.string.question_drag_slotsLabel)
    Column(
        modifier = modifier
            .semantics { contentDescription = slotsLabel }
            .testTag(QuestionTestTags.MATCH_SLOTS),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item.left.forEachIndexed { index, leftItem ->
            val pickedRightId = state.pairs[leftItem.id]
            val pickedEntry = pickedRightId?.let { rightById[it] }
            MatchingSlotRow(
                index = index,
                leftItem = leftItem,
                pickedEntry = pickedEntry,
                reuseRight = item.reuseRight,
                isLocked = isLocked,
                lifted = lifted,
                liftedLetter = liftedLetter,
                activeDrag = activeDrag,
                isHovered = hoveredTarget == DropTarget.Slot(leftItem.id),
                controller = controller,
                locale = locale,
                assets = assets,
                formulaEngine = formulaEngine,
                mode = mode,
            )
        }
    }
}

@Composable
private fun MatchingSlotRow(
    index: Int,
    leftItem: MatchingSideItem,
    pickedEntry: Pair<String, MatchingSideItem>?,
    reuseRight: Boolean,
    isLocked: Boolean,
    lifted: Lifted?,
    liftedLetter: String?,
    activeDrag: ActiveDrag?,
    isHovered: Boolean,
    controller: MatchingDragController,
    locale: AppLocale,
    assets: AttemptAssetSource?,
    formulaEngine: FormulaEngine?,
    mode: QuestionMode,
) {
    val brand = Thi360Theme.colors
    val rowShape = RoundedCornerShape(12.dp)
    val slotShape = RoundedCornerShape(12.dp)
    val indexFmt = OptionOrdering.formatInteger(index + 1, locale)
    val slotSource = Lifted.Slot(leftItem.id)
    val isDraggingThisSlot = activeDrag?.source == slotSource
    val isLiftedThisSlot = !isDraggingThisSlot && lifted == slotSource
    val hasOtherLifted = lifted != null && lifted != slotSource
    val carryingFromSlot = lifted is Lifted.Slot

    var slotCoords by remember(leftItem.id) { mutableStateOf<LayoutCoordinates?>(null) }
    var slotBounds by remember(leftItem.id) { mutableStateOf(Rect.Zero) }
    var slotSize by remember(leftItem.id) { mutableStateOf(IntSize.Zero) }

    val baseSlotLabel = if (pickedEntry != null) {
        stringResource(R.string.question_drag_slotFilledLabel, indexFmt, pickedEntry.first)
    } else {
        stringResource(R.string.question_drag_slotEmptyLabel, indexFmt)
    }
    val slotHint = when {
        isLocked -> ""
        hasOtherLifted && liftedLetter != null -> when {
            pickedEntry == null -> stringResource(R.string.question_drag_slotPlaceHint, liftedLetter)
            carryingFromSlot && !reuseRight -> stringResource(R.string.question_drag_slotSwapHint, liftedLetter)
            else -> stringResource(R.string.question_drag_slotReplaceHint, liftedLetter)
        }
        isLiftedThisSlot -> stringResource(R.string.question_drag_cardLiftedHint)
        pickedEntry != null -> stringResource(R.string.question_drag_cardHint)
        else -> ""
    }
    val fullSlotDesc = if (slotHint.isEmpty()) baseSlotLabel else "$baseSlotLabel. $slotHint"
    val clearLabel = stringResource(R.string.question_matchClear, indexFmt)
    val cancelLabel = stringResource(R.string.question_drag_cancelLift)
    val liftedStateDesc = stringResource(R.string.question_drag_cardStateLifted)

    val rowBg = if (!isLocked && pickedEntry != null) brand.bgSubtle else brand.bgSurface

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(rowBg)
            .border(1.dp, brand.border, rowShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = "$indexFmt.",
                color = brand.text,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Medium,
            )
            val leftDoc = remember(leftItem.content) { RichHtmlParser.parse(leftItem.content) }
            RichContentView(
                document = leftDoc,
                assets = assets,
                mode = mode.toRichContentMode(),
                formulaEngine = formulaEngine,
                textSizeSp = 15f,
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val slotBg = when {
                isHovered && !isLocked -> brand.primaryContainer
                isLiftedThisSlot -> brand.primaryContainer
                isDraggingThisSlot -> Color.Transparent
                isLocked && pickedEntry == null -> brand.bgSubtle
                pickedEntry != null -> brand.bgSurface
                else -> Color.Transparent
            }
            val slotBorderMod = when {
                isHovered && !isLocked -> Modifier.border(2.dp, brand.primaryFill, slotShape)
                isLiftedThisSlot -> Modifier.border(2.dp, brand.primaryFill, slotShape)
                isDraggingThisSlot -> Modifier.dashedBorder(brand.borderStrong, 1.dp, 12.dp)
                !isLocked && lifted != null -> Modifier.dashedBorder(brand.primaryFill, 2.dp, 12.dp)
                pickedEntry != null -> Modifier.border(1.dp, brand.border, slotShape)
                isLocked -> Modifier.border(1.dp, brand.border, slotShape)
                else -> Modifier.dashedBorder(brand.borderStrong, 1.dp, 12.dp)
            }

            val slotInteractiveMod = if (!isLocked) {
                val dragMod = if (pickedEntry != null) {
                    Modifier.dragAfterHold(
                        key = slotSource,
                        isLocked = isLocked,
                        controller = controller,
                        getWindowPos = { local ->
                            slotCoords?.takeIf { it.isAttached }?.localToWindow(local)
                                ?: (slotBounds.topLeft + local)
                        },
                        getSize = { slotSize },
                        optionId = pickedEntry.second.id,
                    )
                } else {
                    Modifier
                }
                dragMod.clickable(
                    role = Role.Button,
                    onClick = {
                        if (controller.isDragActive || controller.currentReducerState.locked) {
                            return@clickable
                        }
                        val currentLifted = controller.currentReducerState.lifted
                        when {
                            currentLifted == null -> if (pickedEntry != null) {
                                controller.dispatch(MatchingDragEvent.Lift(slotSource))
                            }
                            currentLifted == slotSource ->
                                controller.dispatch(MatchingDragEvent.Lift(slotSource))
                            else -> controller.dispatch(MatchingDragEvent.DropOnSlot(leftItem.id))
                        }
                    },
                )
            } else {
                Modifier.semantics { disabled() }
            }

            Surface(
                shape = slotShape,
                color = slotBg,
                shadowElevation = if (isLiftedThisSlot) 4.dp else 0.dp,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .onGloballyPositioned { coords ->
                        slotCoords = coords
                        val rect = coords.boundsInWindow()
                        slotBounds = rect
                        slotSize = coords.size
                        controller.slotBoundsInWindow[leftItem.id] = rect
                    }
                    .clip(slotShape)
                    .then(slotBorderMod)
                    .then(slotInteractiveMod)
                    .semantics(mergeDescendants = true) {
                        contentDescription = fullSlotDesc
                        role = Role.Button
                        selected = isLiftedThisSlot
                        if (isLiftedThisSlot) {
                            stateDescription = liftedStateDesc
                        }
                        if (!isLocked) {
                            val actions = buildList {
                                if (lifted != null) {
                                    add(
                                        CustomAccessibilityAction(cancelLabel) {
                                            controller.dispatch(MatchingDragEvent.Cancel)
                                            true
                                        },
                                    )
                                }
                                if (pickedEntry != null) {
                                    add(
                                        CustomAccessibilityAction(clearLabel) {
                                            controller.dispatch(MatchingDragEvent.Unpair(leftItem.id))
                                            true
                                        },
                                    )
                                }
                            }
                            if (actions.isNotEmpty()) {
                                customActions = actions
                            }
                        }
                    }
                    .testTag(QuestionTestTags.matchSlot(leftItem.id)),
            ) {
                if (pickedEntry != null) {
                    MatchOptionCardBody(
                        letter = pickedEntry.first,
                        html = pickedEntry.second.content,
                        showGrip = !isLocked,
                        gripTint = if (isLiftedThisSlot) brand.primaryText else brand.textMuted,
                        letterColor = if (isLiftedThisSlot) brand.primaryText else brand.text,
                        assets = assets,
                        mode = mode.toRichContentMode(),
                        formulaEngine = formulaEngine,
                        modifier = if (isDraggingThisSlot) Modifier.alpha(0.38f) else Modifier,
                    )
                } else {
                    val emptyText = when {
                        isLocked -> stringResource(R.string.question_notMatched)
                        activeDrag != null && isHovered && liftedLetter != null ->
                            stringResource(R.string.question_drag_releaseToPlace, liftedLetter)
                        lifted != null && liftedLetter != null ->
                            stringResource(R.string.question_drag_tapToPlace, liftedLetter)
                        else -> stringResource(R.string.question_drag_dropPlaceholder)
                    }
                    val emptyColor = if (!isLocked && (lifted != null || isHovered)) {
                        brand.primaryText
                    } else {
                        brand.textMuted
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = emptyText,
                            color = emptyColor,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            fontWeight = if (!isLocked && lifted != null) FontWeight.Medium else FontWeight.Normal,
                        )
                    }
                }
            }

            if (pickedEntry != null && !isLocked) {
                IconButton(
                    onClick = {
                        if (!controller.currentReducerState.locked) {
                            controller.dispatch(MatchingDragEvent.Unpair(leftItem.id))
                        }
                    },
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics {
                            contentDescription = clearLabel
                            role = Role.Button
                        }
                        .testTag(QuestionTestTags.matchClear(leftItem.id)),
                ) {
                    Icon(
                        imageVector = QuestionIcons.Close,
                        contentDescription = null,
                        tint = brand.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Modifier.dragAfterHold(
    key: Lifted,
    isLocked: Boolean,
    controller: MatchingDragController,
    getWindowPos: (Offset) -> Offset,
    getSize: () -> IntSize,
    optionId: String,
): Modifier {
    val latestOptionId by rememberUpdatedState(optionId)
    val latestGetWindowPos by rememberUpdatedState(getWindowPos)
    val latestGetSize by rememberUpdatedState(getSize)

    return pointerInput(key, isLocked) {
        if (isLocked) return@pointerInput
        awaitHoldThenDrag(
            source = key,
            controller = controller,
            getOptionId = { latestOptionId },
            getWindowPos = { latestGetWindowPos(it) },
            getSize = { latestGetSize() },
        )
    }
}

private suspend fun PointerInputScope.awaitHoldThenDrag(
    source: Lifted,
    controller: MatchingDragController,
    getOptionId: () -> String,
    getWindowPos: (Offset) -> Offset,
    getSize: () -> IntSize,
) {
    val touchSlop = viewConfiguration.touchSlop
    awaitEachGesture {
        // Await down first; returning before awaitFirstDown spins awaitEachGesture in a tight CPU loop after cancel/up.
        val down = awaitFirstDown(requireUnconsumed = false)
        if (controller.currentReducerState.locked || controller.isDragActive) return@awaitEachGesture

        val downTime = down.uptimeMillis
        val downPos = down.position
        var currentPos = downPos
        var elapsed = 0L
        var holdActivated = false
        var dragged = false

        try {
            // Check both timeout and event uptime so virtual test clocks advance cleanly.
            while (true) {
                val waitMs = (DRAG_HOLD_TIMEOUT_MS - elapsed).coerceAtLeast(1L)
                val event = withTimeoutOrNull(waitMs) {
                    awaitPointerEvent(PointerEventPass.Main)
                }
                if (event == null) {
                    holdActivated = true
                    break
                }
                if (controller.currentReducerState.locked || controller.isDragActive || event.type == PointerEventType.Unknown) {
                    return@awaitEachGesture
                }
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null || !change.pressed || change.isConsumed) {
                    return@awaitEachGesture
                }
                currentPos = change.position
                elapsed = change.uptimeMillis - downTime
                if (elapsed >= DRAG_HOLD_TIMEOUT_MS) {
                    if (!controller.currentReducerState.locked && !controller.isDragActive) {
                        change.consume()
                    }
                    holdActivated = true
                    break
                }
                if ((currentPos - downPos).getDistance() > touchSlop) {
                    return@awaitEachGesture
                }
            }

            if (!holdActivated || controller.currentReducerState.locked || controller.isDragActive) {
                return@awaitEachGesture
            }

            val started = controller.startDrag(
                pointerId = down.id,
                source = source,
                optionId = getOptionId(),
                startPointerInWindow = getWindowPos(downPos),
                pointerInWindow = getWindowPos(currentPos),
                grabOffset = downPos,
                cardSize = getSize(),
            )
            if (!started) return@awaitEachGesture
            dragged = true

            while (true) {
                // Consume on Initial pass once dragging so nested clickables and scroll containers cannot intercept.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (controller.currentReducerState.locked) {
                    controller.clearDragUiWithoutDrop()
                    return@awaitEachGesture
                }
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null || change.isConsumed || event.type == PointerEventType.Unknown) {
                    controller.cancelDrag()
                    return@awaitEachGesture
                }
                change.consume()
                val windowPos = getWindowPos(change.position)
                controller.updateDragPointer(windowPos)
                if (!change.pressed) {
                    controller.finishDrag(windowPos)
                    return@awaitEachGesture
                }
            }
        } finally {
            if (dragged && controller.activePointerId == down.id) {
                controller.cancelDrag()
            }
        }
    }
}

@Composable
private fun MatchOptionCardBody(
    letter: String,
    html: String,
    showGrip: Boolean,
    gripTint: Color,
    letterColor: Color = Thi360Theme.colors.text,
    assets: AttemptAssetSource?,
    mode: RichContentMode,
    formulaEngine: FormulaEngine?,
    modifier: Modifier = Modifier,
) {
    val doc = remember(html) { RichHtmlParser.parse(html) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (showGrip) {
            Icon(
                imageVector = QuestionIcons.DragHandle,
                contentDescription = null,
                tint = gripTint,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp),
            )
        }
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = "$letter.",
                color = letterColor,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Medium,
            )
            RichContentView(
                document = doc,
                assets = assets,
                mode = mode,
                formulaEngine = formulaEngine,
                textSizeSp = 15f,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MatchOptionRichLabel(
    letter: String,
    html: String,
    assets: AttemptAssetSource?,
    mode: RichContentMode,
    formulaEngine: FormulaEngine?,
    textSizeSp: Float = 15f,
) {
    val brand = Thi360Theme.colors
    val doc = remember(html) { RichHtmlParser.parse(html) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = "$letter.",
            color = brand.text,
            fontSize = textSizeSp.sp,
            lineHeight = (textSizeSp + 6f).sp,
            fontWeight = FontWeight.SemiBold,
        )
        RichContentView(
            document = doc,
            assets = assets,
            mode = mode,
            formulaEngine = formulaEngine,
            textSizeSp = textSizeSp,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MatchingReviewTable(
    item: QuestionItem.Matching,
    orderedRight: List<MatchingSideItem>,
    pairs: Map<String, String>,
    review: ItemReview,
    assets: AttemptAssetSource?,
    formulaEngine: FormulaEngine?,
) {
    val brand = Thi360Theme.colors
    val locale = LocalAppLocale.current
    val expectedPairs = (review.key as? ItemReviewKey.Matching)?.pairs
    val showAnswers = review.showsAnswers && !expectedPairs.isNullOrEmpty()
    val rightById = remember(orderedRight) {
        orderedRight.mapIndexed { index, rightItem ->
            rightItem.id to (OptionOrdering.matchLetter(index) to rightItem)
        }.toMap()
    }

    val itemCol = stringResource(R.string.question_itemCol)
    val youChoseCol = stringResource(R.string.question_youChoseCol)
    val answerCol = stringResource(R.string.question_answerCol)
    val pointsCol = stringResource(R.string.question_pointsCol)
    val notMatchedLabel = stringResource(R.string.question_notMatched)

    val columns = buildList {
        add(ReviewTableColumn(itemCol, weight = 1.6f))
        add(ReviewTableColumn(youChoseCol, weight = 1.5f))
        if (showAnswers) add(ReviewTableColumn(answerCol, weight = 1.5f))
        add(ReviewTableColumn(pointsCol, weight = 1f))
    }

    val rows = item.left.mapIndexed { index, leftItem ->
        val part = review.detail[leftItem.id]
        val pickedId = pairs[leftItem.id]
        val picked = pickedId?.let { rightById[it] }
        val expectedId = expectedPairs?.get(leftItem.id)
        val expected = expectedId?.let { rightById[it] }
        val pointsText = if (part?.earned != null) {
            stringResource(
                R.string.question_points,
                OptionOrdering.formatScore(part.earned, locale),
                OptionOrdering.formatScore(part.max ?: BigDecimal.ONE, locale),
            )
        } else {
            "—"
        }

        val detailCells = buildList<Pair<String, @Composable () -> Unit>> {
            add(
                youChoseCol to {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        if (part != null) {
                            OutcomeGlyph(
                                outcome = part.outcome,
                                withAccessibilityLabel = true,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                        if (picked != null) {
                            Box(modifier = Modifier.weight(1f)) {
                                MatchOptionRichLabel(
                                    letter = picked.first,
                                    html = picked.second.content,
                                    assets = assets,
                                    mode = RichContentMode.Review,
                                    formulaEngine = formulaEngine,
                                    textSizeSp = 14f,
                                )
                            }
                        } else {
                            Text(
                                text = notMatchedLabel,
                                color = brand.textMuted,
                                fontSize = 14.sp,
                            )
                        }
                    }
                },
            )
            if (showAnswers) {
                add(
                    answerCol to {
                        if (expected != null) {
                            MatchOptionRichLabel(
                                letter = expected.first,
                                html = expected.second.content,
                                assets = assets,
                                mode = RichContentMode.Review,
                                formulaEngine = formulaEngine,
                                textSizeSp = 14f,
                            )
                        } else {
                            Text(text = "—", color = brand.textMuted, fontSize = 14.sp)
                        }
                    },
                )
            }
            add(
                pointsCol to {
                    Text(text = pointsText, color = brand.text, fontSize = 14.sp)
                },
            )
        }

        ReviewTableRowData(
            key = leftItem.id,
            primaryCell = {
                val leftDoc = remember(leftItem.content) { RichHtmlParser.parse(leftItem.content) }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = "${OptionOrdering.formatInteger(index + 1, locale)}.",
                        color = brand.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    RichContentView(
                        document = leftDoc,
                        assets = assets,
                        mode = RichContentMode.Review,
                        formulaEngine = formulaEngine,
                        textSizeSp = 14f,
                        modifier = Modifier.weight(1f),
                    )
                }
            },
            detailCells = detailCells,
        )
    }

    ResponsiveReviewTable(columns = columns, rows = rows)
}

private fun findScrollViewportNode(
    boardCoords: LayoutCoordinates,
    semanticsOwner: SemanticsOwner,
): SemanticsNode? {
    if (!boardCoords.isAttached) return null
    val ancestorDepth = HashMap<LayoutCoordinates, Int>()
    var depth = 0
    var current = boardCoords.parentLayoutCoordinates
    while (current != null) {
        ancestorDepth[current] = depth++
        current = current.parentLayoutCoordinates
    }
    if (ancestorDepth.isEmpty()) return null

    var bestDepth = Int.MAX_VALUE
    var bestNode: SemanticsNode? = null
    val stack = ArrayDeque<SemanticsNode>()
    stack.addLast(semanticsOwner.unmergedRootSemanticsNode)
    while (stack.isNotEmpty()) {
        val node = stack.removeLast()
        val nodeDepth = ancestorDepth[node.layoutInfo.coordinates]
        if (nodeDepth != null) {
            if (nodeDepth < bestDepth && node.config.contains(SemanticsProperties.VerticalScrollAxisRange)) {
                val rect = node.boundsInWindow
                if (rect.width > 0f && rect.height > 0f) {
                    bestDepth = nodeDepth
                    bestNode = node
                }
            }
            // Stop descending at depth 0 (and skip branches shallower than bestDepth) to avoid walking question subtrees.
            if (nodeDepth > 0 && bestDepth > 0) {
                for (child in node.children) {
                    stack.addLast(child)
                }
            }
        } else if (node.isRoot) {
            for (child in node.children) {
                stack.addLast(child)
            }
        }
    }
    return bestNode
}
