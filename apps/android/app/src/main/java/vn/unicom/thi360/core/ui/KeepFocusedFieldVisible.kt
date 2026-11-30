package vn.unicom.thi360.core.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusTargetModifierNode
import androidx.compose.ui.focus.Focusability
import androidx.compose.ui.focus.getFocusedRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Put right after `verticalScroll`. A scroll container follows the focused field only if the whole field was visible
 * in the frame before the keyboard shrank the viewport. At large font scales the floating label makes a field at the
 * bottom edge grow past it in that frame, so the field would stay behind the keyboard. This scrolls the focused field
 * into view once per keyboard opening; later scrolling and keyboard height changes are left alone.
 */
@Composable
fun Modifier.keepFocusedFieldAboveKeyboard(): Modifier = keepFocusedFieldAboveKeyboard(WindowInsets.ime)

internal fun Modifier.keepFocusedFieldAboveKeyboard(ime: WindowInsets): Modifier =
    then(KeepFocusedFieldElement(ime))

private data class KeepFocusedFieldElement(
    private val ime: WindowInsets,
) : ModifierNodeElement<KeepFocusedFieldNode>() {
    override fun create() = KeepFocusedFieldNode(ime)

    override fun update(node: KeepFocusedFieldNode) {
        node.ime = ime
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "keepFocusedFieldAboveKeyboard"
    }
}

private class KeepFocusedFieldNode(var ime: WindowInsets) : DelegatingNode() {
    private val focusTarget = delegate(FocusTargetModifierNode(focusability = Focusability.Never))

    override fun onAttach() {
        coroutineScope.launch {
            var handled = false
            snapshotFlow { ime.getBottom(requireDensity()) }.collectLatest { bottom ->
                if (bottom == 0) {
                    handled = false
                } else if (!handled) {
                    // A change of height restarts this block, so it only passes once the keyboard has settled.
                    repeat(SETTLE_FRAMES) { withFrameNanos {} }
                    handled = true
                    if (focusTarget.getFocusedRect() != null) {
                        bringIntoView { focusTarget.getFocusedRect()?.withFrameBelow() }
                    }
                }
            }
        }
    }

    private fun Rect.withFrameBelow(): Rect =
        copy(bottom = bottom + with(requireDensity()) { FieldFrameBelowFocusArea.toPx() })

    private companion object {
        const val SETTLE_FRAMES = 3

        // The focus area of a Material 3 text field is the text inside the outline; the outline sits this much lower
        // (OutlinedTextFieldDefaults.contentPadding), so bringing only the focus area into view leaves the frame behind
        // the keyboard.
        val FieldFrameBelowFocusArea = 16.dp
    }
}
