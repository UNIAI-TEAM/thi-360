package vn.unicom.thi360.core.push

import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import vn.unicom.thi360.core.storage.Tokens

fun interface PushTokenProvider {
    suspend fun currentToken(): String?
}

data class PushActiveSession(
    val sessionId: String,
    val accountId: String? = null,
)

object SessionIdentityResolver {
    private val json = Json { ignoreUnknownKeys = true }

    fun fromTokens(tokens: Tokens?): PushActiveSession? {
        if (tokens == null) return null
        val sid = extractSidFromJwt(tokens.accessToken)
            ?: extractSidFromJwt(tokens.refreshToken)
            ?: "tok:${sha256Hex(tokens.refreshToken)}"
        return PushActiveSession(
            sessionId = sid,
            accountId = tokens.accountId,
        )
    }

    private fun extractSidFromJwt(jwt: String): String? {
        val parts = jwt.split('.')
        if (parts.size < 2) return null
        return runCatching {
            val payloadBytes = Base64.getUrlDecoder().decode(parts[1])
            val payload = json.parseToJsonElement(payloadBytes.toString(Charsets.UTF_8)).jsonObject
            payload["sid"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun sha256Hex(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

class PushRegistrationCoordinator(
    private val pushEnabled: () -> Boolean,
    private val store: InstallationIdStore,
    private val gateway: PushDeviceGateway,
    private val tokenProvider: PushTokenProvider,
    private val sessionProvider: () -> PushActiveSession?,
    private val permissionGrantedProvider: () -> Boolean,
    private val appLocaleProvider: () -> String? = { null },
    private val appVersionProvider: () -> String? = { null },
    private val logoutTimeoutMillis: Long = DEFAULT_LOGOUT_TIMEOUT_MILLIS,
) {
    suspend fun onNewToken(token: String) = Unit

    suspend fun syncOnColdStartOrForeground() = Unit

    suspend fun onSessionActivated() = Unit

    suspend fun onPermissionChanged(granted: Boolean) = Unit

    suspend fun unregisterForLogout() = Unit

    companion object {
        const val DEFAULT_LOGOUT_TIMEOUT_MILLIS: Long = 5_000L
        const val CODE_PUSH_DEVICE_STALE: String = "PUSH_DEVICE_STALE"
    }
}
