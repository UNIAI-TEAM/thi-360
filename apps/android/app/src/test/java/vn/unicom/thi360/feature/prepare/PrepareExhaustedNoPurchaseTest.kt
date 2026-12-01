package vn.unicom.thi360.feature.prepare

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.generated.model.GrantSourceView
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags
import vn.unicom.thi360.testing.AppRootTestHarness
import vn.unicom.thi360.testing.purchaseInvitations

private const val EXHAUSTED_TITLE = "Bạn đã dùng hết lượt của bài này."
private const val CLASS_DESCRIPTION = "Bạn đã dùng hết số lượt được giao cho bài thi này."

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h2400dp")
class PrepareExhaustedNoPurchaseTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var harness: AppRootTestHarness

    @Before
    fun setUp() {
        harness = AppRootTestHarness(composeRule)
        harness.server.respondIndexed("listMyExams", 200, fixtureNameFilter = "empty")
    }

    @After
    fun tearDown() {
        harness.close()
    }

    private fun path(id: UUID) = "/api/v1/me/entitlements/$id/prepare"

    private fun openPrepare(id: UUID) {
        composeRule.runOnIdle {
            harness.navigator.switchTab(Destination.MyExams, reload = false)
            harness.navigator.openPrepare(id.toString())
        }
        composeRule.waitForIdle()
    }

    /** Opens the screen for every grant source and serving status and hands the banner texts to [check]. */
    private fun forEachVariant(check: (String, GrantSourceView.Source?, List<String>) -> Unit) {
        val sources = listOf<GrantSourceView.Source?>(null) + GrantSourceView.Source.entries
        val variants = sources.flatMap { source ->
            listOf("PUBLISHED", "DISCONTINUED").map { status -> source to status }
        }
        harness.mount()
        variants.forEachIndexed { index, (source, status) ->
            val id = UUID.fromString("00000000-0000-7000-8000-00000000090$index")
            harness.server.respondJson(
                "GET",
                path(id),
                200,
                PrepareTestFixtures.encodePrepare(
                    PrepareTestFixtures.prepareExhaustedVariant(source, status).copy(entitlementId = id),
                ),
            )
            openPrepare(id)
            harness.awaitTag(PrepareTestTags.EXHAUSTED_BANNER)
            harness.scrollTo(PrepareTestTags.LIST, PrepareTestTags.READY_SECTION)
            check("${source?.name ?: "NONE"}/$status", source, harness.textsUnder(PrepareTestTags.EXHAUSTED_BANNER))
            composeRule.runOnIdle { harness.navController.popBackStack() }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun ac293OnlyClassSourceHasDescriptionAndStartIsLocked() {
        val violations = mutableListOf<String>()
        forEachVariant { label, source, texts ->
            val expected = if (source == GrantSourceView.Source.CLASS) {
                listOf(EXHAUSTED_TITLE, CLASS_DESCRIPTION)
            } else {
                listOf(EXHAUSTED_TITLE)
            }
            composeRule.onNodeWithTag(PrepareTestTags.START_BUTTON).assertIsNotEnabled()
            if (texts != expected) violations += "$label: $texts"
        }
        assertEquals("AC-293': exhausted banner texts", emptyList<String>(), violations)
    }

    @Test
    fun ac294NoPurchaseInvitationForAnySourceOrServingStatus() {
        val violations = mutableListOf<String>()
        forEachVariant { label, _, texts ->
            assertTrue("$label must show the exhausted title, got $texts", EXHAUSTED_TITLE in texts)
            val invitations = harness.visibleTexts().purchaseInvitations()
            if (invitations.isNotEmpty()) violations += "$label: $invitations"
        }
        assertEquals("AC-294': no invitation to buy", emptyList<String>(), violations)
    }

    @Test
    fun ac294EnglishHasNoPurchaseInvitation() {
        val id = UUID.fromString("00000000-0000-7000-8000-000000000901")
        harness.server.respondJson(
            "GET",
            path(id),
            200,
            PrepareTestFixtures.encodePrepare(
                PrepareTestFixtures.prepareExhaustedVariant(GrantSourceView.Source.PURCHASE, "PUBLISHED")
                    .copy(entitlementId = id),
            ),
        )
        harness.mount(AppLocale.EN)
        openPrepare(id)
        harness.awaitTag(PrepareTestTags.EXHAUSTED_BANNER)

        assertTrue(harness.textsUnder(PrepareTestTags.EXHAUSTED_BANNER).isNotEmpty())
        assertEquals("AC-294': en", emptyList<String>(), harness.visibleTexts().purchaseInvitations())
    }

    @Test
    fun ac808ForeignEntitlementShowsNeutralNotFoundWithBackToMyExams() {
        val id = UUID.fromString("00000000-0000-7000-8000-000000000909")
        harness.server.respondApiFixture("GET", path(id), 404, "entitlements-prepare-404-not-found.json")
        harness.mount()
        openPrepare(id)
        harness.awaitTag(PrepareTestTags.NOT_FOUND_STATE)

        val texts = harness.textsUnder(PrepareTestTags.NOT_FOUND_STATE)
        assertTrue("got $texts", "Không tìm thấy bài thi trong tài khoản đang đăng nhập" in texts)
        assertTrue("got $texts", "Quyền làm bài không tồn tại hoặc thuộc về tài khoản khác." in texts)
        assertEquals("AC-808", emptyList<String>(), harness.visibleTexts().purchaseInvitations())

        composeRule.onNodeWithTag(PrepareTestTags.ERROR_BACK_BUTTON)
            .assertTextEquals("Về Bài thi của tôi")
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.MyExams)).assertIsDisplayed()
    }

    @Test
    fun ac808ExhaustedFromHistoryShowsNeutralTitleAndWorkingBack() {
        val id = UUID.fromString("00000000-0000-7000-8000-000000000910")
        harness.server.respondJson(
            "GET",
            path(id),
            200,
            PrepareTestFixtures.encodePrepare(
                PrepareTestFixtures.prepareExhaustedVariant(GrantSourceView.Source.PURCHASE, "PUBLISHED")
                    .copy(entitlementId = id),
            ),
        )
        harness.mount()
        composeRule.runOnIdle {
            harness.navigator.switchTab(Destination.History, reload = false)
            harness.navigator.openPrepare(id.toString())
        }
        harness.awaitTag(PrepareTestTags.EXHAUSTED_BANNER)
        assertEquals(
            "AC-808: neutral sentence only",
            listOf(EXHAUSTED_TITLE),
            harness.textsUnder(PrepareTestTags.EXHAUSTED_BANNER),
        )

        composeRule.onNodeWithTag(PrepareTestTags.BACK_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.History)).assertIsDisplayed()
    }
}
