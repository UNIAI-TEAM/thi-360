package vn.unicom.thi360.core.push

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import vn.unicom.thi360.R
import vn.unicom.thi360.Thi360Application

@RunWith(RobolectricTestRunner::class)
class Thi360MessagingServiceTest {

    private lateinit var app: Thi360Application
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        notificationManager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancelAll()
        PushNotificationChannel.ensureCreated(app)
    }

    @Test
    fun foregroundMessageReplacesExistingSdkNotificationWithSameTagAndIdZero() {
        val id1 = UUID.randomUUID().toString()
        val sdkBanner = NotificationCompat.Builder(app, PushNotificationChannel.CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Old SDK title")
            .setContentText("Old SDK body")
            .build()
        notificationManager.notify(id1, PushNotificationChannel.NOTIFICATION_ID_ZERO, sdkBanner)

        val refreshCalls = AtomicInteger(0)
        val handler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = { refreshCalls.incrementAndGet() },
            canPostBanner = { true },
        )

        handler.handleMessage(
            notificationId = id1,
            kind = "ESSAY_GRADED",
            title = "Đã có điểm bài tự luận",
            body = "Đề thi thử ĐGNL HSA số 1",
        )

        val shadowNm = Shadows.shadowOf(notificationManager)
        assertEquals("Same (notificationId, 0) must replace existing SDK banner", 1, shadowNm.size())
        val active = shadowNm.getNotification(id1, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        assertNotNull(active)
        assertEquals("Đã có điểm bài tự luận", active.extras.getCharSequence(NotificationCompat.EXTRA_TITLE))
        assertEquals("Đề thi thử ĐGNL HSA số 1", active.extras.getCharSequence(NotificationCompat.EXTRA_TEXT))
        assertEquals(1, refreshCalls.get())
    }

    @Test
    fun distinctNotificationIdsProduceSeparateNotificationsWithDistinctPendingIntentExtras() {
        val id1 = UUID.randomUUID().toString()
        val id2 = UUID.randomUUID().toString()
        val refreshCalls = AtomicInteger(0)
        val handler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = { refreshCalls.incrementAndGet() },
            canPostBanner = { true },
        )

        handler.handleMessage(
            notificationId = id1,
            kind = "ESSAY_GRADED",
            title = "Tiêu đề 1",
            body = "Nội dung 1",
        )
        handler.handleMessage(
            notificationId = id2,
            kind = "ANNOUNCEMENT",
            title = "Tiêu đề 2",
            body = "Nội dung 2",
        )

        val shadowNm = Shadows.shadowOf(notificationManager)
        assertEquals(2, shadowNm.size())

        val n1 = shadowNm.getNotification(id1, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        val n2 = shadowNm.getNotification(id2, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        assertNotNull(n1)
        assertNotNull(n2)

        val intent1 = Shadows.shadowOf(n1.contentIntent).savedIntent
        val intent2 = Shadows.shadowOf(n2.contentIntent).savedIntent
        assertEquals(id1, intent1.getStringExtra(PushNotificationChannel.EXTRA_NOTIFICATION_ID))
        assertEquals("ESSAY_GRADED", intent1.getStringExtra(PushNotificationChannel.EXTRA_NOTIFICATION_KIND))
        assertEquals(id2, intent2.getStringExtra(PushNotificationChannel.EXTRA_NOTIFICATION_ID))
        assertEquals("ANNOUNCEMENT", intent2.getStringExtra(PushNotificationChannel.EXTRA_NOTIFICATION_KIND))
        assertEquals(2, refreshCalls.get())
    }

    @Test
    fun blockedBannerStillRefreshesUnreadCountImmediately() {
        val id1 = UUID.randomUUID().toString()
        val refreshCalls = AtomicInteger(0)
        val handler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = { refreshCalls.incrementAndGet() },
            canPostBanner = { false },
        )

        handler.handleMessage(
            notificationId = id1,
            kind = "ANNOUNCEMENT",
            title = "Tin mới",
            body = "Nội dung",
        )

        val shadowNm = Shadows.shadowOf(notificationManager)
        assertEquals(0, shadowNm.size())
        assertNull(shadowNm.getNotification(id1, PushNotificationChannel.NOTIFICATION_ID_ZERO))
        assertEquals("Unread count must refresh even when banner is blocked", 1, refreshCalls.get())
    }

    @Test
    fun hashCollidingNotificationIdsKeepDistinctPendingIntentsAndRequestCodes() {
        val id1 = "7b889da8-6fa3-48b0-83e6-b41f1c879fa9"
        val id2 = "46fdfe1d-b7a6-465a-841d-ee2308681ae1"
        assertEquals(id1.hashCode() and 0x7FFFFFFF, id2.hashCode() and 0x7FFFFFFF)

        val handler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = {},
            canPostBanner = { true },
        )

        handler.handleMessage(
            notificationId = id1,
            kind = "ESSAY_GRADED",
            title = "Thông báo va chạm 1",
            body = "Nội dung 1",
        )
        handler.handleMessage(
            notificationId = id2,
            kind = "ANNOUNCEMENT",
            title = "Thông báo va chạm 2",
            body = "Nội dung 2",
        )

        val shadowNm = Shadows.shadowOf(notificationManager)
        assertEquals(2, shadowNm.size())
        val n1 = shadowNm.getNotification(id1, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        val n2 = shadowNm.getNotification(id2, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        assertNotNull(n1)
        assertNotNull(n2)

        val pi1 = Shadows.shadowOf(n1.contentIntent)
        val pi2 = Shadows.shadowOf(n2.contentIntent)
        assertEquals(id1, pi1.savedIntent.getStringExtra(PushNotificationChannel.EXTRA_NOTIFICATION_ID))
        assertEquals(id2, pi2.savedIntent.getStringExtra(PushNotificationChannel.EXTRA_NOTIFICATION_ID))
        org.junit.Assert.assertNotEquals(
            "Colliding UUIDs must not share the same PendingIntent",
            n1.contentIntent,
            n2.contentIntent,
        )
        org.junit.Assert.assertNotEquals(
            "Active notifications must use distinct PendingIntent requestCodes",
            pi1.requestCode,
            pi2.requestCode,
        )
        org.junit.Assert.assertFalse(
            "Launch intents for distinct notifications must not filterEquals each other",
            pi1.savedIntent.filterEquals(pi2.savedIntent),
        )
    }

    @Test
    fun recreatedAllocatorWithSamePrefsKeepsDistinctRequestCodesAcrossProcessRestartWithoutPersistingContent() {
        val idA = UUID.fromString("00000000-0000-4000-8000-000000002001").toString()
        val idB = UUID.fromString("00000000-0000-4000-8000-000000002002").toString()
        val sharedPrefs = app.getSharedPreferences("test_request_code_restart", Context.MODE_PRIVATE)
        sharedPrefs.edit().clear().commit()

        val firstProcessHandler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = {},
            canPostBanner = { true },
            requestCodeAllocator = NotificationRequestCodeAllocator(sharedPrefs),
        )
        firstProcessHandler.handleMessage(
            notificationId = idA,
            kind = "ESSAY_GRADED",
            title = "Thông báo trước khi đóng tiến trình",
            body = "Nội dung nhạy cảm A",
        )

        val secondProcessHandler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = {},
            canPostBanner = { true },
            requestCodeAllocator = NotificationRequestCodeAllocator(sharedPrefs),
        )
        secondProcessHandler.handleMessage(
            notificationId = idB,
            kind = "ANNOUNCEMENT",
            title = "Thông báo sau khi dựng lại tiến trình",
            body = "Nội dung nhạy cảm B",
        )

        val shadowNm = Shadows.shadowOf(notificationManager)
        assertEquals(2, shadowNm.size())
        val nA = shadowNm.getNotification(idA, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        val nB = shadowNm.getNotification(idB, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        assertNotNull(nA)
        assertNotNull(nB)

        val piA = Shadows.shadowOf(nA.contentIntent)
        val piB = Shadows.shadowOf(nB.contentIntent)
        org.junit.Assert.assertNotEquals(
            "Active tray notifications across process recreation must not reuse the same requestCode",
            piA.requestCode,
            piB.requestCode,
        )
        org.junit.Assert.assertNotEquals(nA.contentIntent, nB.contentIntent)
        org.junit.Assert.assertFalse(piA.savedIntent.filterEquals(piB.savedIntent))
        assertEquals(idA, piA.savedIntent.getStringExtra(PushNotificationChannel.EXTRA_NOTIFICATION_ID))
        assertEquals(idB, piB.savedIntent.getStringExtra(PushNotificationChannel.EXTRA_NOTIFICATION_ID))
        assertEquals(setOf(NotificationRequestCodeAllocator.KEY_WATERMARK), sharedPrefs.all.keys)
    }

    @Test
    fun requestCodeAllocatorPersistsBatchWatermarkAdvancesOnExhaustionAndWrapsAtIntMaxValue() {
        val prefs = app.getSharedPreferences("test_request_code_batching", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val allocator = NotificationRequestCodeAllocator(prefs, batchSize = 2)
        assertEquals(1, allocator.requestCodeFor("id-1"))
        assertEquals(2, prefs.getInt(NotificationRequestCodeAllocator.KEY_WATERMARK, 0))
        assertEquals(1, allocator.requestCodeFor("id-1"))
        assertEquals(2, allocator.requestCodeFor("id-2"))
        assertEquals(2, prefs.getInt(NotificationRequestCodeAllocator.KEY_WATERMARK, 0))
        assertEquals(3, allocator.requestCodeFor("id-3"))
        assertEquals(4, prefs.getInt(NotificationRequestCodeAllocator.KEY_WATERMARK, 0))

        val restarted = NotificationRequestCodeAllocator(prefs, batchSize = 2)
        assertEquals(5, restarted.requestCodeFor("id-4"))
        assertEquals(6, prefs.getInt(NotificationRequestCodeAllocator.KEY_WATERMARK, 0))

        prefs.edit().putInt(NotificationRequestCodeAllocator.KEY_WATERMARK, Int.MAX_VALUE - 1).commit()
        val wrapping = NotificationRequestCodeAllocator(prefs, batchSize = 4)
        assertEquals(Int.MAX_VALUE, wrapping.requestCodeFor("near-max"))
        assertEquals(Int.MAX_VALUE, prefs.getInt(NotificationRequestCodeAllocator.KEY_WATERMARK, 0))
        assertEquals(1, wrapping.requestCodeFor("wrapped"))
        assertEquals(4, prefs.getInt(NotificationRequestCodeAllocator.KEY_WATERMARK, 0))

        val defaultPrefs = app.getSharedPreferences(SharedPreferencesInstallationIdStore.PREFS_NAME, Context.MODE_PRIVATE)
        defaultPrefs.edit().remove(NotificationRequestCodeAllocator.KEY_WATERMARK).commit()
        PushNotificationChannel.requestCodeAllocator(app).requestCodeFor("default-wired")
        assertEquals(
            NotificationRequestCodeAllocator.DEFAULT_BATCH_SIZE,
            defaultPrefs.getInt(NotificationRequestCodeAllocator.KEY_WATERMARK, 0),
        )
    }
}
