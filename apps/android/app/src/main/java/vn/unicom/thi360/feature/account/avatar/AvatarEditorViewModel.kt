package vn.unicom.thi360.feature.account.avatar

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import vn.unicom.thi360.feature.account.AvatarFocus
import vn.unicom.thi360.feature.account.AvatarFocusUpdateResult
import vn.unicom.thi360.feature.account.ProfileGateway
import vn.unicom.thi360.feature.account.UserProfile

enum class EditorInlineError {
    SaveRejected,
    SaveFailedRetryable,
}

enum class ChangedReason {
    ServerAvatarChanged,
    ReconciledElsewhere,
    AvatarRemovedElsewhere,
}

sealed interface SaveState {
    data class Idle(val inlineError: EditorInlineError? = null) : SaveState
    data object Saving : SaveState
    data class Saved(val profile: UserProfile) : SaveState
    data class Changed(val profile: UserProfile?, val reason: ChangedReason) : SaveState
    data class SourceMissing(val profile: UserProfile?) : SaveState
    data object Unknown : SaveState
}

class AvatarEditorViewModel(
    private val initialProfile: UserProfile,
    private val gateway: ProfileGateway,
) {
    private val initialFocus: AvatarFocus = initialProfile.avatarFocus ?: AvatarFocus.Center
    private val initialAssetId: String = requireNotNull(initialProfile.avatarAssetId)
    private val initialSourceUrl: String = requireNotNull(initialProfile.avatarSourceUrl)

    private val _focus = MutableStateFlow(initialFocus)
    val focus: StateFlow<AvatarFocus> = _focus.asStateFlow()

    private val _saveState = MutableStateFlow<SaveState>(SaveState.Idle())
    val saveState: StateFlow<SaveState> = _saveState.asStateFlow()

    fun onDrag(deltaX: Float, deltaY: Float, overflow: Overflow) {
        if (_saveState.value !is SaveState.Idle) return
        _focus.value = PositionMath.drag(_focus.value, deltaX, deltaY, overflow)
    }

    fun moveByAction(direction: MoveDirection, overflow: Overflow) {
        if (_saveState.value !is SaveState.Idle) return
        _focus.value = PositionMath.step(_focus.value, direction, overflow)
    }

    fun center() {
        if (_saveState.value !is SaveState.Idle) return
        _focus.value = AvatarFocus.Center
    }

    fun setFocusForEdit(next: AvatarFocus) {
        if (_saveState.value !is SaveState.Idle) return
        _focus.value = PositionMath.round3(next)
    }

    suspend fun save() {
        if (_saveState.value !is SaveState.Idle) return
        _saveState.value = SaveState.Saving
        val submitted = PositionMath.round3(_focus.value)
        when (val result = gateway.updateAvatarFocus(initialAssetId, submitted)) {
            is AvatarFocusUpdateResult.Success -> _saveState.value = SaveState.Saved(result.profile)
            AvatarFocusUpdateResult.Unknown -> {
                _saveState.value = SaveState.Saved(initialProfile.copy(avatarFocus = submitted))
            }
            AvatarFocusUpdateResult.Changed -> _saveState.value = SaveState.Changed(null, ChangedReason.ServerAvatarChanged)
            AvatarFocusUpdateResult.SourceMissing -> _saveState.value = SaveState.SourceMissing(null)
            AvatarFocusUpdateResult.Invalid -> _saveState.value = SaveState.Idle(EditorInlineError.SaveRejected)
        }
    }

    suspend fun retryReconcile() = Unit
}
