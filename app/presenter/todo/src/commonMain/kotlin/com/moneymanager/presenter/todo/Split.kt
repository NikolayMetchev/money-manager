package com.moneymanager.presenter.todo

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.query.QuestionRecord

/** The payments of [lines], with what some of them have in common. Null where there is only one. */
internal fun splitForm(
    records: List<QuestionRecord>,
    decimals: Decimals,
    accounts: List<Pick>,
    lines: List<Long>,
    sameAmounts: Map<Long, Set<Long>>,
    open: Boolean,
): SplitForm? {
    val asked =
        records.flatMap { record ->
            record.lines.filter { it.id in lines }.map { record to it }
        }
    if (asked.size < 2) return null
    val names = accounts.associate { it.id to it.name }
    val alsoIn =
        sameAmounts.entries
            .flatMap { [line, having] -> having.map { it to line } }
            .groupBy({ it.first }, { it.second })
            .map { [account, having] -> SplitGroup("Also in ${names[account].orEmpty()} the same day", having.toSet()) }
            .sortedByDescending { it.lines.size }
    val statements =
        asked
            .groupBy { [record, line] ->
                val statement = record.lines.firstOrNull { it.own }?.accountWords ?: record.sourceName
                // What the name got, the account of the statement paid.
                val way = if (line.amount > BigDecimal.ZERO) "Paid from" else "Received in"
                "$way $statement"
            }.map { [label, having] -> SplitGroup(label, having.mapTo(mutableSetOf()) { it.second.id }) }
            .sortedByDescending { it.lines.size }
    return SplitForm(
        asked.map { [record, line] ->
            SplitLine(
                line.id,
                dayText(record.date),
                record.description,
                (record.lines.firstOrNull { it.own } ?: line).figure(decimals),
                record.transaction,
            )
        },
        alsoIn + statements,
        accounts,
        open,
    )
}
