package vn.unicom.thi360.feature.account

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.Deflater
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.image.Thi360ImageLoader
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.feature.account.avatar.AvatarEditorTestTags
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
class AvatarUploadTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var server: ContractFakeServer

    @Before
    fun setUp() {
        server = ContractFakeServer().start()
        server.respondApiFixture("GET", "/api/v1/me/profile", 200, "me-profile-200.json")
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun createPickerRegistry(uriProvider: () -> Uri?): ActivityResultRegistryOwner {
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                if (contract is ActivityResultContracts.PickVisualMedia) {
                    @Suppress("UNCHECKED_CAST")
                    dispatchResult(requestCode, uriProvider() as O)
                }
            }
        }
        return object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h720dp")
    fun uploadSendsMultipartFilePartDisablesButtonsWhileBusyAndUpdatesAccountCard() {
        val avatarPath = "/api/v1/avatars/00000000-0000-7000-8000-000000000001"
        val releaseUpload = CountDownLatch(1)
        server.respondDynamic("PUT", "/api/v1/me/avatar") {
            releaseUpload.await(5, TimeUnit.SECONDS)
            ContractFakeServer.apiFixtureResponse(200, "me-avatar-put-200.json")
        }
        server.respond("GET", avatarPath) { pngMockResponse() }

        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val loader = Thi360ImageLoader.create(context, server.url("/"), stack)
        val owner = createPickerRegistry { Uri.parse("content://media/avatar/upload") }

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    AppRoot(
                        preferences = AppPreferences(locale = AppLocale.VI),
                        onSelectLocale = {},
                        onSelectThemeMode = {},
                        sessionManager = stack.sessionManager,
                        validateOnLaunch = false,
                        startDestination = Destination.Account.route,
                        profileGateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/")),
                        imageLoader = loader.imageLoader,
                        apiBaseUrl = server.url("/"),
                        cameraAccess = FakeCameraAccess(hasCamera = false),
                        avatarPreparer = FakeAvatarImagePreparer(),
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(ProfileTestTags.AVATAR_UPLOAD_BUTTON).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            composeRule.onNodeWithTag(ProfileTestTags.AVATAR_UPLOAD_BUTTON).performScrollTo().performClick()
            composeRule.onNodeWithTag(ProfileTestTags.AVATAR_SOURCE_GALLERY).performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(ProfileTestTags.AVATAR_UPLOAD_BUTTON).assertIsNotEnabled()
                    true
                }.getOrDefault(false)
            }

            releaseUpload.countDown()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(ProfileTestTags.SNACKBAR)
                        .assertTextContains("Đã cập nhật ảnh đại diện.")
                    composeRule.onNodeWithTag(AccountTestTags.PROFILE_AVATAR_IMAGE).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            val req = server.requests("PUT", "/api/v1/me/avatar").single()
            assertTrue(req.getHeader("Content-Type").orEmpty().startsWith("multipart/form-data"))
            val bodyText = req.body.clone().readUtf8()
            assertTrue("Multipart part name must be 'file'", bodyText.contains("name=\"file\""))
        } finally {
            loader.close()
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp")
    fun errorMatrix() {
        server.respondSequence(
            "PUT",
            "/api/v1/me/avatar",
            { ContractFakeServer.apiFixtureResponse(413, "me-avatar-put-413-avatar-too-large.json") },
            { ContractFakeServer.apiFixtureResponse(413, "me-avatar-put-413-upload-too-large.json") },
            { ContractFakeServer.apiFixtureResponse(422, "me-avatar-put-422-avatar-dimensions-exceeded.json") },
            { ContractFakeServer.apiFixtureResponse(422, "me-avatar-put-422-avatar-invalid-image.json") },
            { MockResponse().setResponseCode(500) },
            { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START) },
        )

        var unreadableMode = false
        val preparer = FakeAvatarImagePreparer {
            if (unreadableMode) {
                AvatarPrepareResult.Unreadable
            } else {
                AvatarPrepareResult.Prepared(
                    PreparedAvatar(
                        bytes = createSampleJpegBytes(),
                        fileName = "avatar.jpg",
                        mimeType = "image/jpeg",
                    ),
                )
            }
        }
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
        val store = AccountProfileStore(gateway)
        val owner = createPickerRegistry { Uri.parse("content://media/avatar/err") }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                    ProfileScreen(
                        dependencies = ProfileDependencies(
                            profileStore = store,
                            profileGateway = gateway,
                            accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                            sessionManager = stack.sessionManager,
                            imageLoader = coil3.SingletonImageLoader.get(context),
                            apiBaseUrl = server.url("/"),
                            cameraAccess = FakeCameraAccess(hasCamera = false),
                            avatarPreparer = preparer,
                        ),
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.AVATAR_UPLOAD_BUTTON).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        fun pickGalleryAndAssertError(expectedSnippet: String, expectedRequests: Int) {
            composeRule.onNodeWithTag(ProfileTestTags.AVATAR_UPLOAD_BUTTON).performScrollTo().performClick()
            composeRule.onNodeWithTag(ProfileTestTags.AVATAR_SOURCE_GALLERY).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                server.requestCount("PUT", "/api/v1/me/avatar") == expectedRequests && runCatching {
                    composeRule.onNodeWithTag(ProfileTestTags.AVATAR_ERROR)
                        .performScrollTo()
                        .assertTextContains(expectedSnippet, substring = true)
                    true
                }.getOrDefault(false)
            }
        }

        unreadableMode = true
        pickGalleryAndAssertError("Không đọc được ảnh", expectedRequests = 0)
        assertEquals("Unreadable image must make 0 API requests", 0, server.requestCount("PUT", "/api/v1/me/avatar"))

        unreadableMode = false
        pickGalleryAndAssertError("Ảnh quá lớn", expectedRequests = 1)
        pickGalleryAndAssertError("Ảnh quá lớn", expectedRequests = 2)
        pickGalleryAndAssertError("Ảnh có kích thước quá lớn", expectedRequests = 3)
        pickGalleryAndAssertError("Không đọc được ảnh", expectedRequests = 4)
        pickGalleryAndAssertError("Không cập nhật được ảnh đại diện", expectedRequests = 5)
        pickGalleryAndAssertError("Không cập nhật được ảnh đại diện", expectedRequests = 6)
        assertEquals(6, server.requestCount("PUT", "/api/v1/me/avatar"))
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp")
    fun sixMegabyteImagePreparesAndUploadsSuccessfullyAndShowsAdjustButton() {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val largeFile = File(context.cacheDir, "avatar_six_mib_test.png")
        writeUncompressedPngOverSixMiB(largeFile)
        try {
            assertTrue(
                "Input fixture must exceed 6 MiB, was ${largeFile.length()} bytes",
                largeFile.length() >= 6L * 1024L * 1024L,
            )

            server.respondApiFixture("PUT", "/api/v1/me/avatar", 200, "me-avatar-put-200-with-avatar-source.json")
            server.respond("GET", "/api/v1/avatars/00000000-0000-7000-8000-000000000001") { pngMockResponse() }

            val stack = Thi360ApiFactory.createSessionStack(
                baseUrl = server.url("/"),
                environment = Environment.DEV,
                tokenStore = InMemoryTokenStore(testSignedInTokens()),
                localeProvider = { AppLocale.VI },
            )
            val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
            val store = AccountProfileStore(gateway)
            val owner = createPickerRegistry { Uri.fromFile(largeFile) }
            val preparer = AndroidAvatarImagePreparer(context.contentResolver)

            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                        ProfileScreen(
                            dependencies = ProfileDependencies(
                                profileStore = store,
                                profileGateway = gateway,
                                accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                                sessionManager = stack.sessionManager,
                                imageLoader = coil3.SingletonImageLoader.get(context),
                                apiBaseUrl = server.url("/"),
                                cameraAccess = FakeCameraAccess(hasCamera = false),
                                avatarPreparer = preparer,
                            ),
                        )
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(ProfileTestTags.AVATAR_UPLOAD_BUTTON).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            composeRule.onNodeWithTag(ProfileTestTags.AVATAR_UPLOAD_BUTTON).performScrollTo().performClick()
            composeRule.onNodeWithTag(ProfileTestTags.AVATAR_SOURCE_GALLERY).performClick()

            composeRule.waitUntil(timeoutMillis = 15_000) {
                server.requestCount("PUT", "/api/v1/me/avatar") == 1 && runCatching {
                    composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            val req = server.requests("PUT", "/api/v1/me/avatar").single()
            assertTrue(
                "Prepared upload must be within preparer byte limit",
                req.bodySize in 1L..(AndroidAvatarImagePreparer.MAX_BYTES + 4096L),
            )
        } finally {
            largeFile.delete()
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun unknownSaveStatePersistsAcrossInFlightAndRejectedUploadsUntilReloadOrValidUploadSucceeds() {
        val sourcePath = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002"
        val avatarPath = "/api/v1/avatars/00000000-0000-7000-8000-000000000003"
        val uploadedAvatarPath = "/api/v1/avatars/00000000-0000-7000-8000-000000000001"
        val releaseFirstRejectedUpload = CountDownLatch(1)

        server.respond("GET", avatarPath) { pngMockResponse() }
        server.respond("GET", uploadedAvatarPath) { pngMockResponse() }
        server.respond("GET", sourcePath) {
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "image/png")
                .setBody(okio.Buffer().write(createSamplePngBytes(width = 60, height = 120)))
        }
        server.respondSequence(
            "GET",
            "/api/v1/me/profile",
            { ContractFakeServer.apiFixtureResponse(200, "me-profile-200-with-avatar-source.json") },
            { MockResponse().setResponseCode(500) },
            { ContractFakeServer.apiFixtureResponse(200, "me-profile-200-with-avatar-source.json") },
            { MockResponse().setResponseCode(500) },
        )
        server.respond("PUT", "/api/v1/me/avatar/focus") {
            MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        }
        server.respondSequence(
            "PUT",
            "/api/v1/me/avatar",
            {
                releaseFirstRejectedUpload.await(5, TimeUnit.SECONDS)
                ContractFakeServer.apiFixtureResponse(413, "me-avatar-put-413-avatar-too-large.json")
            },
            { ContractFakeServer.apiFixtureResponse(422, "me-avatar-put-422-avatar-dimensions-exceeded.json") },
            { ContractFakeServer.apiFixtureResponse(200, "me-avatar-put-200-with-avatar-source.json") },
        )

        var unreadableMode = false
        val preparer = FakeAvatarImagePreparer {
            if (unreadableMode) {
                AvatarPrepareResult.Unreadable
            } else {
                AvatarPrepareResult.Prepared(
                    PreparedAvatar(
                        bytes = createSampleJpegBytes(),
                        fileName = "avatar.jpg",
                        mimeType = "image/jpeg",
                    ),
                )
            }
        }
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(testSignedInTokens()),
            localeProvider = { AppLocale.VI },
        )
        val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))
        val store = AccountProfileStore(gateway)
        val owner = createPickerRegistry { Uri.parse("content://media/avatar/unknown-flow") }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                vn.unicom.thi360.core.theme.Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                    ProfileScreen(
                        dependencies = ProfileDependencies(
                            profileStore = store,
                            profileGateway = gateway,
                            accountDeletionGateway = OpenApiAccountDeletionGateway.fromSessionStack(stack, server.url("/")),
                            sessionManager = stack.sessionManager,
                            imageLoader = coil3.SingletonImageLoader.get(context),
                            apiBaseUrl = server.url("/"),
                            cameraAccess = FakeCameraAccess(hasCamera = false),
                            avatarPreparer = preparer,
                        ),
                    )
                }
            }
        }

        fun enterUnknownState() {
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            composeRule.onNodeWithTag(AvatarEditorTestTags.SAVE_BUTTON).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(AvatarEditorTestTags.EDITOR_UNKNOWN_BANNER).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            composeRule.onNodeWithTag(AvatarEditorTestTags.CANCEL_BUTTON).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(AvatarEditorTestTags.SCREEN).assertDoesNotExist()
                    composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_BANNER).performScrollTo().assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
        }

        fun assertUnknownStateIntact(expectRetryEnabled: Boolean) {
            composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_AVATAR_FRAME).performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag(ProfileTestTags.AVATAR_IMAGE).assertDoesNotExist()
            composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).assertDoesNotExist()
            composeRule.onNodeWithTag(ProfileTestTags.AVATAR_REMOVE_BUTTON).assertDoesNotExist()
            composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_BANNER).performScrollTo().assertIsDisplayed()
            val retryButton = composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_RETRY_BUTTON).performScrollTo()
            retryButton.assertIsDisplayed()
            if (expectRetryEnabled) {
                retryButton.assertIsEnabled()
            } else {
                retryButton.assertIsNotEnabled()
            }
        }

        enterUnknownState()
        assertUnknownStateIntact(expectRetryEnabled = true)

        unreadableMode = true
        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_UPLOAD_BUTTON).performScrollTo().performClick()
        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_SOURCE_GALLERY).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.AVATAR_ERROR)
                    .performScrollTo()
                    .assertTextContains("Không đọc được ảnh", substring = true)
                true
            }.getOrDefault(false)
        }
        assertUnknownStateIntact(expectRetryEnabled = true)

        unreadableMode = false
        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_UPLOAD_BUTTON).performScrollTo().performClick()
        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_SOURCE_GALLERY).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.AVATAR_UPLOAD_BUTTON).performScrollTo().assertIsNotEnabled()
                true
            }.getOrDefault(false)
        }
        assertUnknownStateIntact(expectRetryEnabled = false)

        releaseFirstRejectedUpload.countDown()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            server.requestCount("PUT", "/api/v1/me/avatar") == 1 && runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.AVATAR_ERROR)
                    .performScrollTo()
                    .assertTextContains("Ảnh quá lớn", substring = true)
                true
            }.getOrDefault(false)
        }
        assertUnknownStateIntact(expectRetryEnabled = true)

        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_UPLOAD_BUTTON).performScrollTo().performClick()
        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_SOURCE_GALLERY).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            server.requestCount("PUT", "/api/v1/me/avatar") == 2 && runCatching {
                composeRule.onNodeWithTag(ProfileTestTags.AVATAR_ERROR)
                    .performScrollTo()
                    .assertTextContains("Ảnh có kích thước quá lớn", substring = true)
                true
            }.getOrDefault(false)
        }
        assertUnknownStateIntact(expectRetryEnabled = true)

        composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_RETRY_BUTTON).performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_BANNER).assertDoesNotExist()
                composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_AVATAR_FRAME).assertDoesNotExist()
        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_ERROR).assertDoesNotExist()
        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_REMOVE_BUTTON).performScrollTo().assertIsDisplayed()

        enterUnknownState()
        assertUnknownStateIntact(expectRetryEnabled = true)

        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_UPLOAD_BUTTON).performScrollTo().performClick()
        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_SOURCE_GALLERY).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            server.requestCount("PUT", "/api/v1/me/avatar") == 3 && runCatching {
                composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_BANNER).assertDoesNotExist()
                composeRule.onNodeWithTag(AvatarEditorTestTags.ADJUST_BUTTON).performScrollTo().assertIsDisplayed()
                composeRule.onNodeWithTag(ProfileTestTags.SNACKBAR)
                    .assertTextContains("Đã cập nhật ảnh đại diện.")
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag(AvatarEditorTestTags.UNKNOWN_AVATAR_FRAME).assertDoesNotExist()
        composeRule.onNodeWithTag(ProfileTestTags.AVATAR_REMOVE_BUTTON).performScrollTo().assertIsDisplayed()
    }

    private fun writeUncompressedPngOverSixMiB(target: File) {
        val width = 1500
        val height = 1500
        val rowLen = 1 + width * 3
        val raw = ByteArray(rowLen * height)
        for (y in 0 until height) {
            val base = y * rowLen
            raw[base] = 0
            for (x in 0 until width) {
                val offset = base + 1 + x * 3
                raw[offset] = ((x + y) and 0xFF).toByte()
                raw[offset + 1] = ((x * 2) and 0xFF).toByte()
                raw[offset + 2] = ((y * 2) and 0xFF).toByte()
            }
        }
        val deflater = Deflater(Deflater.NO_COMPRESSION)
        deflater.setInput(raw)
        deflater.finish()
        val idatOut = ByteArrayOutputStream(raw.size + 1024)
        val buf = ByteArray(65536)
        while (!deflater.finished()) {
            val count = deflater.deflate(buf)
            idatOut.write(buf, 0, count)
        }
        deflater.end()
        val idat = idatOut.toByteArray()

        fun writeChunk(out: DataOutputStream, type: String, data: ByteArray) {
            out.writeInt(data.size)
            val typeBytes = type.toByteArray(Charsets.US_ASCII)
            out.write(typeBytes)
            out.write(data)
            val crc = CRC32().apply {
                update(typeBytes)
                update(data)
            }.value
            out.writeInt(crc.toInt())
        }

        val ihdr = ByteArrayOutputStream(13).apply {
            DataOutputStream(this).use { d ->
                d.writeInt(width)
                d.writeInt(height)
                d.writeByte(8)
                d.writeByte(2)
                d.writeByte(0)
                d.writeByte(0)
                d.writeByte(0)
            }
        }.toByteArray()

        target.outputStream().buffered().use { rawOut ->
            DataOutputStream(rawOut).use { out ->
                out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
                writeChunk(out, "IHDR", ihdr)
                writeChunk(out, "IDAT", idat)
                writeChunk(out, "IEND", ByteArray(0))
            }
        }
    }
}
