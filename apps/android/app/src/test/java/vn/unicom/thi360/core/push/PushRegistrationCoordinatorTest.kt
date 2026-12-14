package vn.unicom.thi360.core.push

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.network.ApiError
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.generated.model.RegisterPushDeviceRequest
import vn.unicom.thi360.core.network.generated.model.RegisterPushDeviceResponse
import vn.unicom.thi360.core.storage.TokenCipher

@RunWith(RobolectricTestRunner::class)
class PushRegistrationCoordinatorTest {

    private data class PutCall(
        val installationId: UUID,
        val request: RegisterPushDeviceRequest,
        val sessionIdAtCall: String?,
    )

    private data class DeleteCall(
        val installationId: UUID,
        val registrationVersion: Int,
        val sequence: Long,
        val sessionIdAtCall: String?,
    )

    private class FakePushDeviceServer(
        private val currentSessionProvider: () -> String?,
    ) : PushDeviceGateway {
        val putCalls = mutableListOf<PutCall>()
        val deleteCalls = mutableListOf<DeleteCall>()

        var storedSessionId: String? = null
        var storedToken: String? = null
        var storedSequence: Long = 0L
        var storedVersion: Int = 0
        var active: Boolean = false

        var nextPutHandler: (suspend (UUID, RegisterPushDeviceRequest) -> ApiResult<RegisterPushDeviceResponse>)? = null
        var nextDeleteHandler: (suspend (UUID, Int, Long) -> ApiResult<Unit>)? = null

        override suspend fun register(
            installationId: UUID,
            request: RegisterPushDeviceRequest,
        ): ApiResult<RegisterPushDeviceResponse> {
            putCalls += PutCall(installationId, request, currentSessionProvider())
            val custom = nextPutHandler
            if (custom != null) {
                nextPutHandler = null
                return custom(installationId, request)
            }
            return applyServerPut(request, ageMillis = 0L)
        }

        override suspend fun unregister(
            installationId: UUID,
            registrationVersion: Int,
            sequence: Long,
        ): ApiResult<Unit> {
            deleteCalls += DeleteCall(installationId, registrationVersion, sequence, currentSessionProvider())
            val custom = nextDeleteHandler
            if (custom != null) {
                nextDeleteHandler = null
                return custom(installationId, registrationVersion, sequence)
            }
            if (active &&
                storedSessionId == currentSessionProvider() &&
                storedVersion == registrationVersion &&
                sequence > storedSequence
            ) {
                active = false
                storedSequence = sequence
            }
            return ApiResult.Success(Unit)
        }

        fun applyServerPut(
            request: RegisterPushDeviceRequest,
            ageMillis: Long,
        ): ApiResult<RegisterPushDeviceResponse> {
            val sid = currentSessionProvider()
            if (request.sequence < storedSequence) {
                return ApiResult.HttpFailure(409, ApiError(code = PushRegistrationCoordinator.CODE_PUSH_DEVICE_STALE))
            }
            if (request.sequence == storedSequence) {
                val exactReplay = active && storedSessionId == sid && storedToken == request.token
                return if (exactReplay) {
                    ApiResult.Success(RegisterPushDeviceResponse(storedVersion))
                } else {
                    ApiResult.HttpFailure(409, ApiError(code = PushRegistrationCoordinator.CODE_PUSH_DEVICE_STALE))
                }
            }
            if (ageMillis > 10_000L) {
                return ApiResult.HttpFailure(409, ApiError(code = PushRegistrationCoordinator.CODE_PUSH_DEVICE_STALE))
            }
            val sameActiveRegistration = active && storedSessionId == sid && storedToken == request.token
            storedSessionId = sid
            storedToken = request.token
            storedSequence = request.sequence
            if (!sameActiveRegistration) {
                storedVersion += 1
            }
            active = true
            return ApiResult.Success(RegisterPushDeviceResponse(storedVersion))
        }
    }

    private fun jvmAesCipher(): TokenCipher {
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

    @Test
    fun registersAndroidWithoutApnsEnvironmentSkipsDuplicateOnColdStartAndHandlesRecoveryAndAccountSwitch() = runTest {
        val token1 = "test-token-${UUID.randomUUID()}"
        val token2 = "test-token-${UUID.randomUUID()}"
        var currentSession: PushActiveSession? = null
        var fetchedToken: String? = token1
        val store = InMemoryInstallationIdStore()
        val server = FakePushDeviceServer { currentSession?.sessionId }
        val coordinator = PushRegistrationCoordinator(
            pushEnabled = { true },
            store = store,
            gateway = server,
            tokenProvider = { fetchedToken },
            sessionProvider = { currentSession },
            permissionGrantedProvider = { true },
            appLocaleProvider = { "vi" },
            appVersionProvider = { "1.0.1" },
        )

        coordinator.onNewToken(token1)
        assertEquals(0, server.putCalls.size)

        currentSession = PushActiveSession("sid-A1", "acc-A")
        coordinator.onSessionActivated()
        assertEquals(1, server.putCalls.size)
        val first = server.putCalls[0]
        assertEquals(store.installationId(), first.installationId)
        assertEquals(RegisterPushDeviceRequest.Platform.ANDROID, first.request.platform)
        assertNull("Android must never send apnsEnvironment", first.request.apnsEnvironment)
        assertEquals(token1, first.request.token)
        assertEquals(1L, first.request.sequence)
        assertEquals(1, store.readState().registered?.registrationVersion)

        coordinator.syncOnColdStartOrForeground()
        assertEquals(1, server.putCalls.size)

        currentSession = PushActiveSession("sid-A2", "acc-A")
        coordinator.onSessionActivated()
        assertEquals(2, server.putCalls.size)
        assertEquals(2L, server.putCalls[1].request.sequence)
        assertEquals(token1, server.putCalls[1].request.token)
        assertEquals(2, store.readState().registered?.registrationVersion)

        fetchedToken = token2
        coordinator.onNewToken(token2)
        assertEquals(3, server.putCalls.size)
        assertEquals(3L, server.putCalls[2].request.sequence)
        assertEquals(token2, server.putCalls[2].request.token)
        assertEquals(3, store.readState().registered?.registrationVersion)

        currentSession = PushActiveSession("sid-B1", "acc-B")
        coordinator.onSessionActivated()
        assertEquals(4, server.putCalls.size)
        assertEquals(store.installationId(), server.putCalls[3].installationId)
        assertEquals(4L, server.putCalls[3].request.sequence)
    }

    @Test
    fun lostResponsePutRetriesSameSequenceAnd409DoesNotRetryUntilNextSync() = runTest {
        val token1 = "test-token-${UUID.randomUUID()}"
        var currentToken = token1
        val session = PushActiveSession("sid-A", "acc-A")
        val store = InMemoryInstallationIdStore()
        val server = FakePushDeviceServer { session.sessionId }
        val coordinator = PushRegistrationCoordinator(
            pushEnabled = { true },
            store = store,
            gateway = server,
            tokenProvider = { currentToken },
            sessionProvider = { session },
            permissionGrantedProvider = { true },
        )

        server.nextPutHandler = { _, _ -> ApiResult.NetworkFailure(IOException("timeout")) }
        coordinator.syncOnColdStartOrForeground()
        assertEquals(1, server.putCalls.size)
        assertEquals(1L, server.putCalls[0].request.sequence)
        assertEquals(1L, store.readState().pendingPut?.sequence)

        coordinator.syncOnColdStartOrForeground()
        assertEquals(2, server.putCalls.size)
        assertEquals(1L, server.putCalls[1].request.sequence)
        assertNull(store.readState().pendingPut)
        assertEquals(1, store.readState().registered?.registrationVersion)

        val token2 = "test-token-${UUID.randomUUID()}"
        currentToken = token2
        server.nextPutHandler = { _, _ ->
            ApiResult.HttpFailure(409, ApiError(code = PushRegistrationCoordinator.CODE_PUSH_DEVICE_STALE))
        }
        coordinator.onNewToken(token2)
        assertEquals(3, server.putCalls.size)
        assertEquals(2L, server.putCalls[2].request.sequence)
        assertNull(store.readState().pendingPut)
        assertNull(store.readState().registered)

        coordinator.syncOnColdStartOrForeground()
        assertEquals(4, server.putCalls.size)
        assertEquals(3L, server.putCalls[3].request.sequence)
        assertEquals(token2, server.putCalls[3].request.token)
    }

    @Test
    fun permissionOffDeleteTimeoutThenReEnableUsesIncrementedSequenceNeverReusingDeleteSequence() = runTest {
        val token = "test-token-${UUID.randomUUID()}"
        val session = PushActiveSession("sid-A", "acc-A")
        val store = InMemoryInstallationIdStore()
        val server = FakePushDeviceServer { session.sessionId }
        var granted = true
        val coordinator = PushRegistrationCoordinator(
            pushEnabled = { true },
            store = store,
            gateway = server,
            tokenProvider = { token },
            sessionProvider = { session },
            permissionGrantedProvider = { granted },
        )

        coordinator.syncOnColdStartOrForeground()
        assertEquals(1L, server.putCalls.single().request.sequence)

        granted = false
        server.nextDeleteHandler = { _, _, _ -> ApiResult.NetworkFailure(IOException("timeout")) }
        coordinator.onPermissionChanged(false)
        assertEquals(1, server.deleteCalls.size)
        assertEquals(2L, server.deleteCalls[0].sequence)

        granted = true
        coordinator.onPermissionChanged(true)
        assertEquals(2, server.putCalls.size)
        assertEquals(3L, server.putCalls[1].request.sequence)
    }

    @Test
    fun deleteTimeoutRetryReusesSameSequenceAcrossForegroundAndRestartThenReEnableIncrements() = runTest {
        val app = ApplicationProvider.getApplicationContext<Thi360Application>()
        val prefsName = "test_push_delete_retry_${UUID.randomUUID()}"
        val prefs = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val cipher = jvmAesCipher()
        val token = "test-token-${UUID.randomUUID()}"
        val session = PushActiveSession("sid-delete-retry", "acc-A")
        val server = FakePushDeviceServer { session.sessionId }
        var granted = true

        try {
            val store1 = SharedPreferencesInstallationIdStore(prefs = prefs, cipher = cipher)
            val coordinator1 = PushRegistrationCoordinator(
                pushEnabled = { true },
                store = store1,
                gateway = server,
                tokenProvider = { token },
                sessionProvider = { session },
                permissionGrantedProvider = { granted },
            )

            coordinator1.syncOnColdStartOrForeground()
            assertEquals(1L, server.putCalls.single().request.sequence)
            assertEquals(1, server.storedVersion)

            granted = false
            server.nextDeleteHandler = { _, _, _ -> ApiResult.NetworkFailure(IOException("timeout-1")) }
            coordinator1.onPermissionChanged(false)
            assertEquals(1, server.deleteCalls.size)
            assertEquals(1, server.deleteCalls[0].registrationVersion)
            assertEquals(2L, server.deleteCalls[0].sequence)

            server.nextDeleteHandler = { _, _, _ -> ApiResult.NetworkFailure(IOException("timeout-2")) }
            coordinator1.syncOnColdStartOrForeground()
            assertEquals(2, server.deleteCalls.size)
            assertEquals(1, server.deleteCalls[1].registrationVersion)
            assertEquals(
                "Retried DELETE on next foreground must reuse sequence 2",
                2L,
                server.deleteCalls[1].sequence,
            )

            val store2 = SharedPreferencesInstallationIdStore(prefs = prefs, cipher = cipher)
            val coordinator2 = PushRegistrationCoordinator(
                pushEnabled = { true },
                store = store2,
                gateway = server,
                tokenProvider = { token },
                sessionProvider = { session },
                permissionGrantedProvider = { granted },
            )
            server.nextDeleteHandler = { _, _, _ -> ApiResult.NetworkFailure(IOException("timeout-3")) }
            coordinator2.syncOnColdStartOrForeground()
            assertEquals(3, server.deleteCalls.size)
            assertEquals(1, server.deleteCalls[2].registrationVersion)
            assertEquals(
                "Retried DELETE after recreating coordinator must still reuse sequence 2",
                2L,
                server.deleteCalls[2].sequence,
            )

            granted = true
            coordinator2.onPermissionChanged(true)
            assertEquals(2, server.putCalls.size)
            assertEquals(3L, server.putCalls[1].request.sequence)

            granted = false
            server.nextDeleteHandler = { _, _, _ -> ApiResult.NetworkFailure(IOException("timeout-4")) }
            coordinator2.onPermissionChanged(false)
            assertEquals(4, server.deleteCalls.size)
            assertEquals(4L, server.deleteCalls[3].sequence)

            val store3 = SharedPreferencesInstallationIdStore(prefs = prefs, cipher = cipher)
            val coordinator3 = PushRegistrationCoordinator(
                pushEnabled = { true },
                store = store3,
                gateway = server,
                tokenProvider = { token },
                sessionProvider = { session },
                permissionGrantedProvider = { granted },
            )
            coordinator3.syncOnColdStartOrForeground()
            assertEquals(5, server.deleteCalls.size)
            assertEquals(4L, server.deleteCalls[4].sequence)
            assertFalse(server.active)
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun inFlightPutOfADiscardedOnSwitchToBWithoutSendingACommandsUnderSessionB() = runTest {
        val token = "test-token-${UUID.randomUUID()}"
        var currentSession = PushActiveSession("sid-A", "acc-A")
        val store = InMemoryInstallationIdStore()
        val server = FakePushDeviceServer { currentSession.sessionId }
        val putAStarted = CompletableDeferred<Unit>()
        val releasePutA = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()

        server.nextPutHandler = { _, req ->
            events += "PUT_A_START(seq=${req.sequence})"
            putAStarted.complete(Unit)
            releasePutA.await()
            events += "PUT_A_END"
            ApiResult.Success(RegisterPushDeviceResponse(1))
        }

        val coordinator = PushRegistrationCoordinator(
            pushEnabled = { true },
            store = store,
            gateway = server,
            tokenProvider = { token },
            sessionProvider = { currentSession },
            permissionGrantedProvider = { true },
        )

        val jobPutA = async { coordinator.syncOnColdStartOrForeground() }
        putAStarted.await()

        currentSession = PushActiveSession("sid-B", "acc-B")
        val jobPutB = async { coordinator.onSessionActivated() }
        runCurrent()

        assertEquals(
            "PUT B must remain queued while PUT A holds the queue",
            0,
            server.putCalls.count { it.sessionIdAtCall == "sid-B" },
        )

        releasePutA.complete(Unit)
        awaitAll(jobPutA, jobPutB)

        assertTrue("No DELETE for A should be sent using session B", server.deleteCalls.isEmpty())
        assertEquals(2, server.putCalls.size)
        assertEquals("sid-A", server.putCalls[0].sessionIdAtCall)
        assertEquals(1L, server.putCalls[0].request.sequence)
        assertEquals("sid-B", server.putCalls[1].sessionIdAtCall)
        assertEquals(2L, server.putCalls[1].request.sequence)
        assertEquals("sid-B", store.readState().registered?.sessionId)
        assertNull(store.readState().pendingPut)
        assertTrue(events.indexOf("PUT_A_START(seq=1)") < events.indexOf("PUT_A_END"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun putOfBWaitsUntilDeleteOfACompletesInQueue() = runTest {
        val token = "test-token-${UUID.randomUUID()}"
        var currentSession = PushActiveSession("sid-A", "acc-A")
        val store = InMemoryInstallationIdStore()
        val server = FakePushDeviceServer { currentSession.sessionId }
        val deleteAStarted = CompletableDeferred<Unit>()
        val releaseDeleteA = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()

        val coordinator = PushRegistrationCoordinator(
            pushEnabled = { true },
            store = store,
            gateway = server,
            tokenProvider = { token },
            sessionProvider = { currentSession },
            permissionGrantedProvider = { true },
        )

        coordinator.syncOnColdStartOrForeground()
        assertEquals(1, server.putCalls.size)
        assertEquals("sid-A", server.putCalls[0].sessionIdAtCall)
        assertEquals(1, store.readState().registered?.registrationVersion)

        server.nextDeleteHandler = { _, version, seq ->
            events += "DELETE_A_START(v=$version,seq=$seq)"
            deleteAStarted.complete(Unit)
            releaseDeleteA.await()
            events += "DELETE_A_END"
            ApiResult.Success(Unit)
        }
        server.nextPutHandler = { _, req ->
            events += "PUT_B_START(seq=${req.sequence},sid=${currentSession.sessionId})"
            server.applyServerPut(req, ageMillis = 0L)
        }

        val jobDeleteA = async { coordinator.unregisterForLogout() }
        deleteAStarted.await()

        assertEquals(1, server.deleteCalls.size)
        assertEquals("sid-A", server.deleteCalls[0].sessionIdAtCall)
        assertEquals(1, server.deleteCalls[0].registrationVersion)
        assertEquals(2L, server.deleteCalls[0].sequence)

        currentSession = PushActiveSession("sid-B", "acc-B")
        val jobPutB = async { coordinator.onSessionActivated() }
        runCurrent()

        assertEquals(
            "PUT B must not be sent while DELETE A is still in flight",
            0,
            server.putCalls.count { it.sessionIdAtCall == "sid-B" },
        )
        assertFalse(
            "PUT B must not start before DELETE A finishes",
            events.any { it.startsWith("PUT_B_START") },
        )

        releaseDeleteA.complete(Unit)
        awaitAll(jobDeleteA, jobPutB)

        assertEquals(1, server.deleteCalls.size)
        assertEquals("sid-A", server.deleteCalls[0].sessionIdAtCall)
        assertEquals(2, server.putCalls.size)
        assertEquals("sid-B", server.putCalls[1].sessionIdAtCall)
        assertEquals(3L, server.putCalls[1].request.sequence)
        assertEquals("sid-B", store.readState().registered?.sessionId)
        assertTrue(
            "DELETE A must finish strictly before PUT B starts (events=$events)",
            events.indexOf("DELETE_A_START(v=1,seq=2)") < events.indexOf("DELETE_A_END") &&
                events.indexOf("DELETE_A_END") < events.indexOf("PUT_B_START(seq=3,sid=sid-B)"),
        )
    }

    @Test
    fun lostResponseTokenChangePutAndFirstPutRecoverExactVersionBeforeDeleteEvenAfterTenSeconds() = runTest {
        val token1 = "test-token-${UUID.randomUUID()}"
        val token2 = "test-token-${UUID.randomUUID()}"
        val session = PushActiveSession("sid-A", "acc-A")
        val store = InMemoryInstallationIdStore()
        val server = FakePushDeviceServer { session.sessionId }
        var granted = true

        val coordinator = PushRegistrationCoordinator(
            pushEnabled = { true },
            store = store,
            gateway = server,
            tokenProvider = { token1 },
            sessionProvider = { session },
            permissionGrantedProvider = { granted },
        )

        server.nextPutHandler = { _, req ->
            server.applyServerPut(req, ageMillis = 0L)
            ApiResult.NetworkFailure(IOException("response lost"))
        }
        coordinator.syncOnColdStartOrForeground()
        assertTrue(server.active)
        assertEquals(1, server.storedVersion)

        granted = false
        server.nextPutHandler = { _, req ->
            server.applyServerPut(req, ageMillis = 15_000L)
        }
        coordinator.onPermissionChanged(false)
        assertEquals(2, server.putCalls.size)
        assertEquals(1L, server.putCalls[1].request.sequence)
        assertEquals(1, server.deleteCalls.size)
        assertEquals(1, server.deleteCalls[0].registrationVersion)
        assertEquals(2L, server.deleteCalls[0].sequence)
        assertFalse("Server must mark device inactive after DELETE(v1)", server.active)

        granted = true
        coordinator.onPermissionChanged(true)
        assertEquals(2, server.storedVersion)
        assertEquals(3L, server.putCalls[2].request.sequence)

        server.nextPutHandler = { _, req ->
            server.applyServerPut(req, ageMillis = 0L)
            ApiResult.NetworkFailure(IOException("response lost after v3"))
        }
        coordinator.onNewToken(token2)
        assertEquals(3, server.storedVersion)
        assertEquals(4L, server.putCalls[3].request.sequence)

        granted = false
        server.nextPutHandler = { _, req ->
            server.applyServerPut(req, ageMillis = 15_000L)
        }
        coordinator.onPermissionChanged(false)
        assertEquals(5, server.putCalls.size)
        assertEquals(4L, server.putCalls[4].request.sequence)
        assertEquals(token2, server.putCalls[4].request.token)
        assertEquals(2, server.deleteCalls.size)
        assertEquals(3, server.deleteCalls[1].registrationVersion)
        assertEquals(5L, server.deleteCalls[1].sequence)
        assertFalse(server.active)
    }

    @Test
    fun recreatedCoordinatorAfterProcessDeathRecoversSameSessionOrDiscardsOtherSessionAndNeverStoresPlaintextToken() = runTest {
        val app = ApplicationProvider.getApplicationContext<Thi360Application>()
        val prefsName = "test_push_coord_${UUID.randomUUID()}"
        val prefs = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val cipher = jvmAesCipher()
        val token = "test-token-${UUID.randomUUID()}"
        var currentSession = PushActiveSession("sid-A", "acc-A")
        val server = FakePushDeviceServer { currentSession.sessionId }

        try {
            val store1 = SharedPreferencesInstallationIdStore(prefs = prefs, cipher = cipher)
            val coord1 = PushRegistrationCoordinator(
                pushEnabled = { true },
                store = store1,
                gateway = server,
                tokenProvider = { token },
                sessionProvider = { currentSession },
                permissionGrantedProvider = { true },
            )

            server.nextPutHandler = { _, req ->
                server.applyServerPut(req, ageMillis = 0L)
                ApiResult.NetworkFailure(IOException("killed mid-flight"))
            }
            coord1.syncOnColdStartOrForeground()

            val rawValues = prefs.all.values.joinToString("\n") { it.toString() }
            assertFalse("Store must never persist plaintext push token", rawValues.contains(token))

            val store2 = SharedPreferencesInstallationIdStore(prefs = prefs, cipher = cipher)
            val coord2 = PushRegistrationCoordinator(
                pushEnabled = { true },
                store = store2,
                gateway = server,
                tokenProvider = { token },
                sessionProvider = { currentSession },
                permissionGrantedProvider = { false },
            )
            coord2.syncOnColdStartOrForeground()
            assertEquals(2, server.putCalls.size)
            assertEquals(1L, server.putCalls[1].request.sequence)
            assertEquals(1, server.deleteCalls.size)
            assertEquals(1, server.deleteCalls[0].registrationVersion)
            assertEquals(2L, server.deleteCalls[0].sequence)
            assertFalse(server.active)

            server.nextPutHandler = { _, _ -> ApiResult.NetworkFailure(IOException("lost")) }
            val coord3 = PushRegistrationCoordinator(
                pushEnabled = { true },
                store = store2,
                gateway = server,
                tokenProvider = { token },
                sessionProvider = { PushActiveSession("sid-A", "acc-A") },
                permissionGrantedProvider = { true },
            )
            coord3.syncOnColdStartOrForeground()
            assertEquals("sid-A", store2.readState().pendingPut?.sessionId)

            currentSession = PushActiveSession("sid-B", "acc-B")
            val store4 = SharedPreferencesInstallationIdStore(prefs = prefs, cipher = cipher)
            val coord4 = PushRegistrationCoordinator(
                pushEnabled = { true },
                store = store4,
                gateway = server,
                tokenProvider = { token },
                sessionProvider = { currentSession },
                permissionGrantedProvider = { true },
            )
            coord4.syncOnColdStartOrForeground()
            val lastPut = server.putCalls.last()
            assertEquals("sid-B", lastPut.sessionIdAtCall)
            assertTrue("B must allocate a fresh sequence > A's sequence", lastPut.request.sequence > 3L)
            assertEquals("sid-B", store4.readState().registered?.sessionId)
            assertNull(store4.readState().pendingPut)
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
