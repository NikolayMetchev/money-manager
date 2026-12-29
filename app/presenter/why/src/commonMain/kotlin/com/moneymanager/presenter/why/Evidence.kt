package com.moneymanager.presenter.why

import com.moneymanager.domain.model.accounts.Said
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.parts.dayText

/** How many sources are named where one line says who says something. */
private const val SOURCES_NAMED = 2

/** The source of one fact of an account, a person or an asset, open at the place. */
data class FactPlaceRef(
    val fact: Long,
) : PageRef

/** One source that says a fact of an account, a person or an asset. */
data class FactSource(
    val name: String,
    /** When the source was made, and where it has no place to open, why. */
    val says: String,
    /** Null where there is nothing to open: what was typed, and what a source says of itself as a whole. */
    val ref: FactPlaceRef?,
)

/** Who says something, as one line: "According to bank.csv, card.csv and 3 more". */
fun according(said: Said): String {
    val named = said.sources.take(SOURCES_NAMED)
    val rest = said.sources.size - named.size
    val who = named + listOfNotNull("$rest more".takeIf { rest > 0 }, "you".takeIf { said.byYou })
    if (who.isEmpty()) return ""
    val list = if (who.size == 1) who.single() else "${who.dropLast(1).joinToString()} and ${who.last()}"
    return "According to $list"
}

/** Every source that says something, newest first, each to be opened at the place. Two that read alike are one. */
fun sourcesOf(said: Said): List<FactSource> =
    said.givers
        .map { giver ->
            when {
                giver.typed -> {
                    FactSource("Typed by you", dayText(giver.at), null)
                }

                else -> {
                    val name = giver.name.ifEmpty { "A source that has been erased" }
                    val says = dayText(giver.at) + if (giver.placed) "" else ", from the source as a whole"
                    FactSource(name, says, FactPlaceRef(giver.fact).takeIf { giver.placed })
                }
            }
        }.distinct()
