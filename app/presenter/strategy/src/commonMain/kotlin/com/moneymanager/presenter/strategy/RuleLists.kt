package com.moneymanager.presenter.strategy

import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then

/** One of a strategy's lists of rules. */
sealed interface RuleList {
    /** Those that fill in records. */
    data object Records : RuleList

    /** Those that make rows of a PDF's lines, or read the lines above a table. */
    data object Text : RuleList

    data class Request(
        val index: Int,
    ) : RuleList
}

fun Strategy.rulesOf(list: RuleList): List<Rule> =
    when (list) {
        RuleList.Records -> rules
        RuleList.Text -> text
        is RuleList.Request -> requests.getOrNull(list.index)?.rules.orEmpty()
    }

fun Strategy.withRules(
    list: RuleList,
    changed: List<Rule>,
): Strategy =
    when (list) {
        RuleList.Records -> {
            copy(rules = changed)
        }

        RuleList.Text -> {
            copy(text = changed)
        }

        is RuleList.Request -> {
            copy(requests = requests.mapIndexed { index, request -> if (index == list.index) request.copy(rules = changed) else request })
        }
    }

/** A change of one list of rules, which keeps their order unless it says otherwise: the order has a meaning. */
sealed interface RuleChange {
    data object Add : RuleChange

    data class Replace(
        val at: Int,
        val rule: Rule,
    ) : RuleChange

    data class Remove(
        val at: Int,
    ) : RuleChange

    data class Copy(
        val at: Int,
    ) : RuleChange

    /** [by] is -1 for up and 1 for down. */
    data class Move(
        val at: Int,
        val by: Int,
    ) : RuleChange
}

fun Strategy.changed(
    list: RuleList,
    change: RuleChange,
): Strategy {
    val rules = rulesOf(list).toMutableList()
    when (change) {
        RuleChange.Add -> {
            rules += Rule(then = Then())
        }

        is RuleChange.Replace -> {
            rules[change.at] = change.rule
        }

        is RuleChange.Remove -> {
            rules.removeAt(change.at)
        }

        is RuleChange.Copy -> {
            rules.add(change.at + 1, rules[change.at])
        }

        is RuleChange.Move -> {
            val to = change.at + change.by
            if (to !in rules.indices) return this
            rules.add(to, rules.removeAt(change.at))
        }
    }
    return withRules(list, rules)
}

/** The names of the lines that rules give, in the order in which they are first given. */
fun Strategy.lineNames(): List<String> =
    (rules + requests.flatMap { it.rules })
        .flatMap { it.then.lines.keys }
        .distinct()

/** The lines' names as [Strategy.order] would put them: those it names first. */
fun Strategy.orderedLines(): List<String> {
    val names = lineNames()
    return order.filter { it in names } + names.filterNot { it in order }
}

/** [name] moved one place, [by] -1 or 1, in the order of lines. */
fun Strategy.movedLine(
    name: String,
    by: Int,
): Strategy {
    val names = orderedLines().toMutableList()
    val at = names.indexOf(name)
    val to = at + by
    if (at < 0 || to !in names.indices) return this
    names.add(to, names.removeAt(at))
    return copy(order = names)
}

/**
 * The line called [from] called [to] instead, in every rule of [list] and in the order of lines. Unchanged if [to] is blank
 * or a rule has both, as one line would then be lost.
 */
fun Strategy.renamedLine(
    list: RuleList,
    from: String,
    to: String,
): Strategy {
    val name = to.trim()
    val rules = rulesOf(list)
    val merges = rules.any { from in it.then.lines && name in it.then.lines }
    if (name.isEmpty() || name == from || merges) return this

    fun renamed(line: String?) = if (line == from) name else line
    val changed =
        rules.map { rule ->
            val lines =
                rule.then.lines.entries.associate { [line, part] ->
                    (renamed(line) ?: line) to part.copy(feeOf = renamed(part.feeOf), partOf = renamed(part.partOf))
                }
            rule.copy(then = rule.then.copy(lines = lines))
        }
    val result = withRules(list, changed)
    return if (list == RuleList.Records) result.copy(order = result.order.map { renamed(it) ?: it }) else result
}
