package vn.unicom.thi360.shell

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController

// Bump when a destination leaves the shell graph: the new value changes the saved-state key, so a back
// stack of the previous graph is ignored instead of crashing on a destination it can no longer find.
private const val SHELL_GRAPH_VERSION = 1
private const val SHELL_GRAPH_VERSION_KEY = "shell_graph_version"

internal val LocalShellGraphVersion = staticCompositionLocalOf { SHELL_GRAPH_VERSION }

@Composable
fun rememberShellNavController(): NavHostController =
    key(LocalShellGraphVersion.current) { rememberNavController() }

internal fun NavHostController.saveShellState(graphVersion: Int = SHELL_GRAPH_VERSION): Bundle? =
    saveState()?.apply { putInt(SHELL_GRAPH_VERSION_KEY, graphVersion) }

internal fun NavHostController.restoreShellState(state: Bundle, graphVersion: Int = SHELL_GRAPH_VERSION) {
    if (state.getInt(SHELL_GRAPH_VERSION_KEY) == graphVersion) {
        restoreState(state)
    }
}
