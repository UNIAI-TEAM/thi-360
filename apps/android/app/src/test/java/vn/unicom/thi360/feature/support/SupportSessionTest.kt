package vn.unicom.thi360.feature.support

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.AppLogger
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.PlatformHeaderInterceptor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.storage.AccountScopedStoreProvider
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.testing.ContractFakeServer

class SupportSessionTest {
    @get:Rule val folder = TemporaryFolder()

    private val tickets = "/api/v1/me/support/tickets"
    private val empty = """{"items":[],"nextCursor":null}"""

    private fun stack(server: ContractFakeServer) = InMemoryTokenStore(
        Tokens("old-access", "valid-refresh", 300, 604800, false, "learner", accountId = "A"),
    ).let { tokens ->
        Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"), environment = Environment.DEV, tokenStore = tokens,
            localeProvider = { AppLocale.VI }, resolveAccountIdOnAuth = false,
            logger = object : AppLogger {
                override fun debug(tag: String, message: String) = Unit
                override fun warn(tag: String, message: String) = Unit
            },
        ) to AccountScopedStoreProvider(folder.root) { tokens.read()?.accountId }
    }

    @Test fun expiredTokenRefreshesAndAttachesAndroidPlatformHeaderOnAllApiCalls() = runBlocking(Dispatchers.IO) {
        val server = ContractFakeServer(false).start()
        try {
            val (stack, stores) = stack(server)
            server.respondJson("POST", "/api/v1/auth/mobile/refresh", 200,
                ContractFixtureLoader.readAuthFixture("refresh-200.json").replace("fixture-access-token", "new-access"))
            server.respondDynamic("GET", tickets) { request ->
                if (request.getHeader("Authorization") == "Bearer new-access") ContractFakeServer.jsonResponse(200, empty)
                else ContractFakeServer.jsonResponse(401, "{}")
            }
            val repo = checkNotNull(SupportRepository.forSession(stack, stores) { true })
            assertFalse(repo.ticketSummary().second)
            assertTrue(repo.permitted())
            assertFalse(repo.ticketSummary().second)
            assertEquals(1, server.requestCount("POST", "/api/v1/auth/mobile/refresh"))
            assertEquals(listOf("Bearer old-access", "Bearer new-access", "Bearer new-access"),
                server.requests("GET", tickets).map { it.getHeader("Authorization") })
            assertEquals(listOf("ANDROID"),
                server.requests("POST", "/api/v1/auth/mobile/refresh").map { it.getHeader(PlatformHeaderInterceptor.PLATFORM_HEADER) })
            assertEquals(listOf("ANDROID", "ANDROID", "ANDROID"),
                server.requests("GET", tickets).map { it.getHeader(PlatformHeaderInterceptor.PLATFORM_HEADER) })
        } finally { server.shutdown() }
    }

    @Test fun offlineOpeningKeepsTheCachedTicketList() = runBlocking(Dispatchers.IO) {
        val server = ContractFakeServer(false).start()
        val (stack, stores) = stack(server)
        try {
            server.respondJson("GET", tickets, 200, empty)
            checkNotNull(SupportRepository.forSession(stack, stores) { true }).ticketSummary()
        } finally { server.shutdown() }
        val repo = checkNotNull(SupportRepository.openForCurrentSession(stack, stores))
        assertTrue(repo.ticketSummary().second)
    }

    @Test fun openForCurrentSessionAndRecheckFollowServerIntakeState() = runBlocking(Dispatchers.IO) {
        val server = ContractFakeServer(false).start()
        try {
            val (stack, stores) = stack(server)
            server.respondJson("GET", "/api/v1/me/support/intake-state", 200, """{"intakeAllowed":false}""")
            assertNull(SupportRepository.openForCurrentSession(stack, stores))
            assertEquals(
                "ANDROID",
                server.lastRequest("GET", "/api/v1/me/support/intake-state")?.getHeader(PlatformHeaderInterceptor.PLATFORM_HEADER),
            )

            server.respondJson("GET", "/api/v1/me/support/intake-state", 200, """{"intakeAllowed":true}""")
            server.respondJson("GET", tickets, 200, empty)
            val repo = checkNotNull(SupportRepository.openForCurrentSession(stack, stores))
            assertFalse(repo.closed.value)
            assertFalse(repo.ticketSummary().second)

            server.respondJson("GET", "/api/v1/me/support/intake-state", 200, """{"intakeAllowed":false}""")
            repo.recheck()
            assertTrue(repo.closed.value)

            server.respondJson("GET", "/api/v1/me/support/intake-state", 200, """{"intakeAllowed":true}""")
            repo.recheck()
            assertFalse(repo.closed.value)
        } finally { server.shutdown() }
    }
}
