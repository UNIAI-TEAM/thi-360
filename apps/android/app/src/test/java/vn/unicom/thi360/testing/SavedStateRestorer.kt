package vn.unicom.thi360.testing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.ComposeContentTestRule

/** Like StateRestorationTester, but lets a test change the app or the saved values before restoring. */
internal class SavedStateRestorer(private val composeRule: ComposeContentTestRule) {
    private var registry by mutableStateOf<SaveableStateRegistry?>(registryOf(null))

    fun setContent(content: @Composable () -> Unit) {
        composeRule.setContent {
            registry?.let {
                CompositionLocalProvider(LocalSaveableStateRegistry provides it, content = content)
            }
        }
        composeRule.waitForIdle()
    }

    fun recreate(
        transform: (Map<String, List<Any?>>) -> Map<String, List<Any?>> = { it },
        beforeRestore: () -> Unit = {},
    ) {
        val saved = composeRule.runOnIdle { transform(checkNotNull(registry).performSave()) }
        composeRule.runOnIdle { registry = null }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            beforeRestore()
            registry = registryOf(saved)
        }
        composeRule.waitForIdle()
    }

    private fun registryOf(values: Map<String, List<Any?>>?) =
        SaveableStateRegistry(restoredValues = values, canBeSaved = { true })
}
