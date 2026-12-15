package vn.unicom.thi360.core.push

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import vn.unicom.thi360.MainActivity
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.appearance.AppearanceCache
import vn.unicom.thi360.core.appearance.AppearanceFetchResponse
import vn.unicom.thi360.core.appearance.AppearanceRemoteSource
import vn.unicom.thi360.core.appearance.AppearanceRepository
import vn.unicom.thi360.core.appearance.CachedAppearance
import vn.unicom.thi360.core.appearance.PaletteApplicationTest
import vn.unicom.thi360.core.biometric.BiometricAvailability
import vn.unicom.thi360.core.biometric.BiometricController
import vn.unicom.thi360.core.biometric.BiometricUnavailableReason
import vn.unicom.thi360.core.biometric.FakeBiometricAvailabilityChecker
import vn.unicom.thi360.core.biometric.FakeBiometricVault
import vn.unicom.thi360.core.biometric.InMemoryBiometricPromptMemoryStore
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.myexams.MyExamsSessionMemory
import vn.unicom.thi360.feature.myexams.MyExamsTestFixtures
import vn.unicom.thi360.feature.notifications.NotificationSessionMemory
import vn.unicom.thi360.feature.notifications.NotificationTestTags
import vn.unicom.thi360.feature.result.ResultTestFixtures
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class UnknownPushTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Thi360Application
    private lateinit var notificationManager: NotificationManager
    private lateinit var server: ContractFakeServer

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        notificationManager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancelAll()
        PushNotificationChannel.ensureCreated(app)

        server = ContractFakeServer().start()
        ResultTestFixtures.installCatalogRoutes(server)
        server.respondJson("GET", "/api/v1/me/exams", 200, MyExamsTestFixtures.encodeResponse(emptyList()))
        server.respondAuthFixture("POST", "/api/v1/auth/mobile/refresh", 200, "refresh-200.json")
        app.setTestOverrides(
            appearanceRepository = AppearanceRepository(
                remoteSource = object : AppearanceRemoteSource {
                    override suspend fun fetch(ifNoneMatch: String?): AppearanceFetchResponse =
                        AppearanceFetchResponse.Ok(PaletteApplicationTest.NAVY_TEAL_JSON, "\"1\"")
                },
                cache = object : AppearanceCache {
                    override fun read(): CachedAppearance? = null
                    override fun write(value: CachedAppearance) = Unit
                },
            ),
            biometricController = BiometricController(
                availabilityChecker = FakeBiometricAvailabilityChecker(
                    BiometricAvailability.Unavailable(BiometricUnavailableReason.NO_HARDWARE),
                ),
                vault = FakeBiometricVault(),
                promptMemoryStore = InMemoryBiometricPromptMemoryStore(),
            ),
            connectivityMonitor = MutableConnectivityMonitor(initialOnline = true),
        )
    }

    @After
    fun tearDown() {
        NotificationSessionMemory.clearAllForTesting()
        MyExamsSessionMemory.clearAllForTesting()
        AppSessionContainer.setTestStack(app, null)
        app.setTestOverrides()
        server.shutdown()
    }

    @Test
    fun foregroundPushWithUnknownKindRefreshesUnreadCountWithoutCrashing() {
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
            kind = "FUTURE_BADGE_UNLOCKED",
            title = "Thông báo mới",
            body = "Cập nhật app để xem",
        )
        handler.handleMessage(
            notificationId = id2,
            kind = "FUTURE_SILENT_KIND",
            title = null,
            body = null,
        )

        assertEquals(2, refreshCalls.get())
        val shadowNm = Shadows.shadowOf(notificationManager)
        assertNotNull(shadowNm.getNotification(id1, PushNotificationChannel.NOTIFICATION_ID_ZERO))
    }

    @Test
    fun tappingUnknownPushNotificationMarksReadAndOpensNotificationsScreen() {
        val unknownId = UUID.fromString("33333333-3333-4000-8000-000000000003")
        val unreadCount = AtomicLong(1L)
        val unknownItemJson = """
            {
              "id": "$unknownId",
              "kind": "FUTURE_BADGE_UNLOCKED",
              "badgeCode": "GOLD_1",
              "createdAt": "2026-12-15T10:00:00Z",
              "readAt": null
            }
        """.trimIndent()
        val listJson = """
            {
              "items": [$unknownItemJson],
              "page": 0,
              "size": 20,
              "totalItems": 1,
              "totalPages": 1
            }
        """.trimIndent()

        server.respondDynamic("GET", "/api/v1/me/notifications/unread-count") {
            ContractFakeServer.jsonResponse(200, """{"count":${unreadCount.get()}}""")
        }
        server.respondJson("GET", "/api/v1/me/notifications/$unknownId", 200, unknownItemJson)
        server.respondJson("GET", "/api/v1/me/notifications", 200, listJson)
        server.respondDynamic("POST", "/api/v1/me/notifications/$unknownId/read") {
            unreadCount.decrementAndGet()
            MockResponse().setResponseCode(204)
        }

        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(
                Tokens("acc", "ref", 300, 604800, mustChangePassword = false, username = "hv01", accountId = "acc-1"),
            ),
            localeProvider = { AppLocale.VI },
            startLocked = false,
            resolveAccountIdOnAuth = false,
        )
        AppSessionContainer.setTestStack(app, stack)

        val tapIntent = Intent(app, MainActivity::class.java).apply {
            putExtra(PushNotificationChannel.EXTRA_NOTIFICATION_ID, unknownId.toString())
            putExtra(PushNotificationChannel.EXTRA_NOTIFICATION_KIND, "FUTURE_BADGE_UNLOCKED")
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, tapIntent).setup()
        try {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(NotificationTestTags.SCREEN))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitUntil(5_000L) {
                server.requestCount("POST", "/api/v1/me/notifications/$unknownId/read") == 1
            }
            assertEquals(1, server.requestCount("GET", "/api/v1/me/notifications/$unknownId"))
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
