package vn.unicom.thi360.feature.myexams

import android.content.Intent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import vn.unicom.thi360.BuildConfig
import vn.unicom.thi360.core.config.AppEnvironment
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags
import vn.unicom.thi360.testing.AppRootTestHarness
import vn.unicom.thi360.testing.ContractFakeServer

private const val OFFLINE_MESSAGE = "Không có kết nối mạng. Kiểm tra kết nối rồi thử lại."
private const val OPEN_FAILED_MESSAGE = "Không mở được trình duyệt. Vui lòng thử lại."
private const val TAP_GAP_MS = 700L
private const val MESSAGE_DURATION_MS = 4_000L
private const val EXAMS_PATH = "/api/v1/me/exams"

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class MoreExamsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var harness: AppRootTestHarness

    private val expectedUrl: String
        get() = when (BuildConfig.FLAVOR) {
            "demo" -> "https://thi360.zone17.click/#exams"
            else -> AppEnvironment.webBaseUrl.trimEnd('/') + "/#exams"
        }

    @Before
    fun setUp() {
        harness = AppRootTestHarness(composeRule)
    }

    @After
    fun tearDown() {
        shadowOf(harness.app).checkActivities(false)
        harness.close()
    }

    private fun mountEmpty(locale: AppLocale = AppLocale.VI, clockMillis: (() -> Long)? = null) {
        harness.server.respondIndexed("listMyExams", 200, fixtureNameFilter = "empty")
        harness.mount(locale, clockMillis = clockMillis)
        harness.awaitTag(MyExamsTestTags.EMPTY_STATE)
    }

    private fun mountList(locale: AppLocale = AppLocale.VI) {
        harness.server.respondJson("GET", EXAMS_PATH, 200, MyExamsTestFixtures.encodeResponse(listCards()))
        harness.mount(locale)
        harness.awaitTag(MyExamsTestTags.SECTION_HEADER)
    }

    private fun listCards() = listOf(
        MyExamsTestFixtures.makeCard(
            code = "IN-BUNDLE",
            bundles = listOf(MyExamsTestFixtures.makeBundle("b1", "BO-1", "Bộ đề một")),
        ),
        MyExamsTestFixtures.makeCard(code = "SINGLE-1"),
        MyExamsTestFixtures.makeCard(code = "SINGLE-LAST"),
    )

    private fun assertOnlyButtonBelowCardOpensWeb(cardTag: String) {
        harness.awaitTag(MyExamsTestTags.SECTION_HEADER)
        val buttonReached = runCatching {
            harness.scrollTo(MyExamsTestTags.LIST, MyExamsTestTags.MORE_EXAMS_BUTTON)
        }.isSuccess
        assertTrue("AC-793: a list with one card must offer the more-exams button", buttonReached)
        assertEquals(1, composeRule.onAllNodesWithTag(MyExamsTestTags.MORE_EXAMS_BUTTON).fetchSemanticsNodes().size)
        val card = composeRule.onNodeWithTag(cardTag).getUnclippedBoundsInRoot()
        assertTrue("AC-793: button must be below the card", button().getUnclippedBoundsInRoot().top >= card.bottom)

        button().performClick()
        composeRule.waitForIdle()
        val intents = startedIntents()
        assertEquals(1, intents.size)
        assertPlainExternalView(intents.single())
    }

    private fun startedIntents(): List<Intent> =
        generateSequence { shadowOf(harness.app).nextStartedActivity }.toList()

    private fun button() = composeRule.onNodeWithTag(MyExamsTestTags.MORE_EXAMS_BUTTON)

    private fun scrollToListEnd() {
        composeRule.onNodeWithTag(MyExamsTestTags.LIST).assertIsDisplayed()
        harness.scrollTo(MyExamsTestTags.LIST, MyExamsTestTags.examCard("SINGLE-LAST"))
        val endReached = runCatching {
            harness.scrollTo(MyExamsTestTags.LIST, MyExamsTestTags.MORE_EXAMS_BUTTON)
        }.isSuccess
        assertTrue("AC-793: the end of the list must offer the more-exams button", endReached)
    }

    private fun assertPlainExternalView(intent: Intent) {
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(expectedUrl, intent.dataString)
        assertNull("External browser: no package may be forced", intent.`package`)
        assertNull("External browser: no component may be forced", intent.component)
        assertFalse(intent.hasExtra("android.support.customtabs.extra.SESSION"))
        assertNull(intent.data?.query)
    }

    @Test
    fun ac792EmptyStateButtonOpensWebExamsOnceInExternalBrowserAndStaysOnMyExams() {
        mountEmpty()

        button().assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val intents = startedIntents()
        assertEquals("AC-792: exactly one open request", 1, intents.size)
        assertPlainExternalView(intents.single())
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).assertIsSelected()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.MyExams)).assertIsDisplayed()
    }

    @Test
    fun ac793ListButtonSitsRightAfterLastGroupAndOpensSamePage() {
        mountList()
        scrollToListEnd()

        assertEquals(1, composeRule.onAllNodesWithTag(MyExamsTestTags.MORE_EXAMS_BUTTON).fetchSemanticsNodes().size)
        val lastCard = composeRule.onNodeWithTag(MyExamsTestTags.examCard("SINGLE-LAST")).getUnclippedBoundsInRoot()
        val buttonBounds = button().getUnclippedBoundsInRoot()
        assertTrue("AC-793: button must be below the last card", buttonBounds.top >= lastCard.bottom)
        assertTrue("AC-793: button must directly follow the last card", buttonBounds.top - lastCard.bottom <= 32.dp)

        button().performClick()
        composeRule.waitForIdle()
        val intents = startedIntents()
        assertEquals(1, intents.size)
        assertPlainExternalView(intents.single())
    }

    @Test
    fun ac793ListWithOnlyBundlesHasOneWorkingButton() {
        val cards = listCards().filter { !it.bundles.isNullOrEmpty() }
        harness.server.respondJson("GET", EXAMS_PATH, 200, MyExamsTestFixtures.encodeResponse(cards))
        harness.mount()
        assertOnlyButtonBelowCardOpensWeb(MyExamsTestTags.examCard("IN-BUNDLE"))
    }

    @Test
    fun ac793ListWithOnlyCheckingCardHasOneWorkingButton() {
        val card = MyExamsTestFixtures.templateCheckingCard()
        harness.server.respondJson("GET", EXAMS_PATH, 200, MyExamsTestFixtures.encodeResponse(listOf(card)))
        harness.mount()
        assertOnlyButtonBelowCardOpensWeb(MyExamsTestTags.checkingCard(card.code))
    }

    @Test
    fun ac799StaleEmptyStateButtonOpensWebExams() {
        harness.server.respondSequence(
            "GET",
            EXAMS_PATH,
            { ContractFakeServer.jsonResponse(200, MyExamsTestFixtures.encodeResponse(emptyList())) },
            { ContractFakeServer.jsonResponse(500, """{"code":"INTERNAL_ERROR","message":"fail"}""") },
        )
        harness.mount()
        harness.awaitTag(MyExamsTestTags.EMPTY_STATE)
        harness.openTab(Destination.History)
        harness.openTab(Destination.MyExams)
        harness.awaitTag(MyExamsTestTags.STALE_BANNER)

        button().assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val intents = startedIntents()
        assertEquals("AC-799: the stale empty state must open the page", 1, intents.size)
        assertPlainExternalView(intents.single())
    }

    @Test
    fun ac793HeadOfListHasNoMoreExamsButton() {
        mountList()

        composeRule.onNodeWithText("Bài đã mua").assertIsDisplayed()
        assertEquals(
            "R-52: the list head keeps only the title and the count",
            listOf("Bài đã mua", "3 bài"),
            harness.textsUnder(MyExamsTestTags.SECTION_HEADER),
        )
    }

    @Test
    fun ac794OfflineShowsMessageAndOpensNothing() {
        mountEmpty()
        harness.connectivity.setOnline(false)
        composeRule.waitForIdle()

        button().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(OFFLINE_MESSAGE).assertIsDisplayed()
        assertEquals("AC-794: no open request while offline", 0, startedIntents().size)
    }

    @Test
    fun ac794RepeatedOfflineTapsShowOneMessageDuration() {
        var nowMillis = 1_000L
        mountEmpty(clockMillis = { nowMillis })
        harness.connectivity.setOnline(false)
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false

        button().performClick()
        composeRule.mainClock.advanceTimeBy(TAP_GAP_MS)
        nowMillis += TAP_GAP_MS
        button().performClick()

        composeRule.mainClock.advanceTimeBy(MESSAGE_DURATION_MS - 500)
        composeRule.onNodeWithText(OFFLINE_MESSAGE).assertIsDisplayed()
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNodeWithText(OFFLINE_MESSAGE).assertDoesNotExist()
    }

    @Test
    fun ac795NoBrowserShowsMessageAndStaysOnMyExams() {
        mountEmpty()
        shadowOf(harness.app).checkActivities(true)

        button().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(OPEN_FAILED_MESSAGE).assertIsDisplayed()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.MyExams)).assertIsDisplayed()
        button().assertIsDisplayed()
    }

    @Test
    fun ac796DoubleTapOpensOnceAndGuardReleasesAfterInterval() {
        var nowMillis = 1_000L
        mountEmpty(clockMillis = { nowMillis })

        button().performClick()
        button().performClick()
        composeRule.waitForIdle()
        assertEquals("AC-796: rapid double tap must open once", 1, startedIntents().size)

        nowMillis += NavigationClickGuard.DEFAULT_GUARD_INTERVAL_MS + 100
        button().performClick()
        composeRule.waitForIdle()
        assertEquals("AC-796: a later tap must open again", 1, startedIntents().size)
    }

    @Test
    fun ac797ButtonHasLabelRoleAndTouchTargetInVietnamese() {
        mountEmpty()

        button()
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertContentDescriptionEquals("Xem thêm bài thi trên web Thi360, mở trong trình duyệt")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithText("Xem thêm bài thi", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun ac798EnglishShowsEnglishActionAndLabel() {
        mountEmpty(AppLocale.EN)

        composeRule.onNodeWithText("See more exams", useUnmergedTree = true).assertIsDisplayed()
        button().assertContentDescriptionEquals("See more exams on the Thi360 website, opens in your browser")
        composeRule.onNodeWithText(
            "Exams you have purchased and exams assigned by your class will appear here.",
        ).assertIsDisplayed()
    }

    @Test
    fun ac799StaleListKeepsWorkingButtonAtTheEnd() {
        harness.server.respondSequence(
            "GET",
            EXAMS_PATH,
            { ContractFakeServer.jsonResponse(200, MyExamsTestFixtures.encodeResponse(listCards())) },
            { ContractFakeServer.jsonResponse(500, """{"code":"INTERNAL_ERROR","message":"fail"}""") },
        )
        harness.mount()
        harness.awaitTag(MyExamsTestTags.SECTION_HEADER)
        harness.openTab(Destination.History)
        harness.openTab(Destination.MyExams)
        harness.awaitTag(MyExamsTestTags.STALE_BANNER)

        scrollToListEnd()
        button().performClick()
        composeRule.waitForIdle()

        val intents = startedIntents()
        assertEquals("AC-799: stale list must still open the page", 1, intents.size)
        assertPlainExternalView(intents.single())
    }

    @Test
    fun ac203EmptyStateShowsNewDescriptionAndOnlyMoreExamsButton() {
        mountEmpty()

        composeRule.onNodeWithText("Bạn chưa có bài thi nào").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Bài thi bạn đã mua và bài được giao theo lớp sẽ hiện ở đây.",
        ).assertIsDisplayed()
        button().assertIsDisplayed()
        assertEquals(
            0,
            composeRule.onAllNodesWithText("Khám phá bài thi").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun loadingAndErrorStatesHaveNoMoreExamsButton() {
        val gate = CountDownLatch(1)
        harness.server.respondDynamic("GET", EXAMS_PATH) {
            gate.await(10, TimeUnit.SECONDS)
            ContractFakeServer.jsonResponse(500, """{"code":"INTERNAL_ERROR","message":"fail"}""")
        }
        harness.mount()
        harness.awaitTag(MyExamsTestTags.LOADING_SKELETON)
        button().assertDoesNotExist()

        gate.countDown()
        harness.awaitTag(MyExamsTestTags.ERROR_STATE)
        button().assertDoesNotExist()
    }

    @Test
    fun urlJoinsBaseWithAndWithoutTrailingSlashOrPath() {
        val expectations = linkedMapOf(
            "https://thi360.zone17.click" to "https://thi360.zone17.click/#exams",
            "https://thi360.zone17.click/" to "https://thi360.zone17.click/#exams",
            "https://example.test/hoc-vien" to "https://example.test/hoc-vien/#exams",
            "https://example.test/hoc-vien/" to "https://example.test/hoc-vien/#exams",
        )
        for ((base, expected) in expectations) {
            assertEquals("webBaseUrl '$base'", expected, MoreExamsLink.url(base))
        }
    }
}
