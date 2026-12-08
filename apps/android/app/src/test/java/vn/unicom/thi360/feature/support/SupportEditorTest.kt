package vn.unicom.thi360.feature.support

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.compose.rememberNavController
import java.util.UUID
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
            compose.onNodeWithText(text(R.string.support_result) + " · 12345678").assertExists()
            compose.onNodeWithText(text(R.string.support_error)).assertDoesNotExist()
            // A checked file has nothing left to re-check.
            compose.onNodeWithText(text(R.string.support_ready)).assertExists()
            compose.onNodeWithText(text(R.string.common_retry)).assertDoesNotExist()
        } finally { server.shutdown() }
    }
}
