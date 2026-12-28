package com.moneymanager.domain.model.rules

// Short names for the pieces a strategy written in Kotlin repeats most. Each only builds the data class.

fun text(template: String) = Value.Text(template)

/** The first of [values] that isn't blank. */
fun firstOf(vararg values: Value) = Value.FirstOf(values.toList())

/** The total of those of [values] that aren't blank. */
fun sum(vararg values: Value) = Value.Sum(values.toList())

fun described(account: AccountPart) = LineAccountPart.Described(account)

/** An account the source says nothing about but its name. */
fun named(name: String) = described(AccountPart(name = text(name)))
