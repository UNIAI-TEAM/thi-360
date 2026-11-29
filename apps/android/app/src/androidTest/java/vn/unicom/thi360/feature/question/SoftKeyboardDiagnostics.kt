package vn.unicom.thi360.feature.question

import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry

object SoftKeyboardDiagnostics {
    private const val TAG = "SoftKeyboardDiag"

    private val commands = listOf(
        "settings get secure default_input_method",
        "settings get secure enabled_input_methods",
        "settings get secure show_ime_with_hard_keyboard",
        "dumpsys window displays",
        "dumpsys window windows",
        "dumpsys input",
        "dumpsys input_method",
        "dumpsys activity activities",
    )

    fun <T> dumpOnFailure(testName: String, block: () -> T): T =
        try {
            block()
        } catch (error: Throwable) {
            dump(testName)
            throw error
        }

    private fun dump(testName: String) {
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        commands.forEach { command ->
            Log.i(TAG, "[$testName] >>> $command")
            run(uiAutomation, command).lineSequence().forEach { Log.i(TAG, "[$testName] $it") }
            Log.i(TAG, "[$testName] <<< $command")
        }
        run(uiAutomation, "screencap -p /data/local/tmp/soft-keyboard-diagnostics-$testName.png")
    }

    private fun run(uiAutomation: UiAutomation, command: String): String =
        uiAutomation.executeShellCommand(command).use { pfd ->
            ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
        }
}
