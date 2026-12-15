package vn.unicom.thi360.core.appupdate

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

fun interface StoreLauncher {
    fun openStore(): Boolean
}

class AndroidStoreLauncher(
    private val context: Context,
    private val applicationId: String = RELEASE_APPLICATION_ID,
) : StoreLauncher {

    override fun openStore(): Boolean {
        val marketIntent = buildIntent(marketUri(applicationId))
        return try {
            context.startActivity(marketIntent)
            true
        } catch (_: ActivityNotFoundException) {
            try {
                context.startActivity(buildIntent(httpsUri(applicationId)))
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
        }
    }

    private fun buildIntent(uri: Uri): Intent = Intent(Intent.ACTION_VIEW, uri).apply {
        if (context !is Activity) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    companion object {
        // Always point to the release Google Play listing regardless of build flavor/type.
        const val RELEASE_APPLICATION_ID: String = "vn.unicom.thi360"

        fun marketUri(applicationId: String = RELEASE_APPLICATION_ID): Uri =
            Uri.parse("market://details?id=$applicationId")

        fun httpsUri(applicationId: String = RELEASE_APPLICATION_ID): Uri =
            Uri.parse("https://play.google.com/store/apps/details?id=$applicationId")
    }
}
