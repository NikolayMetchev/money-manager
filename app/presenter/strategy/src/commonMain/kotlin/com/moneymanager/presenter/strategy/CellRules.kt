package com.moneymanager.presenter.strategy

import com.moneymanager.csvimporter.Marked
import com.moneymanager.csvimporter.patternFrom
import com.moneymanager.csvimporter.patternOf
import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.LineAccountPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value

/** What a part of a cell can be used as. */
enum class PartUse(
    val label: String,
) {
    DESCRIPTION("The description"),
    OTHER_SIDE("The other side's name"),
    DETAIL("A detail"),
}

/** A strategy with a rule of `list` made or changed, and which rule that is. */
data class Changed(
    val strategy: Strategy,
    val rule: Int,
)

/** The condition that a row has [value] in [column], as this cell does. */
fun cellCondition(
    column: String,
    value: String,
): Condition {
    val read = Value.Text("{$column}")
    return when {
        value.isBlank() -> Condition(read, blank = true)

        // A brace would be read as a column.
        '{' in value -> Condition(read, matches = "^${patternOf(value)}$")

        else -> Condition(read, isAny = listOf(Value.Text(value)))
    }
}

/** A new rule for rows with [value] in [column]: before the first rule that always applies, so that it can say something. */
fun Strategy.withRuleForRows(
    list: RuleList,
    column: String,
    value: String,
): Changed {
    val rules = rulesOf(list)
    val at = rules.indexOfFirst { it.conditions.isEmpty() }.takeIf { it >= 0 } ?: rules.size
    val rule = Rule(conditions = listOf(cellCondition(column, value)), then = Then())
    return Changed(withRules(list, rules.take(at) + rule + rules.drop(at)), at)
}

/** [rule] of [list] with that condition too, or a new rule where none is chosen. */
fun Strategy.withCellCondition(
    list: RuleList,
    rule: Int?,
    column: String,
    value: String,
): Changed {
    val rules = rulesOf(list)
    val chosen = rule?.takeIf { it in rules.indices } ?: return withRuleForRows(list, column, value)
    val changed = rules[chosen].copy(conditions = rules[chosen].conditions + cellCondition(column, value))
    return Changed(changed(list, RuleChange.Replace(chosen, changed)), chosen)
}

// Where no rule is chosen, what says it for every row: the first that always applies, or a new one.
private fun Strategy.changingThen(
    list: RuleList,
    rule: Int?,
    change: (Then) -> Then,
): Changed {
    val rules = rulesOf(list)
    val at = rule?.takeIf { it in rules.indices } ?: rules.indexOfFirst { it.conditions.isEmpty() }
    if (at < 0) return Changed(withRules(list, rules + Rule(then = change(Then()))), rules.size)
    return Changed(changed(list, RuleChange.Replace(at, rules[at].copy(then = change(rules[at].then)))), at)
}

/** [column] read as when it happened, with [format]. */
fun Strategy.withDateFrom(
    list: RuleList,
    rule: Int?,
    column: String,
    format: String,
): Changed = changingThen(list, rule) { it.copy(time = Value.Time(Value.Text("{$column}"), listOf(format))) }

/**
 * The part [span] of [example], a cell of [column], used as [use]: a pattern, written with the part as its example, that
 * gives that part of every such cell. Blank where the pattern doesn't fit.
 */
fun Strategy.withPartOf(
    list: RuleList,
    rule: Int?,
    column: String,
    example: String,
    span: IntRange,
    use: PartUse,
): Changed {
    val value = partValue(Value.Text("{$column}"), example, span)
    return changingThen(list, rule) { then ->
        when (use) {
            PartUse.DESCRIPTION -> {
                then.copy(description = value)
            }

            PartUse.DETAIL -> {
                then.copy(attributes = then.attributes + (unused(column, then.attributes.keys) to value))
            }

            PartUse.OTHER_SIDE -> {
                val name =
                    then.lines.entries
                        .firstOrNull { it.value.standing == LineIs.CLAIMED }
                        ?.key
                        ?: unused("other", then.lines.keys)
                val line = then.lines[name] ?: LinePart(LineIs.CLAIMED)
                val account = (line.account as? LineAccountPart.Described)?.account ?: AccountPart()
                then.copy(lines = then.lines + (name to line.copy(account = LineAccountPart.Described(account.copy(name = value)))))
            }
        }
    }
}

/** The value that gives the part [span] of what [read] says, shown by [example]. */
fun partValue(
    read: Value,
    example: String,
    span: IntRange,
): Value.Cases = Value.Cases(read, listOf(Case(patternFrom(example, listOf(Marked(PART, span))), Value.Text("$1"))))

private const val PART = "part"
