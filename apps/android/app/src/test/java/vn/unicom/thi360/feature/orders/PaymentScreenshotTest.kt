package vn.unicom.thi360.feature.orders

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.config.SupportContact
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.LocalShellWidth
import vn.unicom.thi360.core.ui.ShellWidth
import vn.unicom.thi360.core.ui.shellWidthForDp
import vn.unicom.thi360.feature.orders.ui.OrderDetailScreenContent
import vn.unicom.thi360.feature.orders.ui.OrdersScreenContent
import vn.unicom.thi360.feature.orders.viewmodel.OrdersListUiState

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaymentScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val supportContact = SupportContact(phone = "1900 1234", email = "hotro@thi360.vn", hours = "8:00–20:00")

    private fun sampleOrdersState(): OrdersListUiState {
        val page = PaymentTestFixtures.decodeOrdersPage()
        val detail = PaymentTestFixtures.decodeOrderDetail("orders-detail-200-pending-payment.json")
        return OrdersListUiState(
            username = "student.demo",
            orders = LoadState.Loaded(page.items),
            selectedOrderCode = page.items.first().code,
            selectedDetail = LoadState.Loaded(detail),
            currentPage = 0,
            totalPages = 1,
        )
    }

    private fun capture(
        name: String,
        widthDp: Int,
        themeMode: ThemeMode,
        fontScale: Float = 1.0f,
        shellWidthOverride: ShellWidth? = null,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
                LocalShellWidth provides (shellWidthOverride ?: shellWidthForDp(widthDp)),
            ) {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = themeMode)) {
                    content()
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun captureOrders(
        name: String,
        widthDp: Int,
        themeMode: ThemeMode,
        fontScale: Float = 1.0f,
        containerWidthDp: Int? = null,
    ) {
        val state = sampleOrdersState()
        val snackbar = SnackbarHostState()
        capture(name, widthDp, themeMode, fontScale) {
            val inner: @androidx.compose.runtime.Composable () -> Unit = {
                OrdersScreenContent(
                    state = state,
                    snackbarHostState = snackbar,
                    supportContact = supportContact,
                    onBack = if (containerWidthDp == null && widthDp < 840) ({}) else null,
                    onRefresh = {},
                    onLoadNextPage = {},
                    onSelectOrderInTwoPane = {},
                    onOpenOrderSinglePane = {},
                    onReloadSelectedDetail = {},
                    onOpenCancelDialog = {},
                    onConfirmCancel = {},
                    onDismissCancelDialog = {},
                    onOpenMyExams = {},
                    onSwitchAccount = {},
                )
            }
            if (containerWidthDp != null) {
                Box(modifier = Modifier.width(containerWidthDp.dp).fillMaxHeight()) { inner() }
            } else {
                inner()
            }
        }
    }

    private fun captureOrderDetail(
        name: String,
        widthDp: Int,
        themeMode: ThemeMode,
        fontScale: Float = 1.0f,
        fixtureName: String = "orders-detail-200-duplicate-payment.json",
    ) {
        val detail = PaymentTestFixtures.decodeOrderDetail(fixtureName)
        val snackbar = SnackbarHostState()
        capture(name, widthDp, themeMode, fontScale) {
            OrderDetailScreenContent(
                orderState = LoadState.Loaded(detail),
                isRefreshing = false,
                lastLoadedAtMillis = null,
                supportContact = supportContact,
                actionsDisabled = false,
                snackbarHostState = snackbar,
                onBack = {},
                onRefresh = {},
                onCancelOrder = {},
                onOpenMyExams = {},
                onOpenOrder = {},
                onOpenOrders = {},
                onSwitchAccount = {},
            )
        }
    }

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun payment_orders_360x640_light() = captureOrders("payment_orders_360x640_light", 360, ThemeMode.LIGHT)
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun payment_orders_360x640_dark() = captureOrders("payment_orders_360x640_dark", 360, ThemeMode.DARK)
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun payment_orders_360x640_fs130_light() = captureOrders("payment_orders_360x640_fs130_light", 360, ThemeMode.LIGHT, 1.3f)
    @Test @Config(qualifiers = "w412dp-h915dp-xhdpi") fun payment_orders_412x915_light() = captureOrders("payment_orders_412x915_light", 412, ThemeMode.LIGHT)
    @Test @Config(qualifiers = "w412dp-h915dp-xhdpi") fun payment_orders_412x915_dark() = captureOrders("payment_orders_412x915_dark", 412, ThemeMode.DARK)
    @Test @Config(qualifiers = "w840dp-h720dp-xhdpi") fun payment_orders_840x720_light() = captureOrders("payment_orders_840x720_light", 840, ThemeMode.LIGHT)
    @Test @Config(qualifiers = "w840dp-h720dp-xhdpi") fun payment_orders_840x720_dark() = captureOrders("payment_orders_840x720_dark", 840, ThemeMode.DARK)
    @Test @Config(qualifiers = "w1280dp-h800dp-xhdpi") fun payment_orders_1280x800_light() = captureOrders("payment_orders_1280x800_light", 1280, ThemeMode.LIGHT)
    @Test @Config(qualifiers = "w1280dp-h800dp-xhdpi") fun payment_orders_1280x800_dark() = captureOrders("payment_orders_1280x800_dark", 1280, ThemeMode.DARK)
    @Test @Config(qualifiers = "w840dp-h720dp-xhdpi") fun payment_orders_account_pane_840x720_light() = captureOrders("payment_orders_account_pane_840x720_light", 840, ThemeMode.LIGHT, containerWidthDp = 367)
    @Test @Config(qualifiers = "w840dp-h720dp-xhdpi") fun payment_orders_account_pane_840x720_dark() = captureOrders("payment_orders_account_pane_840x720_dark", 840, ThemeMode.DARK, containerWidthDp = 367)
    @Test @Config(qualifiers = "w1280dp-h800dp-xhdpi") fun payment_orders_account_pane_1280x800_light() = captureOrders("payment_orders_account_pane_1280x800_light", 1280, ThemeMode.LIGHT, containerWidthDp = 807)
    @Test @Config(qualifiers = "w1280dp-h800dp-xhdpi") fun payment_orders_account_pane_1280x800_dark() = captureOrders("payment_orders_account_pane_1280x800_dark", 1280, ThemeMode.DARK, containerWidthDp = 807)

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun payment_order_detail_360x640_light() = captureOrderDetail("payment_order_detail_360x640_light", 360, ThemeMode.LIGHT)
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun payment_order_detail_360x640_dark() = captureOrderDetail("payment_order_detail_360x640_dark", 360, ThemeMode.DARK)
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun payment_order_detail_360x640_fs130_light() = captureOrderDetail("payment_order_detail_360x640_fs130_light", 360, ThemeMode.LIGHT, 1.3f)
    @Test @Config(qualifiers = "w412dp-h915dp-xhdpi") fun payment_order_detail_412x915_light() = captureOrderDetail("payment_order_detail_412x915_light", 412, ThemeMode.LIGHT)
    @Test @Config(qualifiers = "w412dp-h915dp-xhdpi") fun payment_order_detail_412x915_dark() = captureOrderDetail("payment_order_detail_412x915_dark", 412, ThemeMode.DARK)
    @Test @Config(qualifiers = "w840dp-h720dp-xhdpi") fun payment_order_detail_840x720_light() = captureOrderDetail("payment_order_detail_840x720_light", 840, ThemeMode.LIGHT)
    @Test @Config(qualifiers = "w840dp-h720dp-xhdpi") fun payment_order_detail_840x720_dark() = captureOrderDetail("payment_order_detail_840x720_dark", 840, ThemeMode.DARK)
    @Test @Config(qualifiers = "w1280dp-h800dp-xhdpi") fun payment_order_detail_1280x800_light() = captureOrderDetail("payment_order_detail_1280x800_light", 1280, ThemeMode.LIGHT)
    @Test @Config(qualifiers = "w1280dp-h800dp-xhdpi") fun payment_order_detail_1280x800_dark() = captureOrderDetail("payment_order_detail_1280x800_dark", 1280, ThemeMode.DARK)

    @Test @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun payment_order_detail_multi_line_412x915_light() = captureOrderDetail(
        "payment_order_detail_multi_line_412x915_light",
        412,
        ThemeMode.LIGHT,
        fixtureName = "orders-detail-200-multi-line.json",
    )

    @Test @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun payment_order_detail_multi_line_mixed_412x915_light() = captureOrderDetail(
        "payment_order_detail_multi_line_mixed_412x915_light",
        412,
        ThemeMode.LIGHT,
        fixtureName = "orders-detail-200-multi-line-mixed.json",
    )
}
