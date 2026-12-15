package vn.unicom.thi360.core.network

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.session.LoginOutcome
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.session.SignOutReason
import vn.unicom.thi360.core.storage.Tokens

class TokenAuthenticatorTest {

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

    private lateinit var server: MockWebServer

    private val noOpLogger = object : AppLogger {
        override fun debug(tag: String, message: String) = Unit
        override fun warn(tag: String, message: String) = Unit
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun transientRefreshSurfacesNetworkError() {
        val meUnauthorized = ContractFixtureLoader.readApiFixture("me-401-unauthenticated.json")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/me" -> ContractFixtureLoader.jsonResponse(401, meUnauthorized)
                "/api/v1/auth/mobile/refresh" -> ContractFixtureLoader.jsonResponse(
                    503,
                    """{"code":"SERVICE_UNAVAILABLE","message":"Temporarily unavailable"}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }

        val tokenStore = InMemoryTokenStore(
            Tokens(
                accessToken = "expired-access",
                refreshToken = "valid-refresh",
                accessExpiresIn = 300,
                refreshExpiresIn = 604800,
                mustChangePassword = false,
                username = "student.demo",
            ),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = tokenStore,
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )

        val result = runBlocking(Dispatchers.IO) {
            safeApiCall { stack.authenticatedAuthApi.me() }
        }

        assertTrue(
            "Expected IOException (NetworkFailure) on transient refresh failure, got $result",
            result is ApiResult.NetworkFailure && result.cause is IOException,
        )
        assertNotNull("Session tokens must remain preserved on transient refresh failure", tokenStore.read())
        assertTrue(
            "Session must remain active (offline) on transient refresh failure, was ${stack.sessionManager.state.value}",
            stack.sessionManager.state.value is SessionState.Active,
        )
    }

    @Test
    fun offlineRefreshSurfacesIOExceptionOnGetAndStreamAndRecoversWhenRefreshSucceeds() {
        val meUnauthorized = ContractFixtureLoader.readApiFixture("me-401-unauthenticated.json")
        val meSuccess = ContractFixtureLoader.readApiFixture("me-200.json")
        val freshToken = "recovered-access-token"
        val refreshBody = ContractFixtureLoader.readAuthFixture("refresh-200.json")
            .replace("fixture-access-token", freshToken)
        val refreshAttempt = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/me" -> {
                    if (request.getHeader("Authorization") == "Bearer $freshToken") {
                        ContractFixtureLoader.jsonResponse(200, meSuccess)
                    } else {
                        ContractFixtureLoader.jsonResponse(401, meUnauthorized)
                    }
                }

                "/api/v1/me/events" -> {
                    if (request.getHeader("Authorization") == "Bearer $freshToken") {
                        MockResponse().setResponseCode(200)
                            .setHeader("Content-Type", "text/event-stream")
                            .setBody("event: ready\ndata: {}\n\n")
                    } else {
                        ContractFixtureLoader.jsonResponse(401, meUnauthorized)
                    }
                }

                "/api/v1/auth/mobile/refresh" -> {
                    val n = refreshAttempt.incrementAndGet()
                    if (n <= 2) {
                        MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
                    } else {
                        ContractFixtureLoader.jsonResponse(200, refreshBody)
                    }
                }

                else -> MockResponse().setResponseCode(404)
            }
        }

        val tokenStore = InMemoryTokenStore(
            Tokens(
                accessToken = "expired-access",
                refreshToken = "valid-refresh",
                accessExpiresIn = 300,
                refreshExpiresIn = 604800,
                mustChangePassword = false,
                username = "student.demo",
            ),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = tokenStore,
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )

        val offlineGet = runBlocking(Dispatchers.IO) { safeApiCall { stack.authenticatedAuthApi.me() } }
        assertTrue("Expected IOException on offline refresh GET, got $offlineGet", offlineGet is ApiResult.NetworkFailure && offlineGet.cause is IOException)
        assertNotNull(tokenStore.read())

        val offlineStream = runCatching {
            stack.authenticatedOkHttpClient.newCall(
                Request.Builder()
                    .url(server.url("/api/v1/me/events"))
                    .header("Accept", "text/event-stream")
                    .build(),
            ).execute().use { it.code }
        }
        assertTrue(
            "Expected IOException on offline refresh stream open, got $offlineStream",
            offlineStream.exceptionOrNull() is IOException,
        )
        assertNotNull(tokenStore.read())

        val recovered = runBlocking(Dispatchers.IO) { safeApiCall { stack.authenticatedAuthApi.me() } }
        assertTrue("Expected recovery after refresh succeeds, got $recovered", recovered is ApiResult.Success)
        assertEquals(freshToken, tokenStore.read()?.accessToken)
        assertEquals(SessionState.Active("student.demo", isOffline = false), stack.sessionManager.state.value)
    }

    @Test
    fun real401RefreshRejectionStillClearsSessionAndReturnsHttp401() {
        val meUnauthorized = ContractFixtureLoader.readApiFixture("me-401-session-revoked.json")
        val refreshRevoked = ContractFixtureLoader.readAuthFixture("refresh-401-session-revoked.json")

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/me" -> ContractFixtureLoader.jsonResponse(401, meUnauthorized)
                "/api/v1/auth/mobile/refresh" -> ContractFixtureLoader.jsonResponse(401, refreshRevoked)
                else -> MockResponse().setResponseCode(404)
            }
        }

        val tokenStore = InMemoryTokenStore(
            Tokens("expired-access", "revoked-refresh", 300, 604800, false, "student.demo"),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = tokenStore,
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )

        val result = runBlocking(Dispatchers.IO) { safeApiCall { stack.authenticatedAuthApi.me() } }
        assertTrue("Real 401 rejection must surface HTTP 401", result is ApiResult.HttpFailure && result.statusCode == 401)
        assertNull(tokenStore.read())
        assertEquals(SessionState.SignedOut(SignOutReason.Expired), stack.sessionManager.state.value)
    }

    @Test
    fun unauthorizedWriteOfUserANeverReplaysWithUserBTokenAfterAccountSwitch() = runBlocking {
        val postASeen = CountDownLatch(1)
        val allowPostA401 = CountDownLatch(1)
        val userBPostReplays = AtomicInteger(0)
        val userBDownloadReplays = AtomicInteger(0)
        val loginBBody = ContractFixtureLoader.readAuthFixture("login-200.json")
            .replace("fixture-access-token", "token-B")
            .replace("fixture-refresh-token", "refresh-B")
        val unauthorizedBody = ContractFixtureLoader.readApiFixture("me-401-unauthenticated.json")

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/login" -> ContractFixtureLoader.jsonResponse(200, loginBBody)

                "/api/v1/me/support/drafts" -> {
                    when (request.getHeader("Authorization")) {
                        "Bearer token-A" -> {
                            postASeen.countDown()
                            allowPostA401.await(5, TimeUnit.SECONDS)
                            ContractFixtureLoader.jsonResponse(401, unauthorizedBody)
                        }

                        "Bearer token-B" -> {
                            userBPostReplays.incrementAndGet()
                            MockResponse().setResponseCode(200).setBody("""{"id":"leaked"}""")
                        }

                        else -> MockResponse().setResponseCode(401)
                    }
                }

                "/api/v1/me/files/asset-1" -> {
                    if (request.getHeader("Authorization") == "Bearer token-B") {
                        userBDownloadReplays.incrementAndGet()
                        MockResponse().setResponseCode(200).setBody("ok")
                    } else {
                        ContractFixtureLoader.jsonResponse(401, unauthorizedBody)
                    }
                }

                else -> MockResponse().setResponseCode(404)
            }
        }

        val tokenStore = InMemoryTokenStore(
            Tokens("token-A", "refresh-A", 300, 604800, false, "userA", accountId = "acc-A"),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = tokenStore,
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind("principal-A")

        try {
            val postCall = async(Dispatchers.IO) {
                runCatching {
                    stack.authenticatedOkHttpClient.newCall(
                        Request.Builder()
                            .url(server.url("/api/v1/me/support/drafts"))
                            .post("""{"title":"A"}""".toRequestBody("application/json".toMediaType()))
                            .build(),
                    ).execute().use { it.code }
                }
            }

            assertTrue(postASeen.await(5, TimeUnit.SECONDS))
            assertEquals(LoginOutcome.Authenticated, stack.sessionManager.login("userB", "PassB1!"))
            allowPostA401.countDown()
            postCall.await()

            assertEquals(
                "Account A's 401 write request must never be replayed with Account B's Bearer token",
                0,
                userBPostReplays.get(),
            )

            // Direct 1-arg TokenAuthenticator path (used by Thi360ImageLoader without PrincipalInterceptor).
            val directClient = OkHttpClient.Builder()
                .authenticator(TokenAuthenticator(stack.sessionManager))
                .build()
            val staleDownloadCode = directClient.newCall(
                Request.Builder()
                    .url(server.url("/api/v1/me/files/asset-1"))
                    .header("Authorization", "Bearer token-A")
                    .build(),
            ).execute().use { it.code }
            assertEquals(401, staleDownloadCode)
            assertEquals(
                "Direct TokenAuthenticator must not replay Account A's 401 download with Account B's token",
                0,
                userBDownloadReplays.get(),
            )
        } finally {
            stack.realtimeHub.close()
        }
    }

    @Test
    fun unauthorizedRequestWithoutBearerNeverReplaysWithUserBTokenOnApiAndDirectAuthenticator() = runBlocking {
        val directRequestSeen = CountDownLatch(1)
        val allowDirect401 = CountDownLatch(1)
        val apiAfterAuthHeader = CountDownLatch(1)
        val allowApiPrincipal = CountDownLatch(1)
        val refreshCalls = AtomicInteger(0)
        val userBDirectReplays = AtomicInteger(0)
        val userBApiReplays = AtomicInteger(0)
        val basicReplays = AtomicInteger(0)

        val loginBBody = ContractFixtureLoader.readAuthFixture("login-200.json")
            .replace("fixture-access-token", "token-B")
            .replace("fixture-refresh-token", "refresh-B")
        val refreshBBody = ContractFixtureLoader.readAuthFixture("refresh-200.json")
            .replace("fixture-access-token", "token-B-refreshed")
            .replace("fixture-refresh-token", "refresh-B-2")
        val unauthorizedBody = ContractFixtureLoader.readApiFixture("me-401-unauthenticated.json")

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/login" -> ContractFixtureLoader.jsonResponse(200, loginBBody)

                "/api/v1/auth/mobile/refresh" -> {
                    refreshCalls.incrementAndGet()
                    ContractFixtureLoader.jsonResponse(200, refreshBBody)
                }

                "/api/v1/me/media/avatar-a" -> {
                    if (request.getHeader("Authorization") == null) {
                        directRequestSeen.countDown()
                        allowDirect401.await(5, TimeUnit.SECONDS)
                        ContractFixtureLoader.jsonResponse(401, unauthorizedBody)
                    } else {
                        userBDirectReplays.incrementAndGet()
                        MockResponse().setResponseCode(200).setBody("leaked-image")
                    }
                }

                "/api/v1/me/support/drafts" -> {
                    if (request.getHeader("Authorization") == null) {
                        ContractFixtureLoader.jsonResponse(401, unauthorizedBody)
                    } else {
                        userBApiReplays.incrementAndGet()
                        MockResponse().setResponseCode(200).setBody("""{"id":"leaked"}""")
                    }
                }

                "/api/v1/me/basic-check" -> {
                    val auth = request.getHeader("Authorization")
                    if (auth != null && auth.startsWith("Bearer ")) {
                        basicReplays.incrementAndGet()
                        MockResponse().setResponseCode(200)
                    } else {
                        ContractFixtureLoader.jsonResponse(401, unauthorizedBody)
                    }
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
            resolveAccountIdOnAuth = false,
        )

        try {
            // 1. Direct 1-arg TokenAuthenticator path with no Authorization header while signed out.
            val directClient = OkHttpClient.Builder()
                .addInterceptor(AuthHeaderInterceptor { stack.sessionManager.currentAccessToken() })
                .authenticator(TokenAuthenticator(stack.sessionManager))
                .build()
            val directCall = async(Dispatchers.IO) {
                directClient.newCall(
                    Request.Builder().url(server.url("/api/v1/me/media/avatar-a")).build(),
                ).execute().use { it.code }
            }
            assertTrue(directRequestSeen.await(5, TimeUnit.SECONDS))

            // 2. API client path: A passes AuthHeaderInterceptor while signed out (no token), paused before PrincipalInterceptor.
            val interceptors = stack.authenticatedOkHttpClient.interceptors
            val authIdx = interceptors.indexOfFirst { it is AuthHeaderInterceptor }
            assertTrue("Expected AuthHeaderInterceptor in authenticatedOkHttpClient", authIdx >= 0)
            val gatedApiClient = OkHttpClient.Builder().apply {
                interceptors.forEachIndexed { idx, interceptor ->
                    addInterceptor(interceptor)
                    if (idx == authIdx) {
                        addInterceptor { chain ->
                            if (chain.request().url.encodedPath == "/api/v1/me/support/drafts") {
                                apiAfterAuthHeader.countDown()
                                allowApiPrincipal.await(5, TimeUnit.SECONDS)
                            }
                            chain.proceed(chain.request())
                        }
                    }
                }
                authenticator(stack.authenticatedOkHttpClient.authenticator)
            }.build()
            val apiCall = async(Dispatchers.IO) {
                runCatching {
                    gatedApiClient.newCall(
                        Request.Builder()
                            .url(server.url("/api/v1/me/support/drafts"))
                            .post("""{"title":"A"}""".toRequestBody("application/json".toMediaType()))
                            .build(),
                    ).execute().use { it.code }
                }
            }
            assertTrue(apiAfterAuthHeader.await(5, TimeUnit.SECONDS))

            // User B logs in completely before either 401 arrives.
            assertEquals(LoginOutcome.Authenticated, stack.sessionManager.login("userB", "PassB1!"))
            stack.principalStore.bind("principal-B")

            allowDirect401.countDown()
            allowApiPrincipal.countDown()
            assertEquals(401, directCall.await())
            apiCall.await()

            assertEquals(
                "401 on request sent without Authorization must never replay with User B's token (direct path)",
                0,
                userBDirectReplays.get(),
            )
            assertEquals(
                "401 on API request sent without Authorization must never replay with User B's token",
                0,
                userBApiReplays.get(),
            )
            assertEquals(
                "401 on request sent without Authorization must not trigger refresh for User B",
                0,
                refreshCalls.get(),
            )

            // 3. Non-Bearer Authorization header must never be treated as a Bearer token for refresh.
            val basicCode = directClient.newCall(
                Request.Builder()
                    .url(server.url("/api/v1/me/basic-check"))
                    .header("Authorization", "Basic dXNlcjpwYXNz")
                    .build(),
            ).execute().use { it.code }
            assertEquals(401, basicCode)
            assertEquals(0, basicReplays.get())
            assertEquals(0, refreshCalls.get())
        } finally {
            stack.realtimeHub.close()
        }
    }

    @Test
    fun staggered401RequestsOnRestoredTokenSameSessionRefreshOnceAndBothSucceed() = runBlocking {
        val bothArrivedWithOldToken = CountDownLatch(2)
        val allowR2ToReceive401 = CountDownLatch(1)
        val refreshCalls = AtomicInteger(0)
        val unauthorizedBody = ContractFixtureLoader.readApiFixture("me-401-unauthenticated.json")
        val refreshBody = ContractFixtureLoader.readAuthFixture("refresh-200.json")
            .replace("fixture-access-token", "fresh-restored-2")
            .replace("fixture-refresh-token", "refresh-restored-2")

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/refresh" -> {
                    refreshCalls.incrementAndGet()
                    ContractFixtureLoader.jsonResponse(200, refreshBody)
                }

                "/api/v1/me/item-1" -> {
                    if (request.getHeader("Authorization") == "Bearer fresh-restored-2") {
                        MockResponse().setResponseCode(200).setBody("""{"id":"1"}""")
                    } else {
                        bothArrivedWithOldToken.countDown()
                        bothArrivedWithOldToken.await(5, TimeUnit.SECONDS)
                        ContractFixtureLoader.jsonResponse(401, unauthorizedBody)
                    }
                }

                "/api/v1/me/item-2" -> {
                    if (request.getHeader("Authorization") == "Bearer fresh-restored-2") {
                        MockResponse().setResponseCode(200).setBody("""{"id":"2"}""")
                    } else {
                        bothArrivedWithOldToken.countDown()
                        allowR2ToReceive401.await(5, TimeUnit.SECONDS)
                        ContractFixtureLoader.jsonResponse(401, unauthorizedBody)
                    }
                }

                else -> MockResponse().setResponseCode(404)
            }
        }

        val tokenStore = InMemoryTokenStore(
            Tokens("expired-restored-1", "refresh-restored-1", 300, 604800, false, "userA", accountId = "acc-A"),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = tokenStore,
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )

        try {
            val r1 = async(Dispatchers.IO) {
                stack.authenticatedOkHttpClient.newCall(
                    Request.Builder().url(server.url("/api/v1/me/item-1")).build(),
                ).execute().use { it.code }
            }
            val r2 = async(Dispatchers.IO) {
                stack.authenticatedOkHttpClient.newCall(
                    Request.Builder().url(server.url("/api/v1/me/item-2")).build(),
                ).execute().use { it.code }
            }

            assertEquals("R1 must refresh and succeed with 200", 200, r1.await())
            assertEquals("R1 must have refreshed once before R2 receives 401", 1, refreshCalls.get())
            assertEquals("fresh-restored-2", tokenStore.read()?.accessToken)

            allowR2ToReceive401.countDown()
            assertEquals("Staggered R2 of the same restored session must reuse refreshed token and succeed", 200, r2.await())
            assertEquals("Staggered R2 must not trigger a second refresh", 1, refreshCalls.get())
        } finally {
            allowR2ToReceive401.countDown()
            stack.realtimeHub.close()
        }
    }

    @Test
    fun loginBCompletingDuringRefreshOfANeverReplaysAOrOverwritesB() = runBlocking {
        val refreshAStarted = CountDownLatch(1)
        val allowRefreshAReturn = CountDownLatch(1)
        val postBReplays = AtomicInteger(0)
        val postANewReplays = AtomicInteger(0)

        val loginBBody = ContractFixtureLoader.readAuthFixture("login-200.json")
            .replace("fixture-access-token", "token-B-live")
            .replace("fixture-refresh-token", "refresh-B-live")
        val refreshABody = ContractFixtureLoader.readAuthFixture("refresh-200.json")
            .replace("fixture-access-token", "token-A-stale-new")
            .replace("fixture-refresh-token", "refresh-A-stale-new")
        val unauthorizedBody = ContractFixtureLoader.readApiFixture("me-401-unauthenticated.json")

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/login" -> ContractFixtureLoader.jsonResponse(200, loginBBody)

                "/api/v1/auth/mobile/refresh" -> {
                    refreshAStarted.countDown()
                    allowRefreshAReturn.await(5, TimeUnit.SECONDS)
                    ContractFixtureLoader.jsonResponse(200, refreshABody)
                }

                "/api/v1/me/support/drafts" -> when (request.getHeader("Authorization")) {
                    "Bearer token-A-expired" -> ContractFixtureLoader.jsonResponse(401, unauthorizedBody)
                    "Bearer token-B-live" -> {
                        postBReplays.incrementAndGet()
                        MockResponse().setResponseCode(200)
                    }
                    "Bearer token-A-stale-new" -> {
                        postANewReplays.incrementAndGet()
                        MockResponse().setResponseCode(200)
                    }
                    else -> MockResponse().setResponseCode(401)
                }

                else -> MockResponse().setResponseCode(404)
            }
        }

        val tokenStore = InMemoryTokenStore(
            Tokens("token-A-expired", "refresh-A-1", 300, 604800, false, "userA", accountId = "acc-A"),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = tokenStore,
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind("principal-A")

        try {
            val callA = async(Dispatchers.IO) {
                runCatching {
                    stack.authenticatedOkHttpClient.newCall(
                        Request.Builder()
                            .url(server.url("/api/v1/me/support/drafts"))
                            .post("""{"title":"A"}""".toRequestBody("application/json".toMediaType()))
                            .build(),
                    ).execute().use { it.code }
                }
            }

            assertTrue(refreshAStarted.await(5, TimeUnit.SECONDS))
            assertEquals(LoginOutcome.Authenticated, stack.sessionManager.login("userB", "PassB1!"))
            stack.principalStore.bind("principal-B")

            allowRefreshAReturn.countDown()
            callA.await()

            assertEquals(0, postBReplays.get())
            assertEquals(0, postANewReplays.get())
            assertEquals("token-B-live", tokenStore.read()?.accessToken)
            assertEquals("principal-B", stack.principalStore.current())
            assertEquals(SessionState.Active(username = "userB", isOffline = false), stack.sessionManager.state.value)
        } finally {
            allowRefreshAReturn.countDown()
            stack.realtimeHub.close()
        }
    }
}
