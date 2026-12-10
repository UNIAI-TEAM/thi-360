package vn.unicom.thi360.feature.support

import java.util.UUID
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.HttpException
import vn.unicom.thi360.core.session.SessionCleanup
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.testing.ContractFakeServer

class SupportReceiptTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun openingTitleIsOnlineOnlyEvenAfterRestart() = runTest {
        val server = ContractFakeServer(false).start()
        try {
            val id = UUID.randomUUID()
            val store = AccountScopedStore(folder.root,"learner")
            val path = "/api/v1/me/support/tickets"
            val title = "Only in the public conversation"
            server.respondJson("GET",path,200,"""{"items":[{"ticketId":"$id","category":"OTHER","state":"NEW","receivedAt":"2026-12-01T01:00:00Z","shortTitle":"$title"}],"nextCursor":null}""")
            val (live,stale) = syntheticRepo(server,store) { true }.ticketSummary()
            assertFalse(stale)
            assertEquals(title,live.items.single().shortTitle)
            assertFalse(store.readString("support-summary","list")!!.contains(title))
            server.respond("GET",path) { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
            val (cached,offline) = syntheticRepo(server,store) { true }.ticketSummary()
            assertTrue(offline)
            assertEquals(id,cached.items.single().ticketId)
            assertNull(cached.items.single().shortTitle)
        } finally { server.shutdown() }
    }

    @Test fun lostResponseRestoresByOriginalKeyForTicketAndReply() = runTest {
        val server = ContractFakeServer(false).start()
        try {
            val ticket = UUID.randomUUID()
            val base = "/api/v1/me/support"
            for (reply in listOf(false, true)) {
                fun restart(owner: String) = syntheticRepo(server, AccountScopedStore(folder.root, owner)) { true }
                val first = restart("A")
                val initial = SupportDraft(ticket = if (reply) ticket.toString() else null, text = "One submission")
                val draft = first.restore("slot", initial)
                val post = if (reply) "$base/tickets/$ticket/messages" else "$base/tickets"
                var posts = 0
                server.respond("POST", post) {
                    posts++
                    MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                }
                assertTrue(runCatching { first.send("slot", draft.key) }.isFailure)
                val second = restart("A")
                assertTrue(second.restore("slot", SupportDraft()).checking)
                assertTrue(runCatching { second.send("slot", draft.key) }.isFailure)
                val ownerB = restart("B").restore("slot", SupportDraft())
                assertNotEquals(draft.key, ownerB.key)
                assertEquals("", ownerB.text)
                val path = if (reply) "$base/tickets/$ticket/receipts/${draft.key}" else "$base/receipts/${draft.key}"
                val keyField = if (reply) "messageKey" else "requestKey"
                val json = """{"$keyField":"${draft.key}","result":"RECORDED","ticketId":"$ticket"""" +
                    (if (reply) ""","messageId":"${UUID.randomUUID()}","fileIds":[]""" else "") + "}"
                server.respondJson("GET", path, 200, json)
                assertEquals(ticket, second.reconcile("slot", draft.key))
                assertEquals(1, posts)
                SessionCleanup(folder.root).onLogout("A")
                assertTrue(runCatching { second.restore("slot", initial) }.isFailure)
            }
        } finally { server.shutdown() }
    }

    @Test fun refusedObjectKeepsDraftsAndChannel() = runTest {
        val server = ContractFakeServer(false).start()
        try {
            val store = AccountScopedStore(folder.root, "A")
            val repo = syntheticRepo(server, store) { true }
            val draft = repo.edit("slot", repo.restore("slot", SupportDraft()).key) { it.copy(text = "Keep me") }
            val forbidden = UUID.randomUUID()
            server.respondEmpty("GET", "/api/v1/me/support/tickets/$forbidden", 403)
            server.respondEmpty("GET", "/api/v1/me/support/tickets", 401)
            assertEquals(403, (runCatching { repo.ticket(forbidden) }.exceptionOrNull() as HttpException).code())
            assertEquals(401, (runCatching { repo.ticketSummary() }.exceptionOrNull() as HttpException).code())
            assertTrue(repo.permitted())
            assertEquals(draft, repo.restore("slot", SupportDraft()))
        } finally { server.shutdown() }
    }

    @Test fun confirmedRejectionReturnsTheDraftForEditing() = runTest {
        val server = ContractFakeServer(false).start()
        try {
            val repo = syntheticRepo(server, AccountScopedStore(folder.root, "A")) { true }
            val key = repo.restore("slot", SupportDraft()).key
            repo.edit("slot", key) { it.copy(text = "Rejected text") }
            val receipt = "/api/v1/me/support/receipts/$key"
            server.respondEmpty("POST", "/api/v1/me/support/tickets", 422)
            server.respondJson("GET", receipt, 200, """{"requestKey":"$key","result":"NOT_RECORDED"}""")
            assertEquals(422, (runCatching { repo.send("slot", key) }.exceptionOrNull() as HttpException).code())
            val editable = repo.restore("slot", SupportDraft())
            assertFalse(editable.checking || editable.retryOriginal)
            assertEquals("Fixed text", repo.edit("slot", key) { it.copy(text = "Fixed text") }.text)

            for (retryable in listOf(401, 408, 429, 503)) {
                server.respondEmpty("POST", "/api/v1/me/support/tickets", retryable)
                assertTrue(runCatching { repo.send("slot", key) }.isFailure)
                assertTrue(repo.restore("slot", SupportDraft()).checking)
                repo.reconcile("slot", key)
                assertTrue(repo.restore("slot", SupportDraft()).retryOriginal)
            }
            assertEquals(5, server.requestCount("GET", receipt))
            assertTrue(listOf(400, 403, 404, 409, 410, 413, 422).all(SupportRepository::refuses))
            assertTrue(listOf(401, 408, 429, 500, 502, 503).none(SupportRepository::refuses))
        } finally { server.shutdown() }
    }

    @Test fun ticketShortCodeSurvivesOfflineCacheAndPollUpdatesPendingWithoutClobberingText() = runTest {
        val server = ContractFakeServer(false).start()
        try {
            val id = UUID.randomUUID()
            val fileId = UUID.randomUUID()
            val code = "HT261210ABC123"
            val store = AccountScopedStore(folder.root, "learner")
            val repo = syntheticRepo(server, store) { true }
            val path = "/api/v1/me/support/tickets"
            server.respondJson("GET", path, 200, """{"items":[{"ticketId":"$id","code":"$code","category":"OTHER","state":"NEW","receivedAt":"2026-12-10T01:00:00Z"}],"nextCursor":null}""")
            val (live, stale) = repo.ticketSummary()
            assertFalse(stale)
            assertEquals(code, live.items.single().code)
            assertEquals(code, repo.cachedCode(id))

            server.respond("GET", path) { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
            val (cached, offline) = repo.ticketSummary()
            assertTrue(offline)
            assertEquals(code, cached.items.single().code)

            // Polling a PENDING upload merges READY state without erasing text typed concurrently.
            val fileKey = UUID.randomUUID().toString()
            val draft = repo.restore(
                "slot",
                SupportDraft(
                    text = "Initial",
                    files = listOf(
                        DraftFile(
                            key = fileKey,
                            name = "proof.pdf",
                            fileId = fileId.toString(),
                            state = vn.unicom.thi360.core.network.generated.model.SupportUploadStatus.State.PENDING,
                            attempted = true,
                        ),
                    ),
                ),
            )
            val uploadPath = "/api/v1/me/support/uploads/${draft.key}/$fileKey"

            repo.edit("slot", draft.key) { it.copy(text = "Typed while polling") }
            server.respondJson("GET", uploadPath, 200, """{"fileId":"$fileId","state":"READY"}""")
            val polled = checkNotNull(repo.pollFileStatus("slot", draft.key, fileKey))
            assertEquals("Typed while polling", polled.text)
            assertEquals(vn.unicom.thi360.core.network.generated.model.SupportUploadStatus.State.READY, polled.files.single().state)

            // Discarding deletes uploaded server file and replaces draft with a new key.
            server.respondEmpty("DELETE", uploadPath, 204)
            val fresh = repo.discard("slot", draft.key, SupportDraft())
            assertNotEquals(draft.key, fresh.key)
            assertTrue(fresh.text.isEmpty() && fresh.files.isEmpty())
            assertEquals(1, server.requestCount("DELETE", uploadPath))
        } finally { server.shutdown() }
    }
}
