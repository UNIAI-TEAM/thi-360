package vn.unicom.thi360.core.network

import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import vn.unicom.thi360.BuildConfig
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.appearance.AppearanceRepository
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.image.Thi360ImageLoader
import vn.unicom.thi360.core.network.generated.model.MobileLoginRequest
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.realtime.PRINCIPAL_HEADER_NAME
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.storage.AccountScopedStoreProvider
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.account.OpenApiProfileGateway
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.model.AttemptAssetRef
import vn.unicom.thi360.feature.support.SupportRepository
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
class AppBuildHeaderTest {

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

    private fun createStack(
        baseUrl: String = apiServer.url("/"),
        tokens: Tokens? = Tokens(
            accessToken = "access-tok",
            refreshToken = "refresh-tok",
            accessExpiresIn = 300,
            refreshExpiresIn = 604800,
            mustChangePassword = false,
            username = "student.demo",
            accountId = "acc-1",
        ),
        apiErrorCodes: ApiErrorCodes = ApiErrorCodes(),
    ): Thi360SessionStack = Thi360ApiFactory.createSessionStack(
        baseUrl = baseUrl,
        environment = Environment.DEV,
        tokenStore = InMemoryTokenStore(tokens),
        localeProvider = { AppLocale.VI },
        logger = noOpLogger,
        resolveAccountIdOnAuth = false,
        appBuildInfo = testBuildInfo,
        apiErrorCodes = apiErrorCodes,
    )

    private fun assertHasBuildHeaders(request: RecordedRequest?, context: String) {
        requireNotNull(request) { "Expected recorded request for $context" }
        assertEquals("$context platform header", Thi360RequestInterceptor.PLATFORM_ANDROID, request.getHeader(Thi360RequestInterceptor.HEADER_PLATFORM))
        assertEquals("$context build header", testBuildInfo.build.toString(), request.getHeader(Thi360RequestInterceptor.HEADER_APP_BUILD))
        assertEquals("$context version header", testBuildInfo.version, request.getHeader(Thi360RequestInterceptor.HEADER_APP_VERSION))
    }

    private fun assertNoBuildHeaders(request: RecordedRequest?, context: String) {
        requireNotNull(request) { "Expected recorded request for $context" }
        assertNull("$context must not send platform header", request.getHeader(Thi360RequestInterceptor.HEADER_PLATFORM))
        assertNull("$context must not send build header", request.getHeader(Thi360RequestInterceptor.HEADER_APP_BUILD))
        assertNull("$context must not send version header", request.getHeader(Thi360RequestInterceptor.HEADER_APP_VERSION))
    }

    @Test
    fun appBuildInfoReadsBuildConfig() {
        val info = AppBuildInfo.fromBuildConfig()
        assertEquals(BuildConfig.VERSION_CODE.toLong(), info.build)
        assertEquals(BuildConfig.VERSION_NAME, info.version)
    }

    @Test
    fun publicAuthenticatedImageAvatarEvidenceAssetAndAppearanceRequestsCarryAllThreeHeaders() = runBlocking(Dispatchers.IO) {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val stack = createStack()

        apiServer.respondJson("POST", "/api/v1/auth/mobile/login", 200, ContractFixtureLoader.readAuthFixture("login-200.json"))
        apiServer.respondJson("GET", "/api/v1/me", 200, ContractFixtureLoader.readApiFixture("me-200.json"))
        apiServer.respond("GET", "/media/avatar.png") {
            MockResponse().setResponseCode(200).addHeader("Content-Type", "image/png").setBody("png")
        }
        apiServer.respond("GET", "/api/v1/me/avatar/source/src-1") {
            MockResponse().setResponseCode(200).addHeader("Content-Type", "image/png").setBody("png-source")
        }
        apiServer.respondJson("GET", "/api/v1/me/support/tickets", 200, """{"items":[],"nextCursor":null}""")
        val messageKey = UUID.randomUUID().toString()
        val fileKey = UUID.randomUUID().toString()
        val uploadPath = "/api/v1/me/support/uploads/$messageKey/$fileKey"
        apiServer.respond("PUT", uploadPath) {
            MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody("""{"fileId":"${UUID.randomUUID()}","state":"READY"}""")
        }
        apiServer.respond("GET", "/api/v1/me/attempts/att-1/assets/asset-1") {
            MockResponse().setResponseCode(200).addHeader("Content-Type", "image/png").setBody("img-bytes")
        }
        apiServer.respond("GET", "/mobile/appearance-tokens.json") {
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody(ContractFixtureLoader.readAppearanceFixture("tokens-thi360-green.json"))
        }

        stack.publicAuthApi.mobileLogin(MobileLoginRequest("student", "secret"))
        assertHasBuildHeaders(apiServer.lastRequest("POST", "/api/v1/auth/mobile/login"), "public login")

        stack.authenticatedAuthApi.me()
        assertHasBuildHeaders(apiServer.lastRequest("GET", "/api/v1/me"), "authenticated me")

        val loader = Thi360ImageLoader.create(
            context = context,
            apiBaseUrl = apiServer.url("/"),
            sessionStack = stack,
        )
        try {
            loader.okHttpClient.newCall(
                Request.Builder().url(apiServer.url("/media/avatar.png")).build(),
            ).execute().use { assertEquals(200, it.code) }
            assertHasBuildHeaders(apiServer.lastRequest("GET", "/media/avatar.png"), "image loader")
        } finally {
            loader.close()
        }

        val profileGateway = OpenApiProfileGateway.fromSessionStack(stack, apiServer.url("/"))
        profileGateway.fetchAvatarSource("/api/v1/me/avatar/source/src-1")
        assertHasBuildHeaders(apiServer.lastRequest("GET", "/api/v1/me/avatar/source/src-1"), "avatar source")

        val stores = AccountScopedStoreProvider(tempFolder.newFolder("support-hdr")) { "acc-1" }
        val supportRepo = checkNotNull(SupportRepository.forSession(stack, stores) { true })
        supportRepo.ticketSummary()
        assertHasBuildHeaders(apiServer.lastRequest("GET", "/api/v1/me/support/tickets"), "support tickets")

        val pngFile = File(tempFolder.newFolder("ev"), "sample.png").apply {
            writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 13, 10, 26, 10, 0, 0))
        }
        val evidenceApi = stack.supportEvidenceApi(stack.authenticatedOkHttpClient)
        evidenceApi.putMySupportUpload(messageKey, fileKey, pngFile)
        assertHasBuildHeaders(apiServer.lastRequest("PUT", uploadPath), "evidence upload")

        val assetSource = AttemptAssetSource.create(
            context = context,
            attemptId = "att-1",
            sessionStack = stack,
            baseUrl = apiServer.url("/"),
        )
        assetSource.load(AttemptAssetRef.Attempt("asset-1"))
        assertHasBuildHeaders(apiServer.lastRequest("GET", "/api/v1/me/attempts/att-1/assets/asset-1"), "attempt asset")

        val appearanceRepo = AppearanceRepository.create(
            context = context,
            webBaseUrl = apiServer.url("/"),
            environment = Environment.DEV,
            appBuildInfo = testBuildInfo,
        )
        appearanceRepo.refresh(force = true)
        assertHasBuildHeaders(apiServer.lastRequest("GET", "/mobile/appearance-tokens.json"), "appearance")
    }

    @Test
    fun sseStreamCarriesAllThreeHeadersOnInitialConnectAndReconnect() = runBlocking(Dispatchers.IO) {
        val sseServer = MockWebServer()
        val sseRequests = CopyOnWriteArrayList<RecordedRequest>()
        val connectAttempts = AtomicInteger(0)
        sseServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/api/v1/me/events") {
                    sseRequests.add(request)
                    val attempt = connectAttempts.incrementAndGet()
                    return if (attempt == 1) {
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Content-Type", "text/event-stream")
                            .addHeader(PRINCIPAL_HEADER_NAME, "p-sse-1")
                            .setBody("event: ready\ndata: {}\n\n")
                    } else {
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Content-Type", "text/event-stream")
                            .addHeader(PRINCIPAL_HEADER_NAME, "p-sse-1")
                            .setBody("event: ready\ndata: {}\n\nevent: ping\ndata: {}\n\n")
                    }
                }
                return MockResponse().setResponseCode(404)
            }
        }
        sseServer.start()
        val stack = createStack(baseUrl = sseServer.url("/").toString())
        try {
            stack.principalStore.bind("p-sse-1")
            val sub = stack.realtimeHub.subscribe(RealtimeTopic.LEARNER_BELL) {}
            try {
                val deadline = System.currentTimeMillis() + 8_000L
                while (sseRequests.size < 2 && System.currentTimeMillis() < deadline) {
                    delay(50)
                }
                assertTrue("Expected SSE initial connect and reconnect, got ${sseRequests.size}", sseRequests.size >= 2)
                assertHasBuildHeaders(sseRequests[0], "SSE initial connect")
                assertHasBuildHeaders(sseRequests[1], "SSE reconnect")
            } finally {
                sub.close()
            }
        } finally {
            stack.realtimeHub.close()
            sseServer.shutdown()
        }
    }

    @Test
    fun externalHostDirectAndRedirectRequestsDoNotReceiveBuildHeaders() = runBlocking(Dispatchers.IO) {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val stack = createStack()
        val externalUrl = externalServer.url("/cdn/file.png")

        externalServer.respond("GET", "/cdn/file.png") {
            MockResponse().setResponseCode(200).setBody("external")
        }
        apiServer.respond("GET", "/api/v1/redirect-out") {
            MockResponse()
                .setResponseCode(302)
                .addHeader("Location", externalUrl)
        }

        // Direct call to external host via ImageLoader (even if caller manually attached headers)
        val loader = Thi360ImageLoader.create(
            context = context,
            apiBaseUrl = apiServer.url("/"),
            sessionStack = stack,
        )
        try {
            val directReq = Request.Builder()
                .url(externalUrl)
                .header(Thi360RequestInterceptor.HEADER_PLATFORM, "SPOOF")
                .header(Thi360RequestInterceptor.HEADER_APP_BUILD, "999")
                .header(Thi360RequestInterceptor.HEADER_APP_VERSION, "9.9.9")
                .build()
            loader.okHttpClient.newCall(directReq).execute().use { assertEquals(200, it.code) }
            assertNoBuildHeaders(externalServer.lastRequest("GET", "/cdn/file.png"), "external direct")
        } finally {
            loader.close()
        }

        // Redirect from Thi360 API host -> external host
        stack.publicOkHttpClient.newCall(
            Request.Builder().url(apiServer.url("/api/v1/redirect-out")).build(),
        ).execute().use { assertEquals(200, it.code) }

        assertHasBuildHeaders(apiServer.lastRequest("GET", "/api/v1/redirect-out"), "redirect hop 1 (Thi360)")
        val externalReqs = externalServer.requests("GET", "/cdn/file.png")
        assertEquals(2, externalReqs.size)
        assertNoBuildHeaders(externalReqs[1], "redirect hop 2 (external)")
    }

    @Test
    fun streamingRequestBodyWithNullContentTypeAndUnknownLengthIsNotBufferedIntoRam() = runBlocking(Dispatchers.IO) {
        val stack = createStack()
        apiServer.respond("POST", "/api/v1/me/stream-upload") {
            MockResponse().setResponseCode(200).setBody("ok")
        }
        val writeCalls = AtomicInteger(0)
        val streamingBody = object : RequestBody() {
            override fun contentType(): MediaType? = null
            override fun contentLength(): Long = -1L
            override fun writeTo(sink: BufferedSink) {
                writeCalls.incrementAndGet()
                sink.writeUtf8("streaming-binary-payload")
            }
        }
        stack.authenticatedOkHttpClient.newCall(
            Request.Builder()
                .url(apiServer.url("/api/v1/me/stream-upload"))
                .post(streamingBody)
                .build(),
        ).execute().use { response ->
            assertEquals(200, response.code)
        }
        assertEquals(
            "Streaming RequestBody with null contentType and unknown contentLength must not be buffered by interceptor",
            1,
            writeCalls.get(),
        )
    }

    @Test
    fun userFreeTextContainingUnknownSentinelIsAllowedWhileRealEnumPlaceholderIsBlocked() = runBlocking(Dispatchers.IO) {
        val stack = createStack()
        val jsonMedia = "application/json; charset=utf-8".toMediaType()
        apiServer.respondJson("POST", "/api/v1/me/support/tickets", 200, """{"ok":true}""")
        apiServer.respondJson("GET", "/api/v1/me/history", 200, """{"items":[]}""")

        stack.authenticatedOkHttpClient.newCall(
            Request.Builder()
                .url(apiServer.url("/api/v1/me/support/tickets"))
                .post("""{"category":"OTHER","text":"unknown_default_open_api"}""".toRequestBody(jsonMedia))
                .build(),
        ).execute().use { response ->
            assertEquals(200, response.code)
        }

        stack.authenticatedOkHttpClient.newCall(
            Request.Builder()
                .url(apiServer.url("/api/v1/me/history?q=unknown_default_open_api"))
                .get()
                .build(),
        ).execute().use { response ->
            assertEquals(200, response.code)
        }

        val blockedQuery = runCatching {
            stack.authenticatedOkHttpClient.newCall(
                Request.Builder()
                    .url(apiServer.url("/api/v1/me/orders?state=unknown_default_open_api"))
                    .get()
                    .build(),
            ).execute()
        }
        assertTrue(
            "Enum query parameter with unknown_default_open_api must be blocked",
            blockedQuery.exceptionOrNull() is IOException,
        )

        val blockedBody = runCatching {
            stack.authenticatedOkHttpClient.newCall(
                Request.Builder()
                    .url(apiServer.url("/api/v1/me/support/tickets"))
                    .post("""{"category":"unknown_default_open_api","text":"normal text"}""".toRequestBody(jsonMedia))
                    .build(),
            ).execute()
        }
        assertTrue(
            "Enum JSON field with unknown_default_open_api must be blocked",
            blockedBody.exceptionOrNull() is IOException,
        )
    }
}
