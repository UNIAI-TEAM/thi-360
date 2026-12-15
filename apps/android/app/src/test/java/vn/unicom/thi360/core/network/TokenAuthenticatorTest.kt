package vn.unicom.thi360.core.network

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.storage.Tokens

class TokenAuthenticatorTest {

    private lateinit var server: MockWebServer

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
            logger = object : AppLogger {
                override fun debug(tag: String, message: String) = Unit
                override fun warn(tag: String, message: String) = Unit
            },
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
}
