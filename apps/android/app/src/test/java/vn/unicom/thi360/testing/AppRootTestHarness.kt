package vn.unicom.thi360.testing

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.myexams.MyExamsSessionMemory
import vn.unicom.thi360.feature.prepare.PrepareSessionMemory
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.feature.richcontent.ui.LocalFormulaEngine
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.LocalMyExamsClockOverride

/** Mounts the real AppRoot over a ContractFakeServer so assertions read the screens a learner sees. */
internal class AppRootTestHarness(private val composeRule: ComposeContentTestRule) : AutoCloseable {
    val app: Thi360Application = ApplicationProvider.getApplicationContext()
    val server = ContractFakeServer().start()
    val connectivity = MutableConnectivityMonitor(initialOnline = true)
    lateinit var navController: NavHostController
        private set
    lateinit var navigator: AppNavigator
        private set

    init {
        app.setTestOverrides(connectivityMonitor = connectivity)
    }

    fun mount(
        locale: AppLocale = AppLocale.VI,
        controller: NavHostController? = null,
        clockMillis: (() -> Long)? = null,
        themeMode: ThemeMode? = null,
    ) {
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(Tokens("access", "refresh", 300, 604800, false, "hv01", ContractFakeServer.DEFAULT_ME_ACCOUNT_ID)),
            localeProvider = { locale },
        )
        AppSessionContainer.setTestStack(app, stack)
        composeRule.setContent {
            val current = controller ?: rememberNavController()
            navController = current
            navigator = AppNavigator(current)
            CompositionLocalProvider(
                LocalFormulaEngine provides SourceBoxFormulaEngine(),
                LocalMyExamsClockOverride provides clockMillis,
            ) {
                AppRoot(
                    preferences = AppPreferences(locale = locale, themeMode = themeMode),
                    onSelectLocale = {},
                    onSelectThemeMode = {},
                    navController = current,
                    sessionManager = stack.sessionManager,
                    validateOnLaunch = false,
                )
            }
        }
        composeRule.waitForIdle()
    }

    fun openTab(tab: Destination) {
        composeRule.onNodeWithTag(ShellTestTags.navItem(tab)).performClick()
        composeRule.waitForIdle()
    }

    fun awaitTag(tag: String) {
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    fun scrollTo(listTag: String, tag: String) {
        composeRule.onNodeWithTag(listTag).performScrollToNode(hasTestTag(tag))
        composeRule.waitForIdle()
    }

    /** Every text and accessibility label currently composed, in tree order. */
    fun visibleTexts(): List<String> =
        composeRule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { root ->
            buildList { collectTexts(root, this) }
        }

    /** Texts under the node tagged [tag], in tree order. */
    fun textsUnder(tag: String): List<String> {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        return buildList { collectTexts(node, this) }
    }

    private fun collectTexts(node: SemanticsNode, out: MutableList<String>) {
        node.config.getOrNull(SemanticsProperties.Text)?.forEach { out += it.text }
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.let { out += it }
        node.children.forEach { collectTexts(it, out) }
    }

    override fun close() {
        MyExamsSessionMemory.clearAllForTesting()
        PrepareSessionMemory.clearAllForTesting()
        AppSessionContainer.setTestStack(app, null)
        app.setTestOverrides()
        server.shutdown()
    }
}

internal val PURCHASE_INVITATIONS = listOf(
    "Mua lại",
    "Mua thêm lượt",
    "mua thêm lượt",
    "mua thêm được",
    "ngừng bán",
    "ngừng mở bán",
    "Khám phá bài thi",
    "Xem bộ đề",
    "Tiếp tục thanh toán",
    "Tạo đơn mới",
    "Về danh mục bài thi",
    "Giữ giá tới",
    "Buy again",
    "Buy more",
    "Explore exams",
    "View bundle",
    "Continue payment",
    "Create new order",
    "Price held until",
)

internal fun List<String>.purchaseInvitations(): List<String> =
    filter { text -> PURCHASE_INVITATIONS.any { text.contains(it, ignoreCase = true) } }.distinct()
