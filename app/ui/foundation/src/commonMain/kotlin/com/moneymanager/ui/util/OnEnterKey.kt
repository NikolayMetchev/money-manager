package com.moneymanager.ui.util

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.traverseDescendants

/**
 * Invokes [onEnter] when the Enter (or numpad Enter) key is pressed while this element has focus.
 *
 * This is the cross-platform path for "press Enter to confirm a dialog": it fires on desktop and on
 * hardware keyboards on both platforms. Soft-keyboard "Done" parity (Android) is handled separately via
 * `androidx.compose.foundation.text.KeyboardActions`. The caller is responsible for gating [onEnter] on
 * the same validity the confirm button uses, so Enter never submits a disabled form.
 *
 * It handles the key before anything inside this element does, except where something inside has asked for
 * Enter through [claimsEnterWhile], such as a dropdown with its menu open.
 */
fun Modifier.onEnterKeyDown(onEnter: () -> Unit): Modifier = this then OnEnterElement(onEnter)

/**
 * While [claimed], every [onEnterKeyDown] on or around this element leaves Enter alone, so this element's own key
 * handling gets it.
 */
fun Modifier.claimsEnterWhile(claimed: Boolean): Modifier = this then EnterClaimElement(claimed)

private object EnterClaimKey

private class EnterClaimNode(
    var claimed: Boolean,
) : Modifier.Node(),
    TraversableNode {
    override val traverseKey: Any = EnterClaimKey
}

private data class EnterClaimElement(
    private val claimed: Boolean,
) : ModifierNodeElement<EnterClaimNode>() {
    override fun create() = EnterClaimNode(claimed)

    override fun update(node: EnterClaimNode) {
        node.claimed = claimed
    }
}

private class OnEnterNode(
    var onEnter: () -> Unit,
) : Modifier.Node(),
    KeyInputModifierNode {
    override fun onPreKeyEvent(event: KeyEvent): Boolean {
        val isEnter = event.key == Key.Enter || event.key == Key.NumPadEnter
        if (event.type != KeyEventType.KeyDown || !isEnter || isEnterClaimed()) return false
        onEnter()
        return true
    }

    override fun onKeyEvent(event: KeyEvent): Boolean = false

    private fun isEnterClaimed(): Boolean {
        var claimed = false
        traverseDescendants(EnterClaimKey) { node ->
            if (node is EnterClaimNode && node.claimed) claimed = true
            if (claimed) {
                TraversableNode.Companion.TraverseDescendantsAction.CancelTraversal
            } else {
                TraversableNode.Companion.TraverseDescendantsAction.ContinueTraversal
            }
        }
        return claimed
    }
}

private data class OnEnterElement(
    private val onEnter: () -> Unit,
) : ModifierNodeElement<OnEnterNode>() {
    override fun create() = OnEnterNode(onEnter)

    override fun update(node: OnEnterNode) {
        node.onEnter = onEnter
    }
}
