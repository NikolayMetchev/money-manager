package com.moneymanager.domain.model.setup

data class CategoryNode(
    val id: Long,
    val name: String,
    val parent: Long?,
)

/** A category, with how many payments it and those inside it were given to. */
data class CategoryEntry(
    val id: Long,
    val name: String,
    val parent: Long?,
    val payments: Int,
)

/** [category] and all that is part of it. */
fun List<CategoryNode>.withAllIn(category: Long): Set<Long> {
    val children = groupBy { it.parent }
    return generateSequence(listOf(category)) { level ->
        level.flatMap { children[it].orEmpty() }.map { it.id }.ifEmpty { null }
    }.flatten().toSet()
}
