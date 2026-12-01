package vn.unicom.thi360.feature.myexams

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

enum class MoreExamsOpenResult {
    Opened,
    Offline,
    OpenFailed,
}

object MoreExamsLink {
    private const val EXAMS_FRAGMENT = "/#exams"

    fun url(webBaseUrl: String): String = webBaseUrl.trimEnd('/') + EXAMS_FRAGMENT

    fun open(context: Context, webBaseUrl: String, online: Boolean): MoreExamsOpenResult {
        if (!online) return MoreExamsOpenResult.Offline
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url(webBaseUrl)))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            MoreExamsOpenResult.Opened
        } catch (_: ActivityNotFoundException) {
            MoreExamsOpenResult.OpenFailed
        }
    }
}
