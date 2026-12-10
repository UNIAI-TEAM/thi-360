package vn.unicom.thi360.feature.support

import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import retrofit2.HttpException
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.network.generated.model.MessageReceipt
import vn.unicom.thi360.core.network.generated.model.TicketReceipt
import vn.unicom.thi360.core.network.generated.model.VisibleFile
import vn.unicom.thi360.core.session.AppSessionContainer

internal object ReceiptJourney {
    val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Thi360Application
    fun arg(name: String): String = requireNotNull(InstrumentationRegistry.getArguments().getString(name)) { "Missing argument: $name" }
    fun id(name: String): UUID = UUID.fromString(arg(name))

    suspend fun session(owner: UUID): SupportRepository {
        val stack = AppSessionContainer.get(app)
        check(stack.baseUrl.trimEnd('/') == arg("apiBaseUrl").trimEnd('/'))
        check(stack.sessionManager.currentAccountIdOrNull() == owner.toString())
        return checkNotNull(SupportRepository.openForCurrentSession(stack, app.accountScopedStoreProvider))
    }

    suspend fun read(): String {
        val repo = session(id("ownerId"))
        val ticket = id("ticketId")
        val receipt = repo.receipts().items.single { it.requestKey == arg("receiptId") }
        check(receipt.result == TicketReceipt.Result.RECORDED && receipt.ticketId == ticket)
        val detail = repo.ticket(ticket)
        check(detail.ticketId == ticket)
        val code = checkNotNull(normalizedTicketCode(detail.code ?: receipt.code)) { "Missing short code on ticket" }
        check(code.startsWith("HT"))
        val reply = repo.messageReceipt(ticket, arg("messageKey"))
        check(reply.result == MessageReceipt.Result.RECORDED && reply.messageId == id("messageId"))
        val files = setOf(id("file1Id"), id("file2Id"))
        check(files.size == 2 && reply.fileIds.size == 2 && reply.fileIds.toSet() == files)
        val message = repo.messages(ticket).items.single { it.messageId == reply.messageId }
        check(message.text == "Reply " + arg("runId"))
        check(message.files.size == 2 && message.files.map { it.id }.toSet() == files)
        val fixtures = listOf("sample.pdf", "sample.png").map { name ->
            InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { it.readBytes() }
        }.toMutableList()
        for (file in message.files) {
            val bytes = repo.readVisibleFile(file)
            fixtures.removeAt(fixtures.indexOfFirst { it.contentEquals(bytes) }.also { check(it >= 0) })
        }
        check(fixtures.isEmpty())
        return code
    }

    suspend fun refused() {
        val owner = id("secondOwnerId")
        check(owner != id("ownerId"))
        val repo = session(owner)
        val ticket = id("ticketId")
        check(repo.receipts().items.none { it.requestKey == arg("receiptId") || it.ticketId == ticket })
        suspend fun missing(call: suspend () -> Unit) {
            try { call() } catch (e: HttpException) {
                try { check(e.code() == 404) } finally { e.response()?.errorBody()?.close() }
                return
            }
            error("Other learner could read a fixture resource")
        }
        missing { repo.ticket(ticket) }; missing { repo.messages(ticket) }
        missing { repo.messageReceipt(ticket, arg("messageKey")) }
        for (key in listOf("file1Id", "file2Id")) missing { repo.readVisibleFile(VisibleFile(id(key), key)) }
    }
}
