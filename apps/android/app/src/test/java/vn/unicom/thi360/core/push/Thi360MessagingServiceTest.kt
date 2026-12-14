package vn.unicom.thi360.core.push

import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun failedWatermarkCommitDoesNotPostBannerOrCollideAfterProcessRestart() {
        val id0 = UUID.fromString("00000000-0000-4000-8000-000000003000").toString()
        val idA = UUID.fromString("00000000-0000-4000-8000-000000003001").toString()
        val idB = UUID.fromString("00000000-0000-4000-8000-000000003002").toString()
        val store = SplitRamDiskSharedPreferencesStore(initialWatermark = 0, commitSucceeds = true)

        val initialHandler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = {},
            canPostBanner = { true },
            requestCodeAllocator = NotificationRequestCodeAllocator(store.openProcess()),
        )
        initialHandler.handleMessage(id0, "ANNOUNCEMENT", "Thông báo đang mở 0", "Nội dung 0")
        assertEquals(NotificationRequestCodeAllocator.DEFAULT_BATCH_SIZE, store.diskWatermark())

        val refreshCalls = AtomicInteger(0)
        store.commitSucceeds = false
        val failedCommitHandler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = { refreshCalls.incrementAndGet() },
            canPostBanner = { true },
            requestCodeAllocator = NotificationRequestCodeAllocator(store.openProcess()),
        )
        failedCommitHandler.handleMessage(idA, "ESSAY_GRADED", "Thông báo ghi lỗi A", "Nội dung A")

        val shadowNm = Shadows.shadowOf(notificationManager)
        assertEquals(1, refreshCalls.get())
        assertEquals(NotificationRequestCodeAllocator.DEFAULT_BATCH_SIZE, store.diskWatermark())
        val postedAOnFailedCommit = shadowNm.getNotification(idA, PushNotificationChannel.NOTIFICATION_ID_ZERO)

        store.commitSucceeds = true
        val restartedHandler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = { refreshCalls.incrementAndGet() },
            canPostBanner = { true },
            requestCodeAllocator = NotificationRequestCodeAllocator(store.openProcess()),
        )
        restartedHandler.handleMessage(idB, "ANNOUNCEMENT", "Thông báo sau dựng lại B", "Nội dung B")

        val postedB = shadowNm.getNotification(idB, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        assertNotNull(postedB)
        if (postedAOnFailedCommit != null) {
            assertNotEquals(
                "Failed watermark commit must not leak an unreserved requestCode that collides after process restart",
                Shadows.shadowOf(postedAOnFailedCommit.contentIntent).requestCode,
                Shadows.shadowOf(postedB.contentIntent).requestCode,
            )
        }
        assertNull(
            "Banner A must not be posted when watermark commit returns false",
            postedAOnFailedCommit,
        )

        restartedHandler.handleMessage(idA, "ESSAY_GRADED", "Thông báo ghi lỗi A", "Nội dung A")
        val n0 = shadowNm.getNotification(id0, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        val retriedA = shadowNm.getNotification(idA, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        assertNotNull(n0)
        assertNotNull("Retrying A after disk commit succeeds must post banner", retriedA)
        val codes = setOf(
            Shadows.shadowOf(n0.contentIntent).requestCode,
            Shadows.shadowOf(postedB.contentIntent).requestCode,
            Shadows.shadowOf(retriedA.contentIntent).requestCode,
        )
        assertEquals("Active tray notifications must keep distinct requestCodes", 3, codes.size)
        assertEquals(NotificationRequestCodeAllocator.DEFAULT_BATCH_SIZE * 2, store.diskWatermark())
        assertEquals(3, refreshCalls.get())
    }

    @Test
    fun failedWatermarkCommitDoesNotCacheUuidAndAllowsSameProcessRetry() {
        val idA = UUID.fromString("00000000-0000-4000-8000-000000003011").toString()
        val idB = UUID.fromString("00000000-0000-4000-8000-000000003012").toString()
        val store = SplitRamDiskSharedPreferencesStore(initialWatermark = 64, commitSucceeds = false)
        val refreshCalls = AtomicInteger(0)
        val handler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = { refreshCalls.incrementAndGet() },
            canPostBanner = { true },
            requestCodeAllocator = NotificationRequestCodeAllocator(store.openProcess(), batchSize = 4),
        )

        handler.handleMessage(idA, "ESSAY_GRADED", "Tin thử lại A", "Nội dung A")

        val shadowNm = Shadows.shadowOf(notificationManager)
        assertEquals(1, refreshCalls.get())
        assertEquals(64, store.diskWatermark())
        assertNull(
            "Banner A must not be posted when watermark commit returns false",
            shadowNm.getNotification(idA, PushNotificationChannel.NOTIFICATION_ID_ZERO),
        )

        store.commitSucceeds = true
        handler.handleMessage(idA, "ESSAY_GRADED", "Tin thử lại A", "Nội dung A")
        assertEquals(2, refreshCalls.get())
        val retriedA = shadowNm.getNotification(idA, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        assertNotNull("Same-process retry of A must succeed once commit returns true", retriedA)
        val codeA = Shadows.shadowOf(retriedA.contentIntent).requestCode
        assertTrue("Watermark must be durably persisted above 64 on retry", store.diskWatermark() > 64)
        assertTrue("Allocated requestCode must lie inside committed disk watermark", codeA in 65..store.diskWatermark())

        val restartedHandler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = { refreshCalls.incrementAndGet() },
            canPostBanner = { true },
            requestCodeAllocator = NotificationRequestCodeAllocator(store.openProcess(), batchSize = 4),
        )
        restartedHandler.handleMessage(idB, "ANNOUNCEMENT", "Tin sau dựng lại B", "Nội dung B")
        val postedB = shadowNm.getNotification(idB, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        assertNotNull(postedB)
        assertNotEquals(
            "Retried notification A and post-restart notification B must have distinct requestCodes",
            codeA,
            Shadows.shadowOf(postedB.contentIntent).requestCode,
        )
    }

    @Test
    fun failedWatermarkReadOrStoreAccessSkipsBannerRefreshesUnreadAndAllowsRetry() {
        val idReadFail = UUID.fromString("00000000-0000-4000-8000-000000003021").toString()
        val idStoreLocked = UUID.fromString("00000000-0000-4000-8000-000000003022").toString()
        val idCorruptType = UUID.fromString("00000000-0000-4000-8000-000000003023").toString()

        val readStore = SplitRamDiskSharedPreferencesStore(
            initialWatermark = 64,
            commitSucceeds = true,
            failReads = true,
        )
        val readRefreshCalls = AtomicInteger(0)
        val readAllocator = NotificationRequestCodeAllocator(readStore.openProcess())
        val readHandler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = { readRefreshCalls.incrementAndGet() },
            canPostBanner = { true },
            requestCodeAllocator = readAllocator,
        )

        readHandler.handleMessage(idReadFail, "ANNOUNCEMENT", "Tin đọc lỗi", "Nội dung")
        val shadowNm = Shadows.shadowOf(notificationManager)
        assertEquals(1, readRefreshCalls.get())
        assertNull(shadowNm.getNotification(idReadFail, PushNotificationChannel.NOTIFICATION_ID_ZERO))
        assertNull(readAllocator.requestCodeFor(idReadFail))
        assertEquals(64, readStore.diskWatermark())

        readStore.failReads = false
        readHandler.handleMessage(idReadFail, "ANNOUNCEMENT", "Tin đọc lỗi", "Nội dung")
        assertEquals(2, readRefreshCalls.get())
        val retriedRead = shadowNm.getNotification(idReadFail, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        assertNotNull(retriedRead)
        assertEquals(65, Shadows.shadowOf(retriedRead.contentIntent).requestCode)
        assertEquals(128, readStore.diskWatermark())

        val lockedStore = SplitRamDiskSharedPreferencesStore(initialWatermark = 0, commitSucceeds = true)
        val lockedPrefs = lockedStore.openProcess()
        var storeLocked = true
        val lockedRefreshCalls = AtomicInteger(0)
        val lockedAllocator = NotificationRequestCodeAllocator(
            prefsProvider = {
                if (storeLocked) {
                    throw IllegalStateException("Storage locked")
                }
                lockedPrefs
            },
        )
        val lockedHandler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = { lockedRefreshCalls.incrementAndGet() },
            canPostBanner = { true },
            requestCodeAllocator = lockedAllocator,
        )

        lockedHandler.handleMessage(idStoreLocked, "ESSAY_GRADED", "Tin khi kho khóa", "Nội dung")
        assertEquals(1, lockedRefreshCalls.get())
        assertNull(shadowNm.getNotification(idStoreLocked, PushNotificationChannel.NOTIFICATION_ID_ZERO))
        assertNull(lockedAllocator.requestCodeFor(idStoreLocked))

        storeLocked = false
        lockedHandler.handleMessage(idStoreLocked, "ESSAY_GRADED", "Tin khi kho khóa", "Nội dung")
        assertEquals(2, lockedRefreshCalls.get())
        val unlockedBanner = shadowNm.getNotification(idStoreLocked, PushNotificationChannel.NOTIFICATION_ID_ZERO)
        assertNotNull(unlockedBanner)
        assertEquals(1, Shadows.shadowOf(unlockedBanner.contentIntent).requestCode)
        assertEquals(NotificationRequestCodeAllocator.DEFAULT_BATCH_SIZE, lockedStore.diskWatermark())

        val corruptPrefs = app.getSharedPreferences("test_request_code_corrupt", Context.MODE_PRIVATE)
        corruptPrefs.edit().clear().putString(NotificationRequestCodeAllocator.KEY_WATERMARK, "bad").commit()
        val corruptRefreshCalls = AtomicInteger(0)
        val corruptHandler = ForegroundPushHandler(
            context = app,
            onRefreshUnreadCount = { corruptRefreshCalls.incrementAndGet() },
            canPostBanner = { true },
            requestCodeAllocator = NotificationRequestCodeAllocator(corruptPrefs),
        )
        corruptHandler.handleMessage(idCorruptType, "ANNOUNCEMENT", "Tin sai kiểu", "Nội dung")
        assertEquals(1, corruptRefreshCalls.get())
        assertNull(shadowNm.getNotification(idCorruptType, PushNotificationChannel.NOTIFICATION_ID_ZERO))
    }

    private class SplitRamDiskSharedPreferencesStore(
        initialWatermark: Int = 0,
        var commitSucceeds: Boolean = true,
        var failReads: Boolean = false,
    ) {
        private val disk = mutableMapOf<String, Any>().apply {
            if (initialWatermark > 0) {
                put(NotificationRequestCodeAllocator.KEY_WATERMARK, initialWatermark)
            }
        }

        fun diskWatermark(): Int =
            (disk[NotificationRequestCodeAllocator.KEY_WATERMARK] as? Int) ?: 0

        fun openProcess(): SharedPreferences = ProcessSharedPreferences(disk.toMutableMap())

        private inner class ProcessSharedPreferences(
            private val ram: MutableMap<String, Any>,
        ) : SharedPreferences {
            override fun getAll(): MutableMap<String, *> = HashMap(ram)

            override fun getString(key: String?, defValue: String?): String? =
                ram[key] as? String ?: defValue

            @Suppress("UNCHECKED_CAST")
            override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
                (ram[key] as? Set<String>)?.toMutableSet() ?: defValues

            override fun getInt(key: String?, defValue: Int): Int {
                if (failReads) {
                    throw IllegalStateException("Simulated SharedPreferences read failure")
                }
                val value = ram[key] ?: return defValue
                return value as Int
            }

            override fun getLong(key: String?, defValue: Long): Long =
                ram[key] as? Long ?: defValue

            override fun getFloat(key: String?, defValue: Float): Float =
                ram[key] as? Float ?: defValue

            override fun getBoolean(key: String?, defValue: Boolean): Boolean =
                ram[key] as? Boolean ?: defValue

            override fun contains(key: String?): Boolean = ram.containsKey(key)

            override fun edit(): SharedPreferences.Editor = ProcessEditor(ram)

            override fun registerOnSharedPreferenceChangeListener(
                listener: SharedPreferences.OnSharedPreferenceChangeListener?,
            ) = Unit

            override fun unregisterOnSharedPreferenceChangeListener(
                listener: SharedPreferences.OnSharedPreferenceChangeListener?,
            ) = Unit
        }

        private inner class ProcessEditor(
            private val ram: MutableMap<String, Any>,
        ) : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearRequested = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values?.toSet()
            }

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = null
            }

            override fun clear(): SharedPreferences.Editor = apply {
                clearRequested = true
                pending.clear()
            }

            private fun applyToRam() {
                if (clearRequested) {
                    ram.clear()
                }
                for ((key, value) in pending) {
                    if (value == null) ram.remove(key) else ram[key] = value
                }
            }

            override fun commit(): Boolean {
                applyToRam()
                if (!commitSucceeds) {
                    return false
                }
                disk.clear()
                disk.putAll(ram)
                return true
            }

            override fun apply() {
                applyToRam()
                if (commitSucceeds) {
                    disk.clear()
                    disk.putAll(ram)
                }
            }
        }
    }
}
