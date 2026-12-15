package vn.unicom.thi360.core.network

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.Request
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
import org.junit.Test
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.session.SignOutReason
import vn.unicom.thi360.core.storage.Tokens

class TokenAuthenticatorTest {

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

        // 1. Offline refresh on GET -> IOException, not 401, session stays
        val offlineGet = runBlocking(Dispatchers.IO) { safeApiCall { stack.authenticatedAuthApi.me() } }
        assertTrue("Expected IOException on offline refresh GET, got $offlineGet", offlineGet is ApiResult.NetworkFailure && offlineGet.cause is IOException)
        assertNotNull(tokenStore.read())

        // 2. Offline refresh on SSE stream open -> IOException, not 401, session stays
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

        // 3. Network returns -> refresh succeeds -> GET recovers with 200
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
}
