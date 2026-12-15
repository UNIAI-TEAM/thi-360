package vn.unicom.thi360.feature.support

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.serialization.Serializable
import retrofit2.HttpException
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.CreateTicket
import vn.unicom.thi360.core.network.generated.model.SupportUploadStatus
import vn.unicom.thi360.core.network.generated.model.TicketView

@Serializable
internal data class DraftFile(
    val key: String = UUID.randomUUID().toString(),
    val name: String,
    val fileId: String? = null,
    val state: SupportUploadStatus.State? = null,
    val attempted: Boolean = false,
)

@Serializable
internal data class SupportDraft(
    val key: String = UUID.randomUUID().toString(),
    val ticket: String? = null,
    val related: String? = null,
    val category: CreateTicket.Category = CreateTicket.Category.OTHER,
    val source: String? = null,
    val text: String = "",
    val files: List<DraftFile> = emptyList(),
    val checking: Boolean = false,
    val retryOriginal: Boolean = false,
) {
    fun changeCategory(next: CreateTicket.Category) = if (next == category) this else copy(category = next, source = null)
    val ready: Boolean get() = text.isNotBlank() && text.length <= 8000 &&
        (category != CreateTicket.Category.AI || source != null) &&
        files.all { it.fileId != null && it.state == SupportUploadStatus.State.READY }
}

internal const val MAX_FILES = 3
internal const val MAX_BYTES = 10 * 1024 * 1024

internal val PENDING_POLL_DELAYS_MS = longArrayOf(1_500L, 3_000L, 5_000L, 8_000L)

internal class InvalidSupportFileException(message: String) : IllegalArgumentException(message)

internal enum class SupportStatusTone {
    SUCCESS,
    INFO,
    NEUTRAL,
    DANGER,
}

internal enum class SupportFileErrorKind {
    INVALID_FILE,
    UPLOAD_FAILED,
    CLOSED,
}

internal fun normalizedTicketCode(code: String?): String? =
    code?.trim()?.takeIf { it.isNotEmpty() }

internal fun attachmentTone(state: SupportUploadStatus.State?): SupportStatusTone = when (state) {
    SupportUploadStatus.State.READY -> SupportStatusTone.SUCCESS
    SupportUploadStatus.State.PENDING -> SupportStatusTone.INFO
    SupportUploadStatus.State.UNKNOWN_DEFAULT_OPEN_API,
    null,
    -> SupportStatusTone.NEUTRAL
    SupportUploadStatus.State.REJECTED,
    SupportUploadStatus.State.QUARANTINED,
    SupportUploadStatus.State.REVOKED,
    -> SupportStatusTone.DANGER
}

internal fun attachmentToneByWireState(state: String?): SupportStatusTone = when (state?.uppercase()) {
    "READY" -> SupportStatusTone.SUCCESS
    "PENDING" -> SupportStatusTone.INFO
    null, "", "UNKNOWN" -> SupportStatusTone.NEUTRAL
    "REJECTED", "QUARANTINED", "REVOKED" -> SupportStatusTone.DANGER
    else -> SupportStatusTone.NEUTRAL
}

internal fun attachmentLabelRes(state: SupportUploadStatus.State?): Int = when (state) {
    SupportUploadStatus.State.READY -> R.string.support_ready
    SupportUploadStatus.State.PENDING -> R.string.support_scanning
    null -> R.string.support_file_unknown
    SupportUploadStatus.State.UNKNOWN_DEFAULT_OPEN_API -> R.string.unknown_update_app_to_view
    SupportUploadStatus.State.REJECTED -> R.string.support_file_rejected
    SupportUploadStatus.State.QUARANTINED -> R.string.support_file_quarantined
    SupportUploadStatus.State.REVOKED -> R.string.support_file_revoked
}

internal fun ticketStateTone(state: TicketView.State): SupportStatusTone = when (state) {
    TicketView.State.NEW -> SupportStatusTone.NEUTRAL
    TicketView.State.IN_PROGRESS -> SupportStatusTone.INFO
    TicketView.State.RESOLVED -> SupportStatusTone.SUCCESS
    TicketView.State.UNKNOWN_DEFAULT_OPEN_API -> SupportStatusTone.NEUTRAL
}

internal fun classifyFileError(error: Throwable): SupportFileErrorKind = when (error) {
    is InvalidSupportFileException -> SupportFileErrorKind.INVALID_FILE
    is IllegalArgumentException -> SupportFileErrorKind.INVALID_FILE
    is HttpException -> when (error.code()) {
        413, 415 -> SupportFileErrorKind.INVALID_FILE
        403 -> SupportFileErrorKind.CLOSED
        else -> SupportFileErrorKind.UPLOAD_FAILED
    }
    is IOException -> if (error.message == "Unsupported evidence format") {
        SupportFileErrorKind.INVALID_FILE
    } else {
        SupportFileErrorKind.UPLOAD_FAILED
    }
    else -> SupportFileErrorKind.UPLOAD_FAILED
}

internal fun InputStream.readSelectedBytes(): ByteArray {
    val output = ByteArrayOutputStream()
    val chunk = ByteArray(8192)
    while (true) {
        val count = read(chunk)
        if (count < 0) break
        if (output.size() + count > MAX_BYTES) {
            throw InvalidSupportFileException("File exceeds maximum size")
        }
        output.write(chunk, 0, count)
    }
    if (output.size() == 0) {
        throw InvalidSupportFileException("File is empty")
    }
    return output.toByteArray()
}
