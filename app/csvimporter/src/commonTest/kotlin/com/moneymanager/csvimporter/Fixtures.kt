package com.moneymanager.csvimporter

import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.Strategy

/** A CSV strategy with [columns] and [rules], given as JSON, and anything else the strategy says in [more]. */
internal fun csvStrategy(
    columns: List<String>,
    rules: String,
    more: String = "",
): Strategy =
    StrategyJson.read(
        """{ "name": "Test", "recognise": { "kind": "csv", "columns": [${columns.joinToString { "\"$it\"" }}] }$more, "rules": $rules }""",
    )

/** Reads [rows] of values in the order of the strategy's columns, the first as row 1. */
internal fun Strategy.readRows(vararg rows: List<String>): StrategyOutput =
    read(rows.mapIndexed { index, values -> TableRow(requireNotNull(recognise).columns, values, SourceRow(0, index + 1)) })

internal fun ImportLine.accountName(): String? =
    (account as? LineAccount.Reported)
        ?.record
        ?.names
        ?.firstOrNull()
        ?.value

internal fun ImportRecord.amounts(): List<Pair<String?, String>> = lines.map { it.accountName() to it.amount.toString() }

/** A line from one account to another, read from Amount; enough to make a record. */
internal const val PAYMENT =
    """"lines": { "own": { "is": "own", "account": { "name": "Bank" }, "asset": { "currency": "GBP" }, "amount": "{Amount}" },
                  "other": { "is": "claimed", "account": { "name": "Shop" } } }"""
