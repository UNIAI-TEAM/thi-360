package vn.unicom.thi360.core.push

import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.generated.model.RegisterPushDeviceRequest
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
    private val queueMutex = Mutex()

    @Volatile
    private var latestKnownToken: String? = null

    suspend fun onNewToken(token: String) {
        if (!pushEnabled()) return
        val clean = token.trim()
        if (clean.isEmpty()) return
        latestKnownToken = clean
        syncInternal(explicitToken = clean, permissionOverride = null)
    }

    suspend fun syncOnColdStartOrForeground() {
        if (!pushEnabled()) return
        syncInternal(explicitToken = null, permissionOverride = null)
    }

    suspend fun onSessionActivated() {
        if (!pushEnabled()) return
        syncInternal(explicitToken = null, permissionOverride = null)
    }

    suspend fun onPermissionChanged(granted: Boolean) {
        if (!pushEnabled()) return
        syncInternal(explicitToken = null, permissionOverride = granted)
    }

    suspend fun unregisterForLogout() {
        if (!pushEnabled()) return
        withTimeoutOrNull(logoutTimeoutMillis) {
            queueMutex.withLock {
                val session = sessionProvider() ?: return@withLock
                val state = sanitizeStateForSession(store.readState(), session.sessionId)
                executeUnregisterUnderLock(
                    session = session,
                    initialState = state,
                    persistPendingDeleteOnFailure = false,
                )
            }
        }
    }

    private suspend fun syncInternal(
        explicitToken: String?,
        permissionOverride: Boolean?,
    ) {
        queueMutex.withLock {
            if (!pushEnabled()) return
            val session = sessionProvider() ?: return
            val state = sanitizeStateForSession(store.readState(), session.sessionId)
            val granted = permissionOverride ?: permissionGrantedProvider()

            if (!granted) {
                executeUnregisterUnderLock(
                    session = session,
                    initialState = state,
                    persistPendingDeleteOnFailure = true,
                )
                return
            }

            val token = resolveToken(explicitToken) ?: return
            latestKnownToken = token

            val registered = state.registered
            if (registered != null &&
                registered.sessionId == session.sessionId &&
                registered.token == token &&
                state.pendingPut == null &&
                state.pendingDelete == null
            ) {
                return
            }

            val command = if (state.pendingPut != null &&
                state.pendingPut.sessionId == session.sessionId &&
                state.pendingPut.token == token
            ) {
                state.pendingPut
            } else {
                PendingPutCommand(
                    sessionId = session.sessionId,
                    sequence = store.nextSequence(),
                    token = token,
                    appLocale = normalizeLocale(appLocaleProvider()),
                    appVersion = appVersionProvider()?.trim()?.takeIf { it.isNotEmpty() }?.take(32),
                )
            }

            val stateWithPending = PersistedPushState(
                registered = registered,
                pendingPut = command,
                pendingDelete = null,
            )
            store.writeState(stateWithPending)

            val installationId = store.installationId()
            val result = gateway.register(installationId, command.toRequest())

            if (sessionProvider()?.sessionId != session.sessionId) {
                return
            }

            when (result) {
                is ApiResult.Success -> {
                    store.writeState(
                        PersistedPushState(
                            registered = RegisteredDeviceState(
                                sessionId = session.sessionId,
                                token = command.token,
                                registrationVersion = result.data.registrationVersion,
                            ),
                            pendingPut = null,
                            pendingDelete = null,
                        ),
                    )
                }

                is ApiResult.HttpFailure -> {
                    if (result.statusCode in 400..499) {
                        val nextRegistered = if (result.statusCode == HTTP_CONFLICT) null else registered
                        store.writeState(
                            PersistedPushState(
                                registered = nextRegistered,
                                pendingPut = null,
                                pendingDelete = null,
                            ),
                        )
                    }
                }

                is ApiResult.NetworkFailure -> Unit
            }
        }
    }

    private suspend fun executeUnregisterUnderLock(
        session: PushActiveSession,
        initialState: PersistedPushState,
        persistPendingDeleteOnFailure: Boolean,
    ) {
        val installationId = store.installationId()
        var currentState = initialState

        val pendingPut = currentState.pendingPut
        if (pendingPut != null && pendingPut.sessionId == session.sessionId) {
            if (persistPendingDeleteOnFailure && currentState.pendingDelete == null) {
                currentState = currentState.copy(
                    pendingDelete = PendingDeleteState.AwaitingVersion(session.sessionId),
                )
                store.writeState(currentState)
            }
            val replayResult = gateway.register(installationId, pendingPut.toRequest())
            if (sessionProvider()?.sessionId != session.sessionId) {
                return
            }
            when (replayResult) {
                is ApiResult.Success -> {
                    currentState = PersistedPushState(
                        registered = RegisteredDeviceState(
                            sessionId = session.sessionId,
                            token = pendingPut.token,
                            registrationVersion = replayResult.data.registrationVersion,
                        ),
                        pendingPut = null,
                        pendingDelete = if (persistPendingDeleteOnFailure) {
                            PendingDeleteState.AwaitingVersion(session.sessionId)
                        } else {
                            null
                        },
                    )
                    store.writeState(currentState)
                }

                is ApiResult.HttpFailure -> {
                    if (replayResult.statusCode in 400..499) {
                        currentState = currentState.copy(pendingPut = null)
                        store.writeState(currentState)
                    } else {
                        return
                    }
                }

                is ApiResult.NetworkFailure -> return
            }
        }

        val registered = currentState.registered
        if (registered == null) {
            if (currentState.pendingDelete != null) {
                store.writeState(currentState.copy(pendingDelete = null))
            }
            return
        }

        val existingAllocated = currentState.pendingDelete as? PendingDeleteState.Allocated
        val deleteCommand = if (existingAllocated != null &&
            existingAllocated.sessionId == session.sessionId &&
            existingAllocated.registrationVersion == registered.registrationVersion
        ) {
            existingAllocated
        } else {
            PendingDeleteState.Allocated(
                sessionId = session.sessionId,
                registrationVersion = registered.registrationVersion,
                sequence = store.nextSequence(),
            )
        }
        if (currentState.pendingDelete != deleteCommand) {
            currentState = currentState.copy(pendingDelete = deleteCommand)
            store.writeState(currentState)
        }

        val deleteResult = gateway.unregister(
            installationId = installationId,
            registrationVersion = deleteCommand.registrationVersion,
            sequence = deleteCommand.sequence,
        )

        if (sessionProvider()?.sessionId != session.sessionId) {
            return
        }

        when (deleteResult) {
            is ApiResult.Success -> {
                store.writeState(PersistedPushState())
            }

            is ApiResult.HttpFailure -> {
                if (deleteResult.statusCode in 400..499) {
                    store.writeState(
                        currentState.copy(
                            pendingDelete = null,
                        ),
                    )
                }
            }

            is ApiResult.NetworkFailure -> Unit
        }
    }

    private suspend fun resolveToken(explicitToken: String?): String? {
        if (!explicitToken.isNullOrBlank()) {
            return explicitToken.trim()
        }
        val fetched = try {
            tokenProvider.currentToken()?.trim()?.takeIf { it.isNotEmpty() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        return fetched ?: latestKnownToken
    }

    private fun sanitizeStateForSession(
        state: PersistedPushState,
        currentSessionId: String,
    ): PersistedPushState {
        val cleaned = PersistedPushState(
            registered = state.registered?.takeIf { it.sessionId == currentSessionId },
            pendingPut = state.pendingPut?.takeIf { it.sessionId == currentSessionId },
            pendingDelete = state.pendingDelete?.takeIf { it.sessionId == currentSessionId },
        )
        if (cleaned != state) {
            store.writeState(cleaned)
        }
        return cleaned
    }

    private fun PendingPutCommand.toRequest(): RegisterPushDeviceRequest =
        RegisterPushDeviceRequest(
            platform = RegisterPushDeviceRequest.Platform.ANDROID,
            sequence = sequence,
            token = token,
            apnsEnvironment = null,
            appLocale = when (appLocale) {
                "vi" -> RegisterPushDeviceRequest.AppLocale.VI
                "en" -> RegisterPushDeviceRequest.AppLocale.EN
                else -> null
            },
            appVersion = appVersion,
        )

    private fun normalizeLocale(raw: String?): String? = when (raw?.trim()?.lowercase()) {
        "vi" -> "vi"
        "en" -> "en"
        else -> null
    }

    companion object {
        const val DEFAULT_LOGOUT_TIMEOUT_MILLIS: Long = 5_000L
        const val CODE_PUSH_DEVICE_STALE: String = "PUSH_DEVICE_STALE"
        private const val HTTP_CONFLICT: Int = 409
    }
}
