package vn.unicom.thi360.core.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Put right after `verticalScroll`. A scroll container follows the focused field only if the whole field was visible
 * in the frame before the keyboard shrank the viewport. At large font scales the floating label makes a field at the
 * bottom edge grow past it in that frame, so the field would stay behind the keyboard. This scrolls the focused field
 * into view once per keyboard opening; later scrolling and keyboard height changes are left alone.
 */
@Composable
fun Modifier.keepFocusedFieldAboveKeyboard(): Modifier =
    keepFocusedFieldAboveKeyboard(WindowInsets.ime, WindowInsets.imeAnimationTarget)

internal fun Modifier.keepFocusedFieldAboveKeyboard(ime: WindowInsets, imeTarget: WindowInsets): Modifier =
    then(KeepFocusedFieldElement(ime, imeTarget))

private data class KeepFocusedFieldElement(
    private val ime: WindowInsets,
    private val imeTarget: WindowInsets,
) : ModifierNodeElement<KeepFocusedFieldNode>() {
    override fun create() = KeepFocusedFieldNode(ime, imeTarget)

    override fun update(node: KeepFocusedFieldNode) {
        node.ime = ime
        node.imeTarget = imeTarget
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "keepFocusedFieldAboveKeyboard"
    }
}

private class KeepFocusedFieldNode(
    var ime: WindowInsets,
    var imeTarget: WindowInsets,
) : DelegatingNode() {
    private val focusTarget = delegate(FocusTargetModifierNode(focusability = Focusability.Never))

    override fun onAttach() {
        coroutineScope.launch {
            var handled = false
            snapshotFlow {
                val density = requireDensity()
                ime.getBottom(density) to imeTarget.getBottom(density)
            }.collectLatest { (bottom, target) ->
                if (bottom == 0) {
                    handled = false
                } else if (!handled && bottom == target) {
                    // Lets the new viewport and the growing label be laid out. Counting frames alone cannot tell that
                    // the keyboard is open, because its animation may stall for longer than that.
                    repeat(SETTLE_FRAMES) { withFrameNanos {} }
                    try {
                        if (focusTarget.getFocusedRect() != null) {
                            bringIntoView { focusTarget.getFocusedRect()?.withFrameBelow() }
                        }
                    } finally {
                        // A drag by the user ends the scroll but not this coroutine; a change of keyboard height
                        // cancels both, and the field still has to be brought into view at the new height.
                        handled = currentCoroutineContext().isActive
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
