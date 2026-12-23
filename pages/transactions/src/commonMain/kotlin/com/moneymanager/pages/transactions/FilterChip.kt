package com.moneymanager.pages.transactions

import com.moneymanager.core.queries.CategoryFilter
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.parts.figure

/** A filter that is set, as a chip says it, and what is left without it. */
data class FilterChip(
    val label: String,
    val without: TransactionFilter,
)

/** A chip for each thing that [filter] narrows the list by. The people are the frame's to show. */
fun filterChips(
    filter: TransactionFilter,
    choices: Choices,
): List<FilterChip> =
    listOfNotNull(
        filter.account?.let { key ->
            FilterChip(choices.accounts.firstOrNull { it.key == key }?.name ?: "An account", filter.copy(account = null))
        },
        filter.asset?.let { key ->
            FilterChip(choices.assets.firstOrNull { it.key == key }?.symbol ?: "An asset", filter.copy(asset = null))
        },
        filter.category?.let { category ->
            val name =
                when (category) {
                    CategoryFilter.None -> "No category"
                    is CategoryFilter.Of -> choices.categories.firstOrNull { it.id == category.category }?.name ?: "A category"
                }
            FilterChip(name, filter.copy(category = null))
        },
        filter.source?.let { source ->
            FilterChip(choices.sources.firstOrNull { it.id == source }?.name ?: "A source", filter.copy(source = null))
        },
        filter.from?.let { FilterChip("From ${dateText(it)}", filter.copy(from = null)) },
        filter.to?.let { FilterChip("To ${dateText(it)}", filter.copy(to = null)) },
        filter.atLeast?.let { FilterChip("At least ${figure(it, "").number}", filter.copy(atLeast = null)) },
        filter.atMost?.let { FilterChip("At most ${figure(it, "").number}", filter.copy(atMost = null)) },
        FilterChip("Isn't counted", filter.copy(notCounted = false)).takeIf { filter.notCounted },
        filter.attribute?.let {
            val value = if (it.value.isBlank()) "" else " ${it.value}"
            FilterChip("${it.name}$value", filter.copy(attribute = null))
        },
    )
