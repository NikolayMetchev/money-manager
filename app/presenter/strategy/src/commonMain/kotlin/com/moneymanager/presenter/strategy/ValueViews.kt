package com.moneymanager.presenter.strategy

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.csvimporter.countFitting
import com.moneymanager.csvimporter.dayAndMonthSwapped
import com.moneymanager.csvimporter.fittingDateFormats
import com.moneymanager.csvimporter.given
import com.moneymanager.csvimporter.holds
import com.moneymanager.csvimporter.values
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.regex.compileRegex

/** What a value gives on the chosen row, in words. */
data class GivenView(
    /** Null where it is blank. */
    val said: String?,
    val columns: List<String>,
    /** For an amount that moves: whether it is money in. */
    val moneyIn: Boolean?,
) {
    fun inWords(
        row: Int,
        what: String = "row",
    ): String {
        val value = said ?: return "On $what $row: blank"
        val from = if (columns.isEmpty()) "" else ", from ${columns.joinToString(" and ")}"
        val direction =
            when (moneyIn) {
                true -> ", money in"
                false -> ", money out"
                null -> ""
            }
        return "On $what $row: \"$value\"$direction$from"
    }
}

/** The formats of dates that suit what a value reads. */
data class FormatAdvice(
    /** Those that fit every value of the rows that have one, the likeliest first. */
    val fitting: List<String>,
    /** How many rows have a value. */
    val rows: Int,
    /** How many of them the formats that are said read. */
    val read: Int,
) {
    /** Day first and month first both fit: a person has to say. */
    val eitherWay: Boolean = fitting.size > 1 && fitting.drop(1).any { dayAndMonthSwapped(fitting.first(), it) }
}

/** The value of a row that a rule's part is read from, for [rule] counted from 0. */
fun ReadingView.givenView(
    row: SourceRow,
    value: Value,
    rule: Int,
    kind: ValueKind,
): GivenView? {
    val given = sample.given(row, value, rule) ?: return null
    val said = given.time?.written() ?: given.text
    val moneyIn = given.amount?.takeIf { kind == ValueKind.MOVED && it.compareTo(BigDecimal.ZERO) != 0 }?.let { it > BigDecimal.ZERO }
    return GivenView(said, given.columns, moneyIn)
}

/** How many rows all of [conditions] hold for, with how many there are. */
fun ReadingView.holdsFor(
    conditions: List<Condition>,
    rule: Int,
): String = "Holds for ${sample.holds(conditions, rule)} of ${count(rows.size, what)}"

/** What [value] reads on the row, to take a part of it. */
fun ReadingView.textOn(
    row: SourceRow,
    value: Value,
    rule: Int,
): String? = sample.given(row, value, rule)?.text

fun ReadingView.formatAdvice(
    time: Value.Time,
    rule: Int,
): FormatAdvice {
    val read = sample.values(time.read, rule).filter { it.isNotBlank() }
    val fitting = fittingDateFormats(read)
    // A date without its year is only read with the date that the year comes from.
    val fits = if (time.yearFrom == null) countFitting(read, time.formats) else read.size
    return FormatAdvice(fitting, read.size, fits)
}

/** Why [pattern] isn't a pattern, or null if it is one. */
fun patternProblem(pattern: String): String? =
    try {
        compileRegex(pattern)
        null
    } catch (broken: IllegalArgumentException) {
        broken.message?.lineSequence()?.firstOrNull() ?: "It isn't a pattern"
    }

/** Whether [pattern] fits [text]. False where it isn't a pattern. */
fun patternFits(
    pattern: String,
    text: String,
): Boolean = patternProblem(pattern) == null && compileRegex(pattern).containsMatchIn(text)

/** [value] with its sign turned round, where it is written so that it can be. */
fun turnedRound(value: Value): Value? =
    when (value) {
        is Value.Text -> {
            Value.Text(if (value.template.startsWith('-')) value.template.drop(1) else "-${value.template}")
        }

        is Value.FirstOf -> {
            val turned = value.values.mapNotNull { turnedRound(it) }
            Value.FirstOf(turned).takeIf { turned.size == value.values.size }
        }

        else -> {
            null
        }
    }

/** What a `{` can name in a rule of [list]. */
fun EditorState.names(list: RuleList): List<String> {
    val draft = draft ?: return emptyList()
    val set = draft.rulesOf(list).flatMap { it.then.set.keys }
    return if (list == RuleList.Text) {
        (set + listOf("@text", "@page", "@line")).distinct()
    } else {
        val columns =
            shown?.columns?.takeIf { it.isNotEmpty() }
                ?: draft.recognise?.let { it.columns + it.optional }.orEmpty()
        val more =
            if (list is RuleList.Request) {
                val request = draft.requests.getOrNull(list.index)
                reading
                    ?.sample
                    ?.sheets
                    ?.firstOrNull { it.name == request?.name }
                    ?.names
                    .orEmpty()
            } else {
                listOfNotNull("@file".takeIf { list == RuleList.Records })
            }
        (columns + set + more).distinct()
    }
}

/** The names that fit a `{` that isn't closed yet at the end of [template], and the text that taking one gives. */
fun completions(
    template: String,
    names: List<String>,
): List<Pair<String, String>> {
    val open = template.lastIndexOf('{')
    if (open < 0 || template.indexOf('}', open) >= 0) return emptyList()
    val typed = template.substring(open + 1)
    return names.filter { it.startsWith(typed, ignoreCase = true) }.map { it to template.substring(0, open) + "{$it}" }
}
