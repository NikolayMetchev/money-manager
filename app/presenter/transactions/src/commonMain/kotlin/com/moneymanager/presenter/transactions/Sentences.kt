package com.moneymanager.presenter.transactions

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.figure

internal fun said(
    amount: BigDecimal,
    symbol: String,
): String = figure(amount, symbol, signs = Signs.NONE).toString()

/** "5.00 GBP was given, and nobody received it." */
fun missingSentence(
    missing: Missing,
    symbol: String,
): String =
    if (missing.gaveMore) {
        "${said(missing.amount, symbol)} was given, and nobody received it."
    } else {
        "${said(missing.amount, symbol)} was received, and nobody gave it."
    }

/** What the parts of an amount say about it, or null without parts. */
fun partsSentence(
    line: FormLine,
    symbol: String,
): String? {
    if (line.parts.isEmpty()) return null
    val rest = line.notItemised()
    return when {
        rest.compareTo(BigDecimal.ZERO) == 0 -> "It adds up."
        rest > BigDecimal.ZERO -> "${said(rest, symbol)} isn't itemised."
        else -> "The parts are ${said(rest.abs(), symbol)} more than the amount."
    }
}
