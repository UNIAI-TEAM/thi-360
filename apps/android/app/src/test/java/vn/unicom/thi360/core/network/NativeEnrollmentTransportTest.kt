package vn.unicom.thi360.core.network

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import vn.unicom.thi360.core.network.generated.api.AuthApi
import vn.unicom.thi360.core.network.generated.api.MySupportControllerApi
import vn.unicom.thi360.core.network.generated.infrastructure.ApiClient
import vn.unicom.thi360.core.network.generated.model.MobileLoginRequest
import vn.unicom.thi360.core.network.generated.model.MobileRefreshRequest

class NativeEnrollmentTransportTest {
    @Test fun unavailableIssuerPreservesLoginAndRefreshButStopsIntake() =
        assertIssuerFailureStaysContained(IOException("Enrollment service unavailable"))

    @Test fun malformedIssuerOutputIsContainedLikeAnUnavailableIssuer() =
        assertIssuerFailureStaysContained(IllegalArgumentException("Malformed enrollment material"))

    // Production clients keep OkHttp's connection-failure retry on; the presenter must still run once.
    @Test fun unreachableIssuerReadsAsLostConnectivityWithoutAskingTwice() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val origin = server.url("/")
            var presented = 0
            val client = OkHttpClient.Builder().addNetworkInterceptor(PresentationInterceptor(origin) {
                presented++
                throw java.net.ConnectException("Issuer unreachable")
            }).build()
            val support = ApiClient(baseUrl = origin.toString(), callFactory = client).createService(MySupportControllerApi::class.java)
            val failure = runCatching { support.getMySupportIntakeState() }.exceptionOrNull()
            assertTrue(failure is SupportIssuerUnreachable)
            assertEquals(1, presented)
            assertEquals(0, server.requestCount)
        } finally { server.shutdown() }
    }

    private fun assertIssuerFailureStaysContained(cause: Exception) = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val origin = server.url("/")
            var presented = 0
            val client = OkHttpClient.Builder().addNetworkInterceptor(PresentationInterceptor(origin) {
                presented++
                throw cause
            }).build()
            val api = ApiClient(baseUrl = origin.toString(), callFactory = client)
            val auth = api.createService(AuthApi::class.java)
            repeat(2) { server.enqueue(MockResponse().setResponseCode(401)) }
            assertEquals(401, auth.mobileLogin(MobileLoginRequest("fixture","unused")).code())
            assertEquals(401, auth.mobileRefresh(MobileRefreshRequest("unused")).code())
            val paths = listOf("/api/v1/auth/mobile/login","/api/v1/auth/mobile/refresh")
            for (path in paths) {
                val received = server.takeRequest()
                assertEquals(path, received.path)
                assertNull(received.getHeader("Thi360-Client-Proof"))
            }
            val support = api.createService(MySupportControllerApi::class.java)
            val failure = runCatching { support.getMySupportIntakeState() }.exceptionOrNull()
            assertTrue(failure is SupportPresentationUnavailable)
            assertEquals(3, presented)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }
}
