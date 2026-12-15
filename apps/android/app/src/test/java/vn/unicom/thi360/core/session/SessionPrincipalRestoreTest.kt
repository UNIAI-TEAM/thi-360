package vn.unicom.thi360.core.session

import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.AppLogger
import vn.unicom.thi360.core.network.AuthHeaderInterceptor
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
import vn.unicom.thi360.core.realtime.PrincipalResolution
import vn.unicom.thi360.core.realtime.PrincipalStore
import vn.unicom.thi360.core.realtime.RealtimeSessionStatus
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.realtime.SseFrame
import vn.unicom.thi360.core.realtime.SseStreamOpener
import vn.unicom.thi360.core.realtime.StreamOpen
import vn.unicom.thi360.core.storage.TokenStore
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.notifications.NotificationBellViewModel
import vn.unicom.thi360.feature.notifications.NotificationGateway
import vn.unicom.thi360.feature.notifications.NotificationItem
import vn.unicom.thi360.feature.notifications.NotificationRepository

@OptIn(ExperimentalCoroutinesApi::class)
class SessionPrincipalRestoreTest {

    @get:Rule
    val testTimeout: TestRule = TestRule { base: Statement, description: Description ->
        object : Statement() {
            override fun evaluate() {
                val targetThread = Thread.currentThread()
                val done = CountDownLatch(1)
                val timedOut = AtomicBoolean(false)
                val watchdog = Thread({
                    if (!done.await(30, TimeUnit.SECONDS)) {
                        timedOut.set(true)
                        targetThread.interrupt()
                    }
                }, "test-watchdog-${description.methodName}").apply {
                    isDaemon = true
                    start()
                }
                try {
                    base.evaluate()
                } finally {
                    done.countDown()
                    watchdog.interrupt()
                    Thread.interrupted()
                }
                if (timedOut.get()) {
                    throw AssertionError("${description.methodName} exceeded 30s timeout")
                }
            }
        }
    }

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
            resolvePrincipal = { sessionManager.ensurePrincipalOutcome() },
            sessionLifecycle = sessionManager.realtimeSessionSource,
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
            resolvePrincipal = { sessionManager.ensurePrincipalOutcome() },
            sessionLifecycle = sessionManager.realtimeSessionSource,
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
        repeat(30) { append("event: ping\ndata: {}\n\n") }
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
                            .throttleBody(24, 150, TimeUnit.MILLISECONDS)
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
                            .throttleBody(24, 150, TimeUnit.MILLISECONDS)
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
    fun loginAccountSwitchDoesNotOpenStreamBBeforeSessionGenerationIncrements() = runTest {
        val accA = "019320a0-0000-7000-8000-00000000002a"
        val accB = "019320a0-0000-7000-8000-00000000002b"
        val principalStore = PrincipalStore().apply { bind("principal-A") }
        val tokenStore = InMemoryTokenStore(
            Tokens("tokenA-switch", "refreshA-switch", 300, 604800, false, "userA", accountId = accA),
        )
        val streamA = Channel<SseFrame>(Channel.UNLIMITED)
        val streamB = Channel<SseFrame>(Channel.UNLIMITED)
        val streamBOpens = AtomicInteger(0)
        val generationWhenStreamBOpened = AtomicLong(-1L)
        val stateWhenStreamBOpened = AtomicReference<SessionState?>(null)
        val streamBOpenedDuringPrincipalBind = AtomicBoolean(false)

        val authGateway = object : MobileAuthGateway {
            override suspend fun login(identifier: String, password: String): ApiResult<Tokens> =
                ApiResult.Success(
                    Tokens("tokenB-switch", "refreshB-switch", 300, 604800, false, "userB", accountId = accB),
                )

            override suspend fun refresh(refreshToken: String): ApiResult<Tokens> = error("unused")
            override suspend fun logout(refreshToken: String): ApiResult<Unit> = ApiResult.Success(Unit)
        }

        val sessionManager = SessionManager(
            tokenStore = tokenStore,
            authGateway = authGateway,
            principalStore = principalStore,
            identityResolver = { ResolvedIdentity(accountId = accB, principal = "principal-B") },
        )

        val hubScope = kotlinx.coroutines.CoroutineScope(
            backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler),
        )
        val hub = DefaultRealtimeHub(
            scope = hubScope,
            streamOpener = SseStreamOpener {
                val p = principalStore.current()!!
                if (p == "principal-A") {
                    StreamOpen.Open(
                        principal = p,
                        frames = streamA.consumeAsFlow(),
                        close = { streamA.close() },
                    )
                } else {
                    streamBOpens.incrementAndGet()
                    generationWhenStreamBOpened.compareAndSet(-1L, sessionManager.sessionGeneration.value)
                    stateWhenStreamBOpened.compareAndSet(null, sessionManager.state.value)
                    StreamOpen.Open(
                        principal = p,
                        frames = streamB.consumeAsFlow(),
                        close = { streamB.close() },
                    )
                }
            },
            principalStore = principalStore,
            resolvePrincipal = { sessionManager.ensurePrincipalOutcome() },
            sessionLifecycle = sessionManager.realtimeSessionSource,
            clockMillis = { testScheduler.currentTime },
        )

        val principalReadyListener = principalStore.addPrincipalReadyListener { p ->
            if (p == "principal-B" && streamBOpens.get() > 0) {
                streamBOpenedDuringPrincipalBind.set(true)
            }
        }
        val sub = hub.subscribe(RealtimeTopic.LEARNER_BELL, null) {}
        try {
            streamA.trySend(SseFrame("ready", null))
            assertTrue(hub.health.value is Health.Healthy)
            val genA = sessionManager.sessionGeneration.value

            assertEquals(LoginOutcome.Authenticated, sessionManager.login("userB", "PassB1!"))

            assertFalse(
                "Stream B must not open synchronously inside bindRestored before login() finishes",
                streamBOpenedDuringPrincipalBind.get(),
            )
            assertEquals("Stream B must open once after login() completes", 1, streamBOpens.get())
            assertTrue(
                "Stream B must not open before sessionGeneration increments from $genA, opened at ${generationWhenStreamBOpened.get()}",
                generationWhenStreamBOpened.get() > genA,
            )
            assertEquals(
                "Stream B must open only once session state is Active(userB)",
                SessionState.Active(username = "userB", isOffline = false),
                stateWhenStreamBOpened.get(),
            )
        } finally {
            principalReadyListener.close()
            sub.close()
            hub.close()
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

    @Test
    fun requestAWithTokenABeforeLoginBCompletingAfterAuthHeaderDoesNotSignOutUserB() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val accA = "019320a0-0000-7000-8000-00000000004a"
            val accB = "019320a0-0000-7000-8000-00000000004b"
            val afterAuthHeader = CountDownLatch(1)
            val allowPrincipalInterceptor = CountDownLatch(1)

            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/v1/auth/mobile/login" ->
                        ContractFixtureLoader.jsonResponse(200, loginBody("token-B", "refresh-B"))

                    "/api/v1/me" -> {
                        val isB = request.getHeader("Authorization").orEmpty().contains("token-B")
                        ContractFixtureLoader.jsonResponse(
                            200,
                            meBody(if (isB) accB else accA, if (isB) "userB" else "userA"),
                        ).addHeader(PRINCIPAL_HEADER_NAME, if (isB) "principal-B" else "principal-A")
                    }

                    "/api/v1/me/profile" -> {
                        val isB = request.getHeader("Authorization").orEmpty().contains("token-B")
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader(PRINCIPAL_HEADER_NAME, if (isB) "principal-B" else "principal-A")
                            .setBody("""{"ok":true}""")
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }

            val tokenStore = InMemoryTokenStore(
                Tokens("token-A", "refresh-A", 300, 604800, false, "userA", accountId = accA),
            )
            val stack = Thi360ApiFactory.createSessionStack(
                baseUrl = server.url("/").toString(),
                environment = Environment.DEV,
                tokenStore = tokenStore,
                localeProvider = { AppLocale.VI },
                logger = noOpLogger,
                resolveAccountIdOnAuth = true,
            )
            stack.principalStore.bind("principal-A")

            val interceptors = stack.authenticatedOkHttpClient.interceptors
            val authIdx = interceptors.indexOfFirst { it is AuthHeaderInterceptor }
            assertTrue("Expected AuthHeaderInterceptor in authenticatedOkHttpClient", authIdx >= 0)
            val gatedClient = OkHttpClient.Builder().apply {
                interceptors.forEachIndexed { idx, interceptor ->
                    addInterceptor(interceptor)
                    if (idx == authIdx) {
                        addInterceptor { chain ->
                            if (chain.request().url.encodedPath == "/api/v1/me/profile") {
                                afterAuthHeader.countDown()
                                allowPrincipalInterceptor.await(5, TimeUnit.SECONDS)
                            }
                            chain.proceed(chain.request())
                        }
                    }
                }
                authenticator(stack.authenticatedOkHttpClient.authenticator)
            }.build()

            try {
                val requestA = async(Dispatchers.IO) {
                    runCatching {
                        gatedClient.newCall(
                            Request.Builder().url(server.url("/api/v1/me/profile")).build(),
                        ).execute().use { it.body.string() }
                    }
                }

                assertTrue(afterAuthHeader.await(5, TimeUnit.SECONDS))
                assertEquals(LoginOutcome.Authenticated, stack.sessionManager.login("userB", "PassB1!"))
                assertEquals("principal-B", stack.principalStore.current())

                allowPrincipalInterceptor.countDown()
                val resultA = requestA.await()
                val ex = resultA.exceptionOrNull() as? PrincipalMismatchException
                assertTrue(
                    "Stale request A must throw PrincipalMismatchException(staleEpoch=true), got $resultA",
                    ex != null && ex.staleEpoch,
                )
                assertEquals(
                    "User B must remain Active and never be signed out by User A's stale response",
                    SessionState.Active(username = "userB", isOffline = false),
                    stack.sessionManager.state.value,
                )
                assertEquals("token-B", tokenStore.read()?.accessToken)
                assertEquals("principal-B", stack.principalStore.current())
                assertFalse(stack.realtimeHub.sessionStopped.value)
            } finally {
                stack.realtimeHub.close()
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun principalMismatchDuringRefreshCommitNeverResurrectsClearedSession() = runBlocking {
        val delegate = InMemoryTokenStore(
            Tokens("token-A1", "refresh-A1", 300, 604800, false, "userA", accountId = "acc-A"),
        )
        val refreshInsideWrite = CountDownLatch(1)
        val allowWriteContinue = CountDownLatch(1)
        val mismatchDone = CountDownLatch(1)
        val mismatchThreadRef = AtomicReference<Thread?>()

        val gatedStore = object : TokenStore {
            override fun read(): Tokens? = delegate.read()

            override fun write(tokens: Tokens) {
                if (tokens.accessToken == "token-A2") {
                    refreshInsideWrite.countDown()
                    allowWriteContinue.await(5, TimeUnit.SECONDS)
                }
                delegate.write(tokens)
            }

            override fun clear() {
                delegate.clear()
            }
        }

        val principalStore = PrincipalStore().apply { bind("principal-A") }
        val gateway = object : MobileAuthGateway {
            override suspend fun login(identifier: String, password: String): ApiResult<Tokens> = error("unused")
            override suspend fun logout(refreshToken: String): ApiResult<Unit> = ApiResult.Success(Unit)
            override suspend fun refresh(refreshToken: String): ApiResult<Tokens> = ApiResult.Success(
                Tokens("token-A2", "refresh-A2", 300, 604800, false, "userA", accountId = "acc-A"),
            )
        }
        val sessionManager = SessionManager(
            tokenStore = gatedStore,
            authGateway = gateway,
            principalStore = principalStore,
        )

        val refreshJob = async(Dispatchers.IO) { sessionManager.refreshSession() }
        assertTrue(refreshInsideWrite.await(5, TimeUnit.SECONDS))

        val mismatchExecutor = Executors.newSingleThreadExecutor()
        try {
            val mismatchFuture = mismatchExecutor.submit {
                mismatchThreadRef.set(Thread.currentThread())
                principalStore.reportMismatch()
                mismatchDone.countDown()
            }

            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (mismatchDone.count > 0L && System.nanoTime() < deadline) {
                val t = mismatchThreadRef.get()
                if (t != null && t.state == Thread.State.BLOCKED) {
                    break
                }
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(2))
            }

            allowWriteContinue.countDown()
            refreshJob.await()
            mismatchFuture.get(5, TimeUnit.SECONDS)

            assertNull(
                "Session cleared by principal mismatch must never be resurrected by concurrent refresh",
                delegate.read(),
            )
            assertEquals(
                "State must remain SignedOut(Expired) after principal mismatch",
                SessionState.SignedOut(SignOutReason.Expired),
                sessionManager.state.value,
            )
            assertNull(sessionManager.currentAccountIdOrNull())
        } finally {
            allowWriteContinue.countDown()
            mismatchExecutor.shutdownNow()
        }
    }

    @Test
    fun coldStartExpiredTokenWithRotatingRefreshResolvesPrincipalOpensSseAndAllowsMarkAllRead() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val accA = "019320a0-0000-7000-8000-00000000005a"
            val refreshCalls = AtomicInteger(0)
            val readAllCalls = AtomicInteger(0)
            val unauthorizedBody = ContractFixtureLoader.readApiFixture("me-401-unauthenticated.json")
            val refreshBody = ContractFixtureLoader.readAuthFixture("refresh-200.json")
                .replace("fixture-access-token", "fresh-A2")
                .replace("fixture-refresh-token", "refresh-A2")

            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when {
                    request.path == "/api/v1/auth/mobile/refresh" -> {
                        refreshCalls.incrementAndGet()
                        ContractFixtureLoader.jsonResponse(200, refreshBody)
                    }

                    request.path == "/api/v1/me" -> {
                        if (request.getHeader("Authorization") == "Bearer fresh-A2") {
                            ContractFixtureLoader.jsonResponse(200, meBody(accA, "userA"))
                                .addHeader(PRINCIPAL_HEADER_NAME, "principal-A")
                        } else {
                            ContractFixtureLoader.jsonResponse(401, unauthorizedBody)
                        }
                    }

                    request.path == "/api/v1/me/events" -> {
                        if (request.getHeader("Authorization") == "Bearer fresh-A2") {
                            MockResponse()
                                .setResponseCode(200)
                                .setHeader("Content-Type", "text/event-stream")
                                .setHeader(PRINCIPAL_HEADER_NAME, "principal-A")
                                .setBody(sseReadyPayload())
                                .throttleBody(24, 150, TimeUnit.MILLISECONDS)
                        } else {
                            ContractFixtureLoader.jsonResponse(401, unauthorizedBody)
                        }
                    }

                    request.path?.startsWith("/api/v1/me/notifications/read-all") == true -> {
                        assertEquals("principal-A", request.requestUrl?.queryParameter("expectedPrincipal"))
                        readAllCalls.incrementAndGet()
                        MockResponse().setResponseCode(204).addHeader(PRINCIPAL_HEADER_NAME, "principal-A")
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }

            val tokenStore = InMemoryTokenStore(
                Tokens("expired-A1", "refresh-A1", 300, 604800, false, "userA", accountId = accA),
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
                val outcome = stack.sessionManager.ensurePrincipalOutcome()
                assertEquals(
                    "Rotating refreshToken during cold-start /me 401 must keep same session and resolve principal",
                    PrincipalResolution.Resolved("principal-A"),
                    outcome,
                )
                assertEquals("principal-A", stack.principalStore.current())
                assertEquals("refresh-A2", tokenStore.read()?.refreshToken)
                assertEquals(1, refreshCalls.get())

                waitUntil { stack.realtimeHub.health.value is Health.Healthy }

                val readAllResult = NotificationRepository.fromSessionStack(stack).markAllRead()
                assertTrue(
                    "markAllRead must succeed once principal is resolved after rotating refresh, got $readAllResult",
                    readAllResult is ApiResult.Success,
                )
                assertEquals(1, readAllCalls.get())
            } finally {
                sub.close()
                stack.realtimeHub.close()
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun cancellingLoginWhileLockIsContendedStillClearsSessionSwitchingAndActivatesSession() = runBlocking {
        val delegate = InMemoryTokenStore(initial = null)
        val armReadLatch = AtomicBoolean(false)
        val lockHeld = CountDownLatch(1)
        val releaseLock = CountDownLatch(1)
        val principalReadyArmed = AtomicBoolean(true)
        val principalReadyEntered = CountDownLatch(1)
        val allowEnterFinally = CountDownLatch(1)
        val afterPrincipalReady = AtomicBoolean(false)
        val finallyEnteredOrCompleted = CountDownLatch(1)

        val blockingStore = object : TokenStore {
            override fun read(): Tokens? {
                if (armReadLatch.compareAndSet(true, false)) {
                    lockHeld.countDown()
                    releaseLock.await(15, TimeUnit.SECONDS)
                }
                return delegate.read()
            }

            override fun write(tokens: Tokens) = delegate.write(tokens)
            override fun clear() = delegate.clear()
        }

        val gateway = object : MobileAuthGateway {
            override suspend fun login(identifier: String, password: String): ApiResult<Tokens> =
                ApiResult.Success(
                    Tokens("token-B", "refresh-B", 300, 604800, false, "userB", accountId = "acc-B"),
                )

            override suspend fun refresh(refreshToken: String): ApiResult<Tokens> =
                ApiResult.Success(
                    Tokens("token-B2", "refresh-B2", 300, 604800, false, "userB", accountId = "acc-B"),
                )

            override suspend fun logout(refreshToken: String): ApiResult<Unit> = ApiResult.Success(Unit)
        }

        val principalStore = PrincipalStore()
        // Pause login() right after ensureIdentityResolved() has released the session lock and bound
        // principal-B, immediately before exiting try { withContext(NonCancellable) } into finally.
        val principalReadyListener = principalStore.addPrincipalReadyListener {
            if (principalReadyArmed.compareAndSet(true, false)) {
                principalReadyEntered.countDown()
                allowEnterFinally.await(15, TimeUnit.SECONDS)
            }
        }

        val sessionManager = SessionManager(
            tokenStore = blockingStore,
            authGateway = gateway,
            principalStore = principalStore,
            identityResolver = {
                ResolvedIdentity(accountId = "acc-B", principal = "principal-B")
            },
        )

        val finallyProbe = object : ThreadContextElement<Unit> {
            override val key: CoroutineContext.Key<*> =
                object : CoroutineContext.Key<ThreadContextElement<Unit>> {}

            override fun updateThreadContext(context: CoroutineContext) {
                if (afterPrincipalReady.get() && context[Job]?.isActive == true) {
                    finallyEnteredOrCompleted.countDown()
                }
            }

            override fun restoreThreadContext(context: CoroutineContext, oldState: Unit) = Unit
        }

        val loginExecutor = Executors.newSingleThreadExecutor()
        val loginDispatcher = loginExecutor.asCoroutineDispatcher()
        try {
            val loginJob = launch(loginDispatcher + finallyProbe) {
                sessionManager.login("userB", "PassB1!")
            }
            loginJob.invokeOnCompletion { finallyEnteredOrCompleted.countDown() }
            assertTrue(
                "login() must bind principal before entering finally",
                principalReadyEntered.await(10, TimeUnit.SECONDS),
            )

            armReadLatch.set(true)
            val contenderJob = launch(Dispatchers.IO) {
                sessionManager.ensureAccountIdResolved()
            }
            assertTrue("Contender must acquire session lock", lockHeld.await(10, TimeUnit.SECONDS))

            afterPrincipalReady.set(true)
            loginJob.cancel()
            allowEnterFinally.countDown()

            assertTrue(
                "Cancelled login() must either enter NonCancellable finally or complete on contended lock",
                finallyEnteredOrCompleted.await(5, TimeUnit.SECONDS),
            )

            releaseLock.countDown()
            contenderJob.join()
            loginJob.join()

            assertTrue(
                "Cancelling login() while session lock is contended must still activate session, was ${sessionManager.state.value}",
                sessionManager.state.value is SessionState.Active,
            )
            assertEquals(
                "sessionSwitching must reset to false so realtimeSessionSource becomes ACTIVE",
                RealtimeSessionStatus.ACTIVE,
                sessionManager.realtimeSessionSource.current.status,
            )
            assertTrue(
                "refreshSession() must not be stuck returning SignedOut after cancelled login",
                sessionManager.refreshSession() is RefreshOutcome.Refreshed,
            )
        } finally {
            allowEnterFinally.countDown()
            releaseLock.countDown()
            principalReadyListener.close()
            loginDispatcher.close()
            loginExecutor.shutdownNow()
        }
    }

    @Test
    fun loginBCompletingBeforeResponseAndLateEnsureIdentityNeverSignsOutUserB() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val accA = "019320a0-0000-7000-8000-00000000006a"
            val accB = "019320a0-0000-7000-8000-00000000006b"
            val requestAReachedServer = CountDownLatch(1)
            val releaseResponseA = CountDownLatch(1)
            val meAEntered = CompletableDeferred<Unit>()
            val releaseMeA = CompletableDeferred<Unit>()
            val mismatchCallbacks = AtomicInteger(0)

            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/v1/auth/mobile/login" ->
                        ContractFixtureLoader.jsonResponse(200, loginBody("token-B-resp", "refresh-B-resp"))

                    "/api/v1/me" -> {
                        val isB = request.getHeader("Authorization").orEmpty().contains("token-B-resp")
                        if (!isB) {
                            meAEntered.complete(Unit)
                            runBlocking { releaseMeA.await() }
                        }
                        ContractFixtureLoader.jsonResponse(
                            200,
                            meBody(if (isB) accB else accA, if (isB) "userB" else "userA"),
                        ).addHeader(PRINCIPAL_HEADER_NAME, if (isB) "principal-B" else "principal-A")
                    }

                    "/api/v1/me/profile" -> {
                        requestAReachedServer.countDown()
                        releaseResponseA.await(5, TimeUnit.SECONDS)
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader(PRINCIPAL_HEADER_NAME, "principal-A")
                            .setBody("""{"user":"A"}""")
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }

            val tokenStore = InMemoryTokenStore(
                Tokens("token-A-resp", "refresh-A-resp", 300, 604800, false, "userA", accountId = accA),
            )
            val stack = Thi360ApiFactory.createSessionStack(
                baseUrl = server.url("/").toString(),
                environment = Environment.DEV,
                tokenStore = tokenStore,
                localeProvider = { AppLocale.VI },
                logger = noOpLogger,
                resolveAccountIdOnAuth = true,
            )
            stack.principalStore.addMismatchListener { mismatchCallbacks.incrementAndGet() }

            val sessionAId = stack.sessionManager.currentSessionId()
            val epochA = stack.principalStore.epoch()
            try {
                val requestA = async(Dispatchers.IO) {
                    runCatching {
                        stack.authenticatedOkHttpClient.newCall(
                            Request.Builder().url(server.url("/api/v1/me/profile")).build(),
                        ).execute().use { it.body.string() }
                    }
                }
                val ensureIdentityA = async(Dispatchers.IO) {
                    stack.sessionManager.ensurePrincipalOutcome()
                }

                assertTrue(requestAReachedServer.await(5, TimeUnit.SECONDS))
                meAEntered.await()

                assertEquals(LoginOutcome.Authenticated, stack.sessionManager.login("userB", "PassB1!"))
                assertEquals("principal-B", stack.principalStore.current())

                releaseResponseA.countDown()
                releaseMeA.complete(Unit)

                val resultA = requestA.await()
                val ex = resultA.exceptionOrNull() as? PrincipalMismatchException
                assertTrue("In-flight request A returning after login B must fail staleEpoch", ex != null && ex.staleEpoch)
                assertEquals(PrincipalResolution.Unsupported, ensureIdentityA.await())

                // Stale mismatch report and stale bindRestoredIfUnset carrying A's session/epoch must be ignored.
                assertFalse(stack.sessionManager.reportPrincipalMismatch(sessionAId, epochA))
                assertFalse(stack.principalStore.bindRestoredIfUnset("principal-A", expectedEpoch = epochA))

                assertEquals(0, mismatchCallbacks.get())
                assertEquals("token-B-resp", tokenStore.read()?.accessToken)
                assertEquals("principal-B", stack.principalStore.current())
                assertEquals(SessionState.Active("userB", isOffline = false), stack.sessionManager.state.value)
                assertFalse(stack.realtimeHub.sessionStopped.value)
            } finally {
                releaseResponseA.countDown()
                releaseMeA.complete(Unit)
                stack.realtimeHub.close()
            }

            // Direct SessionManager check: identityResolver returning stale A identity directly after B logs in.
            val directMeAEntered = CompletableDeferred<Unit>()
            val releaseDirectMeA = CompletableDeferred<Unit>()
            val directStore = InMemoryTokenStore(
                Tokens("token-A-direct", "refresh-A-direct", 300, 604800, false, "userA", accountId = accA),
            )
            val directPrincipalStore = PrincipalStore()
            val directMismatchCount = AtomicInteger(0)
            directPrincipalStore.addMismatchListener { directMismatchCount.incrementAndGet() }
            val directResolverCalls = AtomicInteger(0)
            val directGateway = object : MobileAuthGateway {
                override suspend fun login(identifier: String, password: String): ApiResult<Tokens> =
                    ApiResult.Success(
                        Tokens("token-B-direct", "refresh-B-direct", 300, 604800, false, "userB", accountId = accB),
                    )
                override suspend fun refresh(refreshToken: String): ApiResult<Tokens> = error("unused")
                override suspend fun logout(refreshToken: String): ApiResult<Unit> = ApiResult.Success(Unit)
            }
            val directManager = SessionManager(
                tokenStore = directStore,
                authGateway = directGateway,
                principalStore = directPrincipalStore,
                identityResolver = {
                    if (directResolverCalls.incrementAndGet() == 1) {
                        directMeAEntered.complete(Unit)
                        releaseDirectMeA.await()
                        ResolvedIdentity(accountId = accA, principal = "principal-A")
                    } else {
                        ResolvedIdentity(accountId = accB, principal = "principal-B")
                    }
                },
            )
            val lateDirectResolveA = async(Dispatchers.IO) { directManager.ensurePrincipalOutcome() }
            directMeAEntered.await()
            assertEquals(LoginOutcome.Authenticated, directManager.login("userB", "PassB1!"))
            releaseDirectMeA.complete(Unit)
            assertEquals(PrincipalResolution.Unsupported, lateDirectResolveA.await())
            assertEquals(0, directMismatchCount.get())
            assertEquals("token-B-direct", directStore.read()?.accessToken)
            assertEquals("principal-B", directPrincipalStore.current())
            assertEquals(SessionState.Active("userB", isOffline = false), directManager.state.value)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun loginBCompletingDuringLogoutCleanupOfANeverWipesUserBSession() = runBlocking {
        val cleanupEntered = CompletableDeferred<Unit>()
        val releaseCleanup = CompletableDeferred<Unit>()
        val store = InMemoryTokenStore(
            Tokens("token-A-out", "refresh-A-out", 300, 604800, false, "userA", accountId = "acc-A"),
        )
        val principalStore = PrincipalStore().apply { bind("principal-A") }
        val loggedOutTokens = mutableListOf<String>()
        val gateway = object : MobileAuthGateway {
            override suspend fun login(identifier: String, password: String): ApiResult<Tokens> =
                ApiResult.Success(
                    Tokens("token-B-fresh", "refresh-B-fresh", 300, 604800, false, "userB", accountId = "acc-B"),
                )

            override suspend fun refresh(refreshToken: String): ApiResult<Tokens> = error("unused")
            override suspend fun logout(refreshToken: String): ApiResult<Unit> {
                loggedOutTokens += refreshToken
                return ApiResult.Success(Unit)
            }
        }
        val sessionManager = SessionManager(
            tokenStore = store,
            authGateway = gateway,
            principalStore = principalStore,
            beforeLogout = {
                cleanupEntered.complete(Unit)
                releaseCleanup.await()
            },
            identityResolver = { ResolvedIdentity(accountId = "acc-B", principal = "principal-B") },
        )

        val logoutAJob = launch(Dispatchers.IO) { sessionManager.logout() }
        cleanupEntered.await()

        assertEquals(LoginOutcome.Authenticated, sessionManager.login("userB", "PassB1!"))
        releaseCleanup.complete(Unit)
        logoutAJob.join()

        assertEquals("token-B-fresh", store.read()?.accessToken)
        assertEquals("principal-B", principalStore.current())
        assertEquals(SessionState.Active(username = "userB", isOffline = false), sessionManager.state.value)
        assertEquals(listOf("refresh-A-out"), loggedOutTokens)
    }
}
