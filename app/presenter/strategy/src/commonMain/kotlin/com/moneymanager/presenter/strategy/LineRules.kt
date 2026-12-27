package com.moneymanager.presenter.strategy

import com.moneymanager.csvimporter.Marked
import com.moneymanager.csvimporter.patternFrom
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.TextRow
import com.moneymanager.domain.model.rules.Then

/**
 * Adds a text rule that captures the [marked] parts of [line] and of the lines like it. Returns why it can't be made, or
 * null. A PDF's rows are what its rules capture, so their names become columns that it must have.
 */
fun EditorSession.ruleFromLine(
    line: String,
    marked: List<Marked>,
    row: TextRow,
): String? {
    val pattern =
        try {
            patternFrom(line, marked)
        } catch (refusal: IllegalArgumentException) {
            return refusal.message ?: "No rule can be made of this"
        }
    change { strategy ->
        val recognise = strategy.recognise
        strategy.copy(
            text = strategy.text + Rule(then = Then(capture = pattern, row = row)),
            recognise =
                if (recognise?.kind == FileKind.PDF) {
                    recognise.copy(columns = (recognise.columns + marked.map { it.name }).distinct() - recognise.optional.toSet())
                } else {
                    recognise
                },
        )
    }
    // What was said of the new draft was how to begin, and it has begun.
    dismissNotes()
    chooseRule(
        RuleList.Text,
        state.value.draft
            ?.text
            ?.lastIndex,
    )
    return null
}
