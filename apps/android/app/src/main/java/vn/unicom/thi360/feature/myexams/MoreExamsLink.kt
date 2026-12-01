package vn.unicom.thi360.feature.myexams

import android.content.Context

enum class MoreExamsOpenResult {
    Opened,
    Offline,
    OpenFailed,
}

@Suppress("UNUSED_PARAMETER")
object MoreExamsLink {
    fun url(webBaseUrl: String): String = ""

    fun open(context: Context, webBaseUrl: String, online: Boolean): MoreExamsOpenResult =
        MoreExamsOpenResult.Opened
}
