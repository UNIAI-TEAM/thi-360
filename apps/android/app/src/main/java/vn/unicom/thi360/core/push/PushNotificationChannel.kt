package vn.unicom.thi360.core.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import java.util.UUID
import vn.unicom.thi360.R

object PushNotificationChannel {
    const val CHANNEL_ID: String = "thi360_notifications"
    const val NOTIFICATION_ID_ZERO: Int = 0
    const val EXTRA_NOTIFICATION_ID: String = "notificationId"
    const val EXTRA_NOTIFICATION_KIND: String = "kind"

    fun ensureCreated(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.push_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.push_channel_description)
        }
        manager.createNotificationChannel(channel)
    }

    fun extractNotificationId(intent: Intent?): UUID? {
        val raw = intent?.extras?.getString(EXTRA_NOTIFICATION_ID)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        return runCatching { UUID.fromString(raw) }.getOrNull()
    }

    fun requestCodeFor(notificationId: String): Int =
        notificationId.hashCode() and 0x7FFFFFFF
}
