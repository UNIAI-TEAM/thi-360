package vn.unicom.thi360.core.image

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.memory.MemoryCache
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.AppLogger
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.realtime.PRINCIPAL_HEADER_NAME
import vn.unicom.thi360.core.realtime.PrincipalMismatchException
import vn.unicom.thi360.core.session.LoginOutcome
import vn.unicom.thi360.core.session.SessionCleanup
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
class ImageLoaderTest {

    @get:Rule
    val testTimeout: TestRule = TestRule { base: Statement, description: Description ->
        object : Statement() {
            override fun evaluate() {
                val targetThread = Thread.currentThread()
                val done = CountDownLatch(1)
                val timedOut = AtomicBoolean(false)
                val watchdog = Thread({
                    if (!done.await(30, TimeUnit.SECONDS)) {
                        timedOut.set(true)
                        targetThread.interrupt()
                    }
                }, "test-watchdog-${description.methodName}").apply {
                    isDaemon = true
                    start()
                }
                try {
                    base.evaluate()
                } finally {
                    done.countDown()
                    watchdog.interrupt()
                    Thread.interrupted()
                }
                if (timedOut.get()) {
                    throw AssertionError("${description.methodName} exceeded 30s timeout")
                }
            }
        }
    }

    private lateinit var apiServer: ContractFakeServer
    private lateinit var externalServer: ContractFakeServer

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

    @Test
    fun bearerAttachedOnlyToApiHostDiskCacheDisabledAndLogoutClearsMemoryCache() {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val cleanupDir = Files.createTempDirectory("thi360-img-cleanup-").toFile()
        val pngBytes = ByteArrayOutputStream().apply {
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()

        apiServer.respond("GET", "/media/avatar.png") {
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "image/png")
                .setBody(Buffer().write(pngBytes))
        }
        externalServer.respond("GET", "/cdn/banner.png") {
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "image/png")
                .setBody(Buffer().write(pngBytes))
        }

        val sessionCleanup = SessionCleanup(cleanupDir)
        val loader = Thi360ImageLoader.create(
            context = context,
            apiBaseUrl = "http://localhost:${apiServer.port()}",
            baseOkHttpClient = OkHttpClient(),
            accessTokenProvider = { "secret-bearer-token" },
            sessionCleanup = sessionCleanup,
        )

        try {
            // 1. Disk cache must be completely disabled (both OkHttp and Coil).
            assertNull("OkHttp disk cache must be null for authenticated images", loader.okHttpClient.cache)
            assertNull("Coil disk cache must be null for authenticated images", loader.imageLoader.diskCache)

            // 2. Request to API host ("localhost") attaches Authorization: Bearer.
            loader.okHttpClient.newCall(
                Request.Builder().url("http://localhost:${apiServer.port()}/media/avatar.png").build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            assertEquals(
                "Bearer secret-bearer-token",
                apiServer.lastRequest("GET", "/media/avatar.png")?.getHeader("Authorization"),
            )

            // 3. Request to non-API host ("127.0.0.1") MUST NOT attach Authorization header (even if caller tried).
            loader.okHttpClient.newCall(
                Request.Builder()
                    .url("http://127.0.0.1:${externalServer.port()}/cdn/banner.png")
                    .header("Authorization", "Bearer leaked")
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            assertNull(
                "Non-API host must never receive Authorization header",
                externalServer.lastRequest("GET", "/cdn/banner.png")?.getHeader("Authorization"),
            )

            // 4. Memory cache is cleared automatically when SessionCleanup.onLogout runs.
            val cache = checkNotNull(loader.imageLoader.memoryCache)
            val key = MemoryCache.Key("authenticated-avatar")
            val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            cache[key] = MemoryCache.Value(bitmap.asImage())
            assertNotNull(cache[key])

            runBlocking { sessionCleanup.onLogout("account-1") }
            assertNull("SessionCleanup.onLogout must clear Coil memory cache", cache[key])
        } finally {
            loader.close()
            cleanupDir.deleteRecursively()
        }
    }

    @Test
    fun applicationImplementsSingletonImageLoaderFactory() {
        val app = ApplicationProvider.getApplicationContext<Thi360Application>()
        assertSame(
            "Coil SingletonImageLoader must return Thi360Application's session-wired ImageLoader",
            app.imageLoader.imageLoader,
            SingletonImageLoader.get(app),
        )
    }

    @Test
    fun unauthorizedImageRequestWithoutBearerNeverReplaysWithUserBTokenAfterAccountSwitch() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val server = MockWebServer()
        server.start()
        val imageRequestSeen = CountDownLatch(1)
        val allowImage401 = CountDownLatch(1)
        val userBImageReplays = AtomicInteger(0)
        val refreshCalls = AtomicInteger(0)

        val loginBBody = ContractFixtureLoader.readAuthFixture("login-200.json")
            .replace("fixture-access-token", "token-B-img")
            .replace("fixture-refresh-token", "refresh-B-img")
        val refreshBBody = ContractFixtureLoader.readAuthFixture("refresh-200.json")
            .replace("fixture-access-token", "token-B-img-2")
            .replace("fixture-refresh-token", "refresh-B-img-2")
        val unauthorizedBody = ContractFixtureLoader.readApiFixture("me-401-unauthenticated.json")

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/login" -> ContractFixtureLoader.jsonResponse(200, loginBBody)

                "/api/v1/auth/mobile/refresh" -> {
                    refreshCalls.incrementAndGet()
                    ContractFixtureLoader.jsonResponse(200, refreshBBody)
                }

                "/media/private-avatar.png" -> {
                    if (request.getHeader("Authorization") == null) {
                        imageRequestSeen.countDown()
                        allowImage401.await(5, TimeUnit.SECONDS)
                        ContractFixtureLoader.jsonResponse(401, unauthorizedBody)
                    } else {
                        userBImageReplays.incrementAndGet()
                        MockResponse().setResponseCode(200).setBody("leaked-image")
                    }
                }

                else -> MockResponse().setResponseCode(404)
            }
        }

        val noOpLogger = object : AppLogger {
            override fun debug(tag: String, message: String) = Unit
            override fun warn(tag: String, message: String) = Unit
        }
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(initial = null),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        val loader = Thi360ImageLoader.create(
            context = context,
            apiBaseUrl = server.url("/").toString(),
            sessionStack = stack,
        )

        try {
            val imageCall = async(Dispatchers.IO) {
                loader.okHttpClient.newCall(
                    Request.Builder().url(server.url("/media/private-avatar.png")).build(),
                ).execute().use { it.code }
            }
            assertTrue(imageRequestSeen.await(5, TimeUnit.SECONDS))
            assertEquals(LoginOutcome.Authenticated, stack.sessionManager.login("userB", "PassB1!"))
            allowImage401.countDown()
            assertEquals(401, imageCall.await())
            assertEquals(
                "Thi360ImageLoader must never replay an unauthenticated 401 image request with User B's token",
                0,
                userBImageReplays.get(),
            )
            assertEquals(
                "Thi360ImageLoader must not trigger token refresh for an unauthenticated 401 image request",
                0,
                refreshCalls.get(),
            )
        } finally {
            loader.close()
            stack.realtimeHub.close()
            server.shutdown()
        }
    }

    @Test
    fun authenticatedImageRequestAInterruptedByLoginBRejectsStaleResponseWithoutSigningOutUserB() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val server = MockWebServer()
        server.start()
        val imageAReachedServer = CountDownLatch(1)
        val releaseImageAResponse = CountDownLatch(1)
        val loginBBody = ContractFixtureLoader.readAuthFixture("login-200.json")
            .replace("fixture-access-token", "token-B-img-live")
            .replace("fixture-refresh-token", "refresh-B-img-live")

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/auth/mobile/login" -> ContractFixtureLoader.jsonResponse(200, loginBBody)

                "/media/avatar-a.png" -> {
                    imageAReachedServer.countDown()
                    releaseImageAResponse.await(5, TimeUnit.SECONDS)
                    MockResponse()
                        .setResponseCode(200)
                        .addHeader(PRINCIPAL_HEADER_NAME, "principal-A")
                        .setBody("image-a")
                }

                else -> MockResponse().setResponseCode(404)
            }
        }

        val noOpLogger = object : AppLogger {
            override fun debug(tag: String, message: String) = Unit
            override fun warn(tag: String, message: String) = Unit
        }
        val tokenStore = InMemoryTokenStore(
            Tokens("token-A-img", "refresh-A-img", 300, 604800, false, "userA", accountId = "acc-A"),
        )
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/").toString(),
            environment = Environment.DEV,
            tokenStore = tokenStore,
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        stack.principalStore.bind("principal-A")
        val loader = Thi360ImageLoader.create(
            context = context,
            apiBaseUrl = server.url("/").toString(),
            sessionStack = stack,
        )

        try {
            val imageCall = async(Dispatchers.IO) {
                runCatching {
                    loader.okHttpClient.newCall(
                        Request.Builder().url(server.url("/media/avatar-a.png")).build(),
                    ).execute().use { it.body.string() }
                }
            }
            assertTrue(imageAReachedServer.await(5, TimeUnit.SECONDS))
            assertEquals(LoginOutcome.Authenticated, stack.sessionManager.login("userB", "PassB1!"))
            stack.principalStore.bind("principal-B")

            releaseImageAResponse.countDown()
            val result = imageCall.await()
            val ex = result.exceptionOrNull() as? PrincipalMismatchException
            assertTrue("Stale image response for A must fail with staleEpoch=true", ex != null && ex.staleEpoch)
            assertEquals("token-B-img-live", tokenStore.read()?.accessToken)
            assertEquals("principal-B", stack.principalStore.current())
            assertEquals(SessionState.Active("userB", isOffline = false), stack.sessionManager.state.value)
        } finally {
            releaseImageAResponse.countDown()
            loader.close()
            stack.realtimeHub.close()
            server.shutdown()
        }
    }

    @Test
    fun imageClientUsesDedicatedDispatcher() {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val noOpLogger = object : AppLogger {
            override fun debug(tag: String, message: String) = Unit
            override fun warn(tag: String, message: String) = Unit
        }
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = apiServer.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(null),
            localeProvider = { AppLocale.VI },
            logger = noOpLogger,
            resolveAccountIdOnAuth = false,
        )
        val stackLoader = Thi360ImageLoader.create(
            context = context,
            apiBaseUrl = apiServer.url("/"),
            sessionStack = stack,
        )
        val baseClient = OkHttpClient()
        val standaloneLoader = Thi360ImageLoader.create(
            context = context,
            apiBaseUrl = apiServer.url("/"),
            baseOkHttpClient = baseClient,
            accessTokenProvider = { null },
        )
        try {
            assertNotSame(
                "ImageLoader created from sessionStack must not share publicOkHttpClient dispatcher",
                stack.publicOkHttpClient.dispatcher,
                stackLoader.okHttpClient.dispatcher,
            )
            assertNotSame(
                "ImageLoader created from baseOkHttpClient must not share caller dispatcher",
                baseClient.dispatcher,
                standaloneLoader.okHttpClient.dispatcher,
            )
        } finally {
            stackLoader.close()
            standaloneLoader.close()
            stack.realtimeHub.close()
        }
    }

    @Test
    fun binaryImageFetchResultSuccessUsesByteArrayContentEquality() {
        val first = BinaryImageFetchResult.Success(byteArrayOf(1, 2, 3, 4))
        val second = BinaryImageFetchResult.Success(byteArrayOf(1, 2, 3, 4))
        val different = BinaryImageFetchResult.Success(byteArrayOf(1, 2, 3, 5))

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertTrue(first != different)
    }
}
