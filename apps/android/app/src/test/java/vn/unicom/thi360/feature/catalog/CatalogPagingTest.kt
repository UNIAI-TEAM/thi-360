package vn.unicom.thi360.feature.catalog

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.shell.Thi360App
import vn.unicom.thi360.testing.ContractFakeServer
import vn.unicom.thi360.testing.PortalTestHarness

@RunWith(RobolectricTestRunner::class)
class CatalogPagingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun loadsThreePagesDeduplicatesShiftedItemsAndStopsOnEmptyNextPage() {
        val all30 = (1..30).map { "PG-${it.toString().padStart(2, '0')}" }
        val h1 = PortalTestHarness.create(initialTokens = CatalogTestFixtures.activeStudentTokens()) {
            CatalogTestFixtures.installDefaultStorefrontRoutes(this)
            respondDynamic("GET", "/api/v1/public/storefront/products") { req ->
                val page = req.requestUrl?.queryParameter("page")?.toIntOrNull() ?: 0
                val chunk = when (page) {
                    0 -> all30.subList(0, 12)
                    1 -> listOf("PG-12") + all30.subList(12, 23)
                    2 -> all30.subList(23, 30)
                    else -> emptyList()
                }
                ContractFakeServer.jsonResponse(
                    200,
                    CatalogTestFixtures.productsPageFromCertifiedCard(
                        codes = chunk,
                        page = page,
                        totalItems = 30,
                        totalPages = 3,
                    ),
                )
            }
        }
        val h2 = PortalTestHarness.create(initialTokens = CatalogTestFixtures.activeStudentTokens()) {
            CatalogTestFixtures.installDefaultStorefrontRoutes(this)
            respondDynamic("GET", "/api/v1/public/storefront/products") { req ->
                val page = req.requestUrl?.queryParameter("page")?.toIntOrNull() ?: 0
                if (page == 0) {
                    ContractFakeServer.jsonResponse(
                        200,
                        CatalogTestFixtures.productsPageFromCertifiedCard(
                            codes = (1..12).map { "EMP-$it" },
                            page = 0,
                            totalItems = 24,
                            totalPages = 2,
                        ),
                    )
                } else {
                    ContractFakeServer.jsonResponse(200, CatalogTestFixtures.productsEmptyJson())
                }
            }
        }

        try {
            val store1 = CatalogFeedStore()
            val store2 = CatalogFeedStore()
            val d1 = CatalogTestFixtures.createDependencies(h1, feedStore = store1)
            val d2 = CatalogTestFixtures.createDependencies(h2, feedStore = store2)
            var activeDeps by mutableStateOf(d1)
            var scenarioKey by mutableStateOf(1)

            composeRule.setContent {
                key(scenarioKey) {
                    CompositionLocalProvider(LocalCatalogDependencies provides activeDeps) {
                        Thi360App(preferences = AppPreferences(locale = AppLocale.VI))
                    }
                }
            }

            composeRule.waitUntilIdle {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                composeRule.onAllNodesWithTag(CatalogTestTags.SHOWING_SUMMARY).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(CatalogTestTags.SHOWING_SUMMARY)
                .assertTextContains("Hiển thị 1–12 trong 30 bài thi đang mở bán")

            val ctrl1 = store1.getOrCreate("acc-catalog-1", 0L, d1)
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("PG-12")
            composeRule.waitUntilIdle {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                (ctrl1.state.value.loadState as? LoadState.Loaded)?.value?.items?.size == 23
            }

            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("PG-23")
            composeRule.waitUntilIdle {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                (ctrl1.state.value.loadState as? LoadState.Loaded)?.value?.items?.size == 30
            }
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("PG-30")
            composeRule.waitForIdle()

            val loaded = ctrl1.state.value.loadState as LoadState.Loaded
            assertEquals(30, loaded.value.items.size)
            assertEquals(30, loaded.value.items.map { it.code }.distinct().size)
            assertEquals(TailState.End, loaded.value.tail)

            ctrl1.loadNextPage()
            composeRule.waitForIdle()
            assertEquals(3, h1.server.requestCount("GET", "/api/v1/public/storefront/products"))

            composeRule.runOnIdle {
                activeDeps = d2
                scenarioKey = 2
            }
            composeRule.waitUntilIdle {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                composeRule.onAllNodesWithTag(CatalogTestTags.LIST).fetchSemanticsNodes().isNotEmpty() &&
                    (store2.getOrCreate("acc-catalog-1", 0L, d2).state.value.loadState as? LoadState.Loaded)
                        ?.value?.items?.size == 12
            }
            val ctrl2 = store2.getOrCreate("acc-catalog-1", 0L, d2)
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("EMP-12")
            composeRule.waitUntilIdle {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                (ctrl2.state.value.loadState as? LoadState.Loaded)?.value?.tail == TailState.End
            }
            val loaded2 = ctrl2.state.value.loadState as LoadState.Loaded
            assertEquals(12L, loaded2.value.total)
            assertEquals(TailState.End, loaded2.value.tail)
        } finally {
            h1.close()
            h2.close()
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun nextPageErrorRetriesSamePage() {
        val page1Calls = AtomicInteger(0)
        PortalTestHarness.create(
            initialTokens = CatalogTestFixtures.activeStudentTokens(),
        ) {
            CatalogTestFixtures.installDefaultStorefrontRoutes(this)
            respondDynamic("GET", "/api/v1/public/storefront/products") { req ->
                val page = req.requestUrl?.queryParameter("page")?.toIntOrNull() ?: 0
                when (page) {
                    0 -> ContractFakeServer.jsonResponse(
                        200,
                        CatalogTestFixtures.productsPageFromCertifiedCard(
                            codes = (1..12).map { "RT-${it.toString().padStart(2, '0')}" },
                            page = 0,
                            totalItems = 24,
                            totalPages = 2,
                        ),
                    )

                    1 -> if (page1Calls.incrementAndGet() == 1) {
                        MockResponse().setResponseCode(500)
                    } else {
                        ContractFakeServer.jsonResponse(
                            200,
                            CatalogTestFixtures.productsPageFromCertifiedCard(
                                codes = (13..24).map { "RT-${it.toString().padStart(2, '0')}" },
                                page = 1,
                                totalItems = 24,
                                totalPages = 2,
                            ),
                        )
                    }

                    else -> ContractFakeServer.jsonResponse(200, CatalogTestFixtures.productsEmptyJson())
                }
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
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                if (composeRule.onAllNodesWithTag(CatalogTestTags.LIST).fetchSemanticsNodes().isEmpty()) {
                    false
                } else {
                    val accessMap = feedStore.getOrCreate("acc-catalog-1", 0L, deps).state.value.accessMap
                    accessMap.size >= 12 && accessMap.values.all { it is AccessCell.Ready }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("RT-12")
            composeRule.waitUntilIdle {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val loaded = feedStore.getOrCreate("acc-catalog-1", 0L, deps).state.value.loadState as? LoadState.Loaded
                loaded?.value?.tail is TailState.Error
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag(CatalogTestTags.productCard("RT-12")).assertIsDisplayed()
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("__tail__")
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(CatalogTestTags.TAIL_ERROR).assertIsDisplayed()
            composeRule.onNodeWithTag(CatalogTestTags.TAIL_RETRY)
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()

            composeRule.waitUntilIdle {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val loaded = feedStore.getOrCreate("acc-catalog-1", 0L, deps).state.value.loadState as? LoadState.Loaded
                loaded?.value?.items?.size == 24
            }
            composeRule.waitForIdle()

            val retryReq = harness.server.lastRequest("GET", "/api/v1/public/storefront/products")!!
            assertEquals("1", retryReq.requestUrl?.queryParameter("page"))
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("RT-13")
            composeRule.onNodeWithTag(CatalogTestTags.productCard("RT-13")).assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun nextPageOfflineShowsOfflineCopyAnd429CooldownGuardsRetry() {
        val page1Mode = AtomicInteger(0)
        val nowMillis = AtomicLong(10_000L)
        PortalTestHarness.create(
            initialTokens = CatalogTestFixtures.activeStudentTokens(),
        ) {
            CatalogTestFixtures.installDefaultStorefrontRoutes(this)
            respondDynamic("GET", "/api/v1/public/storefront/products") { req ->
                val page = req.requestUrl?.queryParameter("page")?.toIntOrNull() ?: 0
                when (page) {
                    0 -> ContractFakeServer.jsonResponse(
                        200,
                        CatalogTestFixtures.productsPageFromCertifiedCard(
                            codes = (1..12).map { "OF-${it.toString().padStart(2, '0')}" },
                            page = 0,
                            totalItems = 24,
                            totalPages = 2,
                        ),
                    )

                    1 -> when (page1Mode.getAndIncrement()) {
                        0 -> MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
                        1 -> ContractFakeServer.jsonResponse(
                            429,
                            CatalogTestFixtures.rateLimited429Json(),
                            headers = mapOf("Retry-After" to "3"),
                        )
                        else -> ContractFakeServer.jsonResponse(
                            200,
                            CatalogTestFixtures.productsPageFromCertifiedCard(
                                codes = (13..24).map { "OF-${it.toString().padStart(2, '0')}" },
                                page = 1,
                                totalItems = 24,
                                totalPages = 2,
                            ),
                        )
                    }

                    else -> ContractFakeServer.jsonResponse(200, CatalogTestFixtures.productsEmptyJson())
                }
            }
        }.use { harness ->
            val feedStore = CatalogFeedStore()
            val deps = CatalogTestFixtures.createDependencies(
                harness = harness,
                feedStore = feedStore,
                clockMillis = { nowMillis.get() },
            )
            composeRule.setContent {
                CompositionLocalProvider(LocalCatalogDependencies provides deps) {
                    Thi360App(preferences = AppPreferences(locale = AppLocale.VI))
                }
            }

            composeRule.waitUntilIdle {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                if (composeRule.onAllNodesWithTag(CatalogTestTags.LIST).fetchSemanticsNodes().isEmpty()) {
                    false
                } else {
                    val accessMap = feedStore.getOrCreate("acc-catalog-1", 0L, deps).state.value.accessMap
                    accessMap.size >= 12 && accessMap.values.all { it is AccessCell.Ready }
                }
            }
            composeRule.waitForIdle()

            harness.connectivityMonitor.setOnline(false)
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("OF-12")
            composeRule.waitUntilIdle {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val loaded = feedStore.getOrCreate("acc-catalog-1", 0L, deps).state.value.loadState as? LoadState.Loaded
                (loaded?.value?.tail as? TailState.Error)?.isOffline == true
            }
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("__tail__")
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Kiểm tra kết nối mạng rồi thử lại.").assertIsDisplayed()

            harness.connectivityMonitor.setOnline(true)
            composeRule.onNodeWithTag(CatalogTestTags.TAIL_RETRY)
                .performScrollTo()
                .assertIsEnabled()
                .performClick()
            composeRule.waitUntilIdle {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val loaded = feedStore.getOrCreate("acc-catalog-1", 0L, deps).state.value.loadState as? LoadState.Loaded
                (loaded?.value?.tail as? TailState.Error)?.retryAfterSeconds == 3L
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(CatalogTestTags.TAIL_RETRY).assertIsNotEnabled()

            nowMillis.addAndGet(4_000L)
            composeRule.waitUntilIdle {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                runCatching {
                    composeRule.onNodeWithTag(CatalogTestTags.TAIL_RETRY).assertIsEnabled()
                    true
                }.getOrDefault(false)
            }
            composeRule.onNodeWithTag(CatalogTestTags.TAIL_RETRY).performScrollTo().performClick()
            composeRule.waitUntilIdle {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val loaded = feedStore.getOrCreate("acc-catalog-1", 0L, deps).state.value.loadState as? LoadState.Loaded
                loaded?.value?.items?.size == 24
            }
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun reachingTheEndDuringARefreshStillLoadsTheRightNextPage() {
        val all36 = (1..36).map { "RF-${it.toString().padStart(2, '0')}" }
        val refreshGate = AtomicReference<CountDownLatch?>(null)
        val failRefresh = AtomicBoolean(false)
        val requestedPages = CopyOnWriteArrayList<Int>()
        PortalTestHarness.create(initialTokens = CatalogTestFixtures.activeStudentTokens()) {
            CatalogTestFixtures.installDefaultStorefrontRoutes(this)
            respondDynamic("GET", "/api/v1/public/storefront/products") { req ->
                val page = req.requestUrl?.queryParameter("page")?.toIntOrNull() ?: 0
                requestedPages.add(page)
                if (page == 0) {
                    refreshGate.getAndSet(null)?.let { gate ->
                        gate.await(10, TimeUnit.SECONDS)
                        if (failRefresh.get()) return@respondDynamic MockResponse().setResponseCode(500)
                    }
                }
                ContractFakeServer.jsonResponse(
                    200,
                    CatalogTestFixtures.productsPageFromCertifiedCard(
                        codes = all36.drop(page * 12).take(12),
                        page = page,
                        totalItems = 36,
                        totalPages = 3,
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
            val controller = feedStore.getOrCreate("acc-catalog-1", 0L, deps)
            fun codes() = (controller.state.value.loadState as? LoadState.Loaded)?.value?.items?.map { it.code }

            composeRule.waitUntilIdle {
                composeRule.onAllNodesWithTag(CatalogTestTags.LIST).fetchSemanticsNodes().isNotEmpty() &&
                    codes()?.size == 12
            }

            // Failed refresh: the user reaches the end while it runs. Once it fails, page 1 loads without another scroll.
            val failingGate = CountDownLatch(1)
            failRefresh.set(true)
            refreshGate.set(failingGate)
            composeRule.runOnIdle { controller.pullToRefresh() }
            composeRule.waitUntilIdle { controller.state.value.isRefreshing }
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("RF-12")
            composeRule.waitForIdle()
            failingGate.countDown()
            composeRule.waitUntilIdle { !controller.state.value.isRefreshing && codes()?.size == 24 }
            assertEquals(all36.take(24), codes())
            assertEquals(true, controller.state.value.refreshFailed)

            // Successful refresh: reaching the end of the old list must not append its page 2 to the new list,
            // and reaching the end afterwards loads page 1.
            val succeedingGate = CountDownLatch(1)
            val pagesAtRefresh = requestedPages.size
            failRefresh.set(false)
            refreshGate.set(succeedingGate)
            composeRule.runOnIdle { controller.pullToRefresh() }
            composeRule.waitUntilIdle { controller.state.value.isRefreshing }
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("RF-24")
            composeRule.waitForIdle()
            succeedingGate.countDown()
            composeRule.waitUntilIdle { !controller.state.value.isRefreshing && codes()?.size == 12 }
            composeRule.waitForIdle()
            assertEquals(all36.take(12), codes())

            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("RF-12")
            composeRule.waitUntilIdle { codes()?.size == 24 }
            assertEquals(all36.take(24), codes())
            assertEquals("refresh page 0, then page 1 only", listOf(0, 1), requestedPages.drop(pagesAtRefresh))
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun tailRetryDuringARefreshThatFailsLoadsThePage() = withRefreshableFeed(firstPage1Fails = true) {
        val gate = pressTailRetryDuringRefresh(fails = true)
        gate.countDown()
        composeRule.waitUntilIdle { !controller.state.value.isRefreshing && codes()?.size == 24 }
        assertEquals(all36.take(24), codes())
        assertEquals("failed refresh, then page 1 once", listOf(0, 1), pagesSinceRefresh())
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun tailRetryDuringARefreshThatSucceedsDoesNotSkipPages() = withRefreshableFeed(firstPage1Fails = true) {
        val gate = pressTailRetryDuringRefresh(fails = false)
        gate.countDown()
        composeRule.waitUntilIdle { !controller.state.value.isRefreshing }
        composeRule.waitForIdle()
        assertEquals(all36.take(12), codes())
        composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("RF-12")
        composeRule.waitUntilIdle { codes()?.size == 24 }
        assertEquals(all36.take(24), codes())
        assertEquals("refresh page 0, then page 1 once", listOf(0, 1), pagesSinceRefresh())
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun refreshFailingBeforeTheNextFrameStillLoadsTheNextPage() = withRefreshableFeed(firstPage1Fails = false) {
        val gate = startRefresh(fails = true)
        // Holds the main thread from the moment the tail turns Loading until the refresh has failed, so the screen never
        // composes the Loading tail.
        val forced = AtomicBoolean(false)
        val observer = CoroutineScope(Dispatchers.Unconfined)
        observer.launch {
            controller.state.collect {
                val onMain = Looper.myLooper() == Looper.getMainLooper()
                if (onMain && it.isRefreshing && tail() == TailState.Loading && forced.compareAndSet(false, true)) {
                    gate.countDown()
                    val deadline = System.currentTimeMillis() + 5_000L
                    while (controller.state.value.isRefreshing && System.currentTimeMillis() < deadline) Thread.sleep(2)
                }
            }
        }
        try {
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("RF-12")
            composeRule.waitForIdle()
            assertEquals("the race was not forced", true, forced.get())
            composeRule.waitUntilIdle { !controller.state.value.isRefreshing && codes()?.size == 24 }
            assertEquals(all36.take(24), codes())
            assertEquals("failed refresh, then page 1 once", listOf(0, 1), pagesSinceRefresh())
        } finally {
            observer.cancel()
        }
    }

    private inner class RefreshableFeed(
        val controller: CatalogFeedController,
        val all36: List<String>,
        private val requestedPages: List<Int>,
        private val refreshFails: AtomicBoolean,
        private val refreshGate: AtomicReference<CountDownLatch?>,
    ) {
        private var pagesAtRefresh = 0

        private fun page() = (controller.state.value.loadState as? LoadState.Loaded)?.value
        fun tail() = page()?.tail
        fun codes() = page()?.items?.map { it.code }
        fun pagesSinceRefresh() = requestedPages.drop(pagesAtRefresh)

        fun startRefresh(fails: Boolean): CountDownLatch {
            val gate = CountDownLatch(1)
            pagesAtRefresh = requestedPages.size
            refreshFails.set(fails)
            refreshGate.set(gate)
            composeRule.runOnIdle { controller.pullToRefresh() }
            composeRule.waitUntilIdle { controller.state.value.isRefreshing && refreshGate.get() == null }
            return gate
        }

        fun pressTailRetryDuringRefresh(fails: Boolean): CountDownLatch {
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("RF-12")
            composeRule.waitUntilIdle { tail() is TailState.Error }
            val gate = startRefresh(fails)
            composeRule.onNodeWithTag(CatalogTestTags.LIST).performScrollToKey("__tail__")
            composeRule.onNodeWithTag(CatalogTestTags.TAIL_RETRY).performScrollTo().assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertEquals("the press must show that the page will load", TailState.Loading, tail())
            composeRule.onNodeWithTag(CatalogTestTags.TAIL_LOADING).assertIsDisplayed()
            assertEquals("no page of the old list is requested during the refresh", listOf(0), pagesSinceRefresh())
            return gate
        }
    }

    private fun withRefreshableFeed(firstPage1Fails: Boolean, body: RefreshableFeed.() -> Unit) {
        val all36 = (1..36).map { "RF-${it.toString().padStart(2, '0')}" }
        val requestedPages = CopyOnWriteArrayList<Int>()
        val refreshFails = AtomicBoolean(false)
        val refreshGate = AtomicReference<CountDownLatch?>(null)
        val failPage1 = AtomicBoolean(firstPage1Fails)
        PortalTestHarness.create(initialTokens = CatalogTestFixtures.activeStudentTokens()) {
            CatalogTestFixtures.installDefaultStorefrontRoutes(this)
            respondDynamic("GET", "/api/v1/public/storefront/products") { req ->
                val page = req.requestUrl?.queryParameter("page")?.toIntOrNull() ?: 0
                requestedPages.add(page)
                val gate = if (page == 0) refreshGate.getAndSet(null) else null
                gate?.await(10, TimeUnit.SECONDS)
                if ((gate != null && refreshFails.get()) || (page == 1 && failPage1.getAndSet(false))) {
                    return@respondDynamic MockResponse().setResponseCode(500)
                }
                ContractFakeServer.jsonResponse(
                    200,
                    CatalogTestFixtures.productsPageFromCertifiedCard(
                        codes = all36.drop(page * 12).take(12),
                        page = page,
                        totalItems = 36,
                        totalPages = 3,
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
            val feed = RefreshableFeed(
                controller = feedStore.getOrCreate("acc-catalog-1", 0L, deps),
                all36 = all36,
                requestedPages = requestedPages,
                refreshFails = refreshFails,
                refreshGate = refreshGate,
            )
            composeRule.waitUntilIdle {
                composeRule.onAllNodesWithTag(CatalogTestTags.LIST).fetchSemanticsNodes().isNotEmpty() &&
                    feed.codes()?.size == 12
            }
            feed.body()
        }
    }
}
