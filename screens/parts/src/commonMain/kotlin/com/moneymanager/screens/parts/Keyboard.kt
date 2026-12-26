package com.moneymanager.screens.parts

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private val RING = 2.dp
private const val HOVERED = 0.05f
private const val PRESSED = 0.1f

/**
 * How everything that can be chosen shows that it is: a ring in the app's colour while it has the keyboard's focus,
 * and a shade under a pointer or a finger.
 */
internal data class FocusRing(
    private val ring: Color,
    private val shade: Color,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = FocusRingNode(interactionSource, ring, shade)
}

private class FocusRingNode(
    private val interactions: InteractionSource,
    private val ring: Color,
    private val shade: Color,
) : Modifier.Node(),
    DrawModifierNode {
    private val current = mutableListOf<Interaction>()

    override fun onAttach() {
        coroutineScope.launch {
            interactions.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus, is HoverInteraction.Enter, is PressInteraction.Press -> current += interaction
                    is FocusInteraction.Unfocus -> current -= interaction.focus
                    is HoverInteraction.Exit -> current -= interaction.enter
                    is PressInteraction.Release -> current -= interaction.press
                    is PressInteraction.Cancel -> current -= interaction.press
                }
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (current.any { it is PressInteraction.Press }) {
            drawRect(shade, alpha = PRESSED)
        } else if (current.any { it is HoverInteraction.Enter }) {
            drawRect(shade, alpha = HOVERED)
        }
        if (current.any { it is FocusInteraction.Focus }) {
            // Inside what it is around, so that nothing that clips it cuts the ring off.
            val width = RING.toPx()
            drawRect(ring, Offset(width / 2, width / 2), Size(size.width - width, size.height - width), style = Stroke(width))
        }
    }
}

/**
 * Tab leaves a field of several lines, as it leaves every other one, and doesn't write into it. Without this the
 * keyboard can't get out.
 */
@Composable
fun Modifier.tabLeaves(): Modifier {
    val focus = LocalFocusManager.current
    return onPreviewKeyEvent { event ->
        if (event.key != Key.Tab) return@onPreviewKeyEvent false
        if (event.type == KeyEventType.KeyDown) {
            focus.moveFocus(if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
        }
        true
    }
}
