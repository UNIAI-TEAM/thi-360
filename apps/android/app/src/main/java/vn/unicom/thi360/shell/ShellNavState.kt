package vn.unicom.thi360.shell

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController

// Bump when a destination leaves the shell graph: restoring a back stack that names it would crash.
private const val SHELL_GRAPH_VERSION = 1
private const val SHELL_GRAPH_VERSION_KEY = "shell_graph_version"

internal val LocalShellGraphVersion = staticCompositionLocalOf { SHELL_GRAPH_VERSION }

@Composable
fun rememberShellNavController(): NavHostController {
    val graphVersion = LocalShellGraphVersion.current
    val controller = rememberNavController()
    var restoredVersion by rememberSaveable { mutableIntStateOf(0) }
    remember(controller) {
        if (restoredVersion != graphVersion) {
            controller.restoreState(Bundle())
            restoredVersion = graphVersion
        }
        true
    }
    return controller
}

internal fun NavHostController.saveShellState(graphVersion: Int = SHELL_GRAPH_VERSION): Bundle? =
    saveState()?.apply { putInt(SHELL_GRAPH_VERSION_KEY, graphVersion) }

internal fun NavHostController.restoreShellState(state: Bundle, graphVersion: Int = SHELL_GRAPH_VERSION) {
    if (state.getInt(SHELL_GRAPH_VERSION_KEY) == graphVersion) {
        restoreState(state)
    }
}
