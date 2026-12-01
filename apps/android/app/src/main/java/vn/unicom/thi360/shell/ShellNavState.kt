package vn.unicom.thi360.shell

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController

@Composable
fun rememberShellNavController(): NavHostController = rememberNavController()

internal fun NavHostController.saveShellState(): Bundle? = saveState()

internal fun NavHostController.restoreShellState(state: Bundle) {
    restoreState(state)
}
