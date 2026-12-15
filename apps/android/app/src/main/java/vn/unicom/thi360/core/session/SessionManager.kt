package vn.unicom.thi360.core.session

import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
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
import kotlinx.coroutines.withContext
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.realtime.BindRestoredResult
import vn.unicom.thi360.core.realtime.PrincipalResolution
import vn.unicom.thi360.core.realtime.PrincipalStore
import vn.unicom.thi360.core.realtime.RealtimeSessionSnapshot
import vn.unicom.thi360.core.realtime.RealtimeSessionStatus
import vn.unicom.thi360.core.realtime.SessionLifecycleSource
import vn.unicom.thi360.core.storage.TokenStore
import vn.unicom.thi360.core.storage.Tokens

data class ResolvedIdentity(
    val accountId: String?,
    val principal: String?,
)

data class SessionRequestSnapshot(
    val sessionId: Long,
    val principalEpoch: Long,
    val accessToken: String?,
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
        expectedSessionId: Long? = null,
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
) : TokenRefresher {

    private data class InFlightRefresh(
        val refreshToken: String,
        val sessionId: Long,
        val deferred: CompletableDeferred<RefreshOutcome>,
    )

    private val beforeLogoutHook = AtomicReference<((suspend () -> Unit)?)>(beforeLogout)
    private val stateLock = Any()
    private val lifecycleLock = Any()
    private val lifecycleListeners = CopyOnWriteArrayList<(RealtimeSessionSnapshot) -> Unit>()
    private val logoutInFlight = AtomicBoolean(false)

    private var inFlightRefresh: InFlightRefresh? = null
    private var sessionSwitching: Boolean = false

    private val initialTokens = tokenStore.read()

    private val _state = MutableStateFlow(initialStateFrom(initialTokens, startLocked))
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _sessionGeneration = MutableStateFlow(0L)
    val sessionGeneration: StateFlow<Long> = _sessionGeneration.asStateFlow()

    private val _currentAccountId = MutableStateFlow(initialTokens?.accountId)

    private var lastPublishedRealtimeSession: RealtimeSessionSnapshot = currentRealtimeSessionSnapshot()

    val realtimeSessionSource: SessionLifecycleSource = object : SessionLifecycleSource {
        override val current: RealtimeSessionSnapshot
            get() = currentRealtimeSessionSnapshot()

        override fun addListener(listener: (RealtimeSessionSnapshot) -> Unit): Closeable {
            lifecycleListeners.add(listener)
            return Closeable { lifecycleListeners.remove(listener) }
        }
    }

    init {
        principalStore.setSessionMismatchHandler { resetEpoch ->
            onPrincipalMismatchFromStore(resetEpoch)
        }
    }

    fun setBeforeLogoutHook(hook: (suspend () -> Unit)?) {
        beforeLogoutHook.set(hook)
    }

    fun captureRequestSnapshot(): SessionRequestSnapshot = synchronized(stateLock) {
        SessionRequestSnapshot(
            sessionId = _sessionGeneration.value,
            principalEpoch = principalStore.epoch(),
            accessToken = tokenStore.read()?.accessToken?.takeIf { it.isNotBlank() },
        )
    }

    fun currentSessionId(): Long = synchronized(stateLock) { _sessionGeneration.value }

    fun reportPrincipalMismatch(
        expectedSessionId: Long,
        expectedEpoch: Long? = null,
    ): Boolean {
        val oldAccountId: String?
        val resetEpoch: Long
        synchronized(stateLock) {
            if (_sessionGeneration.value != expectedSessionId) {
                return false
            }
            if (expectedEpoch != null && principalStore.epoch() != expectedEpoch) {
                return false
            }
            val stored = tokenStore.read()
            val hadSession = stored != null || _state.value !is SessionState.SignedOut
            oldAccountId = stored?.accountId ?: _currentAccountId.value
            if (!hadSession) {
                return false
            }
            inFlightRefresh = null
            sessionSwitching = false
            resetEpoch = principalStore.resetState()
            tokenStore.clear()
            _currentAccountId.value = null
            _sessionGeneration.value += 1L
            _state.value = SessionState.SignedOut(SignOutReason.Expired)
        }
        principalStore.notifyEpochChanged(resetEpoch)
        principalStore.notifyExternalMismatchListeners()
        onSessionCleared()
        dispatchRealtimeSession()
        launchSessionCleanup(oldAccountId)
        return true
    }

    private fun onPrincipalMismatchFromStore(resetEpoch: Long) {
        val oldAccountId: String?
        val changed: Boolean
        synchronized(stateLock) {
            if (principalStore.epoch() != resetEpoch) {
                return
            }
            val stored = tokenStore.read()
            val hadSession = stored != null || _state.value !is SessionState.SignedOut
            oldAccountId = stored?.accountId ?: _currentAccountId.value
            if (hadSession) {
                inFlightRefresh = null
                sessionSwitching = false
                tokenStore.clear()
                _currentAccountId.value = null
                _sessionGeneration.value += 1L
                _state.value = SessionState.SignedOut(SignOutReason.Expired)
                changed = true
            } else {
                changed = false
            }
        }
        if (changed) {
            onSessionCleared()
            dispatchRealtimeSession()
            launchSessionCleanup(oldAccountId)
        }
    }

    private fun launchSessionCleanup(oldAccountId: String?) {
        if (sessionCleanup != null) {
            backgroundScope.launch {
                withContext(NonCancellable) {
                    runCatching { sessionCleanup.onLogout(oldAccountId.orEmpty()) }
                }
            }
        }
    }

    private fun currentRealtimeSessionSnapshot(): RealtimeSessionSnapshot = synchronized(stateLock) {
        val generation = _sessionGeneration.value
        if (sessionSwitching) {
            return@synchronized RealtimeSessionSnapshot(
                status = RealtimeSessionStatus.LOCKED,
                generation = generation,
            )
        }
        when (val current = _state.value) {
            is SessionState.Active -> RealtimeSessionSnapshot(
                status = RealtimeSessionStatus.ACTIVE,
                generation = generation,
                isOffline = current.isOffline,
            )

            is SessionState.MustChangePassword -> RealtimeSessionSnapshot(
                status = RealtimeSessionStatus.ACTIVE,
                generation = generation,
                isOffline = current.isOffline,
            )

            is SessionState.Locked -> RealtimeSessionSnapshot(
                status = RealtimeSessionStatus.LOCKED,
                generation = generation,
            )

            is SessionState.SignedOut -> RealtimeSessionSnapshot(
                status = RealtimeSessionStatus.SIGNED_OUT,
                generation = generation,
            )
        }
    }

    private fun dispatchRealtimeSession() {
        val snapshot = synchronized(lifecycleLock) {
            val next = currentRealtimeSessionSnapshot()
            if (next == lastPublishedRealtimeSession) {
                return
            }
            lastPublishedRealtimeSession = next
            next
        }
        for (listener in lifecycleListeners) {
            listener(snapshot)
        }
    }

    fun currentAccessToken(): String? = synchronized(stateLock) { tokenStore.read()?.accessToken }

    fun currentRefreshToken(): String? = synchronized(stateLock) { tokenStore.read()?.refreshToken }

    fun currentAccountIdOrNull(): String? = synchronized(stateLock) {
        tokenStore.read()?.accountId ?: _currentAccountId.value
    }

    fun lockSession() {
        val locked = synchronized(stateLock) {
            val current = _state.value
            val stored = tokenStore.read() ?: return@synchronized false
            if (current is SessionState.Active || current is SessionState.MustChangePassword) {
                val username = when (current) {
                    is SessionState.Active -> current.username ?: stored.username
                    is SessionState.MustChangePassword -> current.username ?: stored.username
                    is SessionState.Locked, is SessionState.SignedOut -> stored.username
                }
                _state.value = SessionState.Locked(username = username)
                true
            } else {
                false
            }
        }
        if (locked) {
            dispatchRealtimeSession()
        }
    }

    suspend fun login(identifier: String, password: String): LoginOutcome {
        val trimmedIdentifier = identifier.trim()
        return when (val result = authGateway.login(trimmedIdentifier, password)) {
            is ApiResult.Success -> {
                val resolvedUsername = result.data.username ?: trimmedIdentifier
                val stored = result.data.copy(username = resolvedUsername)
                val (loginSessionId, resetEpoch) = synchronized(stateLock) {
                    sessionSwitching = true
                    inFlightRefresh = null
                    val nextEpoch = principalStore.resetState()
                    tokenStore.write(stored)
                    _currentAccountId.value = stored.accountId
                    val nextSessionId = _sessionGeneration.value + 1L
                    _sessionGeneration.value = nextSessionId
                    nextSessionId to nextEpoch
                }
                principalStore.notifyEpochChanged(resetEpoch)
                onSessionCleared()
                dispatchRealtimeSession()
                try {
                    withContext(NonCancellable) {
                        ensureIdentityResolved()
                    }
                } finally {
                    withContext(NonCancellable) {
                        synchronized(stateLock) {
                            if (_sessionGeneration.value == loginSessionId) {
                                val latest = tokenStore.read()
                                if (latest != null) {
                                    _state.value = stateForTokens(latest, isOffline = false)
                                }
                                sessionSwitching = false
                            }
                        }
                        dispatchRealtimeSession()
                    }
                }
                LoginOutcome.Authenticated
            }

            is ApiResult.HttpFailure -> {
                if (result.statusCode == HTTP_FORBIDDEN &&
                    result.error?.code == CODE_APP_STUDENT_ONLY
                ) {
                    val resetEpoch = synchronized(stateLock) {
                        sessionSwitching = false
                        inFlightRefresh = null
                        val nextEpoch = principalStore.resetState()
                        tokenStore.clear()
                        _currentAccountId.value = null
                        _sessionGeneration.value += 1L
                        _state.value = SessionState.SignedOut(
                            SignOutReason.StudentOnly(username = trimmedIdentifier),
                        )
                        nextEpoch
                    }
                    principalStore.notifyEpochChanged(resetEpoch)
                    onSessionCleared()
                    dispatchRealtimeSession()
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
                val (previousRefreshToken, loginSessionId, resetEpoch) = synchronized(stateLock) {
                    val oldToken = tokenStore.read()?.refreshToken
                    sessionSwitching = true
                    inFlightRefresh = null
                    val nextEpoch = principalStore.resetState()
                    tokenStore.write(stored)
                    _currentAccountId.value = stored.accountId
                    val nextSessionId = _sessionGeneration.value + 1L
                    _sessionGeneration.value = nextSessionId
                    Triple(oldToken, nextSessionId, nextEpoch)
                }
                principalStore.notifyEpochChanged(resetEpoch)
                onSessionCleared()
                dispatchRealtimeSession()
                if (previousRefreshToken != null && previousRefreshToken != stored.refreshToken) {
                    backgroundScope.launch {
                        runCatching { authGateway.logout(previousRefreshToken) }
                    }
                }
                try {
                    withContext(NonCancellable) {
                        ensureIdentityResolved()
                    }
                } finally {
                    withContext(NonCancellable) {
                        synchronized(stateLock) {
                            if (_sessionGeneration.value == loginSessionId) {
                                val latest = tokenStore.read()
                                if (latest != null) {
                                    _state.value = stateForTokens(latest, isOffline = false)
                                }
                                sessionSwitching = false
                            }
                        }
                        dispatchRealtimeSession()
                    }
                }
                LoginOutcome.Authenticated
            }

            is ApiResult.HttpFailure -> {
                if (result.statusCode == HTTP_FORBIDDEN &&
                    result.error?.code == CODE_APP_STUDENT_ONLY
                ) {
                    val (previousRefreshToken, resetEpoch) = synchronized(stateLock) {
                        val oldToken = tokenStore.read()?.refreshToken
                        sessionSwitching = false
                        inFlightRefresh = null
                        val nextEpoch = principalStore.resetState()
                        tokenStore.clear()
                        _currentAccountId.value = null
                        _sessionGeneration.value += 1L
                        _state.value = SessionState.SignedOut(
                            SignOutReason.StudentOnly(username = trimmedIdentifier),
                        )
                        oldToken to nextEpoch
                    }
                    principalStore.notifyEpochChanged(resetEpoch)
                    onSessionCleared()
                    dispatchRealtimeSession()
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
        val unlockSessionId = currentSessionId()
        val outcome = refreshSession(failedAccessToken = null, expectedSessionId = unlockSessionId)
        if (outcome is RefreshOutcome.Refreshed &&
            (outcome.tokens.accountId.isNullOrBlank() || principalStore.current().isNullOrBlank())
        ) {
            withContext(NonCancellable) {
                ensureIdentityResolved()
            }
        }
        var cleared = false
        val updated = synchronized(stateLock) {
            if (_state.value !is SessionState.Locked || _sessionGeneration.value != unlockSessionId) {
                return@synchronized false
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
                        _sessionGeneration.value += 1L
                        _state.value = SessionState.SignedOut(SignOutReason.Expired)
                        cleared = true
                    }
                }

                RefreshOutcome.SignedOut -> {
                    _currentAccountId.value = null
                    _sessionGeneration.value += 1L
                    _state.value = SessionState.SignedOut(SignOutReason.Expired)
                    cleared = true
                }

                RefreshOutcome.Expired, RefreshOutcome.StudentOnly -> Unit
            }
            true
        }
        if (cleared) {
            onSessionCleared()
        }
        if (updated) {
            dispatchRealtimeSession()
        }
        return outcome
    }

    override suspend fun refreshSession(
        failedAccessToken: String?,
        expectedSessionId: Long?,
    ): RefreshOutcome {
        var existingDeferred: CompletableDeferred<RefreshOutcome>? = null
        var ownedInFlight: InFlightRefresh? = null
        var storedUsername: String? = null

        synchronized(stateLock) {
            val stored = tokenStore.read()
            if (stored == null || sessionSwitching) {
                return RefreshOutcome.SignedOut
            }
            val currentSessionId = _sessionGeneration.value
            if (expectedSessionId != null && expectedSessionId != currentSessionId) {
                return RefreshOutcome.SignedOut
            }
            if (failedAccessToken != null) {
                if (expectedSessionId == null) {
                    return RefreshOutcome.SignedOut
                }
                if (stored.accessToken != failedAccessToken) {
                    return RefreshOutcome.Refreshed(stored)
                }
            }
            val currentInFlight = inFlightRefresh
            if (currentInFlight != null && currentInFlight.sessionId == currentSessionId) {
                existingDeferred = currentInFlight.deferred
            } else {
                val created = InFlightRefresh(
                    refreshToken = stored.refreshToken,
                    sessionId = currentSessionId,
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
                    expectedSessionId = owned.sessionId,
                    fallbackUsername = storedUsername,
                )
            } catch (_: CancellationException) {
                RefreshOutcome.TransientFailure
            } catch (_: Throwable) {
                RefreshOutcome.TransientFailure
            } finally {
                synchronized(stateLock) {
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
        expectedSessionId: Long,
        fallbackUsername: String?,
    ): RefreshOutcome = when (val result = authGateway.refresh(refreshToken)) {
        is ApiResult.Success -> {
            val outcome = synchronized(stateLock) {
                val stillStored = tokenStore.read()
                if (stillStored == null ||
                    _sessionGeneration.value != expectedSessionId ||
                    sessionSwitching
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
            dispatchRealtimeSession()
            outcome
        }

        is ApiResult.HttpFailure -> {
            when {
                result.statusCode == HTTP_FORBIDDEN &&
                    result.error?.code == CODE_APP_STUDENT_ONLY -> {
                    var resetEpoch: Long? = null
                    val outcome = synchronized(stateLock) {
                        val stillStored = tokenStore.read()
                        if (stillStored == null ||
                            _sessionGeneration.value != expectedSessionId ||
                            sessionSwitching
                        ) {
                            return RefreshOutcome.SignedOut
                        }
                        val username = stillStored.username ?: fallbackUsername.orEmpty()
                        resetEpoch = principalStore.resetState()
                        tokenStore.clear()
                        _currentAccountId.value = null
                        _sessionGeneration.value += 1L
                        _state.value = SessionState.SignedOut(SignOutReason.StudentOnly(username))
                        RefreshOutcome.StudentOnly
                    }
                    resetEpoch?.let { principalStore.notifyEpochChanged(it) }
                    onSessionCleared()
                    dispatchRealtimeSession()
                    outcome
                }

                result.statusCode == HTTP_UNAUTHORIZED -> {
                    var resetEpoch: Long? = null
                    val outcome = synchronized(stateLock) {
                        val stillStored = tokenStore.read()
                        if (stillStored == null ||
                            _sessionGeneration.value != expectedSessionId ||
                            sessionSwitching
                        ) {
                            return RefreshOutcome.SignedOut
                        }
                        resetEpoch = principalStore.resetState()
                        tokenStore.clear()
                        _currentAccountId.value = null
                        _sessionGeneration.value += 1L
                        _state.value = SessionState.SignedOut(SignOutReason.Expired)
                        RefreshOutcome.Expired
                    }
                    resetEpoch?.let { principalStore.notifyEpochChanged(it) }
                    onSessionCleared()
                    dispatchRealtimeSession()
                    outcome
                }

                else -> {
                    val outcome = synchronized(stateLock) {
                        val stillStored = tokenStore.read()
                        if (stillStored == null ||
                            _sessionGeneration.value != expectedSessionId ||
                            sessionSwitching
                        ) {
                            return RefreshOutcome.SignedOut
                        }
                        markOfflineIfSignedInLocked()
                        RefreshOutcome.TransientFailure
                    }
                    dispatchRealtimeSession()
                    outcome
                }
            }
        }

        is ApiResult.NetworkFailure -> {
            val outcome = synchronized(stateLock) {
                val stillStored = tokenStore.read()
                if (stillStored == null ||
                    _sessionGeneration.value != expectedSessionId ||
                    sessionSwitching
                ) {
                    return RefreshOutcome.SignedOut
                }
                markOfflineIfSignedInLocked()
                RefreshOutcome.Offline
            }
            dispatchRealtimeSession()
            outcome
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
        val (existing, expectedSessionId) = synchronized(stateLock) {
            val stored = tokenStore.read() ?: return null
            stored to _sessionGeneration.value
        }
        if (!existing.accountId.isNullOrBlank()) {
            synchronized(stateLock) {
                if (_sessionGeneration.value == expectedSessionId) {
                    _currentAccountId.value = existing.accountId
                }
            }
            if (principalStore.current().isNullOrBlank() && identityResolver != null) {
                ensurePrincipalResolved()
            }
            return synchronized(stateLock) {
                if (_sessionGeneration.value == expectedSessionId) {
                    tokenStore.read()?.accountId
                } else {
                    null
                }
            }
        }
        if (identityResolver != null) {
            ensureIdentityResolved()
            return synchronized(stateLock) {
                if (_sessionGeneration.value == expectedSessionId) {
                    tokenStore.read()?.accountId
                } else {
                    null
                }
            }
        }
        val resolver = accountIdResolver ?: return null
        val resolved = try {
            resolver()?.takeIf { it.isNotBlank() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } ?: return null

        return synchronized(stateLock) {
            val current = tokenStore.read() ?: return@synchronized null
            if (_sessionGeneration.value != expectedSessionId) {
                return@synchronized current.accountId
            }
            val updated = current.copy(accountId = resolved)
            tokenStore.write(updated)
            _currentAccountId.value = resolved
            resolved
        }
    }

    suspend fun ensurePrincipalResolved(): String? {
        return when (val outcome = ensurePrincipalOutcome()) {
            is PrincipalResolution.Resolved -> outcome.principal
            PrincipalResolution.Unsupported, PrincipalResolution.TransientFailure -> null
        }
    }

    suspend fun ensurePrincipalOutcome(): PrincipalResolution {
        principalStore.current()?.takeIf { it.isNotBlank() }?.let {
            return PrincipalResolution.Resolved(it)
        }
        return ensureIdentityResolved()
    }

    private suspend fun ensureIdentityResolved(): PrincipalResolution {
        val (existing, expectedSessionId, expectedEpoch) = synchronized(stateLock) {
            val stored = tokenStore.read() ?: return PrincipalResolution.Unsupported
            val sessionId = _sessionGeneration.value
            val epoch = principalStore.epoch()
            val existingPrincipal = principalStore.current()?.takeIf { it.isNotBlank() }
            if (!stored.accountId.isNullOrBlank() && existingPrincipal != null) {
                _currentAccountId.value = stored.accountId
                return PrincipalResolution.Resolved(existingPrincipal)
            }
            Triple(stored, sessionId, epoch)
        }
        val resolver = identityResolver
        if (resolver == null) {
            if (existing.accountId.isNullOrBlank()) {
                ensureAccountIdResolved()
            }
            return PrincipalResolution.Unsupported
        }
        val resolved = try {
            resolver()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        if (resolved == null) {
            val stillSameSession = synchronized(stateLock) {
                _sessionGeneration.value == expectedSessionId && principalStore.epoch() == expectedEpoch
            }
            return if (stillSameSession) {
                PrincipalResolution.TransientFailure
            } else {
                PrincipalResolution.Unsupported
            }
        }

        val resolvedAccountId = resolved.accountId?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedPrincipal = resolved.principal?.trim()?.takeIf { it.isNotEmpty() }

        var becameBoundPrincipal: String? = null
        var shouldReportMismatch = false
        var outcome: PrincipalResolution = PrincipalResolution.Unsupported

        synchronized(stateLock) {
            val current = tokenStore.read()
            if (current == null ||
                _sessionGeneration.value != expectedSessionId ||
                principalStore.epoch() != expectedEpoch
            ) {
                return PrincipalResolution.Unsupported
            }
            if (!current.accountId.isNullOrBlank() &&
                resolvedAccountId != null &&
                current.accountId != resolvedAccountId
            ) {
                shouldReportMismatch = true
            } else {
                if (current.accountId.isNullOrBlank() && resolvedAccountId != null) {
                    tokenStore.write(current.copy(accountId = resolvedAccountId))
                    _currentAccountId.value = resolvedAccountId
                } else if (!current.accountId.isNullOrBlank()) {
                    _currentAccountId.value = current.accountId
                }
                if (resolvedPrincipal != null) {
                    when (principalStore.bindRestoredState(resolvedPrincipal, expectedEpoch)) {
                        BindRestoredResult.BOUND -> {
                            becameBoundPrincipal = resolvedPrincipal
                            outcome = PrincipalResolution.Resolved(resolvedPrincipal)
                        }

                        BindRestoredResult.ALREADY_MATCHED -> {
                            outcome = PrincipalResolution.Resolved(resolvedPrincipal)
                        }

                        BindRestoredResult.MISMATCH -> {
                            shouldReportMismatch = true
                        }

                        BindRestoredResult.STALE_EPOCH -> {
                            outcome = PrincipalResolution.Unsupported
                        }
                    }
                }
            }
        }

        if (shouldReportMismatch) {
            reportPrincipalMismatch(
                expectedSessionId = expectedSessionId,
                expectedEpoch = expectedEpoch,
            )
            return PrincipalResolution.Unsupported
        }
        becameBoundPrincipal?.let { principalStore.notifyPrincipalReady(it) }
        return outcome
    }

    suspend fun validateSessionOnLaunch(): RefreshOutcome {
        if (synchronized(stateLock) { tokenStore.read() } == null) return RefreshOutcome.SignedOut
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
        synchronized(stateLock) {
            if (_state.value is SessionState.SignedOut) {
                _state.value = SessionState.SignedOut(SignOutReason.None)
            }
        }
    }

    suspend fun adoptSession(tokens: Tokens) {
        val (adoptSessionId, resetEpoch) = synchronized(stateLock) {
            sessionSwitching = true
            inFlightRefresh = null
            val nextEpoch = principalStore.resetState()
            tokenStore.write(tokens)
            _currentAccountId.value = tokens.accountId
            val nextSessionId = _sessionGeneration.value + 1L
            _sessionGeneration.value = nextSessionId
            nextSessionId to nextEpoch
        }
        principalStore.notifyEpochChanged(resetEpoch)
        onSessionCleared()
        dispatchRealtimeSession()
        try {
            if (tokens.accountId.isNullOrBlank() || principalStore.current().isNullOrBlank()) {
                withContext(NonCancellable) {
                    ensureIdentityResolved()
                }
            }
        } finally {
            withContext(NonCancellable) {
                synchronized(stateLock) {
                    if (_sessionGeneration.value == adoptSessionId) {
                        val latest = tokenStore.read()
                        if (latest != null) {
                            _state.value = stateForTokens(latest, isOffline = false)
                        }
                        sessionSwitching = false
                    }
                }
                dispatchRealtimeSession()
            }
        }
    }

    suspend fun markPasswordChanged() {
        val updated = synchronized(stateLock) {
            val stored = tokenStore.read() ?: return@synchronized false
            val next = stored.copy(mustChangePassword = false)
            tokenStore.write(next)
            _state.value = SessionState.Active(username = next.username, isOffline = false)
            true
        }
        if (updated) {
            dispatchRealtimeSession()
        }
    }

    suspend fun clearSession(reason: SignOutReason = SignOutReason.None) {
        val resetEpoch = synchronized(stateLock) {
            sessionSwitching = false
            inFlightRefresh = null
            val nextEpoch = principalStore.resetState()
            tokenStore.clear()
            _currentAccountId.value = null
            _sessionGeneration.value += 1L
            _state.value = SessionState.SignedOut(reason)
            nextEpoch
        }
        principalStore.notifyEpochChanged(resetEpoch)
        onSessionCleared()
        dispatchRealtimeSession()
    }

    suspend fun logout(reason: SignOutReason = SignOutReason.UserInitiated) {
        if (!logoutInFlight.compareAndSet(false, true)) {
            return
        }
        try {
            val (snapshot, logoutSessionId) = synchronized(stateLock) {
                val stored = tokenStore.read()
                if (stored == null && _state.value is SessionState.SignedOut) {
                    return
                }
                stored to _sessionGeneration.value
            }
            val accountId = snapshot?.accountId ?: currentAccountIdOrNull().orEmpty()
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
            val (refreshToken, resetEpoch, clearedCurrent) = synchronized(stateLock) {
                if (_sessionGeneration.value != logoutSessionId) {
                    Triple(snapshot?.refreshToken, null, false)
                } else {
                    sessionSwitching = false
                    inFlightRefresh = null
                    val existing = tokenStore.read()?.refreshToken ?: snapshot?.refreshToken
                    val nextEpoch = principalStore.resetState()
                    tokenStore.clear()
                    _currentAccountId.value = null
                    _sessionGeneration.value += 1L
                    _state.value = SessionState.SignedOut(reason)
                    Triple(existing, nextEpoch, true)
                }
            }
            if (clearedCurrent) {
                resetEpoch?.let { principalStore.notifyEpochChanged(it) }
                onSessionCleared()
                dispatchRealtimeSession()
            }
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
