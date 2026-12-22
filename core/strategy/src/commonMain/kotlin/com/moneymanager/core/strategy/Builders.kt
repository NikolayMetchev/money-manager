package com.moneymanager.core.strategy

// Short names for the pieces a strategy written in Kotlin repeats most. Each only builds the data class.

internal fun text(template: String) = Value.Text(template)

/** The first of [values] that isn't blank. */
internal fun firstOf(vararg values: Value) = Value.FirstOf(values.toList())

/** The total of those of [values] that aren't blank. */
internal fun sum(vararg values: Value) = Value.Sum(values.toList())

internal fun described(account: AccountPart) = LineAccountPart.Described(account)

/** An account the source says nothing about but its name. */
internal fun named(name: String) = described(AccountPart(name = text(name)))
