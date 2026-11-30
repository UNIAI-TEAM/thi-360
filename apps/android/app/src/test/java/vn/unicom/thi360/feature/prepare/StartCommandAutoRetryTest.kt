package vn.unicom.thi360.feature.prepare

import java.io.File
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.unicom.thi360.core.network.generated.api.AttemptsApi
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.attemptId
import vn.unicom.thi360.feature.prepare.waiting.AutoRetryPolicy
import vn.unicom.thi360.testing.ContractFakeServer
import vn.unicom.thi360.testing.PortalTestHarness

class StartCommandAutoRetryTest {

    private lateinit var harness: PortalTestHarness
    private lateinit var storeRoot: File
    private lateinit var store: StartContextStore
    private val prepare = PrepareTestFixtures.loadPrepare("per-part")

    @Before
    fun setUp() {
        harness = PortalTestHarness.create(
            initialTokens = Tokens(
                accessToken = "test-access-token",
                refreshToken = "test-refresh-token",
                accessExpiresIn = 3600,
                refreshExpiresIn = 86400,
                mustChangePassword = false,
                accountId = "acc-auto-retry-http",
                username = "hv01",
            ),
        )
        val (root, created) = AutoRetryFixtures.tempStore("thi360-start-auto-retry-")
        storeRoot = root
        store = created
    }

    @After
    fun tearDown() {
        harness.close()
        storeRoot.deleteRecursively()
    }

    @Test
    fun threeBusyAbortsThenSuccessSendFourStartsWithFourDistinctIdempotencyKeys() = runBlocking {
        val server = harness.server
        val attempts = (1..4).map(::attemptId)
        server.respondJson(
            "GET",
            "/api/v1/me/entitlements/${prepare.entitlementId}/prepare",
            200,
            PrepareTestFixtures.encodePrepare(prepare),
        )
        server.respondDynamicSequence(
            "POST",
            "/api/v1/me/attempts",
            attempts.map { id ->
                { _ ->
                    ContractFakeServer.jsonResponse(
                        202,
                        PrepareTestFixtures.encodeStart(AutoRetryFixtures.startingStart(id)),
                    )
                }
            },
        )
        attempts.dropLast(1).forEach { id ->
            server.respondJson(
                "GET",
                "/api/v1/me/attempts/$id",
                200,
                PrepareTestFixtures.encodeAttemptState(AutoRetryFixtures.busyState(id)),
            )
        }
        val ready = PrepareTestFixtures.loadAttemptState("in-progress-per-part").copy(attemptId = attempts.last())
        server.respondJson(
            "GET",
            "/api/v1/me/attempts/${attempts.last()}",
            200,
            PrepareTestFixtures.encodeAttemptState(ready),
        )

        val opened = mutableListOf<String>()
        val vm = PrepareViewModel(
            entitlementId = prepare.entitlementId.toString(),
            api = OpenApiPrepareApi(harness.stack.authenticatedService(AttemptsApi::class.java)),
            startContextStore = store,
            scope = this,
            onOpenAttempt = { opened += it },
            autoRetryPolicy = AutoRetryPolicy(delaysMs = listOf(10L, 10L, 10L)),
        )
        vm.ensureLoaded()
        withTimeout(5_000L) {
            while (vm.state.value.load !is vn.unicom.thi360.core.ui.LoadState.Loaded) delay(10L)
        }
        vm.startAttempt()
        withTimeout(20_000L) {
            while (opened.isEmpty()) delay(20L)
        }
        vm.clear()

        val starts = server.requests("POST", "/api/v1/me/attempts")
        assertEquals(4, starts.size)
        val keys = starts.map { it.getHeader("Idempotency-Key") }
        assertTrue("every start carries a key: $keys", keys.all { !it.isNullOrBlank() })
        assertEquals("keys must all differ", 4, keys.toSet().size)
        assertEquals(listOf(attempts.last().toString()), opened)

        val abortedIds = attempts.dropLast(1).map(UUID::toString)
        val laterPolls = server.requests("GET").map { it.path.orEmpty() }
            .dropWhile { !it.endsWith(attempts.last().toString()) }
        assertTrue(
            "no request after the restart reuses an aborted attempt id: $laterPolls",
            laterPolls.none { path -> abortedIds.any { path.contains(it) } },
        )
        starts.forEach { request ->
            val body = request.body.readUtf8()
            assertTrue(body, abortedIds.none { body.contains(it) })
        }
    }
}
