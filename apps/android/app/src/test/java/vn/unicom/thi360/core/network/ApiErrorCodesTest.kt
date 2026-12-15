package vn.unicom.thi360.core.network

import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.appearance.AppearanceRefreshResult
import vn.unicom.thi360.core.appearance.AppearanceRepository
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.image.Thi360ImageLoader
import vn.unicom.thi360.core.network.generated.model.MobileLoginRequest
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.testing.ContractFakeServer

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ApiErrorCodesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var apiServer: ContractFakeServer
    private lateinit var externalServer: ContractFakeServer

    private val testBuildInfo = AppBuildInfo(build = 26121599L, version = "1.2.3")
    private val noOpLogger = object : AppLogger {
        override fun debug(tag: String, message: String) = Unit
        override fun warn(tag: String, message: String) = Unit
    }

    @Before
    fun setUp() {
        apiServer = ContractFakeServer(installDefaultMeHandler = false).start()
        externalServer = ContractFakeServer(installDefaultMeHandler = false).start()
    }

    @After
    fun tearDown() {
        apiServer.shutdown()
        externalServer.shutdown()
    }

    private fun createStack(errorCodes: ApiErrorCodes): Thi360SessionStack =
        Thi360ApiFactory.createSessionStack(
            baseUrl = apiServer.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("access-tok", "refresh-tok", 300, 604800, false, "student.demo", accountId = "acc-1"),
            ),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
            appBuildInfo = testBuildInfo,
            apiErrorCodes = errorCodes,
        )

    private fun updateRequiredBody(code: String = ApiErrorCodes.APP_UPDATE_REQUIRED): String =
        """{"code":"$code","message":"Vui long cap nhat app","fieldErrors":[],"traceId":"t-1"}"""

    @Test
    fun errorCodesFromPublicAuthenticatedImageEvidenceAndAppearanceClientsReachSharedFlowWithoutConsumingBody() = runBlocking(Dispatchers.IO) {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val errorCodes = ApiErrorCodes()
        val observed = CopyOnWriteArrayList<String>()
        val collectorJob = launch(Dispatchers.Unconfined) {
            errorCodes.events.collect { observed.add(it) }
        }
        yield()

        try {
            val stack = createStack(errorCodes)
            val messageKey = UUID.randomUUID().toString()
            val fileKey = UUID.randomUUID().toString()
            val uploadPath = "/api/v1/me/support/uploads/$messageKey/$fileKey"

            apiServer.respondJson("POST", "/api/v1/auth/mobile/login", 410, updateRequiredBody("PUBLIC_ERR"))
            apiServer.respondJson("GET", "/api/v1/me", 410, updateRequiredBody("AUTH_ERR"))
            apiServer.respondJson("GET", "/media/avatar.png", 410, updateRequiredBody("IMAGE_ERR"))
            apiServer.respondJson("PUT", uploadPath, 410, updateRequiredBody("EVIDENCE_ERR"))
            apiServer.respondJson("GET", "/mobile/appearance-tokens.json", 410, updateRequiredBody("APPEARANCE_ERR"))

            val publicResult = safeApiCall { stack.publicAuthApi.mobileLogin(MobileLoginRequest("u", "p")) }
            assertTrue(publicResult is ApiResult.HttpFailure)
            assertEquals("PUBLIC_ERR", (publicResult as ApiResult.HttpFailure).error?.code)

            val authResult = safeApiCall { stack.authenticatedAuthApi.me() }
            assertTrue(authResult is ApiResult.HttpFailure)
            assertEquals("AUTH_ERR", (authResult as ApiResult.HttpFailure).error?.code)

            val loader = Thi360ImageLoader.create(
                context = context,
                apiBaseUrl = apiServer.url("/"),
                sessionStack = stack,
            )
            try {
                loader.okHttpClient.newCall(
                    Request.Builder().url(apiServer.url("/media/avatar.png")).build(),
                ).execute().use { resp ->
                    assertEquals(410, resp.code)
                    assertTrue(resp.body.string().contains("IMAGE_ERR"))
                }
            } finally {
                loader.close()
            }

            val pngFile = File(tempFolder.newFolder("ev-err"), "sample.png").apply {
                writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 13, 10, 26, 10, 0, 0))
            }
            val evidenceResult = safeApiCall {
                stack.supportEvidenceApi(stack.authenticatedOkHttpClient)
                    .putMySupportUpload(messageKey, fileKey, pngFile)
            }
            assertTrue(evidenceResult is ApiResult.HttpFailure)
            assertEquals("EVIDENCE_ERR", (evidenceResult as ApiResult.HttpFailure).error?.code)

            val appearanceRepo = AppearanceRepository.create(
                context = context,
                webBaseUrl = apiServer.url("/"),
                environment = Environment.DEV,
                appBuildInfo = testBuildInfo,
                apiErrorCodes = errorCodes,
            )
            val appearanceOutcome = appearanceRepo.refresh(force = true)
            assertEquals(AppearanceRefreshResult.HttpError(410), appearanceOutcome)

            assertEquals(
                listOf("PUBLIC_ERR", "AUTH_ERR", "IMAGE_ERR", "EVIDENCE_ERR", "APPEARANCE_ERR"),
                observed.toList(),
            )
        } finally {
            collectorJob.cancel()
        }
    }

    @Test
    fun gzippedErrorEmitsCodeAndExternalHostErrorIsIgnored() = runBlocking(Dispatchers.IO) {
        val errorCodes = ApiErrorCodes()
        val observed = CopyOnWriteArrayList<String>()
        val collectorJob = launch(Dispatchers.Unconfined) {
            errorCodes.events.collect { observed.add(it) }
        }
        yield()

        try {
            val stack = createStack(errorCodes)
            val rawJson = updateRequiredBody(ApiErrorCodes.APP_UPDATE_REQUIRED)
            val gzipped = ByteArrayOutputStream().apply {
                GZIPOutputStream(this).use { it.write(rawJson.toByteArray(Charsets.UTF_8)) }
            }.toByteArray()

            apiServer.respond("GET", "/api/v1/me") {
                MockResponse()
                    .setResponseCode(410)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Content-Encoding", "gzip")
                    .setBody(Buffer().write(gzipped))
            }
            externalServer.respondJson("GET", "/spoof", 410, updateRequiredBody(ApiErrorCodes.APP_UPDATE_REQUIRED))

            val authResult = safeApiCall { stack.authenticatedAuthApi.me() }
            assertTrue(authResult is ApiResult.HttpFailure)
            assertEquals(ApiErrorCodes.APP_UPDATE_REQUIRED, (authResult as ApiResult.HttpFailure).error?.code)

            // External host returning 410 APP_UPDATE_REQUIRED must NOT emit to ApiErrorCodes
            stack.publicOkHttpClient.newCall(
                Request.Builder().url(externalServer.url("/spoof")).build(),
            ).execute().use { assertEquals(410, it.code) }

            assertEquals(listOf(ApiErrorCodes.APP_UPDATE_REQUIRED), observed.toList())
        } finally {
            collectorJob.cancel()
        }
    }
}
