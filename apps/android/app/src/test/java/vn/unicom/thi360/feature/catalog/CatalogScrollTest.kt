package vn.unicom.thi360.feature.catalog

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.shell.Thi360App
import vn.unicom.thi360.testing.ContractFakeServer
import vn.unicom.thi360.testing.PortalTestHarness

@RunWith(RobolectricTestRunner::class)
class CatalogScrollTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun scrollsSixtyCardsWithStableCodeKeysAndNoDuplicatePageRequests() {
        val all60 = (1..60).map { "SCR-${it.toString().padStart(2, '0')}" }
        PortalTestHarness.create(
            initialTokens = CatalogTestFixtures.activeStudentTokens(),
        ) {
            CatalogTestFixtures.installDefaultStorefrontRoutes(this)
            respondDynamic("GET", "/api/v1/public/storefront/products") { req ->
                val page = req.requestUrl?.queryParameter("page")?.toIntOrNull() ?: 0
                val chunk = all60.drop(page * 12).take(12)
                ContractFakeServer.jsonResponse(
                    200,
                    CatalogTestFixtures.productsPageFromCertifiedCard(
                        codes = chunk,
                        page = page,
                        totalItems = 60,
                        totalPages = 5,
                    ),
                )
            }
        }.use { harness ->
            val feedStore = CatalogFeedStore()
            val deps = CatalogTestFixtures.createDependencies(harness, feedStore = feedStore)
            composeRule.setContent {
                CompositionLocalProvider(LocalCatalogDependencies provides deps) {
                    Thi360App(preferences = AppPreferences(locale = AppLocale.VI))
                }
            }

            composeRule.waitUntilIdle {
                composeRule.onAllNodesWithTag(CatalogTestTags.LIST).fetchSemanticsNodes().isNotEmpty()
            }
            val ctrl = feedStore.getOrCreate("acc-catalog-1", 0L, deps)
            for (pageIndex in 0 until 5) {
                val expectedCount = (pageIndex + 1) * 12
                composeRule.waitUntilIdle {
                    (ctrl.state.value.loadState as? LoadState.Loaded)
                        ?.value?.items?.size == expectedCount
                }
                composeRule.waitForIdle()
                val lastCodeOnPage = all60[expectedCount - 1]
                composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey(lastCodeOnPage)
                composeRule.waitForIdle()
            }

            composeRule.onNodeWithTag(CatalogTestTags.productCard("SCR-60")).assertIsDisplayed()

            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("SCR-01")
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("SCR-60")
            composeRule.waitForIdle()

            val productReqs = harness.server.requests("GET", "/api/v1/public/storefront/products")
            val requestedPages = productReqs.mapNotNull { it.requestUrl?.queryParameter("page")?.toIntOrNull() }
            assertEquals(listOf(0, 1, 2, 3, 4), requestedPages)
        }
    }

    @Test
    fun updateScrollPositionDoesNotEmitNewCatalogFeedState() = runBlocking {
        PortalTestHarness.create(
            initialTokens = CatalogTestFixtures.activeStudentTokens(),
        ) {
            CatalogTestFixtures.installDefaultStorefrontRoutes(this)
        }.use { harness ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val gateway = OpenApiCatalogGateway.create(harness.server.url("/"), harness.stack)
                val controller = CatalogFeedController(
                    gateway = gateway,
                    sessionManager = harness.stack.sessionManager,
                    connectivityMonitor = harness.connectivityMonitor,
                    scope = scope,
                )
                controller.ensureInitialized()
                val deadline = System.currentTimeMillis() + 5_000L
                while (System.currentTimeMillis() < deadline) {
                    val s = controller.state.value
                    val loaded = s.loadState as? LoadState.Loaded
                    if (loaded != null &&
                        loaded.value.items.isNotEmpty() &&
                        loaded.value.items.all { s.accessMap[it.code] is AccessCell.Ready }
                    ) {
                        break
                    }
                    delay(15L)
                }

                val stateBefore = controller.state.value
                val emissions = AtomicInteger(0)
                val collectJob = launch(Dispatchers.Unconfined) {
                    controller.state.drop(1).collect {
                        emissions.incrementAndGet()
                    }
                }
                try {
                    for (step in 1..25) {
                        controller.updateScrollPosition(index = step / 3, offset = step * 48)
                    }
                    assertEquals(
                        "Updating scroll position must not emit new CatalogFeedState values",
                        0,
                        emissions.get(),
                    )
                    assertSame(
                        "CatalogFeedState instance must remain unchanged across scroll updates",
                        stateBefore,
                        controller.state.value,
                    )
                } finally {
                    collectJob.cancel()
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun scrollingCatalogDoesNotEmitFeedStateAndRestoresPositionAfterDetailReturn() {
        val all30 = (1..30).map { "NOEMIT-${it.toString().padStart(2, '0')}" }
        PortalTestHarness.create(
            initialTokens = CatalogTestFixtures.activeStudentTokens(),
        ) {
            CatalogTestFixtures.installDefaultStorefrontRoutes(this)
            respondJson(
                "GET",
                "/api/v1/public/storefront/products",
                200,
                CatalogTestFixtures.productsPageFromCertifiedCard(
                    codes = all30,
                    page = 0,
                    totalItems = 30,
                    totalPages = 1,
                ),
            )
            respondPathPrefix("GET", "/api/v1/public/storefront/products/") {
                ContractFakeServer.jsonResponse(200, CatalogTestFixtures.examDetailJson())
            }
        }.use { harness ->
            val feedStore = CatalogFeedStore()
            val deps = CatalogTestFixtures.createDependencies(harness, feedStore = feedStore)
            composeRule.setContent {
                CompositionLocalProvider(LocalCatalogDependencies provides deps) {
                    Thi360App(preferences = AppPreferences(locale = AppLocale.VI))
                }
            }

            val ctrl = feedStore.getOrCreate("acc-catalog-1", 0L, deps)
            composeRule.waitUntilIdle {
                val s = ctrl.state.value
                val loaded = s.loadState as? LoadState.Loaded
                loaded != null &&
                    loaded.value.items.size == 30 &&
                    loaded.value.items.all { s.accessMap[it.code] is AccessCell.Ready } &&
                    composeRule.onAllNodesWithTag(CatalogTestTags.LIST).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            val stateBeforeScroll = ctrl.state.value
            val emissions = AtomicInteger(0)
            val collectScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val collectJob = collectScope.launch {
                ctrl.state.drop(1).collect {
                    emissions.incrementAndGet()
                }
            }
            try {
                composeRule.onNodeWithTag(CatalogTestTags.LIST).performTouchInput {
                    swipeUp(startY = bottom * 0.8f, endY = top + height * 0.2f, durationMillis = 200L)
                }
                composeRule.waitForIdle()
                composeRule.onNodeWithTag(CatalogTestTags.LIST).performTouchInput {
                    swipeDown(startY = top + height * 0.2f, endY = bottom * 0.8f, durationMillis = 200L)
                }
                composeRule.waitForIdle()
                composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("NOEMIT-20")
                composeRule.waitForIdle()

                assertEquals(
                    "Scrolling catalog list must not emit CatalogFeedState updates",
                    0,
                    emissions.get(),
                )
                assertSame(
                    "CatalogFeedState must remain identical while scrolling",
                    stateBeforeScroll,
                    ctrl.state.value,
                )
            } finally {
                collectJob.cancel()
                collectScope.cancel()
            }

            val productsBeforeReturn = harness.server.requestCount("GET", "/api/v1/public/storefront/products")
            composeRule.onNodeWithTag(CatalogTestTags.productViewDetail("NOEMIT-20"))
                .assertIsDisplayed()
                .performClick()
            composeRule.waitUntilIdle {
                composeRule.onAllNodesWithTag(ProductDetailTestTags.SCREEN).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag(ProductDetailTestTags.BACK_BUTTON).performClick()
            composeRule.waitUntilIdle {
                composeRule.onAllNodesWithTag(CatalogTestTags.productCard("NOEMIT-20"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag(CatalogTestTags.productCard("NOEMIT-20")).assertIsDisplayed()
            assertEquals(
                "Returning from product detail must restore scroll position without refetching products",
                productsBeforeReturn,
                harness.server.requestCount("GET", "/api/v1/public/storefront/products"),
            )
        }
    }
}
