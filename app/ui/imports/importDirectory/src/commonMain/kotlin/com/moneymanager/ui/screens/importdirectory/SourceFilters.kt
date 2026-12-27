package com.moneymanager.ui.screens.importdirectory

import androidx.compose.runtime.Composable
import com.moneymanager.presenter.imports.ListState
import com.moneymanager.presenter.imports.SourceFilter
import com.moneymanager.presenter.imports.SourceType
import com.moneymanager.presenter.imports.sourceType
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.query.SourceList
import com.moneymanager.ui.components.AppliedFilter
import com.moneymanager.ui.components.FilterBar
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** The search box of the list of sources, the filters in force and those that can be added. */
@Composable
internal fun SourceFilterBar(
    list: SourceList,
    search: String,
    onSearch: (String) -> Unit,
    filter: SourceFilter,
    onFilter: (SourceFilter) -> Unit,
) {
    FilterBar(search, onSearch, "Search sources", applied = applied(list, filter, onFilter), choices = {
        PickerButton("Kind", { query ->
            val types = list.sources.map(::sourceType).toSet()
            PickerRows(
                SourceType.entries
                    .filter { it in types && it.title.matches(query) }
                    .map { type ->
                        PickerRow(type.title, checked = type in filter.types, closesMenu = false) {
                            onFilter(filter.copy(types = filter.types.turned(type)))
                        }
                    },
            )
        })
        PickerButton("Strategy", { query ->
            fun row(
                name: String,
                title: String,
            ) = PickerRow(title, checked = name in filter.strategies, closesMenu = false) {
                onFilter(filter.copy(strategies = filter.strategies.turned(name)))
            }
            PickerRows(
                list.sources
                    .asSequence()
                    .mapNotNull { it.strategy }
                    .distinct()
                    .sorted()
                    .filter { it.matches(query) }
                    .map { row(it, it) }
                    .toList(),
                listOf(row("", "None")),
            )
        })
        if (list.accounts.isNotEmpty()) {
            PickerButton("Account", { query ->
                PickerRows(
                    list.accounts
                        .filter { it.name.matches(query) }
                        .map { account -> PickerRow(account.name) { onFilter(filter.copy(account = account.id)) } },
                )
            })
        }
        if (list.people.isNotEmpty()) {
            PickerButton("Owner", { query ->
                PickerRows(
                    list.people.entries
                        .sortedBy { it.value.lowercase() }
                        .filter { it.value.matches(query) }
                        .map { [id, name] -> PickerRow(name) { onFilter(filter.copy(owner = id)) } },
                )
            })
        }
        PickerButton("Days", { query -> dayRows(query, filter, onFilter) })
        PickerButton("State", { query ->
            PickerRows(
                ListState.entries
                    .filter { it.title.matches(query) }
                    .map { state -> PickerRow(state.title) { onFilter(filter.copy(state = state)) } },
            )
        })
    })
}

private fun String.matches(query: String) = contains(query.trim(), ignoreCase = true)

private fun <T> Set<T>.turned(value: T): Set<T> = if (value in this) this - value else this + value

/** A date is typed into the menu, and then says whether it is the first or the last day wanted. */
private fun dayRows(
    query: String,
    filter: SourceFilter,
    onFilter: (SourceFilter) -> Unit,
): PickerRows {
    val today: LocalDate = Clock.System.todayIn(TimeZoneContext.System.currentTimeZone())
    val date = typedDate(query, today) ?: return PickerRows(emptyList(), listOf(PickerRow("Type a date", closesMenu = false) {}))
    return PickerRows(
        listOf(
            PickerRow("From ${dateText(date)}") { onFilter(filter.copy(from = date)) },
            PickerRow("To ${dateText(date)}") { onFilter(filter.copy(to = date)) },
            PickerRow("On ${dateText(date)}") { onFilter(filter.copy(from = date, to = date)) },
        ),
    )
}

private fun applied(
    list: SourceList,
    filter: SourceFilter,
    onFilter: (SourceFilter) -> Unit,
): List<AppliedFilter> =
    listOfNotNull(
        filter.types.takeIf { it.isNotEmpty() }?.let { types ->
            AppliedFilter(types.joinToString(" or ") { it.title }) { onFilter(filter.copy(types = emptySet())) }
        },
        filter.strategies.takeIf { it.isNotEmpty() }?.let { names ->
            val says = names.joinToString(" or ") { it.ifEmpty { "No strategy" } }
            AppliedFilter(says) { onFilter(filter.copy(strategies = emptySet())) }
        },
        filter.account?.let { id ->
            AppliedFilter(
                list.accounts
                    .firstOrNull { it.id == id }
                    ?.name
                    .orEmpty(),
            ) { onFilter(filter.copy(account = null)) }
        },
        filter.owner?.let { id -> AppliedFilter("Of ${list.people[id].orEmpty()}") { onFilter(filter.copy(owner = null)) } },
        filter.from?.let { AppliedFilter("From ${dateText(it)}") { onFilter(filter.copy(from = null)) } },
        filter.to?.let { AppliedFilter("To ${dateText(it)}") { onFilter(filter.copy(to = null)) } },
        filter.state?.let { AppliedFilter(it.title) { onFilter(filter.copy(state = null)) } },
    )
