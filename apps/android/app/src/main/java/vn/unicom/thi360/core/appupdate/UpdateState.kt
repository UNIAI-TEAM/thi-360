package vn.unicom.thi360.core.appupdate

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.Thi360SessionStack
import vn.unicom.thi360.core.network.generated.api.AppVersionApi
import vn.unicom.thi360.core.network.generated.infrastructure.ApiClient
import vn.unicom.thi360.core.network.safeApiCall
import vn.unicom.thi360.core.preferences.AppPreferencesRepository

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

class AppPreferencesUpdateSnoozeStore(
    private val preferencesRepository: AppPreferencesRepository,
) : UpdateReminderSnoozeStore {

    override suspend fun read(): UpdateReminderSnooze? {
        val prefs = preferencesRepository.preferences.first()
        val build = prefs.snoozedRecommendedBuild ?: return null
        val atMillis = prefs.snoozedRecommendedAtMillis ?: return null
        return UpdateReminderSnooze(
            recommendedBuild = build,
            snoozedAtMillis = atMillis,
        )
    }

    override suspend fun save(snooze: UpdateReminderSnooze) {
        preferencesRepository.setUpdateReminderSnooze(
            recommendedBuild = snooze.recommendedBuild,
            snoozedAtMillis = snooze.snoozedAtMillis,
        )
    }

    override suspend fun clear() {
        preferencesRepository.clearUpdateReminderSnooze()
    }
}

interface AppUpdatePolicyGateway {
    suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy>
}

class OpenApiAppUpdatePolicyGateway(
    private val api: AppVersionApi,
) : AppUpdatePolicyGateway {

    override suspend fun fetchPolicy(): ApiResult<AppUpdatePolicy> =
        when (
            val result = safeApiCall {
                api.getAppVersionPolicy(AppVersionApi.PlatformGetAppVersionPolicy.ANDROID.value)
            }
        ) {
            is ApiResult.Success -> ApiResult.Success(
                AppUpdatePolicy(
                    minimumBuild = result.data.minimumBuild,
                    recommendedBuild = result.data.recommendedBuild,
                ),
            )
            is ApiResult.HttpFailure -> result
            is ApiResult.NetworkFailure -> result
        }

    companion object {
        private const val TIMEOUT_SECONDS = 5L

        fun fromSessionStack(sessionStack: Thi360SessionStack): OpenApiAppUpdatePolicyGateway {
            val shortTimeoutClient = sessionStack.publicOkHttpClient.newBuilder()
                .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
            val apiClient = ApiClient(
                baseUrl = sessionStack.baseUrl,
                callFactory = shortTimeoutClient,
            )
            return OpenApiAppUpdatePolicyGateway(
                api = apiClient.createService(AppVersionApi::class.java),
            )
        }
    }
}
