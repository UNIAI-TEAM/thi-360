package vn.unicom.thi360.feature.account.avatar

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import vn.unicom.thi360.core.network.ApiResult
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
    initialProfile: UserProfile,
    private val gateway: ProfileGateway,
) {
    private val initialFocus: AvatarFocus = PositionMath.round3(initialProfile.avatarFocus ?: AvatarFocus.Center)
    private val initialAssetId: String = requireNotNull(initialProfile.avatarAssetId)
    private val initialSourceUrl: String = requireNotNull(initialProfile.avatarSourceUrl)

    private val _focus = MutableStateFlow(initialFocus)
    val focus: StateFlow<AvatarFocus> = _focus.asStateFlow()

    private val _saveState = MutableStateFlow<SaveState>(SaveState.Idle())
    val saveState: StateFlow<SaveState> = _saveState.asStateFlow()

    private val inFlight = AtomicBoolean(false)
    private var lastSubmittedFocus: AvatarFocus = initialFocus

    fun onDrag(deltaX: Float, deltaY: Float, overflow: Overflow) {
        if (_saveState.value !is SaveState.Idle) return
        val next = PositionMath.drag(_focus.value, deltaX, deltaY, overflow)
        _focus.value = next
        if ((_saveState.value as? SaveState.Idle)?.inlineError != null) {
            _saveState.value = SaveState.Idle()
        }
    }

    fun moveByAction(direction: MoveDirection, overflow: Overflow) {
        if (_saveState.value !is SaveState.Idle) return
        val next = PositionMath.step(_focus.value, direction, overflow)
        _focus.value = next
        if ((_saveState.value as? SaveState.Idle)?.inlineError != null) {
            _saveState.value = SaveState.Idle()
        }
    }

    fun center() {
        if (_saveState.value !is SaveState.Idle) return
        _focus.value = AvatarFocus.Center
        if ((_saveState.value as? SaveState.Idle)?.inlineError != null) {
            _saveState.value = SaveState.Idle()
        }
    }

    fun setFocusForEdit(next: AvatarFocus) {
        if (_saveState.value !is SaveState.Idle) return
        _focus.value = PositionMath.round3(next)
        if ((_saveState.value as? SaveState.Idle)?.inlineError != null) {
            _saveState.value = SaveState.Idle()
        }
    }

    suspend fun save() {
        if (_saveState.value !is SaveState.Idle) return
        if (!inFlight.compareAndSet(false, true)) return
        _saveState.value = SaveState.Saving
        val submitted = PositionMath.round3(_focus.value)
        lastSubmittedFocus = submitted
        try {
            when (val result = gateway.updateAvatarFocus(initialAssetId, submitted)) {
                is AvatarFocusUpdateResult.Success -> {
                    _saveState.value = SaveState.Saved(result.profile)
                }

                AvatarFocusUpdateResult.Changed -> {
                    val refreshed = (gateway.fetch() as? ApiResult.Success)?.data
                    _saveState.value = when {
                        refreshed != null && refreshed.avatarUrl.isNullOrBlank() ->
                            SaveState.Changed(refreshed, ChangedReason.AvatarRemovedElsewhere)

                        refreshed != null && refreshed.avatarSourceUrl.isNullOrBlank() ->
                            SaveState.SourceMissing(refreshed)

                        else ->
                            SaveState.Changed(refreshed, ChangedReason.ServerAvatarChanged)
                    }
                }

                AvatarFocusUpdateResult.SourceMissing -> {
                    val refreshed = (gateway.fetch() as? ApiResult.Success)?.data
                    _saveState.value = SaveState.SourceMissing(refreshed)
                }

                AvatarFocusUpdateResult.Invalid -> {
                    _saveState.value = SaveState.Idle(EditorInlineError.SaveRejected)
                }

                AvatarFocusUpdateResult.Unknown -> {
                    reconcileAfterUnknownOutcome(submitted)
                }
            }
        } finally {
            inFlight.set(false)
        }
    }

    suspend fun retryReconcile() {
        if (_saveState.value !is SaveState.Unknown) return
        if (!inFlight.compareAndSet(false, true)) return
        _saveState.value = SaveState.Saving
        try {
            reconcileAfterUnknownOutcome(lastSubmittedFocus)
        } finally {
            inFlight.set(false)
        }
    }

    private suspend fun reconcileAfterUnknownOutcome(submitted: AvatarFocus) {
        when (val fetched = gateway.fetch()) {
            is ApiResult.HttpFailure,
            is ApiResult.NetworkFailure,
            -> {
                _saveState.value = SaveState.Unknown
            }

            is ApiResult.Success -> {
                val fresh = fetched.data
                // Compare avatarSourceUrl before focus so replacing the image elsewhere with the
                // same coordinates is never reported as a successful save of the old image.
                _saveState.value = when {
                    fresh.avatarUrl.isNullOrBlank() ->
                        SaveState.Changed(fresh, ChangedReason.AvatarRemovedElsewhere)

                    fresh.avatarSourceUrl.isNullOrBlank() ->
                        SaveState.SourceMissing(fresh)

                    fresh.avatarSourceUrl != initialSourceUrl ->
                        SaveState.Changed(fresh, ChangedReason.ReconciledElsewhere)

                    PositionMath.sameFocus(fresh.avatarFocus, submitted) ->
                        SaveState.Saved(fresh)

                    PositionMath.sameFocus(fresh.avatarFocus, initialFocus) ->
                        SaveState.Idle(EditorInlineError.SaveFailedRetryable)

                    else ->
                        SaveState.Changed(fresh, ChangedReason.ReconciledElsewhere)
                }
            }
        }
    }
}
