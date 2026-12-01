package vn.unicom.thi360.testing

import android.os.Parcel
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
        val saved = composeRule.runOnIdle { transform(checkNotNull(registry).performSave()).throughParcel() }
        composeRule.runOnIdle { registry = null }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            beforeRestore()
            registry = registryOf(saved)
        }
        composeRule.waitForIdle()
    }

    /** A saved MutableState is the live object: without the parcel, writes after saving would leak into the restore. */
    @Suppress("UNCHECKED_CAST")
    private fun Map<String, List<Any?>>.throughParcel(): Map<String, List<Any?>> {
        val parcel = Parcel.obtain()
        try {
            parcel.writeMap(this)
            parcel.setDataPosition(0)
            return parcel.readHashMap(SavedStateRestorer::class.java.classLoader) as Map<String, List<Any?>>
        } finally {
            parcel.recycle()
        }
    }

    private fun registryOf(values: Map<String, List<Any?>>?) =
        SaveableStateRegistry(restoredValues = values, canBeSaved = { true })
}
