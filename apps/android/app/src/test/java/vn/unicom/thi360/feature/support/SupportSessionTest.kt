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
import vn.unicom.thi360.core.network.SupportPresentationUnavailable
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.storage.AccountScopedStoreProvider
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.testing.ContractFakeServer

class SupportSessionTest {
    @get:Rule val folder = TemporaryFolder()

    private val tickets = "/api/v1/me/support/tickets"
    private val empty = """{"items":[],"nextCursor":null}"""

    private fun stack(server: ContractFakeServer, proof: () -> String? = { "proof" }) = InMemoryTokenStore(
        Tokens("old-access", "valid-refresh", 300, 604800, false, "learner", accountId = "A"),
    ).let { tokens ->
        Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"), environment = Environment.DEV, tokenStore = tokens,
            localeProvider = { AppLocale.VI }, resolveAccountIdOnAuth = false, nativePresentation = { proof() },
            logger = object : AppLogger {
                override fun debug(tag: String, message: String) = Unit
                override fun warn(tag: String, message: String) = Unit
            },
        ) to AccountScopedStoreProvider(folder.root) { tokens.read()?.accountId }
    }

    @Test fun expiredTokenRefreshesAndTheRepositoryFollowsTheNewToken() = runBlocking(Dispatchers.IO) {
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

    @Test fun unavailablePresentationClosesTheChannelUntilAPresentationSucceeds() = runBlocking(Dispatchers.IO) {
        val server = ContractFakeServer(false).start()
        try {
            var proof: String? = "proof"
            val (stack, stores) = stack(server) { proof }
            server.respondJson("GET", tickets, 200, empty)
            val repo = checkNotNull(SupportRepository.forSession(stack, stores) { true })
            assertFalse(repo.ticketSummary().second)
            val draft = repo.edit("slot", repo.restore("slot", SupportDraft()).key) { it.copy(text = "Keep me") }
            proof = null
            assertTrue(runCatching { repo.ticketSummary() }.exceptionOrNull() is SupportPresentationUnavailable)
            assertTrue(repo.closed.value)
            // An editor action during the outage fails visibly and hands the draft back unchanged.
            assertTrue(runCatching { repo.send("slot", draft.key) }.exceptionOrNull() is SupportPresentationUnavailable)
            assertEquals(draft, repo.restore("slot", SupportDraft()))
            assertTrue(runCatching { repo.recheck() }.isFailure)
            assertTrue(repo.closed.value)
            proof = "proof"
            server.respondJson("GET", "/api/v1/me/support/intake-state", 200, """{"intakeAllowed":true}""")
            repo.recheck()
            assertFalse(repo.closed.value)
            assertEquals(0, server.requestCount("POST", tickets))
            server.respondJson("GET", "/api/v1/me/support/intake-state", 200, """{"intakeAllowed":false}""")
            repo.recheck()
            assertTrue(repo.closed.value)
            assertFalse(repo.ticketSummary().second)
            assertFalse(repo.closed.value)
        } finally { server.shutdown() }
    }

    @Test fun unreachableIssuerOpensTheCachedList() = runBlocking(Dispatchers.IO) {
        val server = ContractFakeServer(false).start()
        try {
            var reachable = true
            var presented = 0
            val (stack, stores) = stack(server) {
                presented++
                if (reachable) "proof" else throw java.net.ConnectException("Issuer unreachable")
            }
            server.respondJson("GET", tickets, 200, empty)
            checkNotNull(SupportRepository.forSession(stack, stores) { true }).ticketSummary()
            reachable = false
            presented = 0
            val repo = checkNotNull(SupportRepository.openForCurrentSession(stack, stores))
            assertTrue(repo.ticketSummary().second)
            assertFalse(repo.closed.value)
            assertEquals(2, presented)
        } finally { server.shutdown() }
    }

    @Test fun unavailablePresentationKeepsSupportClosedWhileOnline() = runBlocking(Dispatchers.IO) {
        val server = ContractFakeServer(false).start()
        try {
            val (stack, stores) = stack(server) { null }
            assertNull(SupportRepository.openForCurrentSession(stack, stores))
            assertEquals(0, server.requestCount())
        } finally { server.shutdown() }
    }
}
