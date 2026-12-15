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
    val sourceBitmap: ImageBitmap,
    val viewModel: AvatarEditorViewModel,
)

internal sealed interface OwnedHostField<T : Any> {
    fun read(state: AvatarEditorHostUiState): T?
    fun clear(state: AvatarEditorHostUiState): AvatarEditorHostUiState = state

    data object PendingProfileSync : OwnedHostField<UserProfile> {
        override fun read(state: AvatarEditorHostUiState): UserProfile? = state.pendingProfileSync
        override fun clear(state: AvatarEditorHostUiState): AvatarEditorHostUiState =
            state.copy(pendingProfileSync = null)
    }

    data object PendingRefresh : OwnedHostField<Boolean> {
        override fun read(state: AvatarEditorHostUiState): Boolean? =
            if (state.pendingRefresh) true else null
        override fun clear(state: AvatarEditorHostUiState): AvatarEditorHostUiState =
            state.copy(pendingRefresh = false)
    }

    data object PendingSnackbar : OwnedHostField<AvatarEditorSnackbarKind> {
        override fun read(state: AvatarEditorHostUiState): AvatarEditorSnackbarKind? = state.pendingSnackbar
        override fun clear(state: AvatarEditorHostUiState): AvatarEditorHostUiState =
            state.copy(pendingSnackbar = null)
    }

    data object ReconcileUnknown : OwnedHostField<Boolean> {
        override fun read(state: AvatarEditorHostUiState): Boolean? =
            if (state.reconcileUnknown) true else null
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

    private val stateLock = Any()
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

    private fun matchesAccountLocked(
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

    internal fun matchesAccount(
        ownerKey: AvatarEditorOwnerKey?,
        loadedUsername: String?,
    ): Boolean = synchronized(stateLock) {
        matchesAccountLocked(ownerKey, loadedUsername)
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
        val jobToCancel = synchronized(stateLock) {
            val ownerChanged = boundOwnerKey != null && boundOwnerKey != ownerKey
            val usernameChanged = loadedUsername != null &&
                boundProfileUsername != null &&
                boundProfileUsername != loadedUsername
            val sessionMismatch = _uiState.value.activeSession?.let { session ->
                loadedUsername != null && session.profile.username != loadedUsername
            } == true
            val cancelled = if (ownerChanged || usernameChanged || sessionMismatch) {
                clearStateLocked()
            } else {
                null
            }
            boundOwnerKey = ownerKey
            if (loadedUsername != null) {
                boundProfileUsername = loadedUsername
            }
            attachedProfileStore = profileStore
            cancelled
        }
        jobToCancel?.cancel()
    }

    internal fun clearInlineNotices() {
        synchronized(stateLock) {
            _uiState.value = _uiState.value.copy(
                sourceLoadFailed = false,
                changedNotice = null,
            )
        }
    }

    internal fun onAvatarReplacedOrRemoved() {
        synchronized(stateLock) {
            _uiState.value = _uiState.value.copy(
                sourceLoadFailed = false,
                changedNotice = null,
                reconcileUnknown = false,
            )
        }
    }

    private fun trackJob(opGen: Long, job: Job) {
        val shouldCancel = synchronized(stateLock) {
            if (opGen != generation.get()) {
                true
            } else {
                if (job.isActive) {
                    activeJob = job
                }
                false
            }
        }
        if (shouldCancel) {
            job.cancel()
        }
    }

    internal fun openEditor(
        profile: UserProfile,
        gateway: ProfileGateway,
    ) {
        val sourceUrl = profile.avatarSourceUrl?.takeIf { it.isNotBlank() } ?: return
        if (profile.avatarAssetId.isNullOrBlank()) return
        val opGen = synchronized(stateLock) {
            if (activeJob?.isActive == true || _uiState.value.activeSession != null) return
            if (boundProfileUsername == null) {
                boundProfileUsername = profile.username
            }
            _uiState.value = _uiState.value.copy(
                loadingSource = true,
                sourceLoadFailed = false,
                changedNotice = null,
            )
            generation.get()
        }
        trackJob(
            opGen,
            viewModelScope.launch {
                try {
                    when (val fetched = gateway.fetchAvatarSource(sourceUrl)) {
                        is AvatarSourceFetchResult.Success -> {
                            val decodedBitmap = withContext(decodeDispatcher) {
                                bitmapDecoder(fetched.bytes)
                            }
                            synchronized(stateLock) {
                                if (opGen != generation.get()) return@launch
                                if (decodedBitmap != null) {
                                    val session = ActiveAvatarEditorSession(
                                        profile = profile,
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
                                } else {
                                    _uiState.value = _uiState.value.copy(
                                        loadingSource = false,
                                        sourceLoadFailed = true,
                                    )
                                }
                            }
                        }

                        AvatarSourceFetchResult.NotFound -> {
                            val reloaded = gateway.fetch()
                            when (reloaded) {
                                is ApiResult.Success -> {
                                    val fresh = reloaded.data
                                    val targetStore = synchronized(stateLock) {
                                        if (opGen != generation.get()) return@launch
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
                                        attachedProfileStore
                                    }
                                    targetStore?.replace(fresh)
                                }

                                is ApiResult.HttpFailure,
                                is ApiResult.NetworkFailure,
                                -> {
                                    synchronized(stateLock) {
                                        if (opGen != generation.get()) return@launch
                                        _uiState.value = _uiState.value.copy(
                                            loadingSource = false,
                                            sourceLoadFailed = true,
                                        )
                                    }
                                }
                            }
                        }

                        AvatarSourceFetchResult.Failed -> {
                            synchronized(stateLock) {
                                if (opGen != generation.get()) return@launch
                                _uiState.value = _uiState.value.copy(
                                    loadingSource = false,
                                    sourceLoadFailed = true,
                                )
                            }
                        }
                    }
                } finally {
                    synchronized(stateLock) {
                        if (opGen == generation.get()) {
                            activeJob = null
                            if (_uiState.value.loadingSource) {
                                _uiState.value = _uiState.value.copy(loadingSource = false)
                            }
                        }
                    }
                }
            },
        )
    }

    internal fun save() = launchSessionOp { it.viewModel.save() }

    internal fun retryReconcile() = launchSessionOp { it.viewModel.retryReconcile() }

    private fun launchSessionOp(operation: suspend (ActiveAvatarEditorSession) -> Unit) {
        val (session, opGen) = synchronized(stateLock) {
            val currentSession = _uiState.value.activeSession ?: return
            if (activeJob?.isActive == true) return
            currentSession to generation.get()
        }
        trackJob(
            opGen,
            viewModelScope.launch {
                try {
                    operation(session)
                    applyPostSaveState(opGen, session, session.viewModel.saveState.value)
                } finally {
                    synchronized(stateLock) {
                        if (opGen == generation.get()) {
                            activeJob = null
                        }
                    }
                }
            },
        )
    }

    internal fun closeEditor() {
        synchronized(stateLock) {
            val session = _uiState.value.activeSession ?: return
            if (session.viewModel.saveState.value is SaveState.Saving) return
            val wasUnknown = session.viewModel.saveState.value is SaveState.Unknown
            _uiState.value = _uiState.value.copy(
                activeSession = null,
                reconcileUnknown = if (wasUnknown) true else _uiState.value.reconcileUnknown,
            )
        }
    }

    internal fun retryProfileAfterUnknown(gateway: ProfileGateway) {
        val opGen = synchronized(stateLock) {
            if (activeJob?.isActive == true) return
            _uiState.value = _uiState.value.copy(retryingUnknown = true)
            generation.get()
        }
        trackJob(
            opGen,
            viewModelScope.launch {
                try {
                    val reloaded = gateway.fetch()
                    when (reloaded) {
                        is ApiResult.Success -> {
                            val targetStore = synchronized(stateLock) {
                                if (opGen != generation.get()) return@launch
                                _uiState.value = _uiState.value.copy(
                                    retryingUnknown = false,
                                    reconcileUnknown = false,
                                    pendingProfileSync = reloaded.data,
                                )
                                attachedProfileStore
                            }
                            targetStore?.replace(reloaded.data)
                        }

                        is ApiResult.HttpFailure,
                        is ApiResult.NetworkFailure,
                        -> {
                            synchronized(stateLock) {
                                if (opGen != generation.get()) return@launch
                                _uiState.value = _uiState.value.copy(
                                    retryingUnknown = false,
                                    reconcileUnknown = true,
                                )
                            }
                        }
                    }
                } finally {
                    synchronized(stateLock) {
                        if (opGen == generation.get()) {
                            activeJob = null
                            if (_uiState.value.retryingUnknown) {
                                _uiState.value = _uiState.value.copy(retryingUnknown = false)
                            }
                        }
                    }
                }
            },
        )
    }

    internal fun <T : Any> consumeOwned(
        field: OwnedHostField<T>,
        ownerKey: AvatarEditorOwnerKey?,
        loadedUsername: String?,
    ): T? = synchronized(stateLock) {
        if (!matchesAccountLocked(ownerKey, loadedUsername)) return null
        val current = _uiState.value
        val value = field.read(current) ?: return null
        if (value is UserProfile) {
            if (loadedUsername != null && value.username != loadedUsername) return null
            if (boundProfileUsername != null && value.username != boundProfileUsername) return null
        }
        val next = field.clear(current)
        if (next != current) {
            _uiState.value = next
        }
        value
    }

    private fun clearStateLocked(): Job? {
        generation.incrementAndGet()
        val jobToCancel = activeJob
        activeJob = null
        _uiState.value = AvatarEditorHostUiState()
        boundOwnerKey = null
        boundProfileUsername = null
        attachedProfileStore = null
        return jobToCancel
    }

    internal fun clearForAccountChange() {
        val jobToCancel = synchronized(stateLock) { clearStateLocked() }
        jobToCancel?.cancel()
    }

    private fun applyPostSaveState(
        opGen: Long,
        session: ActiveAvatarEditorSession,
        state: SaveState,
    ) {
        var profileToSync: Pair<AccountProfileStore, UserProfile>? = null
        synchronized(stateLock) {
            if (opGen != generation.get()) return
            when (state) {
                is SaveState.Saved -> {
                    attachedProfileStore?.let { profileToSync = it to state.profile }
                    _uiState.value = _uiState.value.copy(
                        activeSession = null,
                        reconcileUnknown = false,
                        changedNotice = null,
                        pendingProfileSync = state.profile,
                        pendingSnackbar = AvatarEditorSnackbarKind.FOCUS_SAVED,
                    )
                }

                is SaveState.Changed -> {
                    if (state.profile != null) {
                        attachedProfileStore?.let { profileToSync = it to state.profile }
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
                }

                is SaveState.SourceMissing -> {
                    val updated = state.profile ?: session.profile.copy(
                        avatarSourceUrl = null,
                        avatarFocus = null,
                    )
                    attachedProfileStore?.let { profileToSync = it to updated }
                    _uiState.value = _uiState.value.copy(
                        activeSession = null,
                        reconcileUnknown = false,
                        changedNotice = null,
                        pendingProfileSync = updated,
                        pendingSnackbar = AvatarEditorSnackbarKind.SOURCE_MISSING,
                    )
                }

                is SaveState.Idle,
                SaveState.Saving,
                SaveState.Unknown,
                -> Unit
            }
        }
        profileToSync?.let { (store, profile) -> store.replace(profile) }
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
