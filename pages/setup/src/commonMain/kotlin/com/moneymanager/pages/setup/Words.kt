package com.moneymanager.pages.setup

import com.moneymanager.core.queries.Said

private const val SOURCES_NAMED = 2

/** How much of a written time is its day, and how much of a day is its year. */
internal const val DAY_LENGTH = 10
internal const val YEAR_LENGTH = 4

/** Who says something, as the pages say it. */
internal fun according(said: Said): String {
    val named = said.sources.take(SOURCES_NAMED)
    val rest = said.sources.size - named.size
    val who = named + listOfNotNull("$rest more".takeIf { rest > 0 }, "you".takeIf { said.byYou })
    if (who.isEmpty()) return ""
    val list = if (who.size == 1) who.single() else "${who.dropLast(1).joinToString()} and ${who.last()}"
    return "According to $list"
}
