package vn.unicom.thi360.shell.routes

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.launch
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.config.SupportContact
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.feature.orders.data.OpenApiPaymentGateway
import vn.unicom.thi360.feature.orders.data.PaymentGateway
import vn.unicom.thi360.feature.orders.ui.OrderDetailScreen
import vn.unicom.thi360.feature.orders.ui.OrdersScreen
import vn.unicom.thi360.feature.orders.viewmodel.OrderDetailViewModel
import vn.unicom.thi360.feature.orders.viewmodel.OrdersViewModel
import vn.unicom.thi360.shell.Destination

internal data class PaymentRuntimeOverrides(
    val gateway: PaymentGateway? = null,
    val supportContact: SupportContact? = null,
    val clockMillis: (() -> Long)? = null,
    val isOnline: (() -> Boolean)? = null,
    val keyGenerator: (() -> String)? = null,
    val onSwitchAccountOverride: (() -> Unit)? = null,
)

object PaymentRoutesConfig {
    private val overridesRef = AtomicReference<PaymentRuntimeOverrides?>(null)

    @VisibleForTesting
    internal fun setTestOverrides(overrides: PaymentRuntimeOverrides?) {
        overridesRef.set(overrides)
    }

    internal fun currentOverrides(): PaymentRuntimeOverrides? = overridesRef.get()
}

private data class ResolvedPaymentDependencies(
    val gateway: PaymentGateway,
    val supportContact: SupportContact,
    val clockMillis: () -> Long,
    val isOnline: () -> Boolean,
    val keyGenerator: () -> String,
    val usernameProvider: () -> String?,
    val switchAccount: suspend () -> Unit,
)

@Composable
private fun rememberPaymentDependencies(): ResolvedPaymentDependencies {
    val context = LocalContext.current
    val overrides = PaymentRoutesConfig.currentOverrides()
    return remember(context, overrides) {
        resolvePaymentDependencies(context, overrides)
    }
}

private fun resolvePaymentDependencies(
    context: Context,
    overrides: PaymentRuntimeOverrides?,
): ResolvedPaymentDependencies {
    val app = context.applicationContext as? Thi360Application
    val stack = if (overrides?.gateway == null || overrides.onSwitchAccountOverride == null) {
        AppSessionContainer.get(context)
    } else {
        null
    }
    val gateway = overrides?.gateway ?: OpenApiPaymentGateway.fromSessionStack(checkNotNull(stack))
    val supportContact = overrides?.supportContact ?: SupportContact.fromBuildConfig()
    val clockMillis = overrides?.clockMillis ?: System::currentTimeMillis
    val isOnline = overrides?.isOnline ?: {
        app?.connectivityMonitor?.online?.value ?: true
    }
    val keyGenerator = overrides?.keyGenerator ?: { UUID.randomUUID().toString() }
    val usernameProvider: () -> String? = {
        when (val s = stack?.sessionManager?.state?.value) {
            is SessionState.Active -> s.username
            is SessionState.Locked -> s.username
            is SessionState.MustChangePassword -> s.username
            else -> null
        }
    }
    val switchAccount: suspend () -> Unit = {
        val customSwitch = overrides?.onSwitchAccountOverride
        if (customSwitch != null) {
            customSwitch()
        } else {
            stack?.sessionManager?.logout()
        }
    }
    return ResolvedPaymentDependencies(
        gateway = gateway,
        supportContact = supportContact,
        clockMillis = clockMillis,
        isOnline = isOnline,
        keyGenerator = keyGenerator,
        usernameProvider = usernameProvider,
        switchAccount = switchAccount,
    )
}

fun NavGraphBuilder.paymentGraph(
    tab: Destination,
    navigator: AppNavigator,
) {
    composable(AppRoute.tabRoute(tab, AppRoute.ORDERS_PATH)) {
        val deps = rememberPaymentDependencies()
        val scope = rememberCoroutineScope()
        val viewModel = remember(deps) {
            OrdersViewModel(
                gateway = deps.gateway,
                scope = scope,
                usernameProvider = deps.usernameProvider,
                clockMillis = deps.clockMillis,
                isOnline = deps.isOnline,
                keyGenerator = deps.keyGenerator,
            )
        }
        LaunchedEffect(viewModel) {
            viewModel.loadInitial()
        }

        OrdersScreen(
            viewModel = viewModel,
            supportContact = deps.supportContact,
            onBack = { navigator.back() },
            onOpenOrder = { orderCode -> navigator.openOrder(orderCode) },
            onOpenMyExams = { navigator.switchTab(Destination.MyExams) },
            onSwitchAccount = {
                scope.launch { deps.switchAccount() }
            },
        )
    }

    composable(
        route = AppRoute.tabRoute(tab, AppRoute.ORDER_PATTERN),
        arguments = listOf(
            navArgument(AppRoute.ARG_ORDER_CODE) { type = NavType.StringType },
        ),
    ) { backStackEntry ->
        val orderCode = AppRoute.decodeSegment(
            backStackEntry.arguments?.getString(AppRoute.ARG_ORDER_CODE).orEmpty(),
        ).orEmpty()
        val deps = rememberPaymentDependencies()
        val scope = rememberCoroutineScope()
        val viewModel = remember(orderCode, deps) {
            OrderDetailViewModel(
                orderCode = orderCode,
                gateway = deps.gateway,
                scope = scope,
                clockMillis = deps.clockMillis,
                isOnline = deps.isOnline,
                keyGenerator = deps.keyGenerator,
            )
        }
        LaunchedEffect(viewModel) {
            viewModel.load()
        }

        OrderDetailScreen(
            viewModel = viewModel,
            supportContact = deps.supportContact,
            onBack = { navigator.back() },
            onOpenOrders = { navigator.openOrders() },
            onOpenOrder = { nextCode -> navigator.openOrder(nextCode) },
            onOpenMyExams = { navigator.switchTab(Destination.MyExams) },
            onSwitchAccount = {
                scope.launch { deps.switchAccount() }
            },
        )
    }
}
