package vn.unicom.thi360.feature.support

import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import retrofit2.HttpException
import retrofit2.Response
import vn.unicom.thi360.core.network.Thi360SessionStack
import vn.unicom.thi360.core.network.generated.api.EvidenceControllerApi
import vn.unicom.thi360.core.network.generated.api.MySupportControllerApi
import vn.unicom.thi360.core.network.generated.infrastructure.ApiClient
import vn.unicom.thi360.core.network.generated.model.*
import vn.unicom.thi360.core.network.supportEvidenceApi
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.storage.AccountScopedStoreProvider

/** A grant lives only in memory and belongs to one active session. Never restore it from a draft. */
internal class SupportRepository(
    private val api: MySupportControllerApi,
    private val evidence: EvidenceControllerApi,
    private val store: AccountScopedStore,
    private val current: () -> Boolean,
) {
    private val mutex = ledgerMutex
    private val unavailable = kotlinx.coroutines.flow.MutableStateFlow(false)
    private val knownCodes = ConcurrentHashMap<UUID, String>()

    /**
     * The server reported the channel closed on the last check. It does not block calls:
     * the next call that succeeds clears it, and drafts stay.
     */
    val closed: kotlinx.coroutines.flow.StateFlow<Boolean> = unavailable
    fun permitted() = current()
    private fun guard() { if (!permitted()) throw IOException("Support session unavailable") }

    private fun rememberCode(id: UUID?, code: String?) {
        val clean = normalizedTicketCode(code) ?: return
        if (id != null) knownCodes[id] = clean
    }

    fun cachedCode(id: UUID): String? = knownCodes[id]

    // A 401/403 refuses one call (a ticket, file, source or closed intake), not the account: drafts stay.
    // Account and session changes are detected by [current]; logout cleanup removes the account's data.
    private suspend fun <T> response(call: suspend () -> Response<T>): Response<T> {
        guard()
        val response = call()
        unavailable.value = false
        if (!permitted()) {
            (response.body() as? java.io.Closeable)?.close()
            response.errorBody()?.close()
            guard()
        }
        return response
    }

    private suspend fun <T> body(call: suspend () -> Response<T>): T {
        val result = response(call)
        if (!result.isSuccessful) throw HttpException(result)
        return result.body() ?: throw IOException("Missing response")
    }

    @kotlinx.serialization.Serializable
    data class TicketSummary(val items: List<TicketView>, val checkedAt: Long) {
        // Offline metadata remains readable even if a message has since expired.
        // Only include these fields; do not serialize message text or source references.
        fun offline() = copy(items = items.map { row -> TicketView(
            category = row.category, state = row.state, ticketId = row.ticketId,
            receivedAt = row.receivedAt, code = row.code,
            latestVisibleAt = row.latestVisibleAt, publicDeadlineAt = row.publicDeadlineAt,
        ) })
    }

    suspend fun ticketSummary(): Pair<TicketSummary, Boolean> {
        val codec = vn.unicom.thi360.core.network.generated.infrastructure.Serializer.kotlinxSerializationJson
        return try {
            val items = mutableListOf<TicketView>()
            var cursor: String? = null
            do {
                val page = body { api.listMySupportTickets(cursor) }
                page.items.forEach { rememberCode(it.ticketId, it.code) }
                items.addAll(page.items.map { it.copy(source = null, relatedTicketId = null) })
                cursor = page.nextCursor
            } while (cursor != null)
            val snapshot = TicketSummary(items, System.currentTimeMillis())
            guard()
            check(store.writeString(SUMMARY, "list", codec.encodeToString(snapshot.offline())))
            snapshot to false
        } catch (e: IOException) {
            guard()
            val cached = store.readString(SUMMARY, "list") ?: throw e
            val decoded = codec.decodeFromString<TicketSummary>(cached).offline()
            decoded.items.forEach { rememberCode(it.ticketId, it.code) }
            decoded to true
        } catch (e: HttpException) {
            if (e.code() == 404 || e.code() == 410) store.deleteNamespace(SUMMARY)
            throw e
        }
    }

    /** Re-checks a channel closed by [closed]; an open intake clears it. */
    suspend fun recheck() {
        val status = body { api.getMySupportIntakeState() }
        if (status.intakeAllowed != true) unavailable.value = true
    }

    suspend fun receipts(cursor: String? = null) = body { api.listMySupportReceipts(cursor) }.also { page ->
        page.items.forEach { rememberCode(it.ticketId, it.code) }
    }

    suspend fun messageReceipt(ticket: UUID, key: String) = body { api.getMySupportMessageReceipt(ticket, key) }
        .also { check(it.ticketId == ticket && it.messageKey == key) }

    suspend fun ticket(id: UUID) = body { api.getMySupportTicket(id) }.also {
        require(it.ticketId == id)
        rememberCode(it.ticketId, it.code)
    }

    suspend fun messages(id: UUID, cursor: String? = null) = body { api.listMySupportMessages(id, cursor) }
    suspend fun sources(category: CreateTicket.Category): List<SourceRef> {
        if (category == CreateTicket.Category.UNKNOWN_DEFAULT_OPEN_API) return emptyList()
        return body {
            api.listMySupportSources(MySupportControllerApi.KindListMySupportSources.valueOf(category.name))
        }.filter { it.kind.name == category.name }
    }

    private fun read(slot: String): SupportDraft? {
        guard()
        return store.readString(DRAFTS, slot)?.let { Json.decodeFromString<SupportDraft>(it) }
    }

    private fun save(slot: String, draft: SupportDraft): SupportDraft {
        guard()
        check(store.writeString(DRAFTS, slot, Json.encodeToString(draft)))
        return draft
    }

    suspend fun restore(slot: String, initial: SupportDraft): SupportDraft = mutex.withLock {
        read(slot) ?: save(slot, initial)
    }

    suspend fun edit(slot: String, key: String, change: (SupportDraft) -> SupportDraft) = mutex.withLock {
        val old = editable(slot, key)
        val next = change(old)
        require(next.key == key && next.ticket == old.ticket && next.related == old.related &&
            next.files == old.files && !next.checking && next.text.length <= 8000)
        save(slot, next)
    }

    private fun editable(slot: String, key: String): SupportDraft =
        checkNotNull(read(slot)).also { check(it.key == key && !it.checking && !it.retryOriginal) }

    suspend fun select(slot: String, key: String, name: String, open: () -> InputStream) = mutex.withLock {
        val draft = editable(slot, key)
        if (draft.files.size >= MAX_FILES) throw InvalidSupportFileException("Maximum files reached")
        val file = DraftFile(name = name.take(120))
        val bytes = open().use { it.readSelectedBytes() }
        guard()
        check(store.write(FILES, file.key, bytes))
        save(slot, draft.copy(files = draft.files + file))
    }

    suspend fun upload(slot: String, key: String, fileKey: String) = mutex.withLock {
        val draft = editable(slot, key)
        val file = draft.files.single { it.key == fileKey }
        fun replace(next: DraftFile) = save(slot, draft.copy(files = draft.files.map { if (it.key == fileKey) next else it }))
        val status = if (file.attempted) {
            val r = response { evidence.getMySupportUpload(key, fileKey) }
            if (r.code() == 404) { r.errorBody()?.close(); null }
            else if (r.isSuccessful) checkNotNull(r.body()) else throw HttpException(r)
        } else null
        val latest = status ?: run {
            replace(file.copy(attempted = true))
            val bytes = checkNotNull(store.existingFile(FILES, fileKey))
            body { evidence.putMySupportUpload(key, fileKey, bytes) }
        }
        replace(file.copy(attempted = true, fileId = latest.fileId.toString(), state = latest.state))
    }

    /**
     * Checks a PENDING file's status without holding [mutex] across the network call so typing is never blocked.
     * Merges only the file status back into the latest saved draft if the draft key and file still exist.
     */
    suspend fun pollFileStatus(slot: String, key: String, fileKey: String): SupportDraft? {
        val current = mutex.withLock {
            val draft = read(slot) ?: return null
            if (draft.key != key || draft.checking || draft.retryOriginal) return null
            val file = draft.files.find { it.key == fileKey } ?: return null
            if (file.state != SupportUploadStatus.State.PENDING) return draft
            file
        }
        val status = if (current.attempted) {
            val r = response { evidence.getMySupportUpload(key, fileKey) }
            if (r.code() == 404) { r.errorBody()?.close(); return null }
            else if (r.isSuccessful) checkNotNull(r.body()) else throw HttpException(r)
        } else return null
        return mutex.withLock {
            val latest = read(slot) ?: return null
            if (latest.key != key || latest.checking || latest.retryOriginal) return null
            if (latest.files.none { it.key == fileKey }) return latest
            save(slot, latest.copy(files = latest.files.map {
                if (it.key == fileKey) it.copy(attempted = true, fileId = status.fileId.toString(), state = status.state) else it
            }))
        }
    }

    suspend fun remove(slot: String, key: String, fileKey: String) = mutex.withLock {
        val draft = editable(slot, key)
        val file = draft.files.single { it.key == fileKey }
        if (file.attempted) {
            val result = response { evidence.removeMySupportUpload(key, fileKey) }
            if (!result.isSuccessful && result.code() != 404) throw HttpException(result)
            guard()
        }
        val updated = save(slot, draft.copy(files = draft.files - file))
        store.delete(FILES, fileKey)
        updated
    }

    suspend fun discard(slot: String, key: String, initial: SupportDraft): SupportDraft = mutex.withLock {
        val draft = editable(slot, key)
        for (file in draft.files) {
            if (file.attempted) {
                val result = response { evidence.removeMySupportUpload(key, file.key) }
                if (!result.isSuccessful && result.code() != 404) throw HttpException(result)
                guard()
            }
        }
        clear(slot, draft)
        save(slot, initial)
    }

    private suspend fun recorded(draft: SupportDraft): UUID? {
        val ticket = draft.ticket?.let(UUID::fromString)
        return if (ticket == null) {
            val receipt = body { api.getMySupportReceipt(draft.key) }
            check(receipt.requestKey == draft.key)
            rememberCode(receipt.ticketId, receipt.code)
            if (receipt.result == TicketReceipt.Result.RECORDED) checkNotNull(receipt.ticketId) else null
        } else {
            val receipt = messageReceipt(ticket, draft.key)
            if (receipt.result == MessageReceipt.Result.RECORDED) { checkNotNull(receipt.messageId); ticket } else null
        }
    }

    suspend fun reconcile(slot: String, key: String): UUID? = mutex.withLock {
        val draft = checkNotNull(read(slot))
        check(draft.key == key && draft.checking)
        val id = recorded(draft)
        if (id == null) save(slot, draft.copy(checking = false, retryOriginal = true)) else clear(slot, draft)
        id
    }

    suspend fun send(slot: String, key: String): UUID = mutex.withLock {
        val draft = checkNotNull(read(slot))
        check(draft.key == key && !draft.checking)
        require(draft.ready)
        val source = draft.source?.let { id ->
            sources(draft.category).find { it.id.toString() == id }
                ?: if (draft.category == CreateTicket.Category.AI) {
                    SourceRef(kind = SourceRef.Kind.AI, id = UUID.fromString(id))
                } else {
                    throw NoSuchElementException("Support source not found: $id")
                }
        }
        val ids = draft.files.map { UUID.fromString(it.fileId) }
        val ticket = draft.ticket?.let(UUID::fromString)
        save(slot, draft.copy(checking = true))
        val received = try {
            if (ticket == null) {
                val r = body { api.createSupportTicket(CreateTicket(category = draft.category, description = draft.text,
                    requestKey = key, relatedTicketId = draft.related?.let(UUID::fromString), source = source, fileIds = ids)) }
                check(r.result == TicketReceipt.Result.RECORDED && r.requestKey == key)
                rememberCode(r.ticketId, r.code)
                checkNotNull(r.ticketId)
            } else {
                val r = body { api.addMySupportMessage(ticket, AddMessage(messageKey = key, text = draft.text, fileIds = ids)) }
                check(r.result == MessageReceipt.Result.RECORDED && r.messageKey == key && r.ticketId == ticket && r.messageId != null)
                ticket
            }
        } catch (rejected: HttpException) {
            // Only a refusal the receipt confirms as unrecorded hands the draft back for editing.
            // Network, 5xx and unverified outcomes stay checking and resend the original payload.
            if (!refuses(rejected.code())) throw rejected
            recorded(draft) ?: run {
                save(slot, draft.copy(checking = false, retryOriginal = false))
                throw rejected
            }
        }
        clear(slot, draft)
        received
    }

    private fun clear(slot: String, draft: SupportDraft) {
        guard()
        draft.files.forEach { store.delete(FILES, it.key) }
        store.delete(DRAFTS, slot)
    }

    suspend fun readVisibleFile(file: VisibleFile): ByteArray {
        val head = response { evidence.headMySupportFile(file.id) }
        if (!head.isSuccessful) throw HttpException(head)
        val bytes = body { evidence.getMySupportFile(file.id) }.use { it.byteStream().readSelectedBytes() }
        guard()
        return bytes
    }

    companion object {
        private val ledgerMutex = Mutex()
        private const val SUMMARY = "support-summary"
        private const val DRAFTS = "support-drafts"
        private const val FILES = "support-selected"

        /** A definite refusal of the payload. Auth (401), timeout (408) and rate limiting (429) stay retryable. */
        internal fun refuses(status: Int) = status in 400..499 && status !in setOf(401, 408, 429)

        suspend fun openForCurrentSession(stack: Thi360SessionStack, stores: AccountScopedStoreProvider): SupportRepository? {
            val session = stack.sessionManager
            val owner = session.currentAccountIdOrNull() ?: return null
            val generation = session.sessionGeneration.value
            if (session.state.value !is SessionState.Active) return null
            // Offline, the cached ticket summary stays readable; a reachable server decides whether intake is open.
            val status = try {
                stack.authenticatedService(MySupportControllerApi::class.java).getMySupportIntakeState()
            } catch (_: IOException) { null }
            if (status != null && !status.isSuccessful) { status.errorBody()?.close(); return null }
            if (status != null && status.body()?.intakeAllowed != true) return null
            return forSession(stack, stores) {
                owner == session.currentAccountIdOrNull() && generation == session.sessionGeneration.value
            }
        }

        /** Each request carries the session's current token; a 401 goes through the normal refresh. */
        fun forSession(stack: Thi360SessionStack, stores: AccountScopedStoreProvider, granted: () -> Boolean): SupportRepository? {
            val session = stack.sessionManager
            val store = stores.current() ?: return null
            val generation = session.sessionGeneration.value
            val active = { granted() && session.state.value is SessionState.Active &&
                session.currentAccountIdOrNull() == store.accountId && session.sessionGeneration.value == generation }
            if (!active()) return null
            val client = stack.authenticatedOkHttpClient.newBuilder()
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .addInterceptor { chain ->
                    if (!active()) throw IOException("Support session changed")
                    chain.proceed(chain.request())
                }.build()
            val api = ApiClient(baseUrl = stack.baseUrl, callFactory = client).createService(MySupportControllerApi::class.java)
            return SupportRepository(api, stack.supportEvidenceApi(client), store, active)
        }
    }
}
