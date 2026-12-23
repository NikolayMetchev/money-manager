package com.moneymanager.screens.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.core.queries.AttributeFilter
import com.moneymanager.core.queries.CategoryFilter
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.TypedAmount
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.parts.typedAmount
import com.moneymanager.pages.parts.typedDate
import com.moneymanager.pages.transactions.ADDING
import com.moneymanager.pages.transactions.Choices
import com.moneymanager.pages.transactions.ListModel
import com.moneymanager.pages.transactions.PART
import com.moneymanager.pages.transactions.TransactionPages
import com.moneymanager.pages.transactions.filterChips
import com.moneymanager.screens.frame.PageRead
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AppliedFilter
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.FilterBar
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.Notice
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.RowList
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

@Composable
internal fun PaneScope.TransactionsList(
    pages: TransactionPages,
    chosenFilter: TransactionFilter,
    onFilter: (TransactionFilter) -> Unit,
    choosing: Choosing? = null,
) {
    val filter = chosenFilter.copy(people = people)
    var shown by rememberSaveable { mutableIntStateOf(PART) }
    var further by rememberSaveable { mutableIntStateOf(0) }

    fun narrow(next: TransactionFilter) {
        shown = PART
        further = 0
        onFilter(next)
    }
    val listed by read(pages, filter, shown, further) { pages.list.read(filter, shown, further) }
    val totals by read(pages, filter) { pages.list.totals(filter) }
    val choices by read(pages) { pages.choices() }
    val known = (choices as? PageRead.Ready)?.value ?: Choices()
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        PageHeading(
            choosing?.title ?: "Transactions",
            actions = listOf(choosing?.cancel ?: PageAction("Add") { open(PaymentFormRef(null)) }),
            back = back,
        )
        FilterBar(
            chosenFilter.text,
            onSearch = { narrow(chosenFilter.copy(text = it)) },
            hint = "Search or filter…",
            applied = filterChips(chosenFilter, known).map { chip -> AppliedFilter(chip.label) { narrow(chip.without) } },
        ) {
            FilterChoices(chosenFilter, known, ::narrow)
        }
        ReadContent(totals) { Words(it, style = Theme.type.small, color = Theme.colours.quiet) }
        if (choosing == null) SaveNotices(pages)
        ReadContent(listed) { model ->
            Rows(
                pages,
                choosing?.let { picking -> model.copy(rows = model.rows.filterNot { it.id == picking.besides }) } ?: model,
                choosing,
                narrowed = chosenFilter != TransactionFilter() || people.isNotEmpty(),
                onMore = { shown = model.rows.size + PART },
                onFurther = { further++ },
                onClear = { narrow(TransactionFilter()) },
            )
        }
    }
}

@Composable
private fun PaneScope.Rows(
    pages: TransactionPages,
    model: ListModel,
    choosing: Choosing?,
    narrowed: Boolean,
    onMore: () -> Unit,
    onFurther: () -> Unit,
    onClear: () -> Unit,
) {
    val saves by pages.saves.state.collectAsState()
    model.lookedTo?.let { looked ->
        Notice("Looked back to $looked", action = PageAction("Look further", run = onFurther))
    }
    val choose: (Long) -> Unit = choosing?.onChoose ?: { open(TransactionRef(it)) }
    val marked = if (choosing == null) (chosen as? TransactionRef)?.transaction else null
    if (model.rows.isEmpty() && model.older == null) {
        if (narrowed) {
            Empty("Nothing fits", actions = listOf(PageAction("Show everything", run = onClear)))
        } else {
            Empty("Nothing has been added", actions = listOf(PageAction("Add a payment") { open(PaymentFormRef(null)) }))
        }
        return
    }
    RowList(
        model.rows,
        key = { it.id },
        heading = { it.date },
        chosen = marked,
        onChoose = { choose(it.id) },
        onNearEnd = { if (model.older != null && model.lookedTo == null) onMore() },
    ) { row ->
        ListRow(
            row.name,
            about = row.note,
            amounts = row.amounts,
            note = if (row.id in saves.saving) "Saving" else "",
            struck = row.struck,
            chosen = marked == row.id,
            onClick = { choose(row.id) },
        )
    }
}

/** What has come of the saves: one that couldn't be done, and the undo of the last. */
@Composable
private fun PaneScope.SaveNotices(pages: TransactionPages) {
    val saves by pages.saves.state.collectAsState()
    if (ADDING in saves.saving) Words("Saving", style = Theme.type.small, color = Theme.colours.quiet)
    for ([key, reason] in saves.refused) {
        Notice(
            "Couldn't save: $reason",
            action =
                PageAction("Open again") {
                    pages.saves.reopened(key)
                    open(PaymentFormRef(key.takeIf { it != ADDING }))
                },
        )
    }
    if (saves.saved?.undo != null) Notice("Saved", action = PageAction("Undo") { pages.saves.undo() })
}

@Composable
private fun FilterChoices(
    filter: TransactionFilter,
    choices: Choices,
    onFilter: (TransactionFilter) -> Unit,
) {
    val today =
        Clock.System
            .now()
            .toLocalDateTime(TimeZoneContext.System.currentTimeZone())
            .date
    PickerButton("Account", { query ->
        PickerRows(
            choices.accounts.matching(query) { it.name }.map { account ->
                PickerRow(account.name) { onFilter(filter.copy(account = account.key)) }
            },
        )
    })
    PickerButton("Asset", { query ->
        PickerRows(
            choices.assets.matching(query) { it.symbol }.map { asset ->
                PickerRow(asset.symbol) { onFilter(filter.copy(asset = asset.key)) }
            },
        )
    })
    PickerButton("Category", { query ->
        PickerRows(
            choices.categories.matching(query) { it.name }.map { category ->
                PickerRow(category.name) { onFilter(filter.copy(category = CategoryFilter.Of(category.id))) }
            },
            listOf(PickerRow("No category") { onFilter(filter.copy(category = CategoryFilter.None)) }),
        )
    })
    PickerButton("Source", { query ->
        PickerRows(
            choices.sources.matching(query) { it.name }.map { source ->
                PickerRow(source.name) { onFilter(filter.copy(source = source.id)) }
            },
        )
    })
    PickerButton("Date", { query -> dateRows(query, today, filter, onFilter) })
    PickerButton("Amount", { query -> amountRows(query, filter, onFilter) })
    if (choices.details.isNotEmpty()) {
        PickerButton("Detail", { query ->
            PickerRows(
                choices.details.matching(query) { it }.map { name ->
                    PickerRow(name) { onFilter(filter.copy(attribute = AttributeFilter(name))) }
                },
            )
        })
    }
}

/** A date is typed into the menu, and then says whether it is where the list starts or ends. */
private fun dateRows(
    query: String,
    today: LocalDate,
    filter: TransactionFilter,
    onFilter: (TransactionFilter) -> Unit,
): PickerRows {
    val date = typedDate(query, today) ?: return PickerRows(emptyList(), listOf(PickerRow("Type a date", closesMenu = false) {}))
    return PickerRows(
        listOf(
            PickerRow("From ${dateText(date)}") { onFilter(filter.copy(from = date)) },
            PickerRow("To ${dateText(date)}") { onFilter(filter.copy(to = date)) },
            PickerRow("On ${dateText(date)}") { onFilter(filter.copy(from = date, to = date)) },
        ),
    )
}

private fun amountRows(
    query: String,
    filter: TransactionFilter,
    onFilter: (TransactionFilter) -> Unit,
): PickerRows {
    val amount =
        (typedAmount(query) as? TypedAmount.Amount)?.value
            ?: return PickerRows(emptyList(), listOf(PickerRow("Type an amount", closesMenu = false) {}))
    return PickerRows(
        listOf(
            PickerRow("Exactly $amount") { onFilter(filter.copy(atLeast = amount, atMost = amount)) },
            PickerRow("At least $amount") { onFilter(filter.copy(atLeast = amount)) },
            PickerRow("At most $amount") { onFilter(filter.copy(atMost = amount)) },
        ),
    )
}

internal fun <T> List<T>.matching(
    query: String,
    name: (T) -> String,
): List<T> = filter { name(it).contains(query.trim(), ignoreCase = true) }
