package vn.unicom.thi360.core.session

import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.AppLogger
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView
import vn.unicom.thi360.core.network.generated.model.UnreadNotificationCountResponse
import vn.unicom.thi360.core.network.safeApiCall
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.realtime.DefaultRealtimeHub
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.PRINCIPAL_HEADER_NAME
import vn.unicom.thi360.core.realtime.PrincipalMismatchException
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

        assertEquals(RefreshOutcome.Offline, sessionManager.validateSessionOnLaunch())
        runCurrent()
        assertNull(principalStore.current())
        assertEquals("Must not open SSE stream without principal while offline", 0, streamOpenCalls.get())
        assertNotNull("Offline restore must preserve tokens", tokenStore.read())
        assertTrue(sessionManager.state.value is SessionState.Active)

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

        assertEquals(LoginOutcome.Authenticated, sessionManager.login("userB", "PassB1!"))
        bellVm.resetForAccountChange()
        unreadFromServer = 5L
        bellVm.refreshUnreadCount()
        runCurrent()
        assertEquals(5L, bellVm.state.value.unreadCount)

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

    private val noOpLogger = object : AppLogger {
        override fun debug(tag: String, message: String) = Unit
        override fun warn(tag: String, message: String) = Unit
    }

    private suspend fun waitUntil(timeoutMs: Long = 4_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            delay(20L)
        }
        assertTrue("Condition not met within ${timeoutMs}ms", predicate())
    }

    private fun meBody(accountId: String, username: String): String =
        ContractFixtureLoader.readApiFixture("me-200.json")
            .replace("019320a0-0000-7000-8000-000000000001", accountId)
            .replace("student.demo", username)

    private fun loginBody(accessToken: String, refreshToken: String): String =
        ContractFixtureLoader.readAuthFixture("login-200.json")
            .replace("fixture-access-token", accessToken)
            .replace("fixture-refresh-token", refreshToken)

    private fun sseReadyPayload(): String = buildString {
        append("event: ready\ndata: {}\n\n")
        repeat(10) { append("event: ping\ndata: {}\n\n") }
    }

    @Test
    fun logoutAnd401ReloginSameAndDifferentAccountRestoresHubAndPollers() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val accA = "019320a0-0000-7000-8000-00000000000a"
            val accB = "019320a0-0000-7000-8000-00000000000b"
            val loginSeq = AtomicInteger(0)
            val failRefresh401 = AtomicBoolean(false)
            val lastStreamPrincipal = AtomicReference<String?>(null)
            val unreadGets = AtomicInteger(0)

            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/v1/auth/mobile/login" -> {
                        val body = request.body.readUtf8()
                        val seq = loginSeq.incrementAndGet()
                        val isB = body.contains("userB")
                        val access = if (isB) "tokenB-$seq" else "tokenA-$seq"
                        val refresh = if (isB) "refreshB-$seq" else "refreshA-$seq"
                        ContractFixtureLoader.jsonResponse(200, loginBody(access, refresh))
                    }

                    "/api/v1/auth/mobile/logout" -> MockResponse().setResponseCode(204)

                    "/api/v1/auth/mobile/refresh" -> {
                        if (failRefresh401.get()) {
                            ContractFixtureLoader.jsonResponse(
                                401,
                                ContractFixtureLoader.readAuthFixture("refresh-401-session-revoked.json"),
                            )
                        } else {
                            ContractFixtureLoader.jsonResponse(
                                200,
                                loginBody("tokenB-refreshed", "refreshB-refreshed"),
                            )
                        }
                    }

                    "/api/v1/me" -> {
                        val auth = request.getHeader("Authorization").orEmpty()
                        val isB = auth.contains("tokenB")
                        val principal = if (isB) "principal-B" else "principal-A"
                        ContractFixtureLoader.jsonResponse(
                            200,
                            meBody(if (isB) accB else accA, if (isB) "userB" else "userA"),
                        ).addHeader(PRINCIPAL_HEADER_NAME, principal)
                    }

                    "/api/v1/me/events" -> {
                        val auth = request.getHeader("Authorization").orEmpty()
                        val isB = auth.contains("tokenB")
                        val principal = if (isB) "principal-B" else "principal-A"
                        lastStreamPrincipal.set(principal)
                        MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "text/event-stream")
                            .setHeader(PRINCIPAL_HEADER_NAME, principal)
                            .setBody(sseReadyPayload())
                            .throttleBody(24, 100, TimeUnit.MILLISECONDS)
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }

            val tokenStore = InMemoryTokenStore(initial = null)
            val stack = Thi360ApiFactory.createSessionStack(
                baseUrl = server.url("/").toString(),
                environment = Environment.DEV,
                tokenStore = tokenStore,
                localeProvider = { AppLocale.VI },
                logger = noOpLogger,
                resolveAccountIdOnAuth = true,
            )
            val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
            try {
                // 1. Cold login (SignedOut -> Active A)
                assertEquals(LoginOutcome.Authenticated, stack.sessionManager.login("userA", "PassA1!"))
                assertFalse("Hub must not be sessionStopped after login(A)", stack.realtimeHub.sessionStopped.value)
                waitUntil { stack.realtimeHub.health.value is Health.Healthy }
                assertEquals("principal-A", lastStreamPrincipal.get())

                // 2. Logout -> relogin SAME account A
                stack.sessionManager.logout()
                assertTrue("Hub must be sessionStopped after logout", stack.realtimeHub.sessionStopped.value)

                assertEquals(LoginOutcome.Authenticated, stack.sessionManager.login("userA", "PassA1!"))
                assertFalse(
                    "Hub sessionStopped must reset to false after logout -> login(same account A)",
                    stack.realtimeHub.sessionStopped.value,
                )
                waitUntil { stack.realtimeHub.health.value is Health.Healthy }

                val bellVm = NotificationBellViewModel(
                    repository = NotificationRepository(
                        object : NotificationGateway {
                            override suspend fun getUnreadCount(): ApiResult<UnreadNotificationCountResponse> {
                                unreadGets.incrementAndGet()
                                return ApiResult.Success(UnreadNotificationCountResponse(count = 3L))
                            }

                            override suspend fun list(page: Int, size: Int): ApiResult<PageResponseStudentNotificationView> =
                                ApiResult.Success(PageResponseStudentNotificationView(emptyList(), page, size, 0L, 1))

                            override suspend fun getById(id: UUID): ApiResult<NotificationItem> = error("unused")
                            override suspend fun markRead(id: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
                            override suspend fun markAllRead(): ApiResult<Unit> = ApiResult.Success(Unit)
                        },
                    ),
                    connectivityMonitor = MutableConnectivityMonitor(initialOnline = true),
                    scope = this,
                    realtimeHub = stack.realtimeHub,
                )
                bellVm.startUnreadPolling()
                waitUntil { unreadGets.get() >= 1 }
                assertEquals(3L, bellVm.state.value.unreadCount)
                bellVm.close()

                // 3. Logout -> relogin DIFFERENT account B
                stack.sessionManager.logout()
                assertTrue(stack.realtimeHub.sessionStopped.value)
                assertEquals(LoginOutcome.Authenticated, stack.sessionManager.login("userB", "PassB1!"))
                assertFalse(
                    "Hub sessionStopped must reset to false after logout -> login(different account B)",
                    stack.realtimeHub.sessionStopped.value,
                )
                waitUntil {
                    stack.realtimeHub.health.value is Health.Healthy &&
                        lastStreamPrincipal.get() == "principal-B"
                }

                // 4. 401 refresh expiry -> relogin B
                failRefresh401.set(true)
                assertEquals(RefreshOutcome.Expired, stack.sessionManager.refreshSession())
                assertTrue("Hub must be sessionStopped after 401 refresh", stack.realtimeHub.sessionStopped.value)

                failRefresh401.set(false)
                assertEquals(LoginOutcome.Authenticated, stack.sessionManager.login("userB", "PassB1!"))
                assertFalse(
                    "Hub sessionStopped must reset to false after 401 -> login(B)",
                    stack.realtimeHub.sessionStopped.value,
                )
                waitUntil { stack.realtimeHub.health.value is Health.Healthy }
            } finally {
                sub.close()
                stack.realtimeHub.close()
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun lockSessionClosesStreamUnlockReopensAndSwitchFromLockIsClean() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val accA = "019320a0-0000-7000-8000-00000000001a"
            val accB = "019320a0-0000-7000-8000-00000000001b"
            val lastStreamPrincipal = AtomicReference<String?>(null)
            val streamOpens = AtomicInteger(0)

            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/v1/auth/mobile/login" -> {
                        ContractFixtureLoader.jsonResponse(200, loginBody("tokenB-lock", "refreshB-lock"))
                    }

                    "/api/v1/auth/mobile/logout" -> MockResponse().setResponseCode(204)

                    "/api/v1/auth/mobile/refresh" -> {
                        ContractFixtureLoader.jsonResponse(200, loginBody("tokenA-unlocked", "refreshA-unlocked"))
                    }

                    "/api/v1/me" -> {
                        val isB = request.getHeader("Authorization").orEmpty().contains("tokenB")
                        val principal = if (isB) "principal-B" else "principal-A"
                        ContractFixtureLoader.jsonResponse(
                            200,
                            meBody(if (isB) accB else accA, if (isB) "userB" else "userA"),
                        ).addHeader(PRINCIPAL_HEADER_NAME, principal)
                    }

                    "/api/v1/me/events" -> {
                        val isB = request.getHeader("Authorization").orEmpty().contains("tokenB")
                        val principal = if (isB) "principal-B" else "principal-A"
                        lastStreamPrincipal.set(principal)
                        streamOpens.incrementAndGet()
                        MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "text/event-stream")
                            .setHeader(PRINCIPAL_HEADER_NAME, principal)
                            .setBody(sseReadyPayload())
                            .throttleBody(24, 100, TimeUnit.MILLISECONDS)
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }

            val tokenStore = InMemoryTokenStore(
                Tokens("tokenA-1", "refreshA-1", 300, 604800, false, "userA", accountId = accA),
            )
            val stack = Thi360ApiFactory.createSessionStack(
                baseUrl = server.url("/").toString(),
                environment = Environment.DEV,
                tokenStore = tokenStore,
                localeProvider = { AppLocale.VI },
                logger = noOpLogger,
                resolveAccountIdOnAuth = true,
            )
            val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
            try {
                waitUntil { stack.realtimeHub.health.value is Health.Healthy }
                assertEquals("principal-A", lastStreamPrincipal.get())

                // Lock must close active SSE immediately without setting sessionStopped.
                stack.sessionManager.lockSession()
                assertTrue(stack.sessionManager.state.value is SessionState.Locked)
                assertTrue(
                    "lockSession must close active SSE stream immediately, was ${stack.realtimeHub.health.value}",
                    stack.realtimeHub.health.value !is Health.Healthy,
                )
                assertFalse(
                    "lockSession must not set sessionStopped=true",
                    stack.realtimeHub.sessionStopped.value,
                )

                // Unlock must reopen SSE cleanly.
                val opensBeforeUnlock = streamOpens.get()
                assertTrue(stack.sessionManager.unlockAndRefresh() is RefreshOutcome.Refreshed)
                assertTrue(stack.sessionManager.state.value is SessionState.Active)
                waitUntil {
                    stack.realtimeHub.health.value is Health.Healthy &&
                        streamOpens.get() > opensBeforeUnlock
                }
                assertEquals("principal-A", lastStreamPrincipal.get())

                // Lock again and switch account from lock screen to B.
                stack.sessionManager.lockSession()
                assertTrue(stack.realtimeHub.health.value !is Health.Healthy)
                val genBeforeSwitch = stack.sessionManager.sessionGeneration.value
                assertEquals(
                    LoginOutcome.Authenticated,
                    stack.sessionManager.replaceSessionFromLock("userB", "PassB1!"),
                )
                assertTrue(stack.sessionManager.sessionGeneration.value > genBeforeSwitch)
                assertFalse(stack.realtimeHub.sessionStopped.value)
                waitUntil {
                    stack.realtimeHub.health.value is Health.Healthy &&
                        lastStreamPrincipal.get() == "principal-B"
                }
            } finally {
                sub.close()
                stack.realtimeHub.close()
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun loginAccountSwitchDoesNotOpenStreamBBeforeSessionGenerationIncrements() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val accA = "019320a0-0000-7000-8000-00000000002a"
            val accB = "019320a0-0000-7000-8000-00000000002b"
            val streamBOpenedLatch = CountDownLatch(1)
            val generationWhenStreamBOpened = AtomicLong(-1L)
            lateinit var stackRef: vn.unicom.thi360.core.network.Thi360SessionStack

            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/v1/auth/mobile/login" ->
                        ContractFixtureLoader.jsonResponse(200, loginBody("tokenB-switch", "refreshB-switch"))

                    "/api/v1/me" -> {
                        val isB = request.getHeader("Authorization").orEmpty().contains("tokenB")
                        val principal = if (isB) "principal-B" else "principal-A"
                        ContractFixtureLoader.jsonResponse(
                            200,
                            meBody(if (isB) accB else accA, if (isB) "userB" else "userA"),
                        ).addHeader(PRINCIPAL_HEADER_NAME, principal)
                    }

                    "/api/v1/me/events" -> {
                        val isB = request.getHeader("Authorization").orEmpty().contains("tokenB")
                        val principal = if (isB) "principal-B" else "principal-A"
                        if (isB) {
                            generationWhenStreamBOpened.compareAndSet(-1L, stackRef.sessionManager.sessionGeneration.value)
                            streamBOpenedLatch.countDown()
                        }
                        MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "text/event-stream")
                            .setHeader(PRINCIPAL_HEADER_NAME, principal)
                            .setBody(sseReadyPayload())
                            .throttleBody(24, 100, TimeUnit.MILLISECONDS)
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }

            val tokenStore = InMemoryTokenStore(
                Tokens("tokenA-switch", "refreshA-switch", 300, 604800, false, "userA", accountId = accA),
            )
            val stack = Thi360ApiFactory.createSessionStack(
                baseUrl = server.url("/").toString(),
                environment = Environment.DEV,
                tokenStore = tokenStore,
                localeProvider = { AppLocale.VI },
                logger = noOpLogger,
                resolveAccountIdOnAuth = true,
            )
            stackRef = stack
            val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
            try {
                waitUntil { stack.realtimeHub.health.value is Health.Healthy }
                val genA = stack.sessionManager.sessionGeneration.value

                assertEquals(LoginOutcome.Authenticated, stack.sessionManager.login("userB", "PassB1!"))
                assertTrue(streamBOpenedLatch.await(4, TimeUnit.SECONDS))
                assertTrue(
                    "Stream B must not open before sessionGeneration increments from $genA, opened at ${generationWhenStreamBOpened.get()}",
                    generationWhenStreamBOpened.get() > genA,
                )
            } finally {
                sub.close()
                stack.realtimeHub.close()
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun principalMismatchAndMeAccountIdMismatchClearSessionWithoutLooping() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val accA = "019320a0-0000-7000-8000-00000000003a"
            val accB = "019320a0-0000-7000-8000-00000000003b"
            val meCalls = AtomicInteger(0)
            val returnMismatchedPrincipal = AtomicBoolean(true)

            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/v1/me" -> {
                        meCalls.incrementAndGet()
                        if (returnMismatchedPrincipal.get()) {
                            ContractFixtureLoader.jsonResponse(200, meBody(accA, "userA"))
                                .addHeader(PRINCIPAL_HEADER_NAME, "principal-B")
                        } else {
                            ContractFixtureLoader.jsonResponse(200, meBody(accB, "userB"))
                                .addHeader(PRINCIPAL_HEADER_NAME, "principal-A")
                        }
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }

            // Case 1: Principal header mismatch clears session, accountId, and stops hub.
            val store1 = InMemoryTokenStore(
                Tokens("tokenA-1", "refreshA-1", 300, 604800, false, "userA", accountId = accA),
            )
            val stack1 = Thi360ApiFactory.createSessionStack(
                baseUrl = server.url("/").toString(),
                environment = Environment.DEV,
                tokenStore = store1,
                localeProvider = { AppLocale.VI },
                logger = noOpLogger,
                resolveAccountIdOnAuth = true,
            )
            stack1.principalStore.bind("principal-A")
            try {
                val res = safeApiCall { stack1.authenticatedAuthApi.me() }
                assertTrue(
                    "Principal mismatch must surface PrincipalMismatchException, got $res",
                    res is ApiResult.NetworkFailure && res.cause is PrincipalMismatchException,
                )
                assertNull("Principal mismatch must clear tokenStore", store1.read())
                assertNull("Principal mismatch must clear currentAccountId", stack1.sessionManager.currentAccountIdOrNull())
                assertEquals(
                    "Principal mismatch must sign out session cleanly",
                    SessionState.SignedOut(SignOutReason.Expired),
                    stack1.sessionManager.state.value,
                )
                assertTrue("Principal mismatch must stop realtimeHub", stack1.realtimeHub.sessionStopped.value)
            } finally {
                stack1.realtimeHub.close()
            }

            // Case 2: /me returning different accountId than stored accountId clears session without looping.
            returnMismatchedPrincipal.set(false)
            meCalls.set(0)
            val store2 = InMemoryTokenStore(
                Tokens("tokenA-2", "refreshA-2", 300, 604800, false, "userA", accountId = accA),
            )
            val stack2 = Thi360ApiFactory.createSessionStack(
                baseUrl = server.url("/").toString(),
                environment = Environment.DEV,
                tokenStore = store2,
                localeProvider = { AppLocale.VI },
                logger = noOpLogger,
                resolveAccountIdOnAuth = true,
            )
            try {
                stack2.sessionManager.ensureAccountIdResolved()
                assertNull("AccountId mismatch on /me must clear tokenStore", store2.read())
                assertEquals(
                    SessionState.SignedOut(SignOutReason.Expired),
                    stack2.sessionManager.state.value,
                )
                assertTrue(stack2.realtimeHub.sessionStopped.value)
                val callsAfterClear = meCalls.get()
                assertNull(stack2.sessionManager.ensureAccountIdResolved())
                assertEquals("Cleared session must not keep calling /me in a loop", callsAfterClear, meCalls.get())
            } finally {
                stack2.realtimeHub.close()
            }
        } finally {
            server.shutdown()
        }
    }
}
