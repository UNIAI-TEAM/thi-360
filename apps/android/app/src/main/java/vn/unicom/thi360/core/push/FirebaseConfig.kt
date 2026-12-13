package vn.unicom.thi360.core.push

import vn.unicom.thi360.BuildConfig

data class FirebaseConfig(
    val pushEnabled: Boolean,
    val projectId: String,
    val applicationId: String,
    val apiKey: String,
    val gcmSenderId: String,
) {
    val isComplete: Boolean
        get() = pushEnabled &&
            projectId.isNotBlank() &&
            applicationId.isNotBlank() &&
            apiKey.isNotBlank()

    override fun toString(): String =
        "FirebaseConfig(pushEnabled=$pushEnabled, hasProjectId=${projectId.isNotBlank()}, " +
            "hasApplicationId=${applicationId.isNotBlank()}, hasApiKey=${apiKey.isNotBlank()}, " +
            "hasGcmSenderId=${gcmSenderId.isNotBlank()})"

    companion object {
        fun fromBuildConfig(): FirebaseConfig = FirebaseConfig(
            pushEnabled = BuildConfig.PUSH_ENABLED,
            projectId = BuildConfig.FIREBASE_PROJECT_ID,
            applicationId = BuildConfig.FIREBASE_APPLICATION_ID,
            apiKey = BuildConfig.FIREBASE_API_KEY,
            gcmSenderId = BuildConfig.FIREBASE_GCM_SENDER_ID,
        )
    }
}
