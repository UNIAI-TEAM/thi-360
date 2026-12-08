package vn.unicom.thi360.feature.support

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID
import kotlinx.serialization.Serializable
import vn.unicom.thi360.core.network.generated.model.CreateTicket
import vn.unicom.thi360.core.network.generated.model.SupportUploadStatus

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

internal fun InputStream.readSelectedBytes(): ByteArray {
    val output = ByteArrayOutputStream()
    val chunk = ByteArray(8192)
    while (true) {
        val count = read(chunk)
        if (count < 0) break
        require(output.size() + count <= MAX_BYTES)
        output.write(chunk, 0, count)
    }
    require(output.size() > 0)
    return output.toByteArray()
}
