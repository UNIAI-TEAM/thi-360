package vn.unicom.thi360.feature.player

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.Saver
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import vn.unicom.thi360.core.network.generated.model.AfterStartChoiceView
import vn.unicom.thi360.core.network.generated.model.AttemptPartStateView
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.ChoiceOptionView
import vn.unicom.thi360.core.network.generated.model.ChoiceSubjectView
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.attemptengine.AnswerSyncStatus
import vn.unicom.thi360.feature.attemptengine.AttemptClosedReason
import vn.unicom.thi360.feature.attemptengine.AttemptCommandKind
import vn.unicom.thi360.feature.attemptengine.CommandState
import vn.unicom.thi360.feature.attemptengine.Countdown
import vn.unicom.thi360.feature.attemptengine.CountdownTarget
import vn.unicom.thi360.feature.attemptengine.EditSessionState
import vn.unicom.thi360.feature.attemptengine.EngineState
import vn.unicom.thi360.feature.attemptengine.ItemId
import vn.unicom.thi360.feature.attemptengine.LocalAnswer
import vn.unicom.thi360.feature.attemptengine.NetworkStatus
import vn.unicom.thi360.feature.attemptengine.PartId
import vn.unicom.thi360.feature.attemptengine.PartSelection
import vn.unicom.thi360.feature.attemptengine.ReadOnlyReason
import vn.unicom.thi360.feature.attemptengine.SaveStatus
import vn.unicom.thi360.feature.attemptengine.UnconfirmedCommandKind
import vn.unicom.thi360.feature.question.model.QuestionMode
import vn.unicom.thi360.feature.result.DurationParts
import vn.unicom.thi360.feature.result.ResolvedScore
import vn.unicom.thi360.feature.result.ResultFormat

enum class PlayerLayout {
    Compact,
    Wide,
}

enum class GridFilter {
    All,
    Unanswered,
    Flagged,
}

enum class PlayerDialog {
    None,
    FinishPart,
    Submit,
    LeaveConfirm,
}

@Immutable
data class PartChoiceDraft(
    val optionCode: String? = null,
    val subjectCodes: List<String> = emptyList(),
)

@Immutable
data class PlayerLocalUi(
    val headerCollapsed: Boolean = false,
    val gridSheetOpen: Boolean = false,
    val gridFilter: GridFilter = GridFilter.All,
    val dialog: PlayerDialog = PlayerDialog.None,
    val choiceDrafts: Map<String, PartChoiceDraft> = emptyMap(),
) {
    fun choiceDraftFor(partId: String): PartChoiceDraft =
        choiceDrafts[partId] ?: PartChoiceDraft()

    fun withChoiceOption(partId: String, optionCode: String): PlayerLocalUi =
        copy(
            choiceDrafts = choiceDrafts + (partId to PartChoiceDraft(optionCode = optionCode, subjectCodes = emptyList())),
        )

    fun withToggledChoiceSubject(
        partId: String,
        subjectCode: String,
        maxSelect: Int,
    ): PlayerLocalUi {
        val current = choiceDraftFor(partId)
        val nextSubjects = if (subjectCode in current.subjectCodes) {
            current.subjectCodes - subjectCode
        } else if (maxSelect > 0 && current.subjectCodes.size < maxSelect) {
            current.subjectCodes + subjectCode
        } else {
            current.subjectCodes
        }
        return copy(choiceDrafts = choiceDrafts + (partId to current.copy(subjectCodes = nextSubjects)))
    }

    fun retainChoiceDraftsFor(awaitingPartIds: Set<String>): PlayerLocalUi {
        if (choiceDrafts.isEmpty()) return this
        val filtered = choiceDrafts.filterKeys { it in awaitingPartIds }
        return if (filtered.size == choiceDrafts.size) this else copy(choiceDrafts = filtered)
    }

    companion object {
        private fun encodeChoiceDrafts(drafts: Map<String, PartChoiceDraft>): String =
            buildJsonObject {
                for ((partId, draft) in drafts) {
                    put(
                        partId,
                        buildJsonObject {
                            draft.optionCode?.let { put("optionCode", JsonPrimitive(it)) }
                            put("subjectCodes", JsonArray(draft.subjectCodes.map(::JsonPrimitive)))
                        },
                    )
                }
            }.toString()

        private fun decodeChoiceDrafts(rawJson: String?): Map<String, PartChoiceDraft> {
            if (rawJson.isNullOrBlank()) return emptyMap()
            val root = runCatching { Json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
                ?: return emptyMap()
            val result = LinkedHashMap<String, PartChoiceDraft>()
            for ((partId, element) in root) {
                val obj = element as? JsonObject ?: continue
                val optionCode = (obj["optionCode"] as? JsonPrimitive)?.contentOrNull
                val subjectCodes = (obj["subjectCodes"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .orEmpty()
                result[partId] = PartChoiceDraft(
                    optionCode = optionCode,
                    subjectCodes = subjectCodes,
                )
            }
            return result
        }

        val Saver: Saver<PlayerLocalUi, List<Any?>> = Saver(
            save = { ui ->
                listOf(
                    ui.headerCollapsed,
                    ui.gridSheetOpen,
                    ui.gridFilter.name,
                    ui.dialog.name,
                    encodeChoiceDrafts(ui.choiceDrafts),
                )
            },
            restore = { raw ->
                PlayerLocalUi(
                    headerCollapsed = (raw.getOrNull(0) as? Boolean) ?: false,
                    gridSheetOpen = (raw.getOrNull(1) as? Boolean) ?: false,
                    gridFilter = (raw.getOrNull(2) as? String)
                        ?.let { name -> GridFilter.entries.firstOrNull { it.name == name } }
                        ?: GridFilter.All,
                    dialog = (raw.getOrNull(3) as? String)
                        ?.let { name -> PlayerDialog.entries.firstOrNull { it.name == name } }
                        ?: PlayerDialog.None,
                    choiceDrafts = decodeChoiceDrafts(raw.getOrNull(4) as? String),
                )
            },
        )
    }
}

enum class PlayerPrimarySurface {
    Loading,
    LoadError,
    UnsupportedAttemptState,
    Waiting,
    Closed,
    Evicted,
    Active,
}

enum class ReadOnlyBannerKind {
    None,
    SessionUnavailable,
    PartClosed,
}

@Immutable
sealed interface PlayerTopAction {
    @Immutable
    data class FinishPart(val partId: PartId) : PlayerTopAction

    @Immutable
    data object Submit : PlayerTopAction

    @Immutable
    data object None : PlayerTopAction
}

@Immutable
data class TimerUi(
    val visible: Boolean,
    val isShared: Boolean,
    val partOrd: Int?,
    val remainingMs: Long,
    val formatted: String,
    val parts: TimerParts,
    val isUrgent: Boolean,
)

@Immutable
data class PartTabUi(
    val partId: PartId,
    val ord: Int,
    val name: String,
    val state: AttemptPartStateView.State,
    val isSelected: Boolean,
    val answeredCount: Int,
    val totalCount: Int,
)

@Immutable
data class GridCellUi(
    val itemId: ItemId,
    val displayNo: Int,
    val completion: ItemCompletion,
    val flagged: Boolean,
    val isCurrent: Boolean,
    val isUnsaved: Boolean,
    val subjectCode: String?,
    val partId: PartId? = null,
)

@Immutable
data class FinishPartSummaryUi(
    val partId: PartId,
    val partName: String,
    val answeredCount: Int,
    val partialCount: Int,
    val missingCount: Int,
    val totalCount: Int,
    val nextPartNeedsChoice: Boolean,
    val hasNextPart: Boolean,
)

@Immutable
data class PartMissingRowUi(
    val partId: PartId,
    val ord: Int,
    val partName: String,
    val answeredCount: Int,
    val totalCount: Int,
    val missingCount: Int,
)

@Immutable
data class EssayStatusSummaryUi(
    val totalWords: Int,
    val hasUnsavedWords: Boolean,
)

@Immutable
data class EssayUnderLimitUi(
    val itemId: ItemId,
    val displayNo: Int,
    val wordCount: Int,
    val wordLimit: Int,
)

@Immutable
data class SubmitSummaryUi(
    val answeredCount: Int,
    val partialCount: Int,
    val blankCount: Int,
    val flaggedCount: Int,
    val totalCount: Int,
    val partBreakdown: List<PartMissingRowUi>,
    val essayStatus: EssayStatusSummaryUi?,
    val essayWarnings: List<EssayUnderLimitUi>,
)

@Immutable
data class ChoicePanelUi(
    val partId: PartId,
    val partOrd: Int,
    val partName: String,
    val metadataState: LoadState<PartChoiceMetadata>,
    val matchedChoice: AfterStartChoiceView?,
    val options: List<ChoiceOptionView>,
    val subjectsByCode: Map<String, ChoiceSubjectView>,
    val remainingMs: Long,
    val isTimerVisible: Boolean,
    val isUrgent: Boolean,
    val isExpired: Boolean,
    val selectedOptionCode: String?,
    val selectedSubjectCodes: List<String>,
    val requiredSubjectCount: Int,
    val isLocked: Boolean,
    val canConfirm: Boolean,
    val isSending: Boolean,
    val errorCode: String?,
    val retryAfterSeconds: Long?,
)

@Immutable
data class GenerationPanelUi(
    val partId: PartId,
    val partName: String,
    val isFailed: Boolean,
    val chosenOptionName: String?,
    val isLocked: Boolean,
    val isRetrying: Boolean,
    val errorCode: String?,
)

@Immutable
internal data class PlayerTopBarUi(
    val headerCollapsed: Boolean,
    val examTitle: String,
    val activePartDisplayName: String,
    val topAction: PlayerTopAction,
    val topActionEnabled: Boolean,
    val showPartTabs: Boolean,
    val partTabs: List<PartTabUi>,
    val isOffline: Boolean,
    val readOnlyBanner: ReadOnlyBannerKind,
)

@Immutable
internal data class PlayerContentUi(
    val attempt: AttemptStateResponse?,
    val activePartId: PartId?,
    val isFreeMultiPart: Boolean,
    val layout: PlayerLayout,
    val canEdit: Boolean,
    val canUseAttachments: Boolean,
    val editablePartIds: Set<PartId>,
    val unitGroups: List<UnitGroup>,
    val inlineChoicePanels: Map<PartId, ChoicePanelUi>,
    val inlineGenerationPanels: Map<PartId, GenerationPanelUi>,
    val subjectsByCode: Map<String, ChoiceSubjectView>,
)

private data class GridSlice(
    val allCells: List<GridCellUi>,
    val filteredCells: List<GridCellUi>,
    val groups: List<GridGroup>,
    val currentItemId: ItemId?,
    val currentDisplayIndex: Int,
)

@Immutable
internal data class AnswerMapSnapshot(
    val answers: Map<ItemId, LocalAnswer>,
)

@Immutable
data class ClosedSummaryUi(
    val examTitle: String,
    val examKindCode: String?,
    val singleComponentCode: String?,
    val partCode: String?,
    val singlePartName: String?,
    val scope: String?,
    val attemptNo: Int?,
    val attemptState: AttemptStateResponse.State?,
    val submittedAt: OffsetDateTime?,
    val duration: DurationParts?,
    val answeredCount: Int,
    val totalCount: Int,
    val resolvedScore: ResolvedScore? = null,
    val isVact: Boolean = false,
    val isGradingTimedOut: Boolean = false,
    val isReloadingGrading: Boolean = false,
)

@Immutable
data class PlayerUi(
    val surface: PlayerPrimarySurface,
    val layout: PlayerLayout,
    val loadFailureKind: LoadFailureKind?,
    val canRetryLoad: Boolean,
    val attempt: AttemptStateResponse?,
    val examTitle: String,
    val closedReason: AttemptClosedReason?,
    val closedSummary: ClosedSummaryUi?,
    val waitingInitialState: AttemptStateResponse.State?,
    val waitingAbortReason: String?,
    val showTakeoverDialog: Boolean,
    val takeoverLastSeenAt: OffsetDateTime?,
    val isTakeoverSending: Boolean,
    val takeoverErrorCode: String?,
    val isOffline: Boolean,
    val headerCollapsed: Boolean,
    val timer: TimerUi,
    val topAction: PlayerTopAction,
    val topActionEnabled: Boolean,
    val readOnlyBanner: ReadOnlyBannerKind,
    val canEdit: Boolean,
    val canUseAttachments: Boolean,
    val editablePartIds: Set<PartId>,
    val isFreeMultiPart: Boolean,
    val questionMode: QuestionMode,
    val activePart: AttemptPartStateView?,
    val activePartDisplayName: String,
    val partTabs: List<PartTabUi>,
    val showPartTabs: Boolean,
    val unitGroups: List<UnitGroup>,
    val allGridCells: List<GridCellUi>,
    val filteredGridCells: List<GridCellUi>,
    val gridGroups: List<GridGroup>,
    val gridFilter: GridFilter,
    val gridSheetOpen: Boolean,
    val currentItemId: ItemId?,
    val currentDisplayIndex: Int,
    val answeredInActivePart: Int,
    val totalInActivePart: Int,
    val choicePanel: ChoicePanelUi?,
    val generationPanel: GenerationPanelUi?,
    val inlineChoicePanels: Map<PartId, ChoicePanelUi>,
    val inlineGenerationPanels: Map<PartId, GenerationPanelUi>,
    val activeDialog: PlayerDialog,
    val finishPartSummary: FinishPartSummaryUi?,
    val submitSummary: SubmitSummaryUi?,
    val commandState: CommandState,
    val subjectsByCode: Map<String, ChoiceSubjectView>,
) {
    internal fun toTopBarUi(): PlayerTopBarUi = PlayerTopBarUi(
        headerCollapsed = headerCollapsed,
        examTitle = examTitle,
        activePartDisplayName = activePartDisplayName,
        topAction = topAction,
        topActionEnabled = topActionEnabled,
        showPartTabs = showPartTabs,
        partTabs = partTabs,
        isOffline = isOffline,
        readOnlyBanner = readOnlyBanner,
    )

    internal fun toContentUi(): PlayerContentUi = PlayerContentUi(
        attempt = attempt,
        activePartId = activePart?.partId,
        isFreeMultiPart = isFreeMultiPart,
        layout = layout,
        canEdit = canEdit,
        canUseAttachments = canUseAttachments,
        editablePartIds = editablePartIds,
        unitGroups = unitGroups,
        inlineChoicePanels = inlineChoicePanels,
        inlineGenerationPanels = inlineGenerationPanels,
        subjectsByCode = subjectsByCode,
    )

    companion object {
        internal fun isFreeMultiPart(attempt: AttemptStateResponse?): Boolean =
            attempt?.navigationMode == AttemptStateResponse.NavigationMode.FREE &&
                attempt.parts.orEmpty().size > 1

        internal fun resolveActivePart(state: EngineState): AttemptPartStateView? {
            val attempt = state.attempt
            val sortedParts = attempt?.let(PartSelection::sortedParts).orEmpty()
            return resolveActivePart(attempt, sortedParts, state.position?.partId)
        }

        internal fun buildUnitGroups(
            attempt: AttemptStateResponse?,
            activePart: AttemptPartStateView?,
            metadata: PartChoiceMetadata? = null,
        ): List<UnitGroup> {
            if (isFreeMultiPart(attempt) && attempt != null) {
                val sortedParts = PartSelection.sortedParts(attempt)
                return UnitGrouping.buildMultiPartGroups(sortedParts) { part, displayOrd ->
                    resolvePartDisplayName(
                        part = part,
                        displayOrd = displayOrd,
                        attempt = attempt,
                        metadata = metadata,
                    )
                }
            }
            val activePartState = activePart?.state
            return if (activePart != null &&
                (activePartState == AttemptPartStateView.State.OPEN ||
                    activePartState == AttemptPartStateView.State.CLOSED)
            ) {
                UnitGrouping.buildGroups(activePart)
            } else {
                emptyList()
            }
        }

        internal fun resolvePartDisplayOrd(
            attempt: AttemptStateResponse?,
            activePart: AttemptPartStateView?,
        ): Int? {
            if (activePart == null) return null
            val sortedParts = attempt?.let(PartSelection::sortedParts).orEmpty()
            val idx = sortedParts.indexOfFirst { it.partId == activePart.partId }
            return if (idx >= 0) idx + 1 else ((activePart.ord ?: 0).takeIf { it > 0 } ?: 1)
        }

        internal fun buildTimerUi(
            clock: Countdown,
            isActivePartOpen: Boolean,
            partDisplayOrd: Int?,
        ): TimerUi {
            val target = clock.target
            val visible = target is CountdownTarget.Attempt ||
                (target is CountdownTarget.Part && isActivePartOpen)
            val remainingMs = if (visible) clock.remainingMs.coerceAtLeast(0L) else 0L
            val displayOrd = if (target is CountdownTarget.Part) partDisplayOrd else null
            return TimerUi(
                visible = visible,
                isShared = target is CountdownTarget.Attempt,
                partOrd = displayOrd,
                remainingMs = remainingMs,
                formatted = TimerText.format(remainingMs),
                parts = TimerText.parts(remainingMs),
                isUrgent = visible && TimerText.isUrgent(remainingMs, TimerText.EXAM_URGENT_THRESHOLD_MS),
            )
        }

        internal fun hasUnsavedChanges(save: SaveStatus, answers: Map<ItemId, LocalAnswer>): Boolean =
            save is SaveStatus.Saving ||
                save is SaveStatus.Unsaved ||
                answers.values.any { it.sync == AnswerSyncStatus.Pending || it.sync == AnswerSyncStatus.Rejected }

        internal fun resolveCurrentItemId(cells: List<GridCellUi>, preferredItemId: ItemId?): ItemId? =
            cells.firstOrNull { it.itemId == preferredItemId }?.itemId ?: cells.firstOrNull()?.itemId

        internal fun resolveDisplayIndex(cells: List<GridCellUi>, preferredItemId: ItemId?): Int {
            val currentItemId = resolveCurrentItemId(cells, preferredItemId) ?: return 0
            return cells.indexOfFirst { it.itemId == currentItemId } + 1
        }

        internal fun withCurrentItem(ui: PlayerUi, preferredItemId: ItemId?): PlayerUi {
            val nextCurrentId = resolveCurrentItemId(ui.allGridCells, preferredItemId)
            if (nextCurrentId == ui.currentItemId) return ui
            fun List<GridCellUi>.updateCurrent(): List<GridCellUi> = map { cell ->
                val isCurrent = cell.itemId == nextCurrentId
                if (cell.isCurrent == isCurrent) cell else cell.copy(isCurrent = isCurrent)
            }
            val nextAll = ui.allGridCells.updateCurrent()
            val nextFiltered = ui.filteredGridCells.updateCurrent()
            val nextGroups = ui.gridGroups.map { group ->
                val updatedCells = group.cells.updateCurrent()
                if (updatedCells === group.cells) group else group.copy(cells = updatedCells)
            }
            return ui.copy(
                allGridCells = nextAll,
                filteredGridCells = nextFiltered,
                gridGroups = nextGroups,
                currentItemId = nextCurrentId,
                currentDisplayIndex = resolveDisplayIndex(nextAll, nextCurrentId),
            )
        }

        private fun gridSlice(
            cells: List<GridCellUi>,
            filter: GridFilter,
            isFreeMultiPart: Boolean,
            sortedParts: List<AttemptPartStateView>,
            activePart: AttemptPartStateView?,
            attempt: AttemptStateResponse?,
            metadata: PartChoiceMetadata?,
            preferredItemId: ItemId?,
        ): GridSlice {
            val currentItemId = resolveCurrentItemId(cells, preferredItemId)
            val allCells = cells.map { cell ->
                val isCurrent = cell.itemId == currentItemId
                if (cell.isCurrent == isCurrent) cell else cell.copy(isCurrent = isCurrent)
            }
            val filteredCells = when (filter) {
                GridFilter.All -> allCells
                GridFilter.Unanswered -> allCells.filter { it.completion != ItemCompletion.Answered }
                GridFilter.Flagged -> allCells.filter { it.flagged }
            }
            val groups = if (isFreeMultiPart) {
                UnitGrouping.groupMultiPartGridCells(
                    filteredCells = filteredCells,
                    allCells = allCells,
                    parts = sortedParts,
                ) { part, displayOrd ->
                    resolvePartDisplayName(
                        part = part,
                        displayOrd = displayOrd,
                        attempt = attempt,
                        metadata = metadata,
                    )
                }
            } else {
                activePart?.let { UnitGrouping.groupGridCells(filteredCells, allCells, it) }.orEmpty()
            }
            return GridSlice(
                allCells = allCells,
                filteredCells = filteredCells,
                groups = groups,
                currentItemId = currentItemId,
                currentDisplayIndex = resolveDisplayIndex(allCells, currentItemId),
            )
        }

        fun of(
            state: EngineState,
            layout: PlayerLayout,
            local: PlayerLocalUi,
            partChoiceLoad: LoadState<PartChoiceMetadata> = LoadState.Loading,
            dismissedRefusal: CommandState.Refused? = null,
            precomputedUnitGroups: List<UnitGroup>? = null,
            closedGrading: ClosedGradingUiState = ClosedGradingUiState(),
        ): PlayerUi {
            val attempt = state.attempt
            val surface = resolvePrimarySurface(state)
            val loadFailed = state.load as? LoadState.Failed
            val sortedParts = attempt?.let(PartSelection::sortedParts).orEmpty()
            val loadedMetadata = (partChoiceLoad as? LoadState.Loaded)?.value

            val activePart = resolveActivePart(attempt, sortedParts, state.position?.partId)
            val activePartState = activePart?.state
            val isEditingSession = state.session is EditSessionState.Editing
            val isSessionEditable = isEditingSession || state.session is EditSessionState.Acquiring
            val isSessionReadOnly = state.session is EditSessionState.OpenElsewhere ||
                state.session is EditSessionState.Evicted ||
                state.session is EditSessionState.ReadOnly
            val isAttemptOpen = surface == PlayerPrimarySurface.Active &&
                state.closed == null &&
                attempt?.state == AttemptStateResponse.State.IN_PROGRESS
            val isFreeNavigation = attempt?.navigationMode == AttemptStateResponse.NavigationMode.FREE
            val isFreeMultiPart = isFreeNavigation && sortedParts.size > 1
            val editablePartIds: Set<PartId> = if (isAttemptOpen && isSessionEditable) {
                if (isFreeMultiPart) {
                    sortedParts
                        .filter { it.state == AttemptPartStateView.State.OPEN }
                        .mapNotNullTo(LinkedHashSet()) { it.partId }
                } else if (activePartState == AttemptPartStateView.State.OPEN) {
                    setOfNotNull(activePart.partId)
                } else {
                    emptySet()
                }
            } else {
                emptySet()
            }
            val canEdit = editablePartIds.isNotEmpty()
            val canUseAttachments = canEdit && isEditingSession

            val readOnlyBanner = when {
                surface != PlayerPrimarySurface.Active -> ReadOnlyBannerKind.None
                state.session is EditSessionState.ReadOnly -> when (state.session.reason) {
                    ReadOnlyReason.PartClosed -> ReadOnlyBannerKind.PartClosed
                    ReadOnlyReason.SessionUnavailable -> ReadOnlyBannerKind.SessionUnavailable
                    ReadOnlyReason.AttemptNotInProgress,
                    ReadOnlyReason.AttemptClosed,
                    ReadOnlyReason.UnsupportedAttemptState,
                    -> ReadOnlyBannerKind.None
                }
                isFreeMultiPart -> if (sortedParts.isNotEmpty() &&
                    sortedParts.all { it.state == AttemptPartStateView.State.CLOSED }
                ) {
                    ReadOnlyBannerKind.PartClosed
                } else {
                    ReadOnlyBannerKind.None
                }
                activePartState == AttemptPartStateView.State.CLOSED -> ReadOnlyBannerKind.PartClosed
                else -> ReadOnlyBannerKind.None
            }

            val partTabs = if (isFreeNavigation) {
                emptyList()
            } else {
                sortedParts.mapIndexedNotNull { idx, part ->
                    val partId = part.partId ?: return@mapIndexedNotNull null
                    val pState = part.state ?: AttemptPartStateView.State.PENDING
                    val leaves = PartSelection.leafItems(part)
                    val answered = leaves.count { leaf ->
                        val id = leaf.itemId ?: return@count false
                        Completion.of(leaf, state.answers[id]?.value) == ItemCompletion.Answered
                    }
                    PartTabUi(
                        partId = partId,
                        ord = part.ord ?: 0,
                        name = resolvePartDisplayName(
                            part = part,
                            displayOrd = idx + 1,
                            attempt = attempt,
                            metadata = loadedMetadata,
                        ),
                        state = pState,
                        isSelected = partId == activePart?.partId,
                        answeredCount = answered,
                        totalCount = leaves.size,
                    )
                }
            }

            val topAction = resolveTopAction(attempt, sortedParts, activePart)
            val isCommandSending = state.command is CommandState.Sending
            val topActionEnabled = topAction != PlayerTopAction.None &&
                isEditingSession &&
                canEdit &&
                !isCommandSending

            val timer = buildExamTimerUi(state, sortedParts, activePart)

            val unitGroups = precomputedUnitGroups ?: buildUnitGroups(
                attempt = attempt,
                activePart = activePart,
                metadata = loadedMetadata,
            )

            val visiblePartsForGrid = if (isFreeMultiPart) {
                sortedParts.filter {
                    it.state == AttemptPartStateView.State.OPEN ||
                        it.state == AttemptPartStateView.State.CLOSED
                }
            } else {
                listOfNotNull(activePart)
            }
            val gridCells = visiblePartsForGrid.flatMap { part ->
                val pId = part.partId
                PartSelection.leafItems(part).mapNotNull { leaf ->
                    val id = leaf.itemId ?: return@mapNotNull null
                    val localAns = state.answers[id]
                    val completion = Completion.of(leaf, localAns?.value)
                    val isUnsaved = localAns?.sync == AnswerSyncStatus.Pending ||
                        localAns?.sync == AnswerSyncStatus.Rejected
                    GridCellUi(
                        itemId = id,
                        displayNo = leaf.displayNo ?: 0,
                        completion = completion,
                        flagged = localAns?.flagged == true,
                        isCurrent = false,
                        isUnsaved = isUnsaved,
                        subjectCode = leaf.componentCode?.trim()?.takeIf(String::isNotBlank),
                        partId = pId,
                    )
                }
            }
            val grid = gridSlice(
                cells = gridCells,
                filter = local.gridFilter,
                isFreeMultiPart = isFreeMultiPart,
                sortedParts = sortedParts,
                activePart = activePart,
                attempt = attempt,
                metadata = loadedMetadata,
                preferredItemId = state.position?.itemId,
            )
            val answeredInActivePart = grid.allCells.count { it.completion == ItemCompletion.Answered }

            val subjectsByCode = loadedMetadata?.subjectsByCode.orEmpty()

            val effectiveRefusal = (state.command as? CommandState.Refused)
                ?.takeUnless { it == dismissedRefusal }

            val activeDisplayOrd = activePart?.let { ap ->
                val idx = sortedParts.indexOfFirst { it.partId == ap.partId }
                if (idx >= 0) idx + 1 else ((ap.ord ?: 0).takeIf { it > 0 } ?: 1)
            } ?: 1

            val isPanelLocked = !isAttemptOpen || isSessionReadOnly

            val inlineChoicePanels = LinkedHashMap<PartId, ChoicePanelUi>()
            val inlineGenerationPanels = LinkedHashMap<PartId, GenerationPanelUi>()
            if (isFreeMultiPart && surface == PlayerPrimarySurface.Active) {
                sortedParts.forEachIndexed { idx, part ->
                    val pId = part.partId ?: return@forEachIndexed
                    when (part.state) {
                        AttemptPartStateView.State.AWAITING_CHOICE -> {
                            inlineChoicePanels[pId] = buildChoicePanelUi(
                                state = state,
                                attempt = attempt,
                                part = part,
                                displayOrd = idx + 1,
                                isLocked = isPanelLocked,
                                local = local,
                                partChoiceLoad = partChoiceLoad,
                                refusal = effectiveRefusal,
                            )
                        }
                        AttemptPartStateView.State.GENERATING,
                        AttemptPartStateView.State.GENERATION_FAILED,
                        -> {
                            inlineGenerationPanels[pId] = buildGenerationPanelUi(
                                state = state,
                                attempt = attempt,
                                part = part,
                                displayOrd = idx + 1,
                                isLocked = isPanelLocked,
                                metadata = loadedMetadata,
                                refusal = effectiveRefusal,
                            )
                        }
                        else -> Unit
                    }
                }
            }

            val choicePanel = if (!isFreeMultiPart &&
                surface == PlayerPrimarySurface.Active &&
                activePart != null &&
                activePartState == AttemptPartStateView.State.AWAITING_CHOICE
            ) {
                buildChoicePanelUi(
                    state = state,
                    attempt = attempt,
                    part = activePart,
                    displayOrd = activeDisplayOrd,
                    isLocked = isPanelLocked,
                    local = local,
                    partChoiceLoad = partChoiceLoad,
                    refusal = effectiveRefusal,
                )
            } else {
                null
            }

            val generationPanel = if (!isFreeMultiPart &&
                surface == PlayerPrimarySurface.Active &&
                activePart != null &&
                (activePartState == AttemptPartStateView.State.GENERATING ||
                    activePartState == AttemptPartStateView.State.GENERATION_FAILED)
            ) {
                buildGenerationPanelUi(
                    state = state,
                    attempt = attempt,
                    part = activePart,
                    displayOrd = activeDisplayOrd,
                    isLocked = isPanelLocked,
                    metadata = loadedMetadata,
                    refusal = effectiveRefusal,
                )
            } else {
                null
            }

            val showTakeoverDialog = surface == PlayerPrimarySurface.Active &&
                state.session is EditSessionState.OpenElsewhere

            val effectiveDialog = when {
                showTakeoverDialog -> PlayerDialog.None
                state.command is CommandState.Unconfirmed -> when (state.command.kind) {
                    UnconfirmedCommandKind.FinishPart -> PlayerDialog.FinishPart
                    UnconfirmedCommandKind.Submit -> PlayerDialog.Submit
                }
                else -> local.dialog
            }

            val finishPartSummary = if (effectiveDialog == PlayerDialog.FinishPart && activePart != null) {
                buildFinishPartSummary(activePart, activeDisplayOrd, sortedParts, attempt, loadedMetadata, state)
            } else {
                null
            }

            val submitSummary = if (effectiveDialog == PlayerDialog.Submit && attempt != null) {
                buildSubmitSummary(sortedParts, attempt, loadedMetadata, state)
            } else {
                null
            }

            val closedSummary = if (surface == PlayerPrimarySurface.Closed) {
                buildClosedSummary(sortedParts, attempt, state, closedGrading)
            } else {
                null
            }

            val activePartDisplayName = activePart?.let {
                resolvePartDisplayName(
                    part = it,
                    displayOrd = activeDisplayOrd,
                    attempt = attempt,
                    metadata = loadedMetadata,
                )
            }.orEmpty()

            val isTakeoverSending = state.command is CommandState.Sending &&
                state.command.kind == AttemptCommandKind.Takeover

            return PlayerUi(
                surface = surface,
                layout = layout,
                loadFailureKind = loadFailed?.kind,
                canRetryLoad = loadFailed?.canRetry == true,
                attempt = attempt,
                examTitle = attempt?.examName.orEmpty(),
                closedReason = state.closed,
                closedSummary = closedSummary,
                waitingInitialState = attempt?.state?.takeIf {
                    it == AttemptStateResponse.State.STARTING || it == AttemptStateResponse.State.ABORTED
                },
                waitingAbortReason = attempt?.abortReason
                    ?.takeUnless { it == AttemptStateResponse.AbortReason.UNKNOWN_DEFAULT_OPEN_API }
                    ?.value,
                showTakeoverDialog = showTakeoverDialog,
                takeoverLastSeenAt = (state.session as? EditSessionState.OpenElsewhere)?.lastSeenAt,
                isTakeoverSending = isTakeoverSending,
                takeoverErrorCode = if (showTakeoverDialog || surface == PlayerPrimarySurface.Evicted) {
                    effectiveRefusal?.code
                } else {
                    null
                },
                isOffline = state.network == NetworkStatus.Offline,
                headerCollapsed = local.headerCollapsed,
                timer = timer,
                topAction = topAction,
                topActionEnabled = topActionEnabled,
                readOnlyBanner = readOnlyBanner,
                canEdit = canEdit,
                canUseAttachments = canUseAttachments,
                editablePartIds = editablePartIds,
                isFreeMultiPart = isFreeMultiPart,
                questionMode = if (canEdit) QuestionMode.Answering else QuestionMode.Locked,
                activePart = activePart,
                activePartDisplayName = activePartDisplayName,
                partTabs = partTabs,
                showPartTabs = !isFreeNavigation && partTabs.size > 1,
                unitGroups = unitGroups,
                allGridCells = grid.allCells,
                filteredGridCells = grid.filteredCells,
                gridGroups = grid.groups,
                gridFilter = local.gridFilter,
                gridSheetOpen = layout == PlayerLayout.Compact && local.gridSheetOpen,
                currentItemId = grid.currentItemId,
                currentDisplayIndex = grid.currentDisplayIndex,
                answeredInActivePart = answeredInActivePart,
                totalInActivePart = grid.allCells.size,
                choicePanel = choicePanel,
                generationPanel = generationPanel,
                inlineChoicePanels = inlineChoicePanels,
                inlineGenerationPanels = inlineGenerationPanels,
                activeDialog = effectiveDialog,
                finishPartSummary = finishPartSummary,
                submitSummary = submitSummary,
                commandState = state.command,
                subjectsByCode = subjectsByCode,
            )
        }

        private fun resolvePrimarySurface(state: EngineState): PlayerPrimarySurface {
            val attempt = state.attempt
            if (attempt == null) {
                return when (state.load) {
                    is LoadState.Failed -> PlayerPrimarySurface.LoadError
                    else -> PlayerPrimarySurface.Loading
                }
            }
            return when {
                attempt.state == AttemptStateResponse.State.UNKNOWN_DEFAULT_OPEN_API ||
                    (state.session as? EditSessionState.ReadOnly)?.reason == ReadOnlyReason.UnsupportedAttemptState ->
                    PlayerPrimarySurface.UnsupportedAttemptState
                attempt.state == AttemptStateResponse.State.STARTING ||
                    attempt.state == AttemptStateResponse.State.ABORTED -> PlayerPrimarySurface.Waiting
                state.closed != null || PartSelection.isClosedState(attempt.state) ->
                    PlayerPrimarySurface.Closed
                state.session is EditSessionState.Evicted -> PlayerPrimarySurface.Evicted
                else -> PlayerPrimarySurface.Active
            }
        }

        private fun resolveActivePart(
            attempt: AttemptStateResponse?,
            sortedParts: List<AttemptPartStateView>,
            positionPartId: PartId?,
        ): AttemptPartStateView? {
            if (attempt == null || sortedParts.isEmpty()) return null
            if (positionPartId != null) {
                sortedParts.firstOrNull { it.partId == positionPartId }?.let { return it }
            }
            return PartSelection.afterClose(attempt)
        }

        private fun resolveTopAction(
            attempt: AttemptStateResponse?,
            sortedParts: List<AttemptPartStateView>,
            activePart: AttemptPartStateView?,
        ): PlayerTopAction {
            if (attempt == null) return PlayerTopAction.None
            if (attempt.navigationMode == AttemptStateResponse.NavigationMode.FREE) {
                return if (sortedParts.any { it.state == AttemptPartStateView.State.OPEN }) {
                    PlayerTopAction.Submit
                } else {
                    PlayerTopAction.None
                }
            }
            if (activePart == null || activePart.state != AttemptPartStateView.State.OPEN) {
                return PlayerTopAction.None
            }
            val activePartId = activePart.partId ?: return PlayerTopAction.None
            val activeOrd = activePart.ord ?: 0
            val hasRemainingNextPart = sortedParts.any { part ->
                val ord = part.ord ?: 0
                ord > activeOrd &&
                    part.state != AttemptPartStateView.State.CLOSED &&
                    part.state != AttemptPartStateView.State.SKIPPED
            }
            return if (hasRemainingNextPart) {
                PlayerTopAction.FinishPart(activePartId)
            } else {
                PlayerTopAction.Submit
            }
        }

        private fun buildExamTimerUi(
            state: EngineState,
            sortedParts: List<AttemptPartStateView>,
            activePart: AttemptPartStateView?,
        ): TimerUi {
            val displayOrd = if (state.clock.target is CountdownTarget.Part && activePart != null) {
                val idx = sortedParts.indexOfFirst { it.partId == activePart.partId }
                if (idx >= 0) idx + 1 else ((activePart.ord ?: 0).takeIf { it > 0 } ?: 1)
            } else {
                null
            }
            return buildTimerUi(
                clock = state.clock,
                isActivePartOpen = activePart?.state == AttemptPartStateView.State.OPEN,
                partDisplayOrd = displayOrd,
            )
        }

        private fun buildChoicePanelUi(
            state: EngineState,
            attempt: AttemptStateResponse?,
            part: AttemptPartStateView,
            displayOrd: Int,
            isLocked: Boolean,
            local: PlayerLocalUi,
            partChoiceLoad: LoadState<PartChoiceMetadata>,
            refusal: CommandState.Refused?,
        ): ChoicePanelUi {
            val partId = part.partId ?: UUID(0L, 0L)
            val metadata = (partChoiceLoad as? LoadState.Loaded)?.value
            val matched = metadata?.choiceForPart(part)
            val options = matched?.options.orEmpty()
            val draftForPart = local.choiceDraftFor(partId.toString())
            val selectedCode = draftForPart.optionCode
                ?.takeIf { code -> options.any { it.code == code } }
                ?: if (options.size == 1) options.first().code else null
            val selectedOption = options.firstOrNull { it.code == selectedCode }
            val requiredSubjects = (selectedOption?.chooseSubjects ?: 0).coerceAtLeast(0)
            val validSubjectSet = selectedOption?.subjects.orEmpty()
                .mapNotNull { it.code }
                .toSet()
            val selectedSubjects = if (requiredSubjects > 0) {
                draftForPart.subjectCodes.filter { it in validSubjectSet }
            } else {
                emptyList()
            }

            val isChoiceCountdown = state.clock.target == CountdownTarget.Choice(partId)
            val isTimerVisible = isChoiceCountdown || part.choiceDeadlineAt != null
            val remainingMs = when {
                isChoiceCountdown -> state.clock.remainingMs.coerceAtLeast(0L)
                part.choiceDeadlineAt != null -> {
                    val choiceDeadlineMs = part.choiceDeadlineAt.toInstant().toEpochMilli()
                    val estServerNowMs = state.clock.estimatedServerNowMs
                        ?: when (val target = state.clock.target) {
                            CountdownTarget.Attempt -> attempt?.deadlineAt?.let {
                                it.toInstant().toEpochMilli() - state.clock.remainingMs.coerceAtLeast(0L)
                            }
                            is CountdownTarget.Choice -> attempt?.parts.orEmpty()
                                .firstOrNull { it.partId == target.partId }
                                ?.choiceDeadlineAt
                                ?.let { it.toInstant().toEpochMilli() - state.clock.remainingMs.coerceAtLeast(0L) }
                            else -> null
                        }
                        ?: attempt?.serverNow?.toInstant()?.toEpochMilli()
                        ?: choiceDeadlineMs
                    (choiceDeadlineMs - estServerNowMs).coerceAtLeast(0L)
                }
                else -> 0L
            }
            val isExpired = isTimerVisible && remainingMs <= 0L
            val isSending = state.command is CommandState.Sending &&
                state.command.kind == AttemptCommandKind.Choice
            val canConfirm = state.session is EditSessionState.Editing &&
                !isLocked &&
                !isExpired &&
                !isSending &&
                selectedOption != null &&
                !selectedCode.isNullOrBlank() &&
                (requiredSubjects == 0 || selectedSubjects.size == requiredSubjects)

            return ChoicePanelUi(
                partId = partId,
                partOrd = part.ord ?: 3,
                partName = resolvePartDisplayName(part, displayOrd, attempt, metadata),
                metadataState = partChoiceLoad,
                matchedChoice = matched,
                options = options,
                subjectsByCode = metadata?.subjectsByCode.orEmpty(),
                remainingMs = remainingMs,
                isTimerVisible = isTimerVisible,
                isUrgent = isTimerVisible && !isExpired &&
                    TimerText.isUrgent(remainingMs, TimerText.CHOICE_URGENT_THRESHOLD_MS),
                isExpired = isExpired,
                selectedOptionCode = selectedCode,
                selectedSubjectCodes = selectedSubjects,
                requiredSubjectCount = requiredSubjects,
                isLocked = isLocked,
                canConfirm = canConfirm,
                isSending = isSending,
                errorCode = refusal?.code,
                retryAfterSeconds = refusal?.retryAfterSeconds,
            )
        }

        private fun buildGenerationPanelUi(
            state: EngineState,
            attempt: AttemptStateResponse?,
            part: AttemptPartStateView,
            displayOrd: Int,
            isLocked: Boolean,
            metadata: PartChoiceMetadata?,
            refusal: CommandState.Refused?,
        ): GenerationPanelUi {
            val partId = part.partId ?: UUID(0L, 0L)
            val chosenName = resolveChosenOptionName(part, attempt, metadata)
            val basePartName = part.partName?.trim()?.takeIf(String::isNotBlank)
                ?: part.partCode?.trim()?.takeIf(String::isNotBlank)
                ?: "#$displayOrd"
            val isRetrying = state.command is CommandState.Sending &&
                state.command.kind == AttemptCommandKind.Retry
            return GenerationPanelUi(
                partId = partId,
                partName = basePartName,
                isFailed = part.state == AttemptPartStateView.State.GENERATION_FAILED,
                chosenOptionName = chosenName,
                isLocked = isLocked,
                isRetrying = isRetrying,
                errorCode = refusal?.code,
            )
        }

        private fun resolveChosenOptionName(
            part: AttemptPartStateView,
            attempt: AttemptStateResponse?,
            metadata: PartChoiceMetadata?,
        ): String? {
            val partChoiceMap = part.choice
            val directName = (partChoiceMap?.get("name") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
            if (directName != null) return directName

            var optionCode = UnitGrouping.parseChoice(partChoiceMap).optionCode
            val attemptChoiceElement: JsonElement? = attempt?.choices?.let { map ->
                part.ord?.toString()?.let { map[it] }
                    ?: part.partCode?.let { map[it] }
            }
            if (attemptChoiceElement is JsonObject) {
                val objName = (attemptChoiceElement["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
                if (objName != null) return objName
                if (optionCode == null) {
                    optionCode = (attemptChoiceElement["optionCode"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
                        ?: (attemptChoiceElement["code"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
                }
            } else if (optionCode == null && attemptChoiceElement is JsonPrimitive) {
                optionCode = attemptChoiceElement.contentOrNull?.trim()?.takeIf(String::isNotBlank)
            }

            return optionCode?.let { code ->
                metadata?.choiceForPart(part)
                    ?.options
                    .orEmpty()
                    .firstOrNull { it.code == code }
                    ?.name
                    ?.trim()
                    ?.takeIf(String::isNotBlank)
                    ?: code
            }
        }

        private fun resolvePartDisplayName(
            part: AttemptPartStateView,
            displayOrd: Int,
            attempt: AttemptStateResponse?,
            metadata: PartChoiceMetadata?,
        ): String {
            val chosenName = resolveChosenOptionName(part, attempt, metadata)
            if (!chosenName.isNullOrBlank()) return chosenName
            val partName = part.partName?.trim()
            if (!partName.isNullOrBlank()) return partName
            val partCode = part.partCode?.trim()
            if (!partCode.isNullOrBlank()) return partCode
            return "#$displayOrd"
        }

        private fun buildFinishPartSummary(
            activePart: AttemptPartStateView,
            activeDisplayOrd: Int,
            sortedParts: List<AttemptPartStateView>,
            attempt: AttemptStateResponse?,
            metadata: PartChoiceMetadata?,
            state: EngineState,
        ): FinishPartSummaryUi {
            val leaves = PartSelection.leafItems(activePart)
            var answered = 0
            var partial = 0
            var blank = 0
            for (leaf in leaves) {
                val id = leaf.itemId ?: continue
                when (Completion.of(leaf, state.answers[id]?.value)) {
                    ItemCompletion.Answered -> answered += 1
                    ItemCompletion.Partial -> partial += 1
                    ItemCompletion.Blank -> blank += 1
                }
            }
            val total = leaves.size
            val activeOrd = activePart.ord ?: 0
            val nextPart = sortedParts.firstOrNull { (it.ord ?: 0) > activeOrd }
            val nextNeedsChoice = nextPart?.state == AttemptPartStateView.State.AWAITING_CHOICE

            return FinishPartSummaryUi(
                partId = activePart.partId ?: UUID(0L, 0L),
                partName = resolvePartDisplayName(activePart, activeDisplayOrd, attempt, metadata),
                answeredCount = answered,
                partialCount = partial,
                missingCount = blank,
                totalCount = total,
                nextPartNeedsChoice = nextNeedsChoice,
                hasNextPart = nextPart != null,
            )
        }

        private fun buildSubmitSummary(
            sortedParts: List<AttemptPartStateView>,
            attempt: AttemptStateResponse,
            metadata: PartChoiceMetadata?,
            state: EngineState,
        ): SubmitSummaryUi {
            var answered = 0
            var partial = 0
            var blank = 0
            var flagged = 0
            var total = 0

            val partBreakdown = mutableListOf<PartMissingRowUi>()
            var hasEssay = false
            var totalEssayWords = 0
            var hasUnsavedEssay = false
            val essayWarnings = mutableListOf<EssayUnderLimitUi>()

            sortedParts.forEachIndexed { idx, part ->
                val leaves = PartSelection.leafItems(part)
                if (leaves.isEmpty()) return@forEachIndexed
                var partAnswered = 0
                for (leaf in leaves) {
                    val id = leaf.itemId ?: continue
                    val localAns = state.answers[id]
                    total += 1
                    if (localAns?.flagged == true) flagged += 1
                    when (Completion.of(leaf, localAns?.value)) {
                        ItemCompletion.Answered -> {
                            answered += 1
                            partAnswered += 1
                        }
                        ItemCompletion.Partial -> partial += 1
                        ItemCompletion.Blank -> blank += 1
                    }

                    val essayInfo = Completion.essayLimit(leaf, localAns?.value)
                    if (essayInfo.isEssay) {
                        hasEssay = true
                        totalEssayWords += essayInfo.wordCount
                        if (localAns?.sync == AnswerSyncStatus.Pending ||
                            localAns?.sync == AnswerSyncStatus.Rejected
                        ) {
                            hasUnsavedEssay = true
                        }
                        if (essayInfo.underLimit && essayInfo.wordLimit != null) {
                            essayWarnings.add(
                                EssayUnderLimitUi(
                                    itemId = id,
                                    displayNo = leaf.displayNo ?: 0,
                                    wordCount = essayInfo.wordCount,
                                    wordLimit = essayInfo.wordLimit,
                                ),
                            )
                        }
                    }
                }
                val partMissing = (leaves.size - partAnswered).coerceAtLeast(0)
                partBreakdown.add(
                    PartMissingRowUi(
                        partId = part.partId ?: UUID(0L, 0L),
                        ord = part.ord ?: 0,
                        partName = resolvePartDisplayName(part, idx + 1, attempt, metadata),
                        answeredCount = partAnswered,
                        totalCount = leaves.size,
                        missingCount = partMissing,
                    ),
                )
            }

            return SubmitSummaryUi(
                answeredCount = answered,
                partialCount = partial,
                blankCount = blank,
                flaggedCount = flagged,
                totalCount = total,
                partBreakdown = partBreakdown,
                essayStatus = if (hasEssay) {
                    EssayStatusSummaryUi(
                        totalWords = totalEssayWords,
                        hasUnsavedWords = hasUnsavedEssay,
                    )
                } else {
                    null
                },
                essayWarnings = essayWarnings,
            )
        }

        private fun buildClosedSummary(
            sortedParts: List<AttemptPartStateView>,
            attempt: AttemptStateResponse?,
            state: EngineState,
            closedGrading: ClosedGradingUiState = ClosedGradingUiState(),
        ): ClosedSummaryUi {
            var answered = 0
            var total = 0
            val distinctComponentCodes = LinkedHashSet<String>()
            for (part in sortedParts) {
                for (item in part.items.orEmpty()) {
                    val code = item.componentCode?.trim()
                    if (!code.isNullOrEmpty()) {
                        distinctComponentCodes.add(code)
                    }
                }
                val leaves = PartSelection.leafItems(part)
                if (leaves.isNotEmpty()) {
                    total += leaves.size
                    for (leaf in leaves) {
                        val id = leaf.itemId
                        val answerValue = id?.let { state.answers[it]?.value } ?: leaf.answer
                        if (Completion.of(leaf, answerValue) != ItemCompletion.Blank) {
                            answered += 1
                        }
                    }
                } else {
                    val fallbackCount = part.questionCount ?: 0
                    if (fallbackCount > 0) {
                        total += fallbackCount
                    }
                }
            }
            val gradingResult = closedGrading.result
            val stats = gradingResult?.statistics
            val statsTotal = stats?.totalCount ?: 0
            if (total == 0 && statsTotal > 0) {
                val statsBlank = stats?.blankCount ?: 0
                total = statsTotal
                answered = (statsTotal - statsBlank).coerceAtLeast(0)
            }
            val effectiveAttemptState = gradingResult?.state?.toAttemptState() ?: attempt?.state
            val startedAt = gradingResult?.startedAt ?: attempt?.startedAt
            val submittedAt = gradingResult?.finishedAt
                ?: state.closedFinishedAt
                ?: sortedParts.mapNotNull { it.closedAt }.maxOrNull()
            val duration = ResultFormat.computeActualDuration(startedAt, submittedAt)
            val resolvedScore = gradingResult?.let(ResultFormat::resolveDisplayScore)
            val effectiveKindCode = (gradingResult?.examKindCode ?: attempt?.examKindCode)
                ?.trim()
                ?.takeIf(String::isNotBlank)
            val isVact = gradingResult?.let(ResultFormat::isVact)
                ?: (effectiveKindCode?.equals("VACT", ignoreCase = true) == true)
            val isGradingTimedOut = closedGrading.isTimedOut &&
                effectiveAttemptState == AttemptStateResponse.State.GRADING
            return ClosedSummaryUi(
                examTitle = gradingResult?.examName?.trim()?.takeIf(String::isNotBlank)
                    ?: attempt?.examName?.trim().orEmpty(),
                examKindCode = effectiveKindCode,
                singleComponentCode = distinctComponentCodes.singleOrNull(),
                partCode = (gradingResult?.partCode ?: attempt?.partCode)?.trim()?.takeIf(String::isNotBlank),
                singlePartName = gradingResult?.partName?.trim()?.takeIf(String::isNotBlank)
                    ?: sortedParts.singleOrNull()?.partName?.trim()?.takeIf(String::isNotBlank),
                scope = (gradingResult?.scope ?: attempt?.scope)?.trim()?.takeIf(String::isNotBlank),
                attemptNo = (gradingResult?.attemptNo ?: attempt?.attemptNo)?.takeIf { it > 0 },
                attemptState = effectiveAttemptState,
                submittedAt = submittedAt,
                duration = duration,
                answeredCount = answered,
                totalCount = total,
                resolvedScore = resolvedScore,
                isVact = isVact,
                isGradingTimedOut = isGradingTimedOut,
                isReloadingGrading = closedGrading.isReloadingFromTimeout,
            )
        }
    }
}
