package vn.unicom.thi360.feature.notifications

import java.io.IOException
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.feature.result.ResultTestFixtures
import vn.unicom.thi360.testing.ContractFakeServer

class NotificationRepositoryTest {

    private lateinit var server: ContractFakeServer

    @Before
    fun setUp() {
        server = ContractFakeServer(installDefaultMeHandler = false).start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun markAllReadSendsSupportsAndExpectedPrincipalQueryParams() = runTest {
        server.respondEmpty("POST", "/api/v1/me/notifications/read-all", 204)
        val stack = ResultTestFixtures.createSignedInStack(server = server)
        stack.principalStore.bind("principal-abc-123")
        val repo = NotificationRepository.fromSessionStack(stack)

        val result = repo.markAllRead()
        assertTrue(result is ApiResult.Success)
        val req = server.requests("POST", "/api/v1/me/notifications/read-all").single()
        assertEquals(listOf("ANNOUNCEMENT"), req.requestUrl?.queryParameterValues("supports"))
        assertEquals("principal-abc-123", req.requestUrl?.queryParameter("expectedPrincipal"))
    }

    @Test
    fun markAllReadDoesNotSendRequestWhenPrincipalIsMissing() = runTest {
        server.respondEmpty("POST", "/api/v1/me/notifications/read-all", 204)
        val stack = ResultTestFixtures.createSignedInStack(server = server)
        val repo = NotificationRepository.fromSessionStack(stack)

        val result = repo.markAllRead()
        assertTrue(
            "Expected MissingPrincipalException when principal is absent, got $result",
            result is ApiResult.NetworkFailure && result.cause is IOException,
        )
        assertEquals(
            "Must NOT send read-all without principal",
            0,
            server.requestCount("POST", "/api/v1/me/notifications/read-all"),
        )
    }

    @Test
    fun markAllReadSurfaces409PrincipalMismatchFromServer() = runTest {
        val body409 = ContractFixtureLoader.readApiFixture("me-notifications-read-all-409.json")
        server.respond("POST", "/api/v1/me/notifications/read-all") {
            MockResponse()
                .setResponseCode(409)
                .setHeader("Content-Type", "application/json")
                .setBody(body409)
        }
        val stack = ResultTestFixtures.createSignedInStack(server = server)
        stack.principalStore.bind("principal-stale")
        val repo = NotificationRepository.fromSessionStack(stack)

        val result = repo.markAllRead()
        assertTrue(result is ApiResult.HttpFailure)
        val failure = result as ApiResult.HttpFailure
        assertEquals(409, failure.statusCode)
        assertEquals("PRINCIPAL_MISMATCH", failure.error?.code)
    }
}
