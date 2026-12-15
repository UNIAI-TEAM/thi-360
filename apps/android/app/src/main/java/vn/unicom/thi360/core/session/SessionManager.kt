package vn.unicom.thi360.core.session

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.realtime.PrincipalStore
import vn.unicom.thi360.core.storage.TokenStore
import vn.unicom.thi360.core.storage.Tokens

data class ResolvedIdentity(
    val accountId: String?,
    val principal: String?,
)

sealed interface LoginOutcome {
    data object Authenticated : LoginOutcome
    data class StudentOnly(val username: String) : LoginOutcome
    data class Error(val kind: LoginErrorKind) : LoginOutcome
}

sealed interface RefreshOutcome {
    data class Refreshed(val tokens: Tokens) : RefreshOutcome
    data object Expired : RefreshOutcome
    data object StudentOnly : RefreshOutcome
    data object Offline : RefreshOutcome
    data object TransientFailure : RefreshOutcome
    data object SignedOut : RefreshOutcome
}

interface TokenRefresher {
    suspend fun refreshSession(
        failedAccessToken: String? = null,
        expectedSessionGeneration: Long? = null,
    ): RefreshOutcome
}

class SessionManager(
    private val tokenStore: TokenStore,
    private val authGateway: MobileAuthGateway,
    private val onSessionCleared: () -> Unit = {},
    startLocked: Boolean = false,
    private val backgroundScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val sessionCleanup: SessionCleanup? = null,
    private val accountIdResolver: (suspend () -> String?)? = null,
    beforeLogout: (suspend () -> Unit)? = null,
    val principalStore: PrincipalStore = PrincipalStore(),
    private val identityResolver: (suspend () -> ResolvedIdentity?)? = null,
    onSessionLost: (() -> Unit)? = null,
) : TokenRefresher {

    private val beforeLogoutHook = AtomicReference<((suspend () -> Unit)?)>(beforeLogout)
    private val onSessionLostHook = AtomicReference<((() -> Unit)?)>(onSessionLost)

    fun setBeforeLogoutHook(hook: (suspend () -> Unit)?) {
        beforeLogoutHook.set(hook)
    }

    fun setOnSessionLostHook(hook: (() -> Unit)?) {
        onSessionLostHook.set(hook)
    }

    fun onPrincipalMismatch() {
        onSessionCleared()
        _sessionGeneration.value += 1L
    }

    private data class InFlightRefresh(
        val refreshToken: String,
        val sessionGeneration: Long,
        val deferred: CompletableDeferred<RefreshOutcome>,
    )

    private val refreshMutex = Mutex()
    private val logoutInFlight = AtomicBoolean(false)
    private var inFlightRefresh: InFlightRefresh? = null
    private val sessionTokensLock = Any()
    private val currentSessionTokens = ArrayDeque<String>()

    private val initialTokens = tokenStore.read()

    init {
        initialTokens?.accessToken?.takeIf { it.isNotBlank() }?.let { recordSessionToken(it) }
    }

    private fun recordSessionToken(accessToken: String) {
        if (accessToken.isBlank()) return
        synchronized(sessionTokensLock) {
            if (accessToken !in currentSessionTokens) {
                if (currentSessionTokens.size >= MAX_TRACKED_SESSION_TOKENS) {
                    currentSessionTokens.removeFirst()
                }
                currentSessionTokens.addLast(accessToken)
            }
        }
    }

    private fun replaceSessionTokens(accessToken: String?) {
        synchronized(sessionTokensLock) {
            currentSessionTokens.clear()
            if (!accessToken.isNullOrBlank()) {
                currentSessionTokens.addLast(accessToken)
            }
        }
    }

    private fun isTokenFromCurrentSession(failedAccessToken: String, storedAccessToken: String): Boolean {
        if (failedAccessToken == storedAccessToken) return true
        return synchronized(sessionTokensLock) {
            failedAccessToken in currentSessionTokens
        }
    }

    private val _state = MutableStateFlow(initialStateFrom(initialTokens, startLocked))
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _sessionGeneration = MutableStateFlow(0L)
    val sessionGeneration: StateFlow<Long> = _sessionGeneration.asStateFlow()

    private val _currentAccountId = MutableStateFlow(initialTokens?.accountId)

    fun currentAccessToken(): String? = tokenStore.read()?.accessToken

    fun currentRefreshToken(): String? = tokenStore.read()?.refreshToken

    fun currentAccountIdOrNull(): String? = tokenStore.read()?.accountId ?: _currentAccountId.value

    fun lockSession() {
        val current = _state.value
        val stored = tokenStore.read() ?: return
        if (current is SessionState.Active || current is SessionState.MustChangePassword) {
            val username = when (current) {
                is SessionState.Active -> current.username ?: stored.username
                is SessionState.MustChangePassword -> current.username ?: stored.username
                is SessionState.Locked, is SessionState.SignedOut -> stored.username
            }
            _state.value = SessionState.Locked(username = username)
        }
    }

    suspend fun login(identifier: String, password: String): LoginOutcome {
        val trimmedIdentifier = identifier.trim()
        return when (val result = authGateway.login(trimmedIdentifier, password)) {
            is ApiResult.Success -> {
                val resolvedUsername = result.data.username ?: trimmedIdentifier
                val stored = result.data.copy(username = resolvedUsername)
                refreshMutex.withLock {
                    inFlightRefresh = null
                    replaceSessionTokens(stored.accessToken)
                    principalStore.reset()
                    onSessionCleared()
                    tokenStore.write(stored)
                    _currentAccountId.value = stored.accountId
                }
                withContext(NonCancellable) {
                    ensureIdentityResolved()
                }
                refreshMutex.withLock {
                    val latest = tokenStore.read() ?: stored
                    _sessionGeneration.value += 1L
                    _state.value = stateForTokens(latest, isOffline = false)
                }
                LoginOutcome.Authenticated
            }

            is ApiResult.HttpFailure -> {
                if (result.statusCode == HTTP_FORBIDDEN &&
                    result.error?.code == CODE_APP_STUDENT_ONLY
                ) {
                    refreshMutex.withLock {
                        inFlightRefresh = null
                        replaceSessionTokens(null)
                        principalStore.reset()
                        onSessionCleared()
                        _currentAccountId.value = null
                        _state.value = SessionState.SignedOut(
                            SignOutReason.StudentOnly(username = trimmedIdentifier),
                        )
                    }
                    onSessionLostHook.get()?.invoke()
                    LoginOutcome.StudentOnly(trimmedIdentifier)
                } else {
                    LoginOutcome.Error(AuthErrorMessage.fromApiErrorCode(result.error?.code))
                }
            }

            is ApiResult.NetworkFailure -> LoginOutcome.Error(LoginErrorKind.NETWORK)
        }
    }

    suspend fun replaceSessionFromLock(identifier: String, password: String): LoginOutcome {
        val trimmedIdentifier = identifier.trim()
        return when (val result = authGateway.login(trimmedIdentifier, password)) {
            is ApiResult.Success -> {
                val resolvedUsername = result.data.username ?: trimmedIdentifier
                val stored = result.data.copy(username = resolvedUsername)
                val previousRefreshToken = refreshMutex.withLock {
                    val oldToken = tokenStore.read()?.refreshToken
                    inFlightRefresh = null
                    replaceSessionTokens(stored.accessToken)
                    principalStore.reset()
                    onSessionCleared()
                    tokenStore.write(stored)
                    _currentAccountId.value = stored.accountId
                    oldToken
                }
                if (previousRefreshToken != null && previousRefreshToken != stored.refreshToken) {
                    backgroundScope.launch {
                        runCatching { authGateway.logout(previousRefreshToken) }
                    }
                }
                withContext(NonCancellable) {
                    ensureIdentityResolved()
                }
                refreshMutex.withLock {
                    val latest = tokenStore.read() ?: stored
                    _sessionGeneration.value += 1L
                    _state.value = stateForTokens(latest, isOffline = false)
                }
                LoginOutcome.Authenticated
            }

            is ApiResult.HttpFailure -> {
                if (result.statusCode == HTTP_FORBIDDEN &&
                    result.error?.code == CODE_APP_STUDENT_ONLY
                ) {
                    val previousRefreshToken = refreshMutex.withLock {
                        val oldToken = tokenStore.read()?.refreshToken
                        inFlightRefresh = null
                        replaceSessionTokens(null)
                        principalStore.reset()
                        tokenStore.clear()
                        _currentAccountId.value = null
                        onSessionCleared()
                        _sessionGeneration.value += 1L
                        _state.value = SessionState.SignedOut(
                            SignOutReason.StudentOnly(username = trimmedIdentifier),
                        )
                        oldToken
                    }
                    onSessionLostHook.get()?.invoke()
                    if (previousRefreshToken != null) {
                        backgroundScope.launch {
                            runCatching { authGateway.logout(previousRefreshToken) }
                        }
                    }
                    LoginOutcome.StudentOnly(trimmedIdentifier)
                } else {
                    LoginOutcome.Error(AuthErrorMessage.fromApiErrorCode(result.error?.code))
                }
            }

            is ApiResult.NetworkFailure -> LoginOutcome.Error(LoginErrorKind.NETWORK)
        }
    }

    suspend fun unlockAndRefresh(): RefreshOutcome {
        val outcome = refreshSession(failedAccessToken = null)
        if (outcome is RefreshOutcome.Refreshed &&
            (outcome.tokens.accountId.isNullOrBlank() || principalStore.current().isNullOrBlank())
        ) {
            withContext(NonCancellable) {
                ensureIdentityResolved()
            }
        }
        refreshMutex.withLock {
            if (_state.value !is SessionState.Locked) {
                return outcome
            }
            when (outcome) {
                is RefreshOutcome.Refreshed -> {
                    val latest = tokenStore.read() ?: outcome.tokens
                    _state.value = stateForTokens(latest, isOffline = false)
                }

                RefreshOutcome.Offline, RefreshOutcome.TransientFailure -> {
                    val stored = tokenStore.read()
                    if (stored != null) {
                        _state.value = stateForTokens(stored, isOffline = true)
                    } else {
                        _currentAccountId.value = null
                        onSessionCleared()
                        _sessionGeneration.value += 1L
                        _state.value = SessionState.SignedOut(SignOutReason.Expired)
                    }
                }

                RefreshOutcome.SignedOut -> {
                    _currentAccountId.value = null
                    onSessionCleared()
                    _sessionGeneration.value += 1L
                    _state.value = SessionState.SignedOut(SignOutReason.Expired)
                }

                RefreshOutcome.Expired, RefreshOutcome.StudentOnly -> Unit
            }
        }
        return outcome
    }

    override suspend fun refreshSession(
        failedAccessToken: String?,
        expectedSessionGeneration: Long?,
    ): RefreshOutcome {
        var existingDeferred: CompletableDeferred<RefreshOutcome>? = null
        var ownedInFlight: InFlightRefresh? = null
        var storedUsername: String? = null

        refreshMutex.withLock {
            val stored = tokenStore.read()
            if (stored == null) {
                return RefreshOutcome.SignedOut
            }
            val currentGen = _sessionGeneration.value
            if (expectedSessionGeneration != null && expectedSessionGeneration != currentGen) {
                return RefreshOutcome.SignedOut
            }
            if (failedAccessToken != null) {
                if (!isTokenFromCurrentSession(failedAccessToken, stored.accessToken)) {
                    return RefreshOutcome.SignedOut
                }
                if (stored.accessToken != failedAccessToken) {
                    return RefreshOutcome.Refreshed(stored)
                }
            }
            val currentInFlight = inFlightRefresh
            if (currentInFlight != null &&
                currentInFlight.refreshToken == stored.refreshToken &&
                currentInFlight.sessionGeneration == currentGen
            ) {
                existingDeferred = currentInFlight.deferred
            } else {
                val created = InFlightRefresh(
                    refreshToken = stored.refreshToken,
                    sessionGeneration = currentGen,
                    deferred = CompletableDeferred(),
                )
                inFlightRefresh = created
                ownedInFlight = created
                storedUsername = stored.username
            }
        }

        existingDeferred?.let { return it.await() }

        val owned = checkNotNull(ownedInFlight)
        return withContext(NonCancellable) {
            val outcome = try {
                executeSingleFlightRefresh(
                    refreshToken = owned.refreshToken,
                    expectedGeneration = owned.sessionGeneration,
                    fallbackUsername = storedUsername,
                )
            } catch (_: CancellationException) {
                RefreshOutcome.TransientFailure
            } catch (_: Throwable) {
                RefreshOutcome.TransientFailure
            } finally {
                refreshMutex.withLock {
                    if (inFlightRefresh === owned) {
                        inFlightRefresh = null
                    }
                }
            }
            owned.deferred.complete(outcome)
            outcome
        }
    }

    private suspend fun executeSingleFlightRefresh(
        refreshToken: String,
        expectedGeneration: Long,
        fallbackUsername: String?,
    ): RefreshOutcome = when (val result = authGateway.refresh(refreshToken)) {
        is ApiResult.Success -> {
            refreshMutex.withLock {
                val stillStored = tokenStore.read()
                if (stillStored == null ||
                    stillStored.refreshToken != refreshToken ||
                    _sessionGeneration.value != expectedGeneration
                ) {
                    return RefreshOutcome.SignedOut
                }
                val resolvedUsername = result.data.username ?: stillStored.username ?: fallbackUsername
                val resolvedAccountId = result.data.accountId ?: stillStored.accountId
                val updated = result.data.copy(
                    username = resolvedUsername,
                    accountId = resolvedAccountId,
                )
                tokenStore.write(updated)
                recordSessionToken(updated.accessToken)
                _currentAccountId.value = updated.accountId
                _state.value = when {
                    _state.value is SessionState.Locked -> SessionState.Locked(
                        username = resolvedUsername,
                    )
                    updated.mustChangePassword -> SessionState.MustChangePassword(
                        username = resolvedUsername,
                        isOffline = false,
                    )
                    else -> SessionState.Active(
                        username = resolvedUsername,
                        isOffline = false,
                    )
                }
                RefreshOutcome.Refreshed(updated)
            }
        }

        is ApiResult.HttpFailure -> {
            when {
                result.statusCode == HTTP_FORBIDDEN &&
                    result.error?.code == CODE_APP_STUDENT_ONLY -> {
                    refreshMutex.withLock {
                        val stillStored = tokenStore.read()
                        if (stillStored == null ||
                            stillStored.refreshToken != refreshToken ||
                            _sessionGeneration.value != expectedGeneration
                        ) {
                            return RefreshOutcome.SignedOut
                        }
                        val username = stillStored.username ?: fallbackUsername.orEmpty()
                        replaceSessionTokens(null)
                        principalStore.reset()
                        tokenStore.clear()
                        _currentAccountId.value = null
                        onSessionCleared()
                        _sessionGeneration.value += 1L
                        _state.value = SessionState.SignedOut(SignOutReason.StudentOnly(username))
                        RefreshOutcome.StudentOnly
                    }.also { outcome ->
                        if (outcome == RefreshOutcome.StudentOnly) {
                            onSessionLostHook.get()?.invoke()
                        }
                    }
                }

                result.statusCode == HTTP_UNAUTHORIZED -> {
                    refreshMutex.withLock {
                        val stillStored = tokenStore.read()
                        if (stillStored == null ||
                            stillStored.refreshToken != refreshToken ||
                            _sessionGeneration.value != expectedGeneration
                        ) {
                            return RefreshOutcome.SignedOut
                        }
                        replaceSessionTokens(null)
                        principalStore.reset()
                        tokenStore.clear()
                        _currentAccountId.value = null
                        onSessionCleared()
                        _sessionGeneration.value += 1L
                        _state.value = SessionState.SignedOut(SignOutReason.Expired)
                        RefreshOutcome.Expired
                    }.also { outcome ->
                        if (outcome == RefreshOutcome.Expired) {
                            onSessionLostHook.get()?.invoke()
                        }
                    }
                }

                else -> {
                    refreshMutex.withLock {
                        val stillStored = tokenStore.read()
                        if (stillStored == null ||
                            stillStored.refreshToken != refreshToken ||
                            _sessionGeneration.value != expectedGeneration
                        ) {
                            return RefreshOutcome.SignedOut
                        }
                        markOfflineIfSignedInLocked()
                        RefreshOutcome.TransientFailure
                    }
                }
            }
        }

        is ApiResult.NetworkFailure -> {
            refreshMutex.withLock {
                val stillStored = tokenStore.read()
                if (stillStored == null ||
                    stillStored.refreshToken != refreshToken ||
                    _sessionGeneration.value != expectedGeneration
                ) {
                    return RefreshOutcome.SignedOut
                }
                markOfflineIfSignedInLocked()
                RefreshOutcome.Offline
            }
        }
    }

    private fun markOfflineIfSignedInLocked() {
        _state.value = when (val current = _state.value) {
            is SessionState.Active -> current.copy(isOffline = true)
            is SessionState.MustChangePassword -> current.copy(isOffline = true)
            is SessionState.Locked, is SessionState.SignedOut -> current
        }
    }

    suspend fun ensureAccountIdResolved(): String? {
        val existing = refreshMutex.withLock { tokenStore.read() } ?: return null
        if (!existing.accountId.isNullOrBlank()) {
            _currentAccountId.value = existing.accountId
            if (principalStore.current().isNullOrBlank() && identityResolver != null) {
                ensurePrincipalResolved()
            }
            return existing.accountId
        }
        if (identityResolver != null) {
            ensureIdentityResolved()
            return refreshMutex.withLock { tokenStore.read()?.accountId }
        }
        val resolver = accountIdResolver ?: return null
        val resolved = try {
            resolver()?.takeIf { it.isNotBlank() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } ?: return null

        return refreshMutex.withLock {
            val current = tokenStore.read() ?: return@withLock null
            if (current.refreshToken != existing.refreshToken) {
                return@withLock current.accountId
            }
            val updated = current.copy(accountId = resolved)
            tokenStore.write(updated)
            _currentAccountId.value = resolved
            resolved
        }
    }

    suspend fun ensurePrincipalResolved(): String? {
        principalStore.current()?.takeIf { it.isNotBlank() }?.let { return it }
        ensureIdentityResolved()
        return principalStore.current()
    }

    private suspend fun ensureIdentityResolved() {
        val existing = refreshMutex.withLock { tokenStore.read() } ?: return
        val hasAccountId = !existing.accountId.isNullOrBlank()
        val hasPrincipal = !principalStore.current().isNullOrBlank()
        if (hasAccountId && hasPrincipal) {
            _currentAccountId.value = existing.accountId
            return
        }
        val resolver = identityResolver
        if (resolver == null) {
            if (!hasAccountId) {
                ensureAccountIdResolved()
            }
            return
        }
        val resolved = try {
            resolver()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } ?: return

        val resolvedAccountId = resolved.accountId?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedPrincipal = resolved.principal?.trim()?.takeIf { it.isNotEmpty() }
        var mismatch = false

        refreshMutex.withLock {
            val current = tokenStore.read() ?: return@withLock
            if (current.refreshToken != existing.refreshToken) {
                return@withLock
            }
            if (!current.accountId.isNullOrBlank() &&
                resolvedAccountId != null &&
                current.accountId != resolvedAccountId
            ) {
                mismatch = true
                return@withLock
            }
            if (current.accountId.isNullOrBlank() && resolvedAccountId != null) {
                tokenStore.write(current.copy(accountId = resolvedAccountId))
                _currentAccountId.value = resolvedAccountId
            } else if (!current.accountId.isNullOrBlank()) {
                _currentAccountId.value = current.accountId
            }
            if (resolvedPrincipal != null) {
                principalStore.bindRestoredIfUnset(resolvedPrincipal)
            }
        }
        if (mismatch) {
            principalStore.reportMismatch()
        }
    }

    suspend fun validateSessionOnLaunch(): RefreshOutcome {
        if (tokenStore.read() == null) return RefreshOutcome.SignedOut
        val outcome = refreshSession(failedAccessToken = null)
        if (outcome is RefreshOutcome.Refreshed &&
            (outcome.tokens.accountId.isNullOrBlank() || principalStore.current().isNullOrBlank())
        ) {
            ensureIdentityResolved()
        }
        return outcome
    }

    suspend fun retryConnection(): RefreshOutcome {
        val outcome = refreshSession(failedAccessToken = null)
        if (outcome is RefreshOutcome.Refreshed &&
            (outcome.tokens.accountId.isNullOrBlank() || principalStore.current().isNullOrBlank())
        ) {
            ensureIdentityResolved()
        }
        return outcome
    }

    fun acknowledgeRoleNotice() {
        if (_state.value is SessionState.SignedOut) {
            _state.value = SessionState.SignedOut(SignOutReason.None)
        }
    }

    suspend fun adoptSession(tokens: Tokens) {
        refreshMutex.withLock {
            inFlightRefresh = null
            replaceSessionTokens(tokens.accessToken)
            principalStore.reset()
            onSessionCleared()
            tokenStore.write(tokens)
            _currentAccountId.value = tokens.accountId
        }
        if (tokens.accountId.isNullOrBlank() || principalStore.current().isNullOrBlank()) {
            withContext(NonCancellable) {
                ensureIdentityResolved()
            }
        }
        refreshMutex.withLock {
            val latest = tokenStore.read() ?: tokens
            _sessionGeneration.value += 1L
            _state.value = stateForTokens(latest, isOffline = false)
        }
    }

    suspend fun markPasswordChanged() {
        refreshMutex.withLock {
            val stored = tokenStore.read() ?: return
            val updated = stored.copy(mustChangePassword = false)
            tokenStore.write(updated)
            _state.value = SessionState.Active(username = updated.username, isOffline = false)
        }
    }

    suspend fun clearSession(reason: SignOutReason = SignOutReason.None) {
        refreshMutex.withLock {
            inFlightRefresh = null
            replaceSessionTokens(null)
            principalStore.reset()
            tokenStore.clear()
            _currentAccountId.value = null
            onSessionCleared()
            _sessionGeneration.value += 1L
            _state.value = SessionState.SignedOut(reason)
        }
        onSessionLostHook.get()?.invoke()
    }

    suspend fun logout(reason: SignOutReason = SignOutReason.UserInitiated) {
        if (!logoutInFlight.compareAndSet(false, true)) {
            return
        }
        try {
            val snapshot = refreshMutex.withLock {
                val stored = tokenStore.read()
                if (stored == null && _state.value is SessionState.SignedOut) {
                    return
                }
                stored
            }
            val accountId = snapshot?.accountId ?: _currentAccountId.value.orEmpty()
            if (snapshot != null && reason != SignOutReason.AccountDeleted) {
                beforeLogoutHook.get()?.let { hook ->
                    withContext(NonCancellable) {
                        runCatching { hook() }
                    }
                }
            }
            if (sessionCleanup != null) {
                withContext(NonCancellable) {
                    sessionCleanup.onLogout(accountId)
                }
            }
            val refreshToken = refreshMutex.withLock {
                inFlightRefresh = null
                val existing = tokenStore.read()?.refreshToken ?: snapshot?.refreshToken
                replaceSessionTokens(null)
                principalStore.reset()
                tokenStore.clear()
                _currentAccountId.value = null
                onSessionCleared()
                _sessionGeneration.value += 1L
                _state.value = SessionState.SignedOut(reason)
                existing
            }
            onSessionLostHook.get()?.invoke()
            if (reason != SignOutReason.AccountDeleted && refreshToken != null) {
                withContext(NonCancellable) {
                    runCatching { authGateway.logout(refreshToken) }
                }
            }
        } finally {
            logoutInFlight.set(false)
        }
    }

    companion object {
        const val CODE_APP_STUDENT_ONLY = "APP_STUDENT_ONLY"
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val MAX_TRACKED_SESSION_TOKENS = 16

        private fun initialStateFrom(tokens: Tokens?, startLocked: Boolean): SessionState =
            when {
                tokens == null -> SessionState.SignedOut(SignOutReason.None)
                startLocked -> SessionState.Locked(username = tokens.username)
                else -> stateForTokens(tokens, isOffline = false)
            }

        private fun stateForTokens(tokens: Tokens, isOffline: Boolean): SessionState =
            if (tokens.mustChangePassword) {
                SessionState.MustChangePassword(username = tokens.username, isOffline = isOffline)
            } else {
                SessionState.Active(username = tokens.username, isOffline = isOffline)
            }
    }
}
