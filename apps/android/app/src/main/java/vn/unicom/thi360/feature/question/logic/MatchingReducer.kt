package vn.unicom.thi360.feature.question.logic

/**
 * Máy trạng thái kéo thả của câu Ghép đôi (kế hoạch TSA B1, P-10), cùng sự kiện với
 * `packages/ui/src/question/matching-reducer.ts` và cùng bộ ca `contracts/question/matching-drag-cases.json`.
 * Kéo, bấm hai lượt và hành động TalkBack đều quy về các sự kiện dưới đây.
 */
sealed interface Lifted {
    data class Tray(val optionId: String) : Lifted

    data class Slot(val leftId: String) : Lifted
}

/** `pairs` có đủ mọi mục trái theo thứ tự câu; `null` là ô chờ. */
data class MatchingDragState(
    val pairs: Map<String, String?>,
    val lifted: Lifted?,
    val locked: Boolean,
    val reuseRight: Boolean,
)

sealed interface MatchingDragEvent {
    data class Lift(val target: Lifted) : MatchingDragEvent

    data class DropOnSlot(val leftId: String) : MatchingDragEvent

    data object DropOnTray : MatchingDragEvent

    data object DropOutside : MatchingDragEvent

    data class Unpair(val leftId: String) : MatchingDragEvent

    data object Cancel : MatchingDragEvent

    data object Lock : MatchingDragEvent
}

/** `change` khác `null` khi `pairs` đổi; mỗi sự kiện phát tối đa một thay đổi. */
data class MatchingDragResult(
    val state: MatchingDragState,
    val change: Map<String, String?>? = null,
)

object MatchingReducer {
    fun reduce(state: MatchingDragState, event: MatchingDragEvent): MatchingDragResult {
        if (state.locked) return MatchingDragResult(state)
        return when (event) {
            MatchingDragEvent.Lock -> MatchingDragResult(state.copy(lifted = null, locked = true))
            MatchingDragEvent.Cancel, MatchingDragEvent.DropOutside -> MatchingDragResult(state.settled())
            is MatchingDragEvent.Lift -> MatchingDragResult(lift(state, event.target))
            is MatchingDragEvent.DropOnSlot -> dropOnSlot(state, event.leftId)
            MatchingDragEvent.DropOnTray -> when (val lifted = state.lifted) {
                is Lifted.Slot -> state.settled().withPairs(state.pairs.with(lifted.leftId, null))
                else -> MatchingDragResult(state.settled())
            }
            is MatchingDragEvent.Unpair -> unpair(state, event.leftId)
        }
    }

    /** Cầm lại đúng thẻ đang cầm thì bỏ cầm (bấm hai lượt, R-14). */
    private fun lift(state: MatchingDragState, target: Lifted): MatchingDragState {
        if (state.lifted == target) return state.settled()
        val liftable = when (target) {
            is Lifted.Slot -> state.pairs[target.leftId] != null
            is Lifted.Tray -> state.reuseRight || target.optionId !in state.pairs.values
        }
        return if (liftable) state.copy(lifted = target) else state
    }

    private fun dropOnSlot(state: MatchingDragState, leftId: String): MatchingDragResult {
        val lifted = state.lifted
        val settled = state.settled()
        if (lifted == null || leftId !in state.pairs) return MatchingDragResult(settled)
        return when (lifted) {
            is Lifted.Tray ->
                if (state.pairs[leftId] == lifted.optionId) {
                    MatchingDragResult(settled)
                } else {
                    settled.withPairs(state.pairs.with(leftId, lifted.optionId))
                }
            is Lifted.Slot -> {
                val from = lifted.leftId
                if (from == leftId) return MatchingDragResult(settled)
                val displaced = if (state.reuseRight) null else state.pairs[leftId]
                val next = LinkedHashMap(state.pairs)
                next[leftId] = state.pairs[from]
                next[from] = displaced
                settled.withPairs(next)
            }
        }
    }

    private fun unpair(state: MatchingDragState, leftId: String): MatchingDragResult {
        if (state.pairs[leftId] == null) return MatchingDragResult(state)
        val lifted = if (state.lifted == Lifted.Slot(leftId)) null else state.lifted
        return state.copy(lifted = lifted).withPairs(state.pairs.with(leftId, null))
    }

    private fun MatchingDragState.settled(): MatchingDragState =
        if (lifted == null) this else copy(lifted = null)

    private fun MatchingDragState.withPairs(next: Map<String, String?>): MatchingDragResult =
        MatchingDragResult(copy(pairs = next), change = next)

    private fun Map<String, String?>.with(leftId: String, optionId: String?): Map<String, String?> =
        LinkedHashMap(this).apply { put(leftId, optionId) }
}
