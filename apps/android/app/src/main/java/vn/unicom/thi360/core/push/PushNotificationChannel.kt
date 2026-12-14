package vn.unicom.thi360.core.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import java.util.UUID
import vn.unicom.thi360.R

class NotificationRequestCodeAllocator internal constructor(
    private val prefsProvider: () -> SharedPreferences,
    private val batchSize: Int = DEFAULT_BATCH_SIZE,
) {
    constructor(
        prefs: SharedPreferences,
        batchSize: Int = DEFAULT_BATCH_SIZE,
    ) : this(prefsProvider = { prefs }, batchSize = batchSize)

    init {
        require(batchSize >= 1) { "batchSize must be >= 1" }
    }

    private val lock = Any()
    private val codesByNotificationId = object : LinkedHashMap<String, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>): Boolean =
            size > MAX_TRACKED_REQUEST_CODES
    }
    private var nextCode: Int = 0
    private var remainingInBatch: Int = 0

    fun requestCodeFor(notificationId: String): Int? = synchronized(lock) {
        codesByNotificationId[notificationId]?.let { return@synchronized it }
        val allocated = allocateNextCodeLocked() ?: return@synchronized null
        codesByNotificationId[notificationId] = allocated
        allocated
    }

    private fun allocateNextCodeLocked(): Int? {
        if (remainingInBatch <= 0) {
            val prefs = try {
                prefsProvider()
            } catch (_: Exception) {
                return null
            }
            val persisted = try {
                prefs.getInt(KEY_WATERMARK, 0).coerceAtLeast(0)
            } catch (_: Exception) {
                return null
            }
            val batchStart = if (persisted >= Int.MAX_VALUE) 1 else persisted + 1
            val count = minOf(batchSize, Int.MAX_VALUE - batchStart + 1)
            val batchEnd = batchStart + (count - 1)
            // Only activate the batch after commit() synchronously persists the watermark.
            val committed = try {
                prefs.edit().putInt(KEY_WATERMARK, batchEnd).commit()
            } catch (_: Exception) {
                false
            }
            if (!committed) {
                return null
            }
            nextCode = batchStart
            remainingInBatch = count
        }
        val allocated = nextCode
        remainingInBatch -= 1
        if (remainingInBatch > 0) {
            nextCode += 1
        }
        return allocated
    }

    companion object {
        const val KEY_WATERMARK: String = "notification_request_code_watermark"
        const val DEFAULT_BATCH_SIZE: Int = 64
        private const val MAX_TRACKED_REQUEST_CODES: Int = 512

        fun create(context: Context): NotificationRequestCodeAllocator {
            val appContext = context.applicationContext
            return NotificationRequestCodeAllocator(
                prefsProvider = {
                    appContext.getSharedPreferences(
                        SharedPreferencesInstallationIdStore.PREFS_NAME,
                        Context.MODE_PRIVATE,
                    )
                },
                batchSize = DEFAULT_BATCH_SIZE,
            )
        }
    }
}

object PushNotificationChannel {
    const val CHANNEL_ID: String = "thi360_notifications"
    const val NOTIFICATION_ID_ZERO: Int = 0
    const val EXTRA_NOTIFICATION_ID: String = "notificationId"
    const val EXTRA_NOTIFICATION_KIND: String = "kind"
    const val ACTION_OPEN_NOTIFICATION_PREFIX: String = "vn.unicom.thi360.action.OPEN_NOTIFICATION."

    private val allocatorLock = Any()
    private var cachedAppContext: Context? = null
    private var cachedAllocator: NotificationRequestCodeAllocator? = null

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

    fun requestCodeAllocator(context: Context): NotificationRequestCodeAllocator = synchronized(allocatorLock) {
        val appContext = context.applicationContext
        val existing = cachedAllocator
        if (existing != null && cachedAppContext === appContext) {
            return@synchronized existing
        }
        val created = NotificationRequestCodeAllocator.create(appContext)
        cachedAppContext = appContext
        cachedAllocator = created
        created
    }
}
