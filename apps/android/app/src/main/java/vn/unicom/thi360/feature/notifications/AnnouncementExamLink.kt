package vn.unicom.thi360.feature.notifications

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

fun interface ExternalBrowserOpener {
    fun open(url: String): Boolean
}

class AndroidExternalBrowserOpener(
    private val context: Context,
) : ExternalBrowserOpener {
    override fun open(url: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}

object AnnouncementExamLink {
    fun buildUrl(webBaseUrl: String, code: String): String {
        val encodedCode = URLEncoder.encode(code, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return "${webBaseUrl.trimEnd('/')}/exams/$encodedCode"
    }
}
