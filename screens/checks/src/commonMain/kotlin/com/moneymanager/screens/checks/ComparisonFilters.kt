package com.moneymanager.screens.checks

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.pages.checks.AccountPick
import com.moneymanager.pages.checks.ComparisonFilter
import com.moneymanager.pages.checks.ComparisonPage
import com.moneymanager.pages.checks.filterOffers
import com.moneymanager.pages.checks.filterSays
import com.moneymanager.screens.parts.AppliedFilter
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

internal val FilterSaver: Saver<ComparisonFilter, Any> =
    listSaver(
        save = { listOf(it.account, it.asset, it.from, it.to, it.atLeast, it.atMost).map { value -> value?.toString().orEmpty() } },
        restore = {
            val [account, asset] = it
            val [from, to] = it.drop(2)
            val [atLeast, atMost] = it.drop(4)
            ComparisonFilter(
                account.toLongOrNull(),
                asset.toLongOrNull(),
                from.takeIf(String::isNotEmpty)?.let(LocalDate::parse),
                to.takeIf(String::isNotEmpty)?.let(LocalDate::parse),
                atLeast.takeIf(String::isNotEmpty)?.let { text -> BigDecimal(text) },
                atMost.takeIf(String::isNotEmpty)?.let { text -> BigDecimal(text) },
            )
        },
    )

internal fun appliedFilters(
    filter: ComparisonFilter,
    page: ComparisonPage,
    onFilter: (ComparisonFilter) -> Unit,
): List<AppliedFilter> = filterSays(filter, page.accounts, page.assets).map { AppliedFilter(it.label) { onFilter(it.filter) } }

internal fun picks(
    query: String,
    of: List<AccountPick>,
    pick: (Long) -> Unit,
): PickerRows = PickerRows(of.filter { it.name.contains(query.trim(), ignoreCase = true) }.map { PickerRow(it.name) { pick(it.id) } })

internal fun boundRows(
    filter: ComparisonFilter,
    typed: String,
    onFilter: (ComparisonFilter) -> Unit,
): PickerRows {
    val today =
        Clock.System
            .now()
            .toLocalDateTime(TimeZoneContext.System.currentTimeZone())
            .date
    return PickerRows(filterOffers(filter, typed, today).map { offer -> PickerRow(offer.label) { onFilter(offer.filter) } })
}
