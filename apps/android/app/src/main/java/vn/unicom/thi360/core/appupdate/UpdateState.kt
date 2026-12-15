package vn.unicom.thi360.core.appupdate

import vn.unicom.thi360.core.network.ApiResult

sealed interface UpdateState {
    data object None : UpdateState
    data class Recommended(val build: Long) : UpdateState
    data object Required : UpdateState
}

data class AppUpdatePolicy(
    val minimumBuild: Long?,
    val recommendedBuild: Long?,
)

data class UpdateReminderSnooze(
    val recommendedBuild: Long,
    val snoozedAtMillis: Long,
)

interface UpdateReminderSnoozeStore {
    suspend fun read(): UpdateReminderSnooze?
    suspend fun save(snooze: UpdateReminderSnooze)
    suspend fun clear()
}

interface AppUpdatePolicyGateway {
    suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy>
}
