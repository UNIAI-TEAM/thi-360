package vn.unicom.thi360.core.push

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import vn.unicom.thi360.MainActivity
import vn.unicom.thi360.R
import vn.unicom.thi360.Thi360Application

class ForegroundPushHandler(
    private val context: Context,
    private val onRefreshUnreadCount: () -> Unit,
    private val canPostBanner: () -> Boolean = { defaultCanPostBanner(context) },
    private val requestCodeAllocator: NotificationRequestCodeAllocator =
        PushNotificationChannel.requestCodeAllocator(context),
) {
    @SuppressLint("MissingPermission")
    fun handleMessage(
        notificationId: String?,
        kind: String?,
        title: String?,
        body: String?,
    ) {
        onRefreshUnreadCount()

        val cleanId = notificationId?.trim().orEmpty()
        val displayTitle = title?.trim().orEmpty()
        val displayBody = body?.trim().orEmpty()
        if (cleanId.isEmpty() || (displayTitle.isEmpty() && displayBody.isEmpty())) {
            return
        }
        if (!canPostBanner()) {
            return
        }

        val requestCode = requestCodeAllocator.requestCodeFor(cleanId) ?: return

        PushNotificationChannel.ensureCreated(context)
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            action = PushNotificationChannel.notificationTapAction(cleanId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(PushNotificationChannel.EXTRA_NOTIFICATION_ID, cleanId)
            if (!kind.isNullOrBlank()) {
                putExtra(PushNotificationChannel.EXTRA_NOTIFICATION_KIND, kind.trim())
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            requestCode,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, PushNotificationChannel.CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(displayTitle.ifEmpty { context.getString(R.string.app_name) })
            .setContentText(displayBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(displayBody))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(
                cleanId,
                PushNotificationChannel.NOTIFICATION_ID_ZERO,
                notification,
            )
        }
    }

    companion object {
        fun defaultCanPostBanner(context: Context): Boolean {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                return false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                return ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
            }
            return true
        }
    }
}

class Thi360MessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val app = application as? Thi360Application ?: return
        serviceScope.launch {
            app.pushRuntime.onNewToken(token)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val app = application as? Thi360Application
        val handler = ForegroundPushHandler(
            context = applicationContext,
            onRefreshUnreadCount = {
                app?.pushRuntime?.notifyForegroundPushReceived()
            },
        )
        handler.handleMessage(
            notificationId = message.data[PushNotificationChannel.EXTRA_NOTIFICATION_ID],
            kind = message.data[PushNotificationChannel.EXTRA_NOTIFICATION_KIND],
            title = message.notification?.title ?: message.data["title"],
            body = message.notification?.body ?: message.data["body"],
        )
    }
}
