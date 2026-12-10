package vn.unicom.thi360.feature.support

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.VisibleFile
import vn.unicom.thi360.core.ui.ContrastAwareBitmapImage
import vn.unicom.thi360.core.ui.Thi360TextButton
import vn.unicom.thi360.core.ui.thi360DialogEnter

@Composable
internal fun SupportFileView(repo: SupportRepository, file: VisibleFile) {
    var page by remember(repo, file.id) { mutableIntStateOf(-1) }
    Thi360TextButton({ page = 0 }) { Text(file.name) }
    if (page < 0) return
    val dir = LocalContext.current.cacheDir
    // One download per opening; every page renders from the same bytes.
    var bytes by remember(repo, file.id) { mutableStateOf<ByteArray?>(null) }
    var preview by remember(page) { mutableStateOf<Pair<Bitmap, Int>?>(null) }
    var failed by remember(page) { mutableStateOf(false) }
    LaunchedEffect(repo, file.id, page) {
        try {
            val content = bytes ?: withContext(Dispatchers.IO) { repo.readVisibleFile(file) }.also { bytes = it }
            val result = withContext(Dispatchers.IO) { renderPage(dir, content, page) }
            if (repo.permitted()) preview = result else { page = -1; bytes = null }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    val dismiss = { page = -1; bytes = null }
    AlertDialog(onDismissRequest = dismiss, modifier = Modifier.thi360DialogEnter(), text = {
        val image = preview
        if (image != null && repo.permitted()) {
            ContrastAwareBitmapImage(
                bitmap = image.first,
                cacheKey = "support:${file.id}:$page",
                contentDescription = file.name,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        else Text(stringResource(if (failed) R.string.support_error else R.string.common_loading))
    }, confirmButton = { SupportAction(R.string.common_close, click = dismiss) },
        dismissButton = {
            if (page + 1 < (preview?.second ?: 0)) SupportAction(R.string.support_next_page) { page++ }
        })
}

private fun renderPage(dir: File, bytes: ByteArray, page: Int): Pair<Bitmap, Int> {
    if (!bytes.take(5).toByteArray().contentEquals("%PDF-".toByteArray())) {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        require(opts.outWidth > 0 && opts.outHeight > 0)
        opts.inJustDecodeBounds = false
        opts.inSampleSize = 1
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 1600) opts.inSampleSize *= 2
        return checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)) to 1
    }
    // PdfRenderer needs a seekable descriptor. Unlink before writing any document bytes.
    val temp = File.createTempFile("support-", ".pdf", dir)
    val fd = try { ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_WRITE) } finally { check(temp.delete()) }
    fd.use {
        ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(it.fileDescriptor)).use { out -> out.write(bytes) }
        PdfRenderer(ParcelFileDescriptor.dup(it.fileDescriptor)).use { pdf ->
            pdf.openPage(page).use { p ->
                val scale = 1200f / maxOf(1, p.width, p.height)
                val bitmap = Bitmap.createBitmap(maxOf(1, (p.width * scale).toInt()), maxOf(1, (p.height * scale).toInt()), Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.WHITE)
                p.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return bitmap to pdf.pageCount
            }
        }
    }
}
