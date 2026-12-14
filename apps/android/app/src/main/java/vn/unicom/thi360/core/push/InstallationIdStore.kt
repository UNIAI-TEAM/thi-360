package vn.unicom.thi360.core.push

import android.content.Context
import android.content.SharedPreferences
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import vn.unicom.thi360.core.storage.AndroidKeystoreTokenCipher
import vn.unicom.thi360.core.storage.TokenCipher

@Serializable
data class RegisteredDeviceState(
    val sessionId: String,
    val token: String,
    val registrationVersion: Int,
) {
    override fun toString(): String =
        "RegisteredDeviceState(sessionId=[REDACTED], token=[REDACTED], registrationVersion=$registrationVersion)"
}

@Serializable
data class PendingPutCommand(
    val sessionId: String,
    val sequence: Long,
    val token: String,
    val appLocale: String? = null,
    val appVersion: String? = null,
) {
    override fun toString(): String =
        "PendingPutCommand(sessionId=[REDACTED], sequence=$sequence, token=[REDACTED], " +
            "appLocale=$appLocale, appVersion=$appVersion)"
}

@Serializable
sealed interface PendingDeleteState {
    val sessionId: String

    @Serializable
    data class AwaitingVersion(
        override val sessionId: String,
    ) : PendingDeleteState {
        override fun toString(): String = "AwaitingVersion(sessionId=[REDACTED])"
    }

    @Serializable
    data class Allocated(
        override val sessionId: String,
        val registrationVersion: Int,
        val sequence: Long,
    ) : PendingDeleteState {
        override fun toString(): String =
            "Allocated(sessionId=[REDACTED], registrationVersion=$registrationVersion, sequence=$sequence)"
    }
}

@Serializable
data class PersistedPushState(
    val registered: RegisteredDeviceState? = null,
    val pendingPut: PendingPutCommand? = null,
    val pendingDelete: PendingDeleteState? = null,
)

interface InstallationIdStore {
    fun installationId(): UUID
    fun hasPromptedPermission(): Boolean
    fun markPromptedPermission()
    fun isPermissionDeferred(): Boolean
    fun setPermissionDeferred(deferred: Boolean)
    fun hasRequestedOsPermission(): Boolean
    fun markRequestedOsPermission()
    fun nextSequence(): Long
    fun readState(): PersistedPushState
    fun writeState(state: PersistedPushState)
}

class SharedPreferencesInstallationIdStore(
    private val prefs: SharedPreferences,
    private val cipher: TokenCipher,
    private val idGenerator: () -> UUID = UUID::randomUUID,
    private val json: Json = defaultJson,
) : InstallationIdStore {

    private val lock = Any()

    override fun installationId(): UUID = synchronized(lock) {
        val existing = prefs.getString(KEY_INSTALLATION_ID, null)
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        if (existing != null) {
            return@synchronized existing
        }
        val created = idGenerator()
        prefs.edit().putString(KEY_INSTALLATION_ID, created.toString()).apply()
        created
    }

    override fun hasPromptedPermission(): Boolean = synchronized(lock) {
        prefs.getBoolean(KEY_PROMPTED_PERMISSION, false)
    }

    override fun markPromptedPermission() = synchronized(lock) {
        prefs.edit().putBoolean(KEY_PROMPTED_PERMISSION, true).apply()
    }

    override fun isPermissionDeferred(): Boolean = synchronized(lock) {
        prefs.getBoolean(KEY_PERMISSION_DEFERRED, false)
    }

    override fun setPermissionDeferred(deferred: Boolean) = synchronized(lock) {
        prefs.edit().putBoolean(KEY_PERMISSION_DEFERRED, deferred).apply()
    }

    override fun hasRequestedOsPermission(): Boolean = synchronized(lock) {
        prefs.getBoolean(KEY_REQUESTED_OS_PERMISSION, false)
    }

    override fun markRequestedOsPermission() = synchronized(lock) {
        prefs.edit().putBoolean(KEY_REQUESTED_OS_PERMISSION, true).apply()
    }

    override fun nextSequence(): Long = synchronized(lock) {
        val next = prefs.getLong(KEY_SEQUENCE, 0L) + 1L
        prefs.edit().putLong(KEY_SEQUENCE, next).apply()
        next
    }

    override fun readState(): PersistedPushState = synchronized(lock) {
        val encoded = prefs.getString(KEY_ENCRYPTED_STATE, null) ?: return@synchronized PersistedPushState()
        runCatching {
            val ciphertext = Base64.getDecoder().decode(encoded)
            val plaintext = cipher.decrypt(ciphertext).toString(Charsets.UTF_8)
            json.decodeFromString(PersistedPushState.serializer(), plaintext)
        }.getOrElse {
            prefs.edit().remove(KEY_ENCRYPTED_STATE).apply()
            PersistedPushState()
        }
    }

    override fun writeState(state: PersistedPushState) = synchronized(lock) {
        if (state == PersistedPushState()) {
            prefs.edit().remove(KEY_ENCRYPTED_STATE).apply()
            return@synchronized
        }
        val plaintext = json.encodeToString(PersistedPushState.serializer(), state)
        val encrypted = cipher.encrypt(plaintext.toByteArray(Charsets.UTF_8))
        val encoded = Base64.getEncoder().encodeToString(encrypted)
        prefs.edit().putString(KEY_ENCRYPTED_STATE, encoded).apply()
    }

    companion object {
        const val PREFS_NAME = "thi360_push_installation"
        const val BACKUP_RELATIVE_PATH = "thi360_push_installation.xml"
        const val KEY_ALIAS = "vn.unicom.thi360.push.installation.aes_gcm"

        private const val KEY_INSTALLATION_ID = "installation_id"
        private const val KEY_PROMPTED_PERMISSION = "prompted_permission"
        private const val KEY_PERMISSION_DEFERRED = "permission_deferred"
        private const val KEY_REQUESTED_OS_PERMISSION = "requested_os_permission"
        private const val KEY_SEQUENCE = "write_sequence"
        private const val KEY_ENCRYPTED_STATE = "encrypted_push_state"

        private val defaultJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }

        fun create(context: Context): SharedPreferencesInstallationIdStore =
            SharedPreferencesInstallationIdStore(
                prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
                cipher = AndroidKeystoreTokenCipher(keyAlias = KEY_ALIAS),
            )
    }
}
