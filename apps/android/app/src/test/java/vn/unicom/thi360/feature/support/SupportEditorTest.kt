package vn.unicom.thi360.feature.support

import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import retrofit2.HttpException
import retrofit2.Response
import vn.unicom.thi360.R
import vn.unicom.thi360.core.network.generated.model.CreateTicket
import vn.unicom.thi360.core.network.generated.model.SupportUploadStatus
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.AppRoute
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
class SupportEditorTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()
    private fun text(id: Int) = ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

    @Test fun storedDraftOpensWhenTheSourceListIsUnreachable() {
        val server = ContractFakeServer(false).start()
        try {
            val source = UUID.fromString("12345678-0000-7000-8000-000000000001")
            val route = AppRoute.SupportForm("RESULT", source)
            val repo = syntheticRepo(server, AccountScopedStore(folder.root, "A")) { true }
            server.respond("GET", "/api/v1/me/support/sources") { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
            runBlocking {
                repo.restore("new:RESULT:$source:null", SupportDraft(category = CreateTicket.Category.RESULT, source = source.toString(),
                    text = "Saved text", files = listOf(DraftFile(name = "a.pdf", fileId = UUID.randomUUID().toString(),
                        state = SupportUploadStatus.State.READY, attempted = true))))
            }
            compose.setContent { SupportEditor(repo, route, null, AppNavigator(rememberNavController())) }
            compose.waitUntil(5_000) { server.requests("GET").any { it.path.orEmpty().startsWith("/api/v1/me/support/sources") } }
            compose.waitForIdle()
            compose.onNodeWithText("Saved text").assertExists()
            compose.onAllNodesWithText(text(R.string.support_result)).assertCountEquals(2)
            compose.onAllNodesWithText("12345678", substring = true).assertCountEquals(0)
            compose.onNodeWithText(text(R.string.support_error)).assertDoesNotExist()
            // A checked file has nothing left to re-check, and no "Chưa gửi" status is rendered.
            compose.onNodeWithText(text(R.string.support_ready)).assertExists()
            compose.onNodeWithText("1/3").assertExists()
            compose.onNodeWithText(text(R.string.common_retry)).assertDoesNotExist()
            compose.onNodeWithContentDescription(text(R.string.support_remove)).assertExists()
        } finally { server.shutdown() }
    }

    @Test fun backLeavesImmediatelyWithoutPromptAndDiscardClearsDraftWithConfirmation() {
        val server = ContractFakeServer(false).start()
        try {
            val route = AppRoute.SupportForm()
            val slot = "new:OTHER:null:null"
            val repo = syntheticRepo(server, AccountScopedStore(folder.root, "A")) { true }
            runBlocking {
                repo.restore(slot, SupportDraft(text = "Unsent draft text"))
            }
            compose.setContent { SupportEditor(repo, route, null, AppNavigator(rememberNavController())) }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Unsent draft text").fetchSemanticsNodes().isNotEmpty() }

            // Back button does NOT open any confirmation dialog and keeps the draft stored.
            compose.onNodeWithContentDescription(text(R.string.support_back)).performClick()
            compose.waitForIdle()
            compose.onNodeWithText(text(R.string.support_discard_title)).assertDoesNotExist()
            assertEquals("Unsent draft text", runBlocking { repo.restore(slot, SupportDraft()) }.text)

            // Discard draft button opens confirmation dialog matching web copy, and confirming clears the draft.
            compose.onNodeWithText(text(R.string.support_discard)).performClick()
            compose.onNodeWithText(text(R.string.support_discard_title)).assertExists()
            compose.onNodeWithText(text(R.string.support_discard_description)).assertExists()
            compose.onNodeWithText(text(R.string.support_stay)).assertExists()
            compose.onNodeWithText(text(R.string.support_discard_confirm)).performClick()
            compose.waitUntil(5_000) { runBlocking { repo.restore(slot, SupportDraft()) }.text.isEmpty() }
            compose.onNodeWithText("Unsent draft text").assertDoesNotExist()
        } finally { server.shutdown() }
    }

    @Test fun fullAttachmentsAndUnknownStateShowCounterFilesFullAndNeutralChip() {
        val server = ContractFakeServer(false).start()
        try {
            val route = AppRoute.SupportForm()
            val slot = "new:OTHER:null:null"
            val repo = syntheticRepo(server, AccountScopedStore(folder.root, "A")) { true }
            runBlocking {
                repo.restore(slot, SupportDraft(
                    text = "With attachments",
                    files = listOf(
                        DraftFile(name = "one.pdf", fileId = UUID.randomUUID().toString(), state = SupportUploadStatus.State.READY, attempted = true),
                        DraftFile(name = "two.png", fileId = null, state = null, attempted = true),
                        DraftFile(name = "three.jpg", fileId = UUID.randomUUID().toString(), state = SupportUploadStatus.State.REJECTED, attempted = true),
                    ),
                ))
            }
            compose.setContent { SupportEditor(repo, route, null, AppNavigator(rememberNavController())) }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("3/3").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(text(R.string.support_files_full)).assertExists()
            compose.onNodeWithText(text(R.string.support_ready)).assertExists()
            compose.onNodeWithText(text(R.string.support_file_unknown)).assertExists()
            compose.onNodeWithText(text(R.string.support_file_rejected)).assertExists()
            compose.onNodeWithText(text(R.string.support_not_ready)).assertExists()
            compose.onNodeWithText(text(R.string.common_retry)).assertExists()
            compose.onNodeWithText(text(R.string.support_send)).assertIsEnabled()
        } finally { server.shutdown() }
    }

    @Test fun detailReloadKeepsReplyTextAndNeverShowsRawUuid() {
        val server = ContractFakeServer(false).start()
        try {
            val id = UUID.randomUUID()
            val relatedId = UUID.randomUUID()
            val code = "HT261210WZX5C8"
            val ticketJson = """{"ticketId":"$id","code":"$code","category":"OTHER","state":"IN_PROGRESS","shortTitle":"Cần hỗ trợ","receivedAt":"2026-12-10T01:00:00Z","relatedTicketId":"$relatedId"}"""
            server.respondJson("GET", "/api/v1/me/support/tickets/$id", 200, ticketJson)
            server.respondJson("GET", "/api/v1/me/support/tickets/$id/messages", 200, """{"items":[{"messageId":"${UUID.randomUUID()}","author":"LEARNER","receivedAt":"2026-12-10T01:00:00Z","text":"First msg","files":[]}]}""")
            val repo = syntheticRepo(server, AccountScopedStore(folder.root, "A")) { true }
            compose.setContent {
                val nav = rememberNavController()
                TicketDetail(repo, id, remember(nav) { AppNavigator(nav) })
            }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("First msg").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(code).assertExists()
            compose.onAllNodesWithText(id.toString(), substring = true).assertCountEquals(0)
            compose.onAllNodesWithText(relatedId.toString(), substring = true).assertCountEquals(0)
            compose.onNodeWithText(text(R.string.support_related)).assertExists()

            // Type a reply and reload: reply text must NOT be lost or editor recreated.
            compose.onNode(hasSetTextAction()).performTextReplacement("Draft reply in progress")
            compose.waitForIdle()
            compose.onNodeWithText(text(R.string.support_refresh)).performClick()
            compose.waitUntil(5_000) { server.requestCount("GET", "/api/v1/me/support/tickets/$id") >= 2 }
            compose.waitForIdle()
            compose.onNodeWithText("Draft reply in progress").assertExists()
        } finally { server.shutdown() }
    }

    @Test fun attachmentTonesFileErrorsAndCodeNormalizationMatchWeb() {
        assertEquals(SupportStatusTone.SUCCESS, attachmentTone(SupportUploadStatus.State.READY))
        assertEquals(SupportStatusTone.INFO, attachmentTone(SupportUploadStatus.State.PENDING))
        assertEquals(SupportStatusTone.NEUTRAL, attachmentTone(null))
        assertEquals(SupportStatusTone.NEUTRAL, attachmentToneByWireState("UNKNOWN"))
        assertEquals(SupportStatusTone.DANGER, attachmentTone(SupportUploadStatus.State.REJECTED))
        assertEquals(SupportStatusTone.DANGER, attachmentTone(SupportUploadStatus.State.QUARANTINED))
        assertEquals(SupportStatusTone.DANGER, attachmentTone(SupportUploadStatus.State.REVOKED))

        assertEquals(SupportFileErrorKind.INVALID_FILE, classifyFileError(InvalidSupportFileException("bad")))
        assertEquals(SupportFileErrorKind.INVALID_FILE, classifyFileError(IOException("Unsupported evidence format")))
        assertEquals(SupportFileErrorKind.INVALID_FILE, classifyFileError(HttpException(Response.error<String>(413, "".toResponseBody("application/json".toMediaType())))))
        assertEquals(SupportFileErrorKind.INVALID_FILE, classifyFileError(HttpException(Response.error<String>(415, "".toResponseBody("application/json".toMediaType())))))
        assertEquals(SupportFileErrorKind.CLOSED, classifyFileError(HttpException(Response.error<String>(403, "".toResponseBody("application/json".toMediaType())))))
        assertEquals(SupportFileErrorKind.UPLOAD_FAILED, classifyFileError(HttpException(Response.error<String>(500, "".toResponseBody("application/json".toMediaType())))))
        assertEquals(SupportFileErrorKind.UPLOAD_FAILED, classifyFileError(IOException("timeout")))

        assertEquals("HT261210WZX5C8", normalizedTicketCode("  HT261210WZX5C8  "))
        assertNull(normalizedTicketCode(null))
        assertNull(normalizedTicketCode("   "))
    }

    @Test fun sourceSelectorShowsServerLabelAndFallsBackToCategoryWithoutId() {
        val server = ContractFakeServer(false).start()
        try {
            val labeledId = UUID.fromString("aaaaaaaa-0000-7000-8000-000000000001")
            val unlabeledId = UUID.fromString("bbbbbbbb-0000-7000-8000-000000000002")
            val route = AppRoute.SupportForm("ORDER", labeledId)
            val repo = syntheticRepo(server, AccountScopedStore(folder.root, "A")) { true }
            server.respondJson(
                "GET",
                "/api/v1/me/support/sources",
                200,
                """[{"kind":"ORDER","id":"$labeledId","label":"Đơn DH261214A1 · Đề HSA"},{"kind":"ORDER","id":"$unlabeledId","label":null}]""",
            )
            compose.setContent { SupportEditor(repo, route, null, AppNavigator(rememberNavController())) }
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Đơn DH261214A1 · Đề HSA").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Đơn DH261214A1 · Đề HSA").assertExists()
            compose.onAllNodesWithText("aaaaaaaa", substring = true).assertCountEquals(0)
            compose.onAllNodesWithText("bbbbbbbb", substring = true).assertCountEquals(0)

            compose.onNodeWithText("Đơn DH261214A1 · Đề HSA").performClick()
            compose.waitForIdle()
            compose.onNodeWithText(text(R.string.support_none)).assertExists()
            compose.onAllNodesWithText(text(R.string.support_order)).assertCountEquals(2)
            compose.onAllNodesWithText("aaaaaaaa", substring = true).assertCountEquals(0)
            compose.onAllNodesWithText("bbbbbbbb", substring = true).assertCountEquals(0)
        } finally { server.shutdown() }
    }
}
