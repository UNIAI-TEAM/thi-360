package vn.unicom.thi360.feature.support

import android.os.Bundle
import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The host drops exactly one ticket response, stops the app, and counts rows independently. */
class SupportRecoveryInstrumentedTest {
    @Test fun interruptSubmission() = runBlocking {
        val repo = ReceiptJourney.session(ReceiptJourney.id("ownerId"))
        val marker = ReceiptJourney.id("runId").toString()
        val slot = "recovery:$marker"
        val draft = repo.restore(slot, SupportDraft())
        check(draft.text.isEmpty() && !draft.checking)
        repo.edit(slot, draft.key) { it.copy(text = marker) }
        try {
            repo.send(slot, draft.key)
            error("Relay did not interrupt the request")
        } catch (_: IOException) {
            val saved = repo.restore(slot, SupportDraft())
            check(saved.key == draft.key && saved.text == marker && saved.checking)
        }
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
            putString("priorPid", Process.myPid().toString())
            putString("receiptId", draft.key)
        })
    }

    @Test fun recoverOriginalSubmission() = runBlocking {
        check(Process.myPid() != ReceiptJourney.arg("priorPid").toInt())
        val repo = ReceiptJourney.session(ReceiptJourney.id("ownerId"))
        val marker = ReceiptJourney.id("runId").toString()
        val slot = "recovery:$marker"
        val key = ReceiptJourney.id("receiptId").toString()
        val saved = repo.restore(slot, SupportDraft())
        check(saved.key == key && saved.text == marker && saved.checking)
        val recorded = repo.reconcile(slot, key)
        val ticket = when (ReceiptJourney.arg("faultPhase")) {
            "afterCommit" -> checkNotNull(recorded)
            "beforeForward" -> {
                check(recorded == null)
                val pending = repo.restore(slot, SupportDraft())
                check(pending.key == key && !pending.checking && pending.retryOriginal)
                repo.send(slot, key)
            }
            else -> error("Unknown interruption point")
        }
        val receipt = repo.receipts().items.single { it.requestKey == key }
        check(receipt.ticketId == ticket && repo.ticket(ticket).ticketId == ticket)
        check(repo.messages(ticket).items.count { it.text == marker } == 1)
    }
}
