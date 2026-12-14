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
    const val ACTION_OPEN_NOTIFICATION_PREFIX: String = "vn.unicom.thi360.action.OPEN_NOTIFICATION."

    private const val MAX_TRACKED_REQUEST_CODES: Int = 512

    private val requestCodeLock = Any()
    private val requestCodesByNotificationId = object : LinkedHashMap<String, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>): Boolean =
            size > MAX_TRACKED_REQUEST_CODES
    }
    private var nextRequestCode: Int = 1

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

    fun notificationTapAction(notificationId: String): String =
        "$ACTION_OPEN_NOTIFICATION_PREFIX$notificationId"

    fun extractNotificationId(intent: Intent?): UUID? {
        val raw = intent?.extras?.getString(EXTRA_NOTIFICATION_ID)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        return runCatching { UUID.fromString(raw) }.getOrNull()
    }

    fun requestCodeFor(notificationId: String): Int = synchronized(requestCodeLock) {
        requestCodesByNotificationId.getOrPut(notificationId) {
            val allocated = nextRequestCode
            nextRequestCode = if (nextRequestCode == Int.MAX_VALUE) 1 else nextRequestCode + 1
            allocated
        }
    }
}
