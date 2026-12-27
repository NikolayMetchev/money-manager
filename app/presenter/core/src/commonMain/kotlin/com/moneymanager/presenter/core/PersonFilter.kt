package com.moneymanager.presenter.core

/**
 * Whose things are shown, by the one filter of the whole app (docs/v2/design/ui/README.md, "Finding things"). Empty
 * means everyone's. [chosen] is what the person last chose, or null if they never did: the filter then starts with the
 * favourites, as it does when none of those chosen is there any more.
 */
fun filteredPeople(
    chosen: Set<Long>?,
    people: List<PersonChoice>,
): Set<Long> {
    val favourites = people.filter { it.favourite }.mapTo(mutableSetOf()) { it.id }
    if (chosen == null) return favourites
    if (chosen.isEmpty()) return chosen
    return people.mapTo(mutableSetOf()) { it.id }.intersect(chosen).ifEmpty { favourites }
}

/** What a filtered list says it left out, a sentence for each reason. Nothing when it left nothing out. */
fun leftOutByPerson(
    noOwner: Int,
    others: Int,
    thing: String = "account",
): List<String> =
    listOfNotNull(
        noOwner.takeIf { it > 0 }?.let { "${counted(it, thing)} ${if (it == 1) "has" else "have"} no owner" },
        others.takeIf { it > 0 }?.let { "${counted(it, thing)} of other people ${if (it == 1) "is" else "are"} left out" },
    )

private fun counted(
    count: Int,
    thing: String,
) = if (count == 1) "1 $thing" else "$count ${thing}s"
