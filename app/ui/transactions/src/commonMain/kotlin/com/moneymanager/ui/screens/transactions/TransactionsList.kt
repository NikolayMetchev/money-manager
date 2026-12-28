package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.core.NotCountedRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.TypedAmount
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.typedAmount
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.presenter.transactions.ADDING
import com.moneymanager.presenter.transactions.Choices
import com.moneymanager.presenter.transactions.ListModel
import com.moneymanager.presenter.transactions.ListWindow
import com.moneymanager.presenter.transactions.MANY
import com.moneymanager.presenter.transactions.RowModel
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.presenter.transactions.filterChips
import com.moneymanager.query.AttributeFilter
import com.moneymanager.query.CategoryFilter
import com.moneymanager.query.TransactionFilter
import com.moneymanager.ui.components.AboveList
import com.moneymanager.ui.components.AppliedFilter
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.FilterBar
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Notice
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.RowList
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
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
    at: Long? = null,
) {
    val filter = chosenFilter.copy(people = people)
    var window by rememberSaveable(stateSaver = WindowSaver) { mutableStateOf(ListWindow(at = at)) }
    // The payments that are chosen to be changed together, or null while none is being chosen.
    var picked by remember { mutableStateOf<Set<Long>?>(null) }
    val open = (chosen as? TransactionRef)?.transaction

    fun narrow(next: TransactionFilter) {
        // A list that is widened opens at the payment that is in sight, to show what is around it.
        window = ListWindow(at = open.takeIf { chosenFilter.widenedBy(next) })
        picked = picked?.let { emptySet() }
        onFilter(next)
    }
    val listed by read(pages, filter, window) { filter to pages.list.read(filter, window) }
    val totals by read(pages, filter) { pages.list.totals(filter) }
    val choices by read(pages) { pages.choices() }
    val known = (choices as? PageRead.Ready)?.value ?: Choices()
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        AboveList {
            val selected = picked
            if (selected != null) {
                SelectionBar(pages, filter, known, selected, onPick = { picked = it })
            } else {
                val actions =
                    if (choosing != null) {
                        listOf(choosing.cancel)
                    } else {
                        listOf(
                            PageAction("Add", writes = true) { open(PaymentFormRef(null)) },
                            PageAction("Select") { picked = emptySet() },
                        )
                    }
                PageHeading(choosing?.title ?: "Transactions", actions = actions, back = back)
            }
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
        }
        ReadContent(listed) { [readFor, model] ->
            // A list read for another filter starts afresh: at its top, or at the payment that it was opened at.
            key(readFor) {
                Rows(
                    pages,
                    choosing?.let { picking -> model.without(picking.besides) } ?: model,
                    choosing,
                    narrowed = chosenFilter != TransactionFilter() || people.isNotEmpty(),
                    at = window.at,
                    picked = picked,
                    onPick = { id -> picked = picked?.let { if (id in it) it - id else it + id } },
                    onWindow = { window = it },
                    onClear = { narrow(TransactionFilter()) },
                )
            }
        }
    }
}

/** The payments that another can be chosen from: not itself, and only those that are counted. */
private fun ListModel.without(besides: Long): ListModel = copy(rows = rows.filterNot { it.waiting || it.id == besides })

/** Whether something that narrowed this list doesn't narrow [next]. */
private fun TransactionFilter.widenedBy(next: TransactionFilter): Boolean =
    filterChips(next, Choices()).size < filterChips(this, Choices()).size

private val WindowSaver =
    listSaver<ListWindow, Any?>(
        save = { listOf(it.top, it.size, it.further, it.at) },
        restore = { ListWindow(it[0] as String?, it[1] as Int, it[2] as Int, it[3] as Long?) },
    )

@Composable
private fun PaneScope.Rows(
    pages: TransactionPages,
    model: ListModel,
    choosing: Choosing?,
    narrowed: Boolean,
    at: Long?,
    picked: Set<Long>?,
    onPick: (Long) -> Unit,
    onWindow: (ListWindow) -> Unit,
    onClear: () -> Unit,
) {
    val saves by pages.saves.state.collectAsState()
    model.lookedTo?.let { looked ->
        Notice("Looked back to $looked", action = model.further?.let { PageAction("Look further") { onWindow(it) } })
    }
    val marked =
        when {
            choosing != null || picked != null -> null
            chosen is NotCountedRef -> -(chosen as NotCountedRef).record
            else -> (chosen as? TransactionRef)?.transaction ?: at
        }

    fun choose(row: RowModel) {
        when {
            row.waiting -> if (picked == null) open(NotCountedRef(row.id))
            picked != null -> onPick(row.id)
            choosing != null -> choosing.onChoose(row.id)
            else -> open(TransactionRef(row.id))
        }
    }
    if (model.rows.isEmpty() && model.older == null && model.lookedTo == null) {
        if (narrowed) {
            val without by read(pages, people) { pages.list.unfiltered(people) }
            val count = (without as? PageRead.Ready)?.value
            Empty(
                listOfNotNull("Nothing fits", count).joinToString(". "),
                actions = listOf(PageAction("Show everything", run = onClear)),
            )
        } else {
            Empty("Nothing has been added", actions = listOf(PageAction("Add a payment", writes = true) { open(PaymentFormRef(null)) }))
        }
        return
    }
    RowList(
        model.rows,
        key = { it.key },
        heading = { it.date },
        chosen = marked,
        // The arrow keys move the chosen row, of which there is none while many are chosen.
        onChoose = if (picked == null) ::choose else null,
        onNearStart = { model.newer?.let(onWindow) },
        onNearEnd = { model.older?.let(onWindow) },
    ) { row ->
        ListRow(
            row.name,
            about = row.note,
            standing = Standing.DIFFERS.takeIf { row.waiting },
            amounts = row.amounts,
            note =
                when {
                    row.waiting -> "Not counted yet"
                    row.id in saves.saving -> "Saving"
                    else -> ""
                },
            struck = row.struck,
            chosen = marked == row.key,
            ticked = picked?.takeUnless { row.waiting }?.contains(row.id),
            onClick = { choose(row) },
        )
    }
}

/** What has come of the saves: one that couldn't be done, and the undo of the last. */
@Composable
private fun PaneScope.SaveNotices(pages: TransactionPages) {
    val saves by pages.saves.state.collectAsState()
    if (ADDING in saves.saving || MANY in saves.saving) Words("Saving", style = Theme.type.small, color = Theme.colours.quiet)
    for ([key, reason] in saves.refused) {
        // A change of many has no form to open again.
        Notice(
            "Couldn't save: $reason",
            action =
                PageAction(if (key == MANY) "Dismiss" else "Open again") {
                    pages.saves.reopened(key)
                    if (key != MANY) open(PaymentFormRef(key.takeIf { it != ADDING }))
                },
        )
    }
    if (saves.saved?.undo != null) Notice("Saved", action = PageAction("Undo", writes = true) { pages.saves.undo() })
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
    PickerButton("Counted", {
        PickerRows(listOf(PickerRow("Isn't counted") { onFilter(filter.copy(notCounted = true)) }))
    })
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
