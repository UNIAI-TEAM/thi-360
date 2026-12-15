package vn.unicom.thi360.core.appupdate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import vn.unicom.thi360.core.network.ApiResult

class AppUpdateController(
    private val currentBuild: Long,
    private val isDebugBuild: Boolean,
    private val policyGateway: AppUpdatePolicyGateway,
    private val snoozeStore: UpdateReminderSnoozeStore,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val errorCodes: Flow<String> = emptyFlow(),
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.None)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _visibleState = MutableStateFlow<UpdateState>(UpdateState.None)
    val visibleState: StateFlow<UpdateState> = _visibleState.asStateFlow()

    @Volatile
    private var inAttemptScreen: Boolean = false

    @Volatile
    private var blockingPromptActive: Boolean = false

    init {
        scope.launch {
            errorCodes.collect { code ->
                onApiErrorCode(code)
            }
        }
    }

    fun setInAttemptScreen(active: Boolean) {
        inAttemptScreen = active
    }

    fun setBlockingPromptActive(active: Boolean) {
        blockingPromptActive = active
    }

    suspend fun checkForUpdates(): UpdateState {
        if (isDebugBuild) {
            return _state.value
        }
        val result = policyGateway.fetchPolicy()
        if (result is ApiResult.Success) {
            val policy = result.data
            val min = policy.minimumBuild
            val rec = policy.recommendedBuild
            val next = when {
                min == null && rec == null -> UpdateState.None
                min != null && rec != null && currentBuild < min -> UpdateState.Required
                min != null && rec != null && currentBuild < rec -> UpdateState.Recommended(rec)
                else -> UpdateState.None
            }
            _state.value = next
            _visibleState.value = next
        }
        return _state.value
    }

    fun onApiErrorCode(code: String) {
        if (code == CODE_APP_UPDATE_REQUIRED) {
            _state.value = UpdateState.Required
            _visibleState.value = UpdateState.Required
        }
    }

    suspend fun dismissRecommended() {
        _state.value = UpdateState.None
        _visibleState.value = UpdateState.None
    }

    companion object {
        const val CODE_APP_UPDATE_REQUIRED = "APP_UPDATE_REQUIRED"
        const val DEFAULT_TIMEOUT_MILLIS = 5_000L
        const val SNOOZE_DURATION_MILLIS = 3L * 24L * 60L * 60L * 1000L
    }
}
