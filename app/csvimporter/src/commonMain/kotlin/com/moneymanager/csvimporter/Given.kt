package com.moneymanager.csvimporter

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.text

/** What a value gives on one row of a sample: nothing where it is blank. */
class Given(
    val text: String?,
    /** For a time, when it is. */
    val time: EventTime?,
    /** Where it reads as an amount. */
    val amount: BigDecimal?,
    /** The columns it was taken from. */
    val columns: List<String>,
)

/**
 * What [value] gives on [row] to the rule of the strategy's rules numbered [rule], which sees what it and the rules before
 * it have set. Null for a row the sample doesn't have.
 */
fun Sample.given(
    row: SourceRow,
    value: Value,
    rule: Int,
): Given? = evaluation(row, rule, Compiled())?.given(value)?.let { [text, time, amount, places] -> named(row, text, time, amount, places) }

/** How many of the sample's rows all of [conditions] of the rule numbered [rule] hold for. */
fun Sample.holds(
    conditions: List<Condition>,
    rule: Int,
): Int {
    val compiled = Compiled()
    // A rule's conditions are asked before it sets anything.
    return inputs.keys.count { row ->
        val evaluation = evaluation(row, rule - 1, compiled)
        evaluation != null && conditions.all { evaluation.holds(it) }
    }
}

/** What [value] says on each row, as a rule numbered [rule] reads it. */
fun Sample.values(
    value: Value,
    rule: Int,
): List<String> {
    val compiled = Compiled()
    return inputs.keys.map { row -> evaluation(row, rule, compiled)?.text(value)?.value.orEmpty() }
}

private fun Sample.evaluation(
    row: SourceRow,
    rule: Int,
    compiled: Compiled,
): Evaluation? {
    val input = inputs[row] ?: return null
    val trace = traced[row]
    val sets = trace?.sets.orEmpty().filterKeys { name -> (trace?.parts?.get("set.$name") ?: 0) <= rule }
    return Evaluation(input, sets, compiled)
}

private data class Read(
    val text: String?,
    val time: EventTime?,
    val amount: BigDecimal?,
    val places: List<Place>,
)

private fun Evaluation.given(value: Value): Read {
    if (value is Value.Time && !value.asDate) {
        val time = time(value)
        return Read(text(value.read)?.value, time?.value, null, time?.places ?: text(value.read)?.places.orEmpty())
    }
    val text = text(value)
    val amount = amount(value)
    return Read(text?.value ?: amount?.value?.toString(), null, amount?.value, text?.places ?: amount?.places.orEmpty())
}

private fun Sample.named(
    row: SourceRow,
    text: String?,
    time: EventTime?,
    amount: BigDecimal?,
    places: List<Place>,
): Given {
    val columns = sheets.firstOrNull { row in it.cells }?.columns.orEmpty()
    val named = places.mapNotNull { place -> columnOf(row, place)?.let { columns[it] } }.distinct()
    return Given(text, time, amount, named)
}
