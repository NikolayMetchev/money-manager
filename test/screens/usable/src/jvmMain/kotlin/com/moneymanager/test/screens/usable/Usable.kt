package com.moneymanager.test.screens.usable

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult

/** More presses of Tab than any page has controls. */
private const val MOST_TABS = 400

/** Words shorter than this may well stand in a tall narrow box. */
private const val SHORT = 6

/** How much of a name is told of a control. */
private const val TOLD = 60

/**
 * What is wrong with what is shown now, for someone who has only a keyboard or a screen reader: a control without a
 * name, or one that can't have the focus.
 */
fun ComposeUiTest.unusable(): List<String> {
    waitForIdle()
    val controls = onAllNodes(hasClickAction() or hasSetTextAction()).fetchSemanticsNodes()
    return controls.flatMap { node ->
        listOfNotNull(
            "${node.described()} has no name".takeIf { !node.isNamed() },
            "${node.described()} can't have the keyboard's focus".takeIf { !node.isFocusable() && !node.isDisabled() },
        )
    }
}

/**
 * Walks through what is shown with Tab, as someone with a keyboard does. Every control that is in sight at the start
 * has to get the focus, and none may keep it.
 */
fun ComposeUiTest.notReachedByTab(): List<String> {
    waitForIdle()
    // While a dialog is open the keyboard is its own, and so are the controls that it can reach.
    val dialog = onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()
    val control = hasClickAction() or hasSetTextAction()
    val reachable = if (dialog) control and hasAnyAncestor(isDialog()) else control
    val controls =
        onAllNodes(reachable)
            .fetchSemanticsNodes()
            .filter { !it.isDisabled() && !it.boundsInRoot.isEmpty }
    // Said before the walk, which scrolls things away.
    val missing = controls.associate { it.id to it.described() }.toMutableMap()
    // From the first control, as one who has just come to the page. A list that is left half way down is entered there.
    if (controls.isNotEmpty()) {
        onAllNodes(reachable)[0].performSemanticsAction(SemanticsActions.RequestFocus)
        waitForIdle()
    }
    val seen = mutableSetOf<Int>()
    val named = mutableSetOf<String>()
    var last: Int? = null
    // Presses since one brought the focus somewhere new. A full round without any is the end of the walk.
    var round = 0
    var presses = 0
    while (missing.isNotEmpty() && round <= seen.size && presses++ < MOST_TABS) {
        val focused = onAllNodes(isFocused()).fetchSemanticsNodes()
        val on = focused.lastOrNull()
        if (on != null) {
            if (on.id == last) return listOf("Tab doesn't leave ${on.described()}")
            missing.remove(on.id)
            named += on.described()
            round = if (seen.add(on.id)) 0 else round + 1
            last = on.id
        }
        val from =
            if (on == null) {
                onAllNodes(reachable)[0]
            } else {
                onAllNodes(isFocused())[focused.lastIndex]
            }
        from.performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
    }
    // A list draws a row afresh when it is scrolled back to, and it is then another node of the same name.
    val there = onAllNodes(reachable).fetchSemanticsNodes().map { it.id }.toSet()
    return missing.filterNot { [id, described] -> id !in there && described in named }.values.map { "Tab doesn't reach $it" }
}

/**
 * What doesn't fit [screen], such as with large type: words that reach past its sides, are cut off, or are squeezed
 * into a column of letters. Words that end in "…" are cut off only where [largeType] is what cut them: a list keeps
 * a long one to a line, and says so with the sign.
 */
fun ComposeUiTest.misfits(
    screen: SemanticsMatcher,
    largeType: Boolean,
): List<String> {
    waitForIdle()
    val width = onNode(screen).fetchSemanticsNode().boundsInRoot.right
    val words = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
    return onAllNodes(words, useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { node ->
        val bounds = node.boundsInRoot
        if (bounds.isEmpty) return@mapNotNull null
        val said = node.said()
        when {
            !node.scrollsSideways() && node.positionInRoot.x + node.size.width > width + 1 -> {
                "\"$said\" reaches past the side"
            }

            said.length >= SHORT && node.size.height >= node.size.width * 2 -> {
                "\"$said\" is squeezed to ${node.size.width} by ${node.size.height}"
            }

            largeType && node.isCutOff() -> {
                "\"$said\" is cut off"
            }

            else -> {
                null
            }
        }
    }
}

private fun SemanticsNode.isCutOff(): Boolean {
    val layouts = mutableListOf<TextLayoutResult>()
    val read = config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
    if (read != true) {
        return false
    }
    // Not `hasVisualOverflow`, which also says so of words that only had to be wrapped.
    return layouts.any { layout -> layout.didOverflowHeight || (0 until layout.lineCount).any(layout::isLineEllipsized) }
}

private fun SemanticsNode.scrollsSideways(): Boolean =
    generateSequence(this) { it.parent }.any { it.config.contains(SemanticsProperties.HorizontalScrollAxisRange) }

private fun SemanticsNode.said(): String = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()

/** A field that is written in is named by its label. What is written in it isn't its name. */
private fun SemanticsNode.name(): String {
    val description = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
    if (config.contains(SemanticsActions.SetText)) return description
    return "$description ${said()}".trim()
}

/** A sign such as "×" is read out as the sign, or not at all, and says nothing of what it does. */
private fun SemanticsNode.isNamed(): Boolean = name().any { it.isLetterOrDigit() }

private fun SemanticsNode.isFocusable(): Boolean = config.contains(SemanticsActions.RequestFocus)

private fun SemanticsNode.isDisabled(): Boolean = config.contains(SemanticsProperties.Disabled)

private fun SemanticsNode.described(): String {
    val name = name()
    val role = config.getOrNull(SemanticsProperties.Role)?.toString() ?: "A control"
    return if (name.isBlank()) "$role at $positionInRoot of $size" else "$role \"${name.take(TOLD)}\""
}
