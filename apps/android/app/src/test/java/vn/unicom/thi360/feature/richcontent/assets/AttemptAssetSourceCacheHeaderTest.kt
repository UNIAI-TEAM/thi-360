package vn.unicom.thi360.feature.richcontent.assets

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.richcontent.model.AttemptAssetRef
import vn.unicom.thi360.testing.PortalTestHarness

/** AC-52: the server now sends `private, max-age` for question images (spec R-5); the app must not start caching them. */
class AttemptAssetSourceCacheHeaderTest {

    private lateinit var cacheDir: File
    private lateinit var harness: PortalTestHarness
    private val attemptId = "00000000-0000-7000-8000-000000000001"
    private val assetId = "00000000-0000-7000-8000-0000000000a1"
    private val assetPath = "/api/v1/me/attempts/$attemptId/assets/$assetId"
    private val imageBytes = ByteArray(4_096) { (it % 251).toByte() }

    @Before
    fun setUp() {
        cacheDir = Files.createTempDirectory("thi360-asset-cache-header-").toFile()
        harness = PortalTestHarness.create(
            initialTokens = Tokens(
                accessToken = "asset-access",
                refreshToken = "asset-refresh",
                accessExpiresIn = 3600,
                refreshExpiresIn = 86400,
                mustChangePassword = false,
                accountId = "acc-asset-cache",
            ),
        )
        harness.server.respond("GET", assetPath) {
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "image/png")
                .addHeader("Cache-Control", "private, max-age=1800")
                .addHeader("Accept-Ranges", "bytes")
                .setBody(Buffer().write(imageBytes))
        }
    }

    @After
    fun tearDown() {
        harness.close()
        cacheDir.deleteRecursively()
    }

    private fun newSource() = AttemptAssetSource(
        attemptId = attemptId,
        baseUrl = harness.server.url("/"),
        client = harness.stack.authenticatedOkHttpClient,
        cacheDir = cacheDir,
        sessionCleanup = harness.sessionCleanup,
    )

    private fun requests() = harness.server.requestCount("GET", assetPath)

    private fun filesOnDisk(): List<File> =
        listOf(cacheDir, harness.storeRootDir).flatMap { root -> root.walk().filter { it.isFile }.toList() }

    @Test
    fun maxAgeResponsesAreKeptOnlyInMemoryAndNeverWrittenToDisk() = runBlocking {
        assertNull("attempt assets must not go through an OkHttp disk cache", harness.stack.authenticatedOkHttpClient.cache)
        val filesBefore = filesOnDisk().toSet()
        val source = newSource()

        assertArrayEquals(imageBytes, source.load(AttemptAssetRef.Attempt(assetId)))
        assertArrayEquals(imageBytes, source.load(AttemptAssetRef.Attempt(assetId)))
        assertEquals(1, requests())
        assertEquals(1, source.memoryCacheEntryCount())
        assertEquals(emptySet<File>(), filesOnDisk().toSet() - filesBefore)

        val nextScreen = newSource()
        assertArrayEquals(imageBytes, nextScreen.load(AttemptAssetRef.Attempt(assetId)))
        assertEquals("a new screen refetches: max-age did not create a shared cache", 2, requests())
        source.close()
        nextScreen.close()
    }

    @Test
    fun memoryCacheIsStillClearedOnLeavingTheScreenLogoutAndAppStart() = runBlocking {
        val leaving = newSource()
        leaving.load(AttemptAssetRef.Attempt(assetId))
        leaving.close()
        assertEquals(0, leaving.memoryCacheEntryCount())

        val loggingOut = newSource()
        loggingOut.load(AttemptAssetRef.Attempt(assetId))
        assertEquals(1, loggingOut.memoryCacheEntryCount())
        harness.sessionCleanup.onLogout("acc-asset-cache")
        assertEquals(0, loggingOut.memoryCacheEntryCount())

        val relaunching = newSource()
        relaunching.load(AttemptAssetRef.Attempt(assetId))
        assertEquals(1, relaunching.memoryCacheEntryCount())
        harness.sessionCleanup.onAppStart()
        assertEquals(0, relaunching.memoryCacheEntryCount())

        relaunching.load(AttemptAssetRef.Attempt(assetId))
        assertEquals(4, requests())
        assertTrue(cacheDir.walk().none { it.isFile })
        loggingOut.close()
        relaunching.close()
    }
}
