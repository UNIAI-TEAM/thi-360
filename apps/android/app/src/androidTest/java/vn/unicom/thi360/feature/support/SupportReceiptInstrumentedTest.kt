package vn.unicom.thi360.feature.support

import android.os.Bundle
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import vn.unicom.thi360.core.network.generated.model.SupportUploadStatus

class SupportReceiptInstrumentedTest {
    // W5 only. Return server IDs, never credentials, to the private lease runner.
    @Test fun createLearnerFixture() = runBlocking {
        val repo = ReceiptJourney.session(ReceiptJourney.id("ownerId"))
        val run = ReceiptJourney.arg("runId")
        val slot = "w5:$run"
        val original = repo.restore(slot, SupportDraft())
        check(original.text.isEmpty() && !original.checking)
        val ticketKey = original.key
        repo.edit(slot, ticketKey) { it.copy(text = "Ticket $run") }
        val ticket = repo.send(slot, ticketKey)
        val reply = "reply:$ticket"
        val messageKey = repo.restore(reply, SupportDraft(ticket = ticket.toString())).key
        repo.edit(reply, messageKey) { it.copy(text = "Reply $run") }
        // Leave an unsent text and local file under A; B must not inherit either namespace.
        val isolation = "isolation:$run"
        val local = repo.restore(isolation, SupportDraft())
        repo.edit(isolation, local.key) { it.copy(text = run) }
        val pendingFile = repo.select(isolation, local.key, "local-only.txt") { run.byteInputStream() }.files.single()
        val ids = mutableListOf<String>()
        for (name in listOf("sample.pdf","sample.png")) {
            val assets=InstrumentationRegistry.getInstrumentation().context.assets
            val file = repo.select(reply, messageKey, name) { assets.open(name) }.files.last()
            val ready = withTimeout(30_000) {
                var status = repo.upload(reply, messageKey, file.key).files.single { it.key == file.key }
                while (status.state == SupportUploadStatus.State.PENDING) {
                    delay(500)
                    status = repo.upload(reply, messageKey, file.key).files.single { it.key == file.key }
                }
                check(status.state == SupportUploadStatus.State.READY)
                checkNotNull(status.fileId)
            }
            ids += ready
        }
        check(ids.distinct().size == 2 && repo.send(reply, messageKey) == ticket)
        val receipt = repo.messageReceipt(ticket, messageKey)
        check(receipt.fileIds.toSet() == ids.map(UUID::fromString).toSet())
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
            putString("runId", run)
            putString("draftFileKey", pendingFile.key)
            putString("receiptId", ticketKey)
            putString("ticketId", ticket.toString())
            putString("messageKey", messageKey)
            putString("messageId", checkNotNull(receipt.messageId).toString())
            putString("file1Id", ids.first())
            putString("file2Id", ids.last())
        })
    }

    @Test fun freshOwnerReadsLearnerReceipt() = runBlocking { ReceiptJourney.read(); Unit }
    @Test fun secondOwnerCannotReadLearnerReceipt() = runBlocking {
        ReceiptJourney.refused()
        val store = checkNotNull(ReceiptJourney.app.accountScopedStoreProvider.current())
        check(store.read("support-drafts", "isolation:" + ReceiptJourney.arg("runId")) == null)
        check(store.read("support-selected", ReceiptJourney.arg("draftFileKey")) == null)
    }
}
