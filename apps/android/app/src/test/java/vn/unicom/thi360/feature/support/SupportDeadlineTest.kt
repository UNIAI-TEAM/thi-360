package vn.unicom.thi360.feature.support

import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.compose.rememberNavController
import java.util.UUID
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "vi-rVN")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SupportDeadlineTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()
    private val server = ContractFakeServer(false)
    private val base = "/api/v1/me/support/tickets"
    private val ids = listOf(UUID.randomUUID(), UUID.randomUUID())
    private val firstCode = "HT261204A1B2C3"
    private val known = "Hạn phản hồi: 08:30, 06/12/2026"
    private val unknown = "Chưa có hạn phản hồi cho yêu cầu này."

    @Before fun start() {
        server.start()
        val tickets = ids.mapIndexed { index, id ->
            val due = if (index == 0) ""","publicDeadlineAt":"2026-12-06T01:30:00Z"""" else ""
            val code = if (index == 0) ""","code":"$firstCode"""" else ""
            val ticket = """{"ticketId":"$id","category":"ORDER","state":"RESOLVED","receivedAt":"2026-12-04T01:30:00Z"$due$code}"""
            server.respondJson("GET", "$base/$id", 200, ticket)
            server.respondJson("GET", "$base/$id/messages", 200, """{"items":[]}""")
            ticket
        }
        server.respondJson("GET", base, 200, """{"items":[${tickets.joinToString(",")}]}""")
    }

    @After fun stop() = server.shutdown()

    private fun open(detail: UUID? = null) {
        val repo = syntheticRepo(server, AccountScopedStore(folder.root, "A")) { true }
        compose.setContent {
            val nav = rememberNavController()
            val navigator = remember(nav) { AppNavigator(nav) }
            if (detail == null) TicketList(repo, navigator) else TicketDetail(repo, detail, navigator)
        }
        val expected = if (detail == ids.last()) unknown else known
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(expected, substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun listLabelsEachDeadlineIndependentlyAndNeverShowsRawUuid() {
        open()
        compose.onAllNodesWithText(known, substring = true).assertCountEquals(1)
        compose.onAllNodesWithText(unknown, substring = true).assertCountEquals(1)
        compose.onAllNodesWithText(firstCode, substring = true).assertCountEquals(1)
        compose.onAllNodesWithText(ids.first().toString(), substring = true).assertCountEquals(0)
        compose.onAllNodesWithText(ids.last().toString(), substring = true).assertCountEquals(0)
    }

    @Test fun detailShowsPublishedDeadlineAndShortCodeWithoutUuid() {
        open(ids.first())
        compose.onNodeWithText(known).assertExists()
        compose.onNodeWithText(unknown).assertDoesNotExist()
        compose.onNodeWithText(firstCode).assertExists()
        compose.onAllNodesWithText(ids.first().toString(), substring = true).assertCountEquals(0)
    }

    @Test fun detailWithNoPublicDeadlineOrCodeShowsFallbackAndNoUuid() {
        open(ids.last())
        compose.onNodeWithText(unknown).assertExists()
        compose.onNodeWithText(known).assertDoesNotExist()
        compose.onAllNodesWithText(ids.last().toString(), substring = true).assertCountEquals(0)
    }
}
