package vn.unicom.thi360.core.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
 * into view once per keyboard opening, unless the user drags [scrollState] first; later scrolling and keyboard height
 * changes are left alone.
 */
@Composable
fun Modifier.keepFocusedFieldAboveKeyboard(scrollState: ScrollState): Modifier =
    keepFocusedFieldAboveKeyboard(scrollState.interactionSource, WindowInsets.ime, WindowInsets.imeAnimationTarget)

internal fun Modifier.keepFocusedFieldAboveKeyboard(
    scrolling: InteractionSource,
    ime: WindowInsets,
    imeTarget: WindowInsets,
): Modifier = then(KeepFocusedFieldElement(scrolling, ime, imeTarget))

private data class KeepFocusedFieldElement(
    private val scrolling: InteractionSource,
    private val ime: WindowInsets,
    private val imeTarget: WindowInsets,
) : ModifierNodeElement<KeepFocusedFieldNode>() {
    override fun create() = KeepFocusedFieldNode(scrolling, ime, imeTarget)

    override fun update(node: KeepFocusedFieldNode) {
        node.scrolling = scrolling
        node.ime = ime
        node.imeTarget = imeTarget
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "keepFocusedFieldAboveKeyboard"
    }
}

private class KeepFocusedFieldNode(
    scrolling: InteractionSource,
    var ime: WindowInsets,
    var imeTarget: WindowInsets,
) : DelegatingNode() {
    var scrolling by mutableStateOf(scrolling)
    private var handled = false
    private val focusTarget = delegate(FocusTargetModifierNode(focusability = Focusability.Never))

    override fun onAttach() {
        handled = false
        coroutineScope.launch {
            snapshotFlow { scrolling }.collectLatest { source ->
                source.interactions.collect {
                    val (bottom, target) = keyboard()
                    if (it is DragInteraction && (bottom > 0 || target > 0)) handled = true
                }
            }
        }
        coroutineScope.launch {
            snapshotFlow { keyboard() }.collectLatest { (bottom, target) ->
                if (bottom == 0) {
                    handled = false
                } else if (!handled && bottom == target) {
                    // Lets the new viewport and the growing label be laid out. Counting frames alone cannot tell that
                    // the keyboard is open, because its animation may stall for longer than that.
                    repeat(SETTLE_FRAMES) { withFrameNanos {} }
                    if (!handled && focusTarget.getFocusedRect() != null) {
                        bringIntoView { focusTarget.getFocusedRect()?.withFrameBelow() }
                    }
                    // Not reached when the keyboard changes height meanwhile: the field still has to be brought into
                    // view at the new height.
                    handled = true
                }
            }
        }
    }

    private fun keyboard() = requireDensity().let { ime.getBottom(it) to imeTarget.getBottom(it) }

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
