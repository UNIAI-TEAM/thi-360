package vn.unicom.thi360.core.session

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.push.OpenApiPushDeviceGateway
import vn.unicom.thi360.core.push.PersistedPushState
import vn.unicom.thi360.core.push.PushRegistrationCoordinator
import vn.unicom.thi360.core.push.RegisteredDeviceState
import vn.unicom.thi360.core.push.SessionIdentityResolver
import vn.unicom.thi360.core.push.SharedPreferencesInstallationIdStore
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.storage.TokenCipher
import vn.unicom.thi360.core.storage.Tokens

@RunWith(RobolectricTestRunner::class)
class LogoutUnregistersPushTest {

    private lateinit var rootDir: File
    private lateinit var server: MockWebServer
    private lateinit var prefsName: String

    @Before
    fun setUp() {
        rootDir = Files.createTempDirectory("thi360-logout-push-").toFile()
        server = MockWebServer()
        server.start()
        prefsName = "test_push_install_${UUID.randomUUID()}"
    }

    @After
    fun tearDown() {
        server.shutdown()
        rootDir.deleteRecursively()
        val app = ApplicationProvider.getApplicationContext<Thi360Application>()
        app.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun createTestCipher(): TokenCipher {
        val secretKey: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val random = SecureRandom()
        return object : TokenCipher {
            override fun encrypt(plaintext: ByteArray): ByteArray {
                val iv = ByteArray(12).also { random.nextBytes(it) }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
                return iv + cipher.doFinal(plaintext)
            }

            override fun decrypt(ciphertext: ByteArray): ByteArray {
                if (ciphertext.size <= 12) throw GeneralSecurityException("Truncated")
                val iv = ciphertext.copyOfRange(0, 12)
                val body = ciphertext.copyOfRange(12, ciphertext.size)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
                return cipher.doFinal(body)
            }
        }
    }

    private fun seedInstallationStore(
        tokens: Tokens,
        registrationVersion: Int,
        priorSequence: Long,
    ): Pair<SharedPreferencesInstallationIdStore, UUID> {
        val app = ApplicationProvider.getApplicationContext<Thi360Application>()
        val prefs = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val store = SharedPreferencesInstallationIdStore(
            prefs = prefs,
            cipher = createTestCipher(),
        )
        val installationId = store.installationId()
        store.markPromptedPermission()
        repeat(priorSequence.toInt()) { store.nextSequence() }
        val activeSession = checkNotNull(SessionIdentityResolver.fromTokens(tokens))
        store.writeState(
            PersistedPushState(
                registered = RegisteredDeviceState(
                    sessionId = activeSession.sessionId,
                    token = "test-token-${UUID.randomUUID()}",
                    registrationVersion = registrationVersion,
                ),
            ),
        )
        return store to installationId
    }

    @Test
    fun deleteSentBeforeWipe() = runBlocking {
        val tokens = Tokens(
            accessToken = "acc-a",
            refreshToken = "ref-a",
            accessExpiresIn = 300,
            refreshExpiresIn = 604800,
            mustChangePassword = false,
            username = "student.a",
            accountId = "account-A",
        )
        val (installStore, installationId) = seedInstallationStore(
            tokens = tokens,
            registrationVersion = 3,
            priorSequence = 5L,
        )
        val accountStore = AccountScopedStore(rootDir, "account-A")
        assertTrue(accountStore.writeString("drafts", "att-1", "draft-content"))

        val tokenStore = InMemoryTokenStore(tokens)
        val cleanup = SessionCleanup(rootDir)

        val deleteCount = AtomicInteger(0)
        val tokenIntactDuringDelete = AtomicBoolean(false)
        val accountDataIntactDuringDelete = AtomicBoolean(false)
        val deleteAuthHeader = AtomicReference<String?>(null)
        val deleteVersionParam = AtomicReference<String?>(null)
        val deleteSequenceParam = AtomicReference<String?>(null)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                return when {
                    request.method == "DELETE" && path == "/api/v1/me/push-devices/$installationId" -> {
                        deleteCount.incrementAndGet()
                        tokenIntactDuringDelete.set(tokenStore.read()?.accessToken == "acc-a")
                        accountDataIntactDuringDelete.set(
                            AccountScopedStore.accountDirectory(rootDir, "account-A").exists(),
                        )
                        deleteAuthHeader.set(request.getHeader("Authorization"))
                        deleteVersionParam.set(request.requestUrl?.queryParameter("registrationVersion"))
                        deleteSequenceParam.set(request.requestUrl?.queryParameter("sequence"))
                        MockResponse()
                            .setResponseCode(204)
                            .setHeadersDelay(150, TimeUnit.MILLISECONDS)
                    }

                    request.method == "POST" && path == "/api/v1/auth/mobile/logout" -> {
                        MockResponse().setResponseCode(204)
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = tokenStore,
            localeProvider = { AppLocale.VI },
            sessionCleanup = cleanup,
            resolveAccountIdOnAuth = false,
        )
        val coordinator = PushRegistrationCoordinator(
            pushEnabled = { true },
            store = installStore,
            gateway = OpenApiPushDeviceGateway.fromSessionStack(stack),
            tokenProvider = { "test-token-unused" },
            sessionProvider = { SessionIdentityResolver.fromTokens(tokenStore.read()) },
            permissionGrantedProvider = { true },
        )
        stack.sessionManager.setBeforeLogoutHook { coordinator.unregisterForLogout() }

        stack.sessionManager.logout()

        assertEquals("Expected 1 DELETE push-device request during logout", 1, deleteCount.get())
        assertTrue("Token store must remain intact while DELETE is in flight", tokenIntactDuringDelete.get())
        assertTrue(
            "Account scoped data must remain intact while DELETE is in flight",
            accountDataIntactDuringDelete.get(),
        )
        assertEquals("Bearer acc-a", deleteAuthHeader.get())
        assertEquals("3", deleteVersionParam.get())
        assertEquals("6", deleteSequenceParam.get())
        assertNull("Token store must be cleared after logout", tokenStore.read())
        assertFalse(
            "Account scoped data must be wiped after logout",
            AccountScopedStore.accountDirectory(rootDir, "account-A").exists(),
        )
        assertEquals("Installation ID must survive logout", installationId, installStore.installationId())
        assertTrue("Permission prompt flag must survive logout", installStore.hasPromptedPermission())
    }

    @Test
    fun logoutStillWipesLocallyWithinFiveSecondsWhenDeleteAndLogoutFailOffline() = runBlocking {
        val tokens = Tokens(
            accessToken = "acc-offline",
            refreshToken = "ref-offline",
            accessExpiresIn = 300,
            refreshExpiresIn = 604800,
            mustChangePassword = false,
            username = "student.offline",
            accountId = "account-offline",
        )
        val (installStore, installationId) = seedInstallationStore(
            tokens = tokens,
            registrationVersion = 2,
            priorSequence = 3L,
        )
        val accountStore = AccountScopedStore(rootDir, "account-offline")
        assertTrue(accountStore.writeString("drafts", "att-2", "offline-draft"))

        val tokenStore = InMemoryTokenStore(tokens)
        val cleanup = SessionCleanup(rootDir)
        val deleteAttempts = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                return when {
                    request.method == "DELETE" && path == "/api/v1/me/push-devices/$installationId" -> {
                        deleteAttempts.incrementAndGet()
                        MockResponse()
                            .setResponseCode(204)
                            .setHeadersDelay(10, TimeUnit.SECONDS)
                    }

                    request.method == "POST" && path == "/api/v1/auth/mobile/logout" -> {
                        MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = tokenStore,
            localeProvider = { AppLocale.VI },
            sessionCleanup = cleanup,
            resolveAccountIdOnAuth = false,
        )
        val coordinator = PushRegistrationCoordinator(
            pushEnabled = { true },
            store = installStore,
            gateway = OpenApiPushDeviceGateway.fromSessionStack(stack),
            tokenProvider = { "test-token-unused" },
            sessionProvider = { SessionIdentityResolver.fromTokens(tokenStore.read()) },
            permissionGrantedProvider = { true },
            logoutTimeoutMillis = 5_000L,
        )
        stack.sessionManager.setBeforeLogoutHook { coordinator.unregisterForLogout() }

        val startedAt = System.nanoTime()
        stack.sessionManager.logout()
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

        assertEquals(1, deleteAttempts.get())
        assertTrue("Logout must not wait indefinitely beyond 5s cap (was ${elapsedMillis}ms)", elapsedMillis < 7_500L)
        assertNull("Token store must still be wiped after timeout", tokenStore.read())
        assertFalse(
            "Account scoped data must still be wiped after timeout",
            AccountScopedStore.accountDirectory(rootDir, "account-offline").exists(),
        )
        assertEquals(installationId, installStore.installationId())
        assertTrue(installStore.hasPromptedPermission())
        assertEquals(
            "Must not assume server revoked registration when DELETE timed out",
            2,
            installStore.readState().registered?.registrationVersion,
        )
    }
}
