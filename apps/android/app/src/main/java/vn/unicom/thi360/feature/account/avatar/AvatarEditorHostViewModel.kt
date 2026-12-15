package vn.unicom.thi360.feature.account.avatar

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.feature.account.AccountProfileStore
import vn.unicom.thi360.feature.account.AvatarSourceFetchResult
import vn.unicom.thi360.feature.account.ProfileGateway
import vn.unicom.thi360.feature.account.UserProfile

internal enum class AvatarChangedNoticeKind {
    SERVER_CHANGED,
    RECONCILED_ELSEWHERE,
}

internal enum class AvatarEditorSnackbarKind {
    FOCUS_SAVED,
    SOURCE_MISSING,
}

internal data class AvatarEditorOwnerKey(
    val sessionGeneration: Long,
    val accountId: String?,
    val sessionUsername: String?,
)

internal class ActiveAvatarEditorSession(
    val profile: UserProfile,
    val androidBitmap: Bitmap,
    val sourceBitmap: ImageBitmap,
    val viewModel: AvatarEditorViewModel,
) {
    fun releaseBitmap() {
        if (!androidBitmap.isRecycled) {
            androidBitmap.recycle()
        }
    }
}

internal data class AvatarEditorHostUiState(
    val activeSession: ActiveAvatarEditorSession? = null,
    val loadingSource: Boolean = false,
    val retryingUnknown: Boolean = false,
    val sourceLoadFailed: Boolean = false,
    val changedNotice: AvatarChangedNoticeKind? = null,
    val reconcileUnknown: Boolean = false,
    val pendingSnackbar: AvatarEditorSnackbarKind? = null,
    val pendingProfileSync: UserProfile? = null,
    val pendingRefresh: Boolean = false,
)

class AvatarEditorHostViewModel internal constructor(
    private val decodeDispatcher: CoroutineDispatcher,
    private val bitmapDecoder: (ByteArray) -> Bitmap?,
) : ViewModel() {

    constructor() : this(
        decodeDispatcher = Dispatchers.Default,
        bitmapDecoder = { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size) },
    )

    private val _uiState = MutableStateFlow(AvatarEditorHostUiState())
    internal val uiState: StateFlow<AvatarEditorHostUiState> = _uiState.asStateFlow()

    private val generation = AtomicLong(0L)
    private var activeJob: Job? = null
    private var boundOwnerKey: AvatarEditorOwnerKey? = null
    private var boundProfileUsername: String? = null
    private var attachedProfileStore: AccountProfileStore? = null

    init {
        synchronized(activeHosts) {
            activeHosts[this] = Unit
        }
    }

    internal fun matchesAccount(
        ownerKey: AvatarEditorOwnerKey?,
        loadedUsername: String?,
    ): Boolean {
        if (ownerKey == null) return false
        if (boundOwnerKey != null && boundOwnerKey != ownerKey) return false
        if (loadedUsername != null && boundProfileUsername != null && boundProfileUsername != loadedUsername) {
            return false
        }
        return true
    }

    internal fun bindAccount(
        ownerKey: AvatarEditorOwnerKey?,
        loadedUsername: String?,
        profileStore: AccountProfileStore,
    ) {
        if (ownerKey == null) {
            clearForAccountChange()
            return
        }
        val ownerChanged = boundOwnerKey != null && boundOwnerKey != ownerKey
        val usernameChanged = loadedUsername != null &&
            boundProfileUsername != null &&
            boundProfileUsername != loadedUsername
        val sessionMismatch = _uiState.value.activeSession?.let { session ->
            loadedUsername != null && session.profile.username != loadedUsername
        } == true
        if (ownerChanged || usernameChanged || sessionMismatch) {
            clearForAccountChange()
        }
        boundOwnerKey = ownerKey
        if (loadedUsername != null) {
            boundProfileUsername = loadedUsername
        }
        attachedProfileStore = profileStore
    }

    internal fun clearInlineNotices() {
        _uiState.value = _uiState.value.copy(
            sourceLoadFailed = false,
            changedNotice = null,
        )
    }

    internal fun onAvatarReplacedOrRemoved() {
        _uiState.value = _uiState.value.copy(
            sourceLoadFailed = false,
            changedNotice = null,
            reconcileUnknown = false,
        )
    }

    internal fun openEditor(
        profile: UserProfile,
        gateway: ProfileGateway,
    ) {
        val sourceUrl = profile.avatarSourceUrl?.takeIf { it.isNotBlank() } ?: return
        if (profile.avatarAssetId.isNullOrBlank()) return
        if (activeJob?.isActive == true || _uiState.value.activeSession != null) return

        val opGen = generation.get()
        _uiState.value = _uiState.value.copy(
            loadingSource = true,
            sourceLoadFailed = false,
            changedNotice = null,
        )
        activeJob = viewModelScope.launch {
            try {
                when (val fetched = gateway.fetchAvatarSource(sourceUrl)) {
                    is AvatarSourceFetchResult.Success -> {
                        val decodedBitmap = withContext(decodeDispatcher) {
                            bitmapDecoder(fetched.bytes)
                        }
                        if (opGen != generation.get()) {
                            if (decodedBitmap != null && !decodedBitmap.isRecycled) {
                                decodedBitmap.recycle()
                            }
                            return@launch
                        }
                        if (decodedBitmap != null) {
                            val previous = _uiState.value.activeSession
                            val session = ActiveAvatarEditorSession(
                                profile = profile,
                                androidBitmap = decodedBitmap,
                                sourceBitmap = decodedBitmap.asImageBitmap(),
                                viewModel = AvatarEditorViewModel(
                                    initialProfile = profile,
                                    gateway = gateway,
                                ),
                            )
                            _uiState.value = _uiState.value.copy(
                                activeSession = session,
                                loadingSource = false,
                            )
                            previous?.releaseBitmap()
                        } else {
                            _uiState.value = _uiState.value.copy(
                                loadingSource = false,
                                sourceLoadFailed = true,
                            )
                        }
                    }

                    AvatarSourceFetchResult.NotFound -> {
                        val reloaded = gateway.fetch()
                        if (opGen != generation.get()) return@launch
                        when (reloaded) {
                            is ApiResult.Success -> {
                                val fresh = reloaded.data
                                attachedProfileStore?.replace(fresh)
                                val nextNotice = if (!fresh.avatarSourceUrl.isNullOrBlank()) {
                                    AvatarChangedNoticeKind.RECONCILED_ELSEWHERE
                                } else {
                                    null
                                }
                                val nextSnackbar = if (fresh.avatarSourceUrl.isNullOrBlank() && !fresh.avatarUrl.isNullOrBlank()) {
                                    AvatarEditorSnackbarKind.SOURCE_MISSING
                                } else {
                                    null
                                }
                                _uiState.value = _uiState.value.copy(
                                    loadingSource = false,
                                    reconcileUnknown = false,
                                    changedNotice = nextNotice,
                                    pendingProfileSync = fresh,
                                    pendingSnackbar = nextSnackbar,
                                )
                            }

                            is ApiResult.HttpFailure,
                            is ApiResult.NetworkFailure,
                            -> {
                                _uiState.value = _uiState.value.copy(
                                    loadingSource = false,
                                    sourceLoadFailed = true,
                                )
                            }
                        }
                    }

                    AvatarSourceFetchResult.Failed -> {
                        if (opGen != generation.get()) return@launch
                        _uiState.value = _uiState.value.copy(
                            loadingSource = false,
                            sourceLoadFailed = true,
                        )
                    }
                }
            } finally {
                if (opGen == generation.get() && _uiState.value.loadingSource) {
                    _uiState.value = _uiState.value.copy(loadingSource = false)
                }
            }
        }
    }

    internal fun save() {
        val session = _uiState.value.activeSession ?: return
        if (activeJob?.isActive == true) return
        val opGen = generation.get()
        activeJob = viewModelScope.launch {
            session.viewModel.save()
            if (opGen != generation.get()) return@launch
            applyPostSaveState(session, session.viewModel.saveState.value)
        }
    }

    internal fun retryReconcile() {
        val session = _uiState.value.activeSession ?: return
        if (activeJob?.isActive == true) return
        val opGen = generation.get()
        activeJob = viewModelScope.launch {
            session.viewModel.retryReconcile()
            if (opGen != generation.get()) return@launch
            applyPostSaveState(session, session.viewModel.saveState.value)
        }
    }

    internal fun closeEditor() {
        val session = _uiState.value.activeSession ?: return
        if (session.viewModel.saveState.value is SaveState.Saving) return
        val wasUnknown = session.viewModel.saveState.value is SaveState.Unknown
        _uiState.value = _uiState.value.copy(
            activeSession = null,
            reconcileUnknown = if (wasUnknown) true else _uiState.value.reconcileUnknown,
        )
        session.releaseBitmap()
    }

    internal fun retryProfileAfterUnknown(gateway: ProfileGateway) {
        if (activeJob?.isActive == true) return
        val opGen = generation.get()
        _uiState.value = _uiState.value.copy(retryingUnknown = true)
        activeJob = viewModelScope.launch {
            try {
                val reloaded = gateway.fetch()
                if (opGen != generation.get()) return@launch
                when (reloaded) {
                    is ApiResult.Success -> {
                        attachedProfileStore?.replace(reloaded.data)
                        _uiState.value = _uiState.value.copy(
                            retryingUnknown = false,
                            reconcileUnknown = false,
                            pendingProfileSync = reloaded.data,
                        )
                    }

                    is ApiResult.HttpFailure,
                    is ApiResult.NetworkFailure,
                    -> {
                        _uiState.value = _uiState.value.copy(
                            retryingUnknown = false,
                            reconcileUnknown = true,
                        )
                    }
                }
            } finally {
                if (opGen == generation.get() && _uiState.value.retryingUnknown) {
                    _uiState.value = _uiState.value.copy(retryingUnknown = false)
                }
            }
        }
    }

    internal fun consumePendingSnackbar() {
        if (_uiState.value.pendingSnackbar != null) {
            _uiState.value = _uiState.value.copy(pendingSnackbar = null)
        }
    }

    internal fun consumePendingProfileSync() {
        if (_uiState.value.pendingProfileSync != null) {
            _uiState.value = _uiState.value.copy(pendingProfileSync = null)
        }
    }

    internal fun consumePendingRefresh() {
        if (_uiState.value.pendingRefresh) {
            _uiState.value = _uiState.value.copy(pendingRefresh = false)
        }
    }

    internal fun clearForAccountChange() {
        generation.incrementAndGet()
        activeJob?.cancel()
        activeJob = null
        val oldSession = _uiState.value.activeSession
        _uiState.value = AvatarEditorHostUiState()
        oldSession?.releaseBitmap()
        boundOwnerKey = null
        boundProfileUsername = null
        attachedProfileStore = null
    }

    private fun applyPostSaveState(
        session: ActiveAvatarEditorSession,
        state: SaveState,
    ) {
        when (state) {
            is SaveState.Saved -> {
                attachedProfileStore?.replace(state.profile)
                _uiState.value = _uiState.value.copy(
                    activeSession = null,
                    reconcileUnknown = false,
                    changedNotice = null,
                    pendingProfileSync = state.profile,
                    pendingSnackbar = AvatarEditorSnackbarKind.FOCUS_SAVED,
                )
                session.releaseBitmap()
            }

            is SaveState.Changed -> {
                if (state.profile != null) {
                    attachedProfileStore?.replace(state.profile)
                }
                val notice = when (state.reason) {
                    ChangedReason.ServerAvatarChanged -> AvatarChangedNoticeKind.SERVER_CHANGED
                    ChangedReason.ReconciledElsewhere -> AvatarChangedNoticeKind.RECONCILED_ELSEWHERE
                    ChangedReason.AvatarRemovedElsewhere -> null
                }
                _uiState.value = _uiState.value.copy(
                    activeSession = null,
                    reconcileUnknown = false,
                    changedNotice = notice,
                    pendingProfileSync = state.profile,
                    pendingRefresh = state.profile == null,
                )
                session.releaseBitmap()
            }

            is SaveState.SourceMissing -> {
                val updated = state.profile ?: session.profile.copy(
                    avatarSourceUrl = null,
                    avatarFocus = null,
                )
                attachedProfileStore?.replace(updated)
                _uiState.value = _uiState.value.copy(
                    activeSession = null,
                    reconcileUnknown = false,
                    changedNotice = null,
                    pendingProfileSync = updated,
                    pendingSnackbar = AvatarEditorSnackbarKind.SOURCE_MISSING,
                )
                session.releaseBitmap()
            }

            is SaveState.Idle,
            SaveState.Saving,
            SaveState.Unknown,
            -> Unit
        }
    }

    override fun onCleared() {
        clearForAccountChange()
        synchronized(activeHosts) {
            activeHosts.remove(this)
        }
    }

    companion object {
        private val activeHosts = WeakHashMap<AvatarEditorHostViewModel, Unit>()

        fun clearAllActiveHosts() {
            val snapshot = synchronized(activeHosts) { activeHosts.keys.toList() }
            snapshot.forEach { it.clearForAccountChange() }
        }
    }
}

private tailrec fun Context.findActivityViewModelStoreOwner(): ViewModelStoreOwner? = when (this) {
    is ViewModelStoreOwner -> this
    is ContextWrapper -> baseContext.findActivityViewModelStoreOwner()
    else -> null
}

@Composable
internal fun rememberAvatarEditorHostViewModel(): AvatarEditorHostViewModel {
    val context = LocalContext.current
    val navOwner = LocalViewModelStoreOwner.current
    val owner = remember(context, navOwner) {
        context.findActivityViewModelStoreOwner() ?: navOwner
    }
    return remember(owner) {
        if (owner != null) {
            ViewModelProvider(owner)["avatar_editor_host", AvatarEditorHostViewModel::class.java]
        } else {
            AvatarEditorHostViewModel()
        }
    }
}
