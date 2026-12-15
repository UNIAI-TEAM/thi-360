package vn.unicom.thi360.feature.support

import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
import vn.unicom.thi360.core.realtime.FakeRealtimeHub
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.realtime.UnhealthyReason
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
            compose.waitUntil(5_000) {
                server.requests("GET").any { it.path.orEmpty().startsWith("/api/v1/me/support/sources") } &&
                    compose.onAllNodesWithText("Saved text").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText(text(R.string.support_busy)).fetchSemanticsNodes().isEmpty()
            }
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
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Unsent draft text").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText(text(R.string.support_discard)).fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithContentDescription(text(R.string.support_back)).performClick()
            compose.waitForIdle()
            compose.onNodeWithText(text(R.string.support_discard_title)).assertDoesNotExist()
            assertEquals("Unsent draft text", runBlocking { repo.restore(slot, SupportDraft()) }.text)

            compose.onNodeWithText(text(R.string.support_discard)).performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText(text(R.string.support_discard_confirm)).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(text(R.string.support_discard_title)).assertExists()
            compose.onNodeWithText(text(R.string.support_discard_description)).assertExists()
            compose.onNodeWithText(text(R.string.support_stay)).assertExists()
            compose.onNodeWithText(text(R.string.support_discard_confirm)).performClick()
            compose.waitUntil(5_000) {
                runBlocking { repo.restore(slot, SupportDraft()) }.text.isEmpty() &&
                    compose.onAllNodesWithText("Unsent draft text").fetchSemanticsNodes().isEmpty()
            }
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
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("3/3").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodes(hasText(text(R.string.support_send)) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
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
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("First msg").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodes(hasSetTextAction() and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(code).assertExists()
            compose.onAllNodesWithText(id.toString(), substring = true).assertCountEquals(0)
            compose.onAllNodesWithText(relatedId.toString(), substring = true).assertCountEquals(0)
            compose.onNodeWithText(text(R.string.support_related)).assertExists()

            compose.onNode(hasSetTextAction()).performTextReplacement("Draft reply in progress")
            compose.waitForIdle()
            compose.onNodeWithText(text(R.string.support_refresh)).performClick()
            compose.waitUntil(5_000) {
                server.requestCount("GET", "/api/v1/me/support/tickets/$id") >= 2 &&
                    server.requestCount("GET", "/api/v1/me/support/tickets/$id/messages") >= 2 &&
                    compose.onAllNodes(hasText(text(R.string.support_refresh)) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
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
                compose.onAllNodes(hasText("Đơn DH261214A1 · Đề HSA") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Đơn DH261214A1 · Đề HSA").assertExists()
            compose.onAllNodesWithText("aaaaaaaa", substring = true).assertCountEquals(0)
            compose.onAllNodesWithText("bbbbbbbb", substring = true).assertCountEquals(0)

            compose.onNodeWithText("Đơn DH261214A1 · Đề HSA").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText(text(R.string.support_none)).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(text(R.string.support_none)).assertExists()
            compose.onAllNodesWithText(text(R.string.support_order)).assertCountEquals(2)
            compose.onAllNodesWithText("aaaaaaaa", substring = true).assertCountEquals(0)
            compose.onAllNodesWithText("bbbbbbbb", substring = true).assertCountEquals(0)
        } finally { server.shutdown() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun pendingUploadPollKeepsFiniteScheduleBothHealthyAndUnhealthyWithoutExtraGets() = runTest {
        for (initialHealth in listOf(Health.Healthy(0L), Health.Unhealthy(UnhealthyReason.ERROR))) {
            val hub = FakeRealtimeHub(initialHealth = initialHealth)
            val pollTimes = mutableListOf<Long>()
            val baseTime = testScheduler.currentTime
            val pendingDraft = SupportDraft(
                key = "draft-1",
                files = listOf(DraftFile(key = "file-1", name = "a.pdf", state = SupportUploadStatus.State.PENDING, attempted = true)),
            )

            val job = launch {
                runSupportPendingUploadPoll(
                    pendingFileKeys = listOf("file-1"),
                    draftKey = "draft-1",
                    realtimeHub = hub,
                    clockMillis = { testScheduler.currentTime },
                    pollFile = {
                        pollTimes += (testScheduler.currentTime - baseTime)
                        pendingDraft
                    },
                    onDraftUpdated = {},
                )
            }

            advanceTimeBy(1_000L)
            runCurrent()
            if (initialHealth is Health.Healthy) {
                hub.setHealth(Health.Unhealthy(UnhealthyReason.EOF))
                runCurrent()
            }
            assertEquals(emptyList<Long>(), pollTimes)

            advanceTimeBy(60_000L)
            runCurrent()
            assertEquals(
                "Both healthy and unhealthy must keep exact 1.5s, 3s, 5s, 8s schedule without extra GETs",
                listOf(1_500L, 4_500L, 9_500L, 17_500L),
                pollTimes,
            )
            assertEquals(true, job.isCompleted)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun pendingUploadPollRunsSingleCatchUpWhenSignalArrivesDuringLastGetAndDrops404() = runTest {
        val hub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        val lastGetStarted = CompletableDeferred<Unit>()
        val releaseLastGet = CompletableDeferred<Unit>()
        val polledKeys = mutableListOf<String>()
        var file1Calls = 0
        var finalState = SupportUploadStatus.State.PENDING

        val pendingDraft = { state: SupportUploadStatus.State ->
            SupportDraft(
                key = "draft-2",
                files = listOf(
                    DraftFile(key = "file-1", name = "a.pdf", state = state, attempted = true),
                    DraftFile(key = "file-404", name = "gone.pdf", state = SupportUploadStatus.State.PENDING, attempted = true),
                ),
            )
        }

        var lastUpdated: SupportDraft? = null
        val job = launch {
            runSupportPendingUploadPoll(
                pendingFileKeys = listOf("file-1", "file-404"),
                draftKey = "draft-2",
                realtimeHub = hub,
                clockMillis = { testScheduler.currentTime },
                pollFile = { fileKey ->
                    polledKeys += fileKey
                    if (fileKey == "file-404") {
                        null
                    } else {
                        file1Calls += 1
                        if (file1Calls == 4) {
                            lastGetStarted.complete(Unit)
                            releaseLastGet.await()
                            pendingDraft(SupportUploadStatus.State.PENDING)
                        } else {
                            pendingDraft(finalState)
                        }
                    }
                },
                onDraftUpdated = { lastUpdated = it },
            )
        }

        advanceTimeBy(17_500L)
        runCurrent()
        assertEquals(true, lastGetStarted.isCompleted)
        assertEquals("404 file must only be polled once and never put back into schedule", 1, polledKeys.count { it == "file-404" })
        assertEquals(4, file1Calls)

        hub.emitSignal(RealtimeTopic.SUPPORT_UPLOAD, key = "draft-2")
        finalState = SupportUploadStatus.State.READY
        releaseLastGet.complete(Unit)
        runCurrent()

        assertEquals("Must run exactly 1 catch-up GET after last in-flight GET", 5, file1Calls)
        assertEquals(SupportUploadStatus.State.READY, lastUpdated?.files?.first { it.key == "file-1" }?.state)

        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals("No further GETs after catch-up", 5, file1Calls)
        assertEquals(true, job.isCompleted)
    }

    @Test
    fun supportCategoryDropdownExcludesUnknownPlaceholderAndDoesNotSendUnknownKind() {
        val server = ContractFakeServer(false).start()
        try {
            val repo = syntheticRepo(server, AccountScopedStore(folder.root, "A")) { true }
            val unknownSources = runBlocking { repo.sources(CreateTicket.Category.UNKNOWN_DEFAULT_OPEN_API) }
            assertEquals(emptyList<Any>(), unknownSources)
            assertEquals(0, server.requests("GET").size)

            val route = AppRoute.SupportForm(category = "UNKNOWN_DEFAULT_OPEN_API")
            compose.setContent { SupportEditor(repo, route, null, AppNavigator(rememberNavController())) }
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasText(text(R.string.support_other)) and isEnabled())
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(
                "Opening form with UNKNOWN_DEFAULT_OPEN_API route category must not request unknown kind",
                0,
                server.requests("GET").count { it.path.orEmpty().contains("unknown_default_open_api", ignoreCase = true) },
            )

            compose.onNodeWithText(text(R.string.support_other)).performClick()
            compose.waitForIdle()
            compose.onAllNodesWithText(text(R.string.support_order)).assertCountEquals(1)
            compose.onAllNodesWithText(text(R.string.support_attempt)).assertCountEquals(1)
            compose.onAllNodesWithText(text(R.string.support_result)).assertCountEquals(1)
            compose.onAllNodesWithText(text(R.string.support_ai)).assertCountEquals(1)
            compose.onAllNodesWithText(text(R.string.support_other)).assertCountEquals(2)
        } finally {
            server.shutdown()
        }
    }
}
