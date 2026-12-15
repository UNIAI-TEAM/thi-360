package vn.unicom.thi360.core.session

import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.realtime.DefaultRealtimeHub
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.PrincipalStore
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.realtime.SseFrame
import vn.unicom.thi360.core.realtime.SseStreamOpener
import vn.unicom.thi360.core.realtime.StreamOpen
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.notifications.NotificationBellViewModel
import vn.unicom.thi360.feature.notifications.NotificationGateway
import vn.unicom.thi360.feature.notifications.NotificationItem
import vn.unicom.thi360.feature.notifications.NotificationRepository
import vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView
import vn.unicom.thi360.core.network.generated.model.UnreadNotificationCountResponse
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class SessionPrincipalRestoreTest {

    @Test
    fun restoredSessionWithAccountIdCallsMeBeforeOpeningStreamAndSurvivesOfflineUntilOnline() = runTest {
        val tokenStore = InMemoryTokenStore(
            Tokens(
                accessToken = "restored-access",
                refreshToken = "restored-refresh",
                accessExpiresIn = 300,
                refreshExpiresIn = 604800,
                mustChangePassword = false,
                username = "student.restored",
                accountId = "acc-restored",
            ),
        )
        val online = AtomicBoolean(false)
        val meCalls = AtomicInteger(0)
        val streamOpenCalls = AtomicInteger(0)
        val principalStore = PrincipalStore()
        val streamFrames = Channel<SseFrame>(Channel.UNLIMITED)

        val gateway = object : MobileAuthGateway {
            override suspend fun login(identifier: String, password: String): ApiResult<Tokens> = error("unused")
            override suspend fun logout(refreshToken: String): ApiResult<Unit> = ApiResult.Success(Unit)
            override suspend fun refresh(refreshToken: String): ApiResult<Tokens> =
                if (online.get()) {
                    ApiResult.Success(
                        Tokens(
                            accessToken = "fresh-access",
                            refreshToken = "restored-refresh",
                            accessExpiresIn = 300,
                            refreshExpiresIn = 604800,
                            mustChangePassword = false,
                            username = "student.restored",
                            accountId = "acc-restored",
                        ),
                    )
                } else {
                    ApiResult.NetworkFailure(IOException("offline"))
                }
        }

        val sessionManager = SessionManager(
            tokenStore = tokenStore,
            authGateway = gateway,
            principalStore = principalStore,
            identityResolver = {
                meCalls.incrementAndGet()
                if (online.get()) {
                    ResolvedIdentity(accountId = "acc-restored", principal = "principal-restored")
                } else {
                    null
                }
            },
        )

        val hub = DefaultRealtimeHub(
            scope = backgroundScope,
            streamOpener = SseStreamOpener {
                streamOpenCalls.incrementAndGet()
                StreamOpen.Open(
                    principal = principalStore.current()!!,
                    frames = streamFrames.consumeAsFlow(),
                    close = { streamFrames.close() },
                )
            },
            principalStore = principalStore,
            ensurePrincipal = { sessionManager.ensurePrincipalResolved() },
            isSessionActive = { sessionManager.state.value is SessionState.Active },
            clockMillis = { testScheduler.currentTime },
        )

        val sub = hub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        runCurrent()

        // Offline: /me attempted, principal missing -> stream must NOT open, session stays intact
        assertEquals(RefreshOutcome.Offline, sessionManager.validateSessionOnLaunch())
        runCurrent()
        assertNull(principalStore.current())
        assertEquals("Must not open SSE stream without principal while offline", 0, streamOpenCalls.get())
        assertNotNull("Offline restore must preserve tokens", tokenStore.read())
        assertTrue(sessionManager.state.value is SessionState.Active)

        // Back online: retryConnection calls /me even though accountId already existed -> binds principal -> opens stream
        online.set(true)
        assertTrue(sessionManager.retryConnection() is RefreshOutcome.Refreshed)
        runCurrent()
        assertEquals("principal-restored", principalStore.current())
        assertEquals(1, streamOpenCalls.get())

        streamFrames.trySend(SseFrame("ready", null))
        runCurrent()
        assertTrue(hub.health.value is Health.Healthy)
        assertTrue(meCalls.get() >= 2)

        sub.close()
        hub.close()
    }

    @Test
    fun accountSwitchClosesOldChannelFirstAndDropsPendingReadAllOfOldAccount() = runTest {
        val events = mutableListOf<String>()
        val principalStore = PrincipalStore()
        val tokenStore = InMemoryTokenStore(
            Tokens(
                accessToken = "accA-access",
                refreshToken = "accA-refresh",
                accessExpiresIn = 300,
                refreshExpiresIn = 604800,
                mustChangePassword = false,
                username = "userA",
                accountId = "acc-A",
            ),
        )
        principalStore.bind("principal-A")

        val streamA = Channel<SseFrame>(Channel.UNLIMITED)
        val streamB = Channel<SseFrame>(Channel.UNLIMITED)
        var currentIdentity = ResolvedIdentity(accountId = "acc-B", principal = "principal-B")

        val authGateway = object : MobileAuthGateway {
            override suspend fun login(identifier: String, password: String): ApiResult<Tokens> =
                ApiResult.Success(
                    Tokens(
                        accessToken = "accB-access",
                        refreshToken = "accB-refresh",
                        accessExpiresIn = 300,
                        refreshExpiresIn = 604800,
                        mustChangePassword = false,
                        username = "userB",
                        accountId = "acc-B",
                    ),
                )

            override suspend fun refresh(refreshToken: String): ApiResult<Tokens> = error("unused")
            override suspend fun logout(refreshToken: String): ApiResult<Unit> = ApiResult.Success(Unit)
        }

        val sessionManager = SessionManager(
            tokenStore = tokenStore,
            authGateway = authGateway,
            principalStore = principalStore,
            identityResolver = { currentIdentity },
        )

        val hub = DefaultRealtimeHub(
            scope = backgroundScope,
            streamOpener = SseStreamOpener {
                val p = principalStore.current()!!
                events += "open:$p"
                if (p == "principal-A") {
                    StreamOpen.Open(
                        principal = p,
                        frames = streamA.consumeAsFlow(),
                        close = {
                            events += "close:$p"
                            streamA.close()
                        },
                    )
                } else {
                    StreamOpen.Open(
                        principal = p,
                        frames = streamB.consumeAsFlow(),
                        close = {
                            events += "close:$p"
                            streamB.close()
                        },
                    )
                }
            },
            principalStore = principalStore,
            ensurePrincipal = { sessionManager.ensurePrincipalResolved() },
            isSessionActive = { sessionManager.state.value is SessionState.Active },
            clockMillis = { testScheduler.currentTime },
        )

        val sub = hub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        runCurrent()
        streamA.trySend(SseFrame("ready", null))
        runCurrent()
        assertTrue(hub.health.value is Health.Healthy)

        // Start read-all for Account A and hold 204
        val releaseReadAllA = CompletableDeferred<Unit>()
        var unreadFromServer = 2L
        val notifGateway = object : NotificationGateway {
            override suspend fun getUnreadCount(): ApiResult<UnreadNotificationCountResponse> =
                ApiResult.Success(UnreadNotificationCountResponse(count = unreadFromServer))

            override suspend fun list(page: Int, size: Int): ApiResult<PageResponseStudentNotificationView> =
                ApiResult.Success(PageResponseStudentNotificationView(emptyList(), page, size, 0L, 1))

            override suspend fun getById(id: UUID): ApiResult<NotificationItem> = error("unused")
            override suspend fun markRead(id: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
            override suspend fun markAllRead(): ApiResult<Unit> {
                releaseReadAllA.await()
                return ApiResult.Success(Unit)
            }
        }
        val bellVm = NotificationBellViewModel(
            repository = NotificationRepository(notifGateway),
            connectivityMonitor = MutableConnectivityMonitor(initialOnline = true),
            scope = this,
            realtimeHub = hub,
        )
        bellVm.refreshUnreadCount()
        runCurrent()
        assertEquals(2L, bellVm.state.value.unreadCount)

        bellVm.markAllRead()
        runCurrent()

        // Switch account to B: closes channel A BEFORE opening channel B, resets bell VM
        assertEquals(LoginOutcome.Authenticated, sessionManager.login("userB", "PassB1!"))
        bellVm.resetForAccountChange()
        unreadFromServer = 5L
        bellVm.refreshUnreadCount()
        runCurrent()
        assertEquals(5L, bellVm.state.value.unreadCount)

        // Release stale read-all 204 from account A -> must NOT zero account B's badge!
        releaseReadAllA.complete(Unit)
        runCurrent()
        assertEquals("Pending read-all of old account A must not apply to account B", 5L, bellVm.state.value.unreadCount)

        assertEquals(
            "Old channel A must close BEFORE new channel B opens",
            listOf("open:principal-A", "close:principal-A", "open:principal-B"),
            events,
        )

        bellVm.close()
        sub.close()
        hub.close()
    }
}
