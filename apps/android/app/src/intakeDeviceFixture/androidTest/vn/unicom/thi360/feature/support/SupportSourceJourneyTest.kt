package vn.unicom.thi360.feature.support

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.espresso.Espresso
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import retrofit2.HttpException
import vn.unicom.thi360.MainActivity
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.TicketView
import vn.unicom.thi360.core.network.generated.model.VisibleFile
import vn.unicom.thi360.feature.account.AccountTestTags
import vn.unicom.thi360.feature.history.HistoryTestTags
import vn.unicom.thi360.feature.orders.ui.PaymentTestTags
import vn.unicom.thi360.feature.result.ResultTestTags
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags

class SupportSourceJourneyTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val arg = ReceiptJourney::arg
    private fun label(id: Int): String {
        val loc = runBlocking { ReceiptJourney.app.preferencesRepository.preferences.first().effectiveLocale }
        val cfg = android.content.res.Configuration(ui.activity.resources.configuration)
        cfg.setLocales(android.os.LocaleList(loc.toJavaLocale()))
        return ui.activity.createConfigurationContext(cfg).getString(id)
    }
    private fun await(m: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(24_000) { ui.onAllNodes(m).fetchSemanticsNodes().size == 1 }
        return ui.onNode(m)
    }
    private fun click(m: SemanticsMatcher) {
        val n = await(m)
        if (!n.isDisplayed()) n.performScrollTo()
        n.performClick()
    }
    private fun nav(dest: Destination) = click(hasTestTag(ShellTestTags.navItem(dest)))
    private fun textButton(id: Int) = hasText(label(id)) and hasClickAction()

    @Test fun closedConversationAndQuarantinedFiles() {
        val closed = ReceiptJourney.id("closedTicket")
        val conclusion = "Public conclusion " + ReceiptJourney.id("conclusionId")
        val quarantined = listOf(ReceiptJourney.id("quarantinedPdf"), ReceiptJourney.id("quarantinedPng"))
        val repo = runBlocking { ReceiptJourney.session(ReceiptJourney.id("ownerId")) }
        val original = runBlocking {
            val t = repo.ticket(closed)
            check(t.state == TicketView.State.RESOLVED)
            val rows = repo.messages(closed)
            check(rows.items.count { it.text == conclusion } == 1)
            check(rows.items.flatMap { it.files }.none { it.id in quarantined })
            for (id in quarantined) {
                try { repo.readVisibleFile(VisibleFile(id, "previously-visible")); error("Quarantined content returned") }
                catch (e: HttpException) { check(e.code() == 404); e.response()?.errorBody()?.close() }
            }
            t to rows
        }
        nav(Destination.Account); click(textButton(R.string.support_title))
        click(hasText(closed.toString(), substring=true) and hasClickAction())
        await(hasText(conclusion)).assertExists()
        ui.onNode(hasSetTextAction()).assertDoesNotExist()
        click(textButton(R.string.support_related))
        val field = await(hasSetTextAction())
        val marker = "Native follow-up " + arg("runId")
        field.performScrollTo().performTextReplacement(marker)
        click(textButton(R.string.support_send) and isEnabled())
        await(hasText(marker) and SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsActions.SetText)).assertExists()
        await(hasText(closed.toString(),substring=true) and hasClickAction()).assertExists()
        runBlocking {
            // The UI can refresh its token while navigating. Reopen using the current authenticated
            // learner instead of querying through the repository bound to the previous token.
            val current = ReceiptJourney.session(ReceiptJourney.id("ownerId"))
            check(current.ticket(closed) == original.first && current.messages(closed) == original.second)
            val linked = current.ticketSummary().first.items.filter { it.ticketId != closed }
                .map { current.ticket(it.ticketId) }.filter { it.relatedTicketId == closed }
            check(linked.count { row -> current.messages(row.ticketId).items.any { it.text == marker } } == 1)
        }
    }

    private fun returnFromSource(source: String) {
        click(textButton(R.string.support_report))
        await(hasText(source) and hasClickAction()).assertExists()
        Espresso.pressBack()
        val leave = textButton(R.string.support_back) and hasAnyAncestor(isDialog())
        click(leave)
    }
    @Test fun orderHistoryAndScoreReturnToSameSource() {
        val code=arg("orderCode"); val attempt=arg("attemptId")
        nav(Destination.Account)
        click(hasTestTag(AccountTestTags.ORDERS_ROW))
        click(hasTestTag(PaymentTestTags.orderRow(code)))
        await(hasTestTag(PaymentTestTags.ORDER_DETAIL_HEADING)).assertTextContains(code,substring=true)
        returnFromSource(arg("orderId"))
        await(hasTestTag(PaymentTestTags.ORDER_DETAIL_HEADING)).assertTextContains(code,substring=true)
        nav(Destination.History)
        await(hasTestTag(HistoryTestTags.rowCard(attempt))).assertExists()
        returnFromSource(attempt)
        await(hasTestTag(HistoryTestTags.rowCard(attempt))).assertExists()
        click(hasTestTag(HistoryTestTags.rowViewResultButton(attempt)))
        await(hasTestTag(ResultTestTags.screenFor(attempt))).assertExists()
        val list=await(hasTestTag(ResultTestTags.CONTENT_LIST))
        list.performScrollToNode(hasTestTag(ResultTestTags.SCORE_ONLY_NOTE))
        ui.onNodeWithTag(ResultTestTags.REVIEW_BUTTON).assertDoesNotExist()
        list.performScrollToNode(textButton(R.string.support_report))
        returnFromSource(arg("revisionId"))
        await(hasTestTag(ResultTestTags.screenFor(attempt))).assertExists()
        ui.onNodeWithTag(ResultTestTags.CONTENT_LIST).performScrollToNode(hasTestTag(ResultTestTags.SCORE_ONLY_NOTE))
        ui.onNodeWithTag(ResultTestTags.REVIEW_BUTTON).assertDoesNotExist()
    }
}
