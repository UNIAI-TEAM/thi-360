package vn.unicom.thi360.feature.orders

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.orders.data.OpenApiPaymentGateway

class PaymentLogRedactionTest {

    @Test
    fun demoLogsOfRefusedOrderCallsNeverExposeTokens() = runBlocking {
        val secretAccessToken = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ1c2VyIn0.supersecretjwtpayload"
        val secretRefreshToken = "refresh-secret-token-xyz-999"

        val harness = PaymentTestFixtures.createHarness(
            initialTokens = Tokens(
                accessToken = secretAccessToken,
                refreshToken = secretRefreshToken,
                accessExpiresIn = 900,
                refreshExpiresIn = 3600,
                mustChangePassword = false,
                accountId = PaymentTestFixtures.ACCOUNT_ID,
            ),
            environment = Environment.DEMO,
            serverSetup = {
                respondApiFixture("GET", "/api/v1/me/orders/${PaymentTestFixtures.ORDER_CODE}", 404, "orders-detail-404-order-not-found.json")
            },
        )
        try {
            val gateway = OpenApiPaymentGateway.fromSessionStack(harness.stack)
            gateway.getOrder(PaymentTestFixtures.ORDER_CODE)

            val combined = harness.logs.joinToString("\n")
            assertTrue("Expected demo error logs to be recorded", harness.logs.isNotEmpty())
            assertFalse("Access token leaked: $combined", combined.contains(secretAccessToken))
            assertFalse("Refresh token leaked: $combined", combined.contains(secretRefreshToken))
        } finally {
            harness.close()
        }
    }
}
