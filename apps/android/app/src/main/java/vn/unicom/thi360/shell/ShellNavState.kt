package vn.unicom.thi360.shell

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController

// Bump when a destination leaves the shell graph: restoring a back stack that names it would crash.
private const val SHELL_GRAPH_VERSION = 1
private const val SHELL_GRAPH_VERSION_KEY = "shell_graph_version"

@Composable
fun rememberShellNavController(): NavHostController {
    val controller = rememberNavController()
    var restoredVersion by rememberSaveable { mutableIntStateOf(0) }
    remember(controller) {
        if (restoredVersion != SHELL_GRAPH_VERSION) {
            controller.restoreState(Bundle())
            restoredVersion = SHELL_GRAPH_VERSION
        }
        true
    }
    return controller
}

internal fun NavHostController.saveShellState(): Bundle? =
    saveState()?.apply { putInt(SHELL_GRAPH_VERSION_KEY, SHELL_GRAPH_VERSION) }

internal fun NavHostController.restoreShellState(state: Bundle) {
    if (state.getInt(SHELL_GRAPH_VERSION_KEY) == SHELL_GRAPH_VERSION) {
        restoreState(state)
    }
}
