package vn.unicom.thi360.feature.support

import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import vn.unicom.thi360.core.network.generated.api.EvidenceControllerApi
import vn.unicom.thi360.core.network.generated.api.MySupportControllerApi
import vn.unicom.thi360.core.network.generated.infrastructure.ApiClient
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.testing.ContractFakeServer

// This repository boundary is synthetic; it does not attest a client or exercise a published intake policy.
internal fun syntheticRepo(server: ContractFakeServer, store: AccountScopedStore, granted: () -> Boolean): SupportRepository {
    val client = ApiClient(baseUrl = server.url("/"))
    return SupportRepository(client.createService(MySupportControllerApi::class.java),
        client.createService(EvidenceControllerApi::class.java), store, granted)
}

class SupportChannelTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun selectingStopsBeforeOpeningARevokedDocumentAndAtThreeFiles() = runTest {
        val server = ContractFakeServer(false).start()
        try {
            var granted = true
            val repo = syntheticRepo(server, AccountScopedStore(folder.root, "A")) { granted }
            val draft = repo.restore("new", SupportDraft())
            var streams = 0
            suspend fun select(bytes: Int) = repo.select("new", draft.key, "test.pdf") {
                streams++; ByteArray(bytes).inputStream()
            }
            assertTrue(runCatching { select(MAX_BYTES + 1) }.isFailure)
            granted = false
            assertTrue(runCatching { select(1) }.isFailure)
            assertEquals(1, streams)
            granted = true
            repeat(3) { select(MAX_BYTES) }
            assertTrue(runCatching { select(1) }.isFailure)
            assertEquals(4, streams)
            val restored = repo.restore("new", SupportDraft())
            assertEquals(3, restored.files.size)
            assertFalse(restored.ready)
            restored.files.forEach { repo.remove("new", draft.key, it.key) }
            assertTrue(repo.edit("new", draft.key) { it.copy(text = "Description alone") }.ready)
        } finally { server.shutdown() }
    }

    @Test fun deniedFileHeadNeverReadsContent() = runTest {
        val server = ContractFakeServer(false).start()
        try {
            val repo = syntheticRepo(server, AccountScopedStore(folder.root, "A")) { true }
            val id = UUID.randomUUID()
            val path = "/api/v1/me/support/files/$id/content"
            server.respondEmpty("HEAD", path, 404)
            assertTrue(runCatching { repo.readVisibleFile(vn.unicom.thi360.core.network.generated.model.VisibleFile(id, "a.pdf")) }.isFailure)
            assertNull(server.lastRequest("GET", path))
        } finally { server.shutdown() }
    }
}
