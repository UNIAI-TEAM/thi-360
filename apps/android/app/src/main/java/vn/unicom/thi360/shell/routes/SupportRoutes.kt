package vn.unicom.thi360.shell.routes

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import java.util.UUID
import vn.unicom.thi360.feature.support.SupportPage
import vn.unicom.thi360.shell.Destination

internal fun NavGraphBuilder.supportGraph(tab: Destination, navigator: AppNavigator) {
    composable(AppRoute.tabRoute(tab, "support")) { SupportPage(AppRoute.Support, navigator) }
    composable(AppRoute.tabRoute(tab, AppRoute.SUPPORT_FORM), arguments = listOf(
        navArgument("category") { type = NavType.StringType; defaultValue = "OTHER" },
        navArgument("source") { type = NavType.StringType; nullable = true; defaultValue = null },
        navArgument("related") { type = NavType.StringType; nullable = true; defaultValue = null },
    )) { entry ->
        val args = entry.arguments
        val form = runCatching { AppRoute.SupportForm(args?.getString("category") ?: "OTHER",
            args?.getString("source")?.let(UUID::fromString), args?.getString("related")?.let(UUID::fromString)) }.getOrNull()
        SupportPage(form, navigator)
    }
    composable(AppRoute.tabRoute(tab, AppRoute.SUPPORT_TICKET)) { entry ->
        val id = runCatching { UUID.fromString(entry.arguments?.getString("ticket")) }.getOrNull()
        SupportPage(id?.let { AppRoute.SupportTicket(it) }, navigator)
    }
}
