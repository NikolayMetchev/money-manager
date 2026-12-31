package com.moneymanager.ui.screens.reconciliation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.presenter.checks.AccountGroup
import com.moneymanager.presenter.checks.BucketKey
import com.moneymanager.presenter.checks.BucketView
import com.moneymanager.presenter.checks.ChecksPages
import com.moneymanager.presenter.checks.ComparisonBucket
import com.moneymanager.presenter.checks.ComparisonFilter
import com.moneymanager.presenter.checks.ComparisonPage
import com.moneymanager.presenter.checks.EventRow
import com.moneymanager.presenter.checks.MonthGroup
import com.moneymanager.presenter.checks.RowDeed
import com.moneymanager.presenter.checks.Whose
import com.moneymanager.presenter.core.ComparedEventRef
import com.moneymanager.presenter.core.ComparisonRef
import com.moneymanager.presenter.imports.ComparisonFilesRef
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.DateRangeButton
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.FilterBar
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TickBox
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

/** How many rows of a part are read at first, and then each time more are asked for. */
private const val ROWS = 50

/** The events of theirs that are chosen, and what is done with many at once. */
private class Choosing(
    val ticked: List<Long>,
    val tick: (Long) -> Unit,
    val ignore: (List<Long>) -> Unit,
    val count: (List<Long>) -> Unit,
)

/** How the list of parts is being looked at: what it is narrowed to, what is open and what is chosen. */
private class Listing(
    val choosing: Choosing,
    val filter: ComparisonFilter,
    val open: List<String>,
    val toggle: (String, Boolean) -> Unit,
)

/** A comparison: what doesn't agree first, and everything else as a number that can be opened. */
@Composable
internal fun PaneScope.ComparisonPane(
    pages: ChecksPages,
    ref: ComparisonRef,
) {
    var filter by rememberSaveable(ref, stateSaver = FilterSaver) { mutableStateOf(ComparisonFilter()) }
    val result by readCached("imports.reconciliation.comparison", pages, ref, people, filter) {
        pages.comparison(ref.comparison, people, filter)
    }
    val asking = rememberAsking(ref)
    var ticked by rememberSaveable(ref) { mutableStateOf(emptyList<Long>()) }
    var counting by rememberSaveable(ref) { mutableStateOf(emptyList<Long>()) }
    val choosing =
        Choosing(
            ticked,
            { record -> ticked = if (record in ticked) ticked - record else ticked + record },
            { records -> asking.ask(onSaved = { ticked = emptyList() }) { pages.ignore(records) } },
            { records -> counting = records },
        )
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("This comparison is gone", back = back)
        } else {
            Comparison(pages, page, asking, choosing, filter) {
                filter = it
                // What is chosen could be out of sight with the new filter.
                ticked = emptyList()
            }
        }
    }
    if (counting.isNotEmpty()) {
        CountDialog(pages, ref.comparison, counting, { counting = emptyList() }) { records, accounts ->
            counting = emptyList()
            asking.ask(onSaved = { ticked = emptyList() }) { pages.count(records, accounts) }
        }
    }
}

@Composable
private fun PaneScope.Comparison(
    pages: ChecksPages,
    page: ComparisonPage,
    asking: Asking,
    choosing: Choosing,
    filter: ComparisonFilter,
    onFilter: (ComparisonFilter) -> Unit,
) {
    var open by rememberSaveable(page.comparison) { mutableStateOf(listOf(ComparisonBucket.ONLY_THEIRS.name)) }
    val toggle = { key: String, opened: Boolean -> open = if (opened) open + key else open - key }
    val files = if (page.files == 1) "1 file" else "${page.files} files"
    DetailPage(
        page.comparison,
        back = back,
        facts = listOfNotNull(page.says, page.covered.ifEmpty { null }),
        actions =
            listOfNotNull(
                page.sources.firstOrNull()?.let { first ->
                    PageAction(files) {
                        open(if (page.sources.size == 1) SourceRef(first) else ComparisonFilesRef(page.comparison))
                    }
                },
            ),
    ) {
        val listing = Listing(choosing, filter, open, toggle)
        whoseItems(pages, page, asking)
        item("filter") {
            FilterBar(
                null,
                {},
                "",
                Modifier.padding(top = 10.dp),
                appliedFilters(filter, page, onFilter),
            ) {
                PickerButton("Account", { query -> picks(query, page.accounts) { onFilter(filter.copy(account = it)) } })
                PickerButton("Asset", { query -> picks(query, page.assets) { onFilter(filter.copy(asset = it)) } })
                DateRangeButton("Date", filter.from, filter.to) { from, to -> onFilter(filter.copy(from = from, to = to)) }
                PickerButton("Amount", { typed -> amountRows(filter, typed, onFilter) })
            }
        }
        if (choosing.ticked.isNotEmpty()) {
            item("ticked") { Many("chosen", choosing.ticked, asking, choosing) }
        }
        for (bucket in page.buckets) {
            bucketItems(this@Comparison, pages, page, bucket, asking, listing)
        }
        if (page.links.isNotEmpty()) {
            item("links") {
                Folded(
                    "Accounts",
                    "links" in open,
                    { toggle("links", it) },
                    Modifier.padding(top = 14.dp),
                    "${page.links.size}",
                ) {
                    page.links.forEach { link ->
                        ListRow(link.name, about = "${link.account ?: "None of ours"}, ${link.says}")
                        if (link.decisions.isNotEmpty()) {
                            TextAction(
                                PageAction("Undo", !asking.busy, writes = true) { asking.ask { pages.undo(link.decisions) } },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Ignoring and counting all of [records] at once, with the number on each. */
@Composable
private fun Many(
    which: String,
    records: List<Long>,
    asking: Asking,
    choosing: Choosing,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        TextAction(PageAction("Ignore ${records.size} $which", !asking.busy, writes = true) { choosing.ignore(records) })
        TextAction(PageAction("Count ${records.size} $which", !asking.busy, writes = true) { choosing.count(records) })
    }
}

private fun LazyListScope.whoseItems(
    pages: ChecksPages,
    page: ComparisonPage,
    asking: Asking,
) {
    if (page.whose.isEmpty()) return
    item("whose") {
        Section("Whose are these?", Modifier.padding(top = 8.dp), "${page.whose.size}") {
            val suggested = page.whose.filter { it.suggested != null }
            if (suggested.size > 1) {
                TextAction(
                    PageAction("Yes to all ${suggested.size}", !asking.busy, writes = true) {
                        val links =
                            suggested
                                .mapNotNull { whose -> whose.suggested?.let { whose.name to AnswerAccount.Known(it.id) } }
                                .toMap()
                        asking.ask { pages.link(page.comparison, links) }
                    },
                )
            }
            if (page.whose.size > 1) {
                TextAction(
                    PageAction("Make an account for each of the ${page.whose.size}", !asking.busy, writes = true) {
                        val links = page.whose.associate { it.name to AnswerAccount.New(it.name) }
                        asking.ask { pages.link(page.comparison, links) }
                    },
                )
            }
        }
    }
    items(page.whose.size, { "whose ${page.whose[it].name}" }) { index -> WhoseRow(pages, page, page.whose[index], asking) }
}

@Composable
private fun WhoseRow(
    pages: ChecksPages,
    page: ComparisonPage,
    whose: Whose,
    asking: Asking,
) {
    val events = if (whose.events == 1) "1 event waits" else "${whose.events} events wait"
    Column(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(2.dp)) {
        ListRow(whose.name, about = events)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val suggested = whose.suggested
            if (suggested != null) {
                TextAction(
                    PageAction("${suggested.name}? Yes", !asking.busy, writes = true) {
                        asking.ask { pages.link(page.comparison, mapOf(whose.name to AnswerAccount.Known(suggested.id))) }
                    },
                )
            }
            PickerButton(
                "Choose",
                { query ->
                    PickerRows(
                        page.accounts
                            .filter { it.name.contains(query.trim(), ignoreCase = true) }
                            .map { pick ->
                                PickerRow(pick.name) {
                                    asking.ask {
                                        pages.link(page.comparison, mapOf(whose.name to AnswerAccount.Known(pick.id)))
                                    }
                                }
                            },
                    )
                },
                writes = true,
            )
            TextAction(
                PageAction("A new one", !asking.busy, writes = true) {
                    asking.ask { pages.link(page.comparison, mapOf(whose.name to AnswerAccount.New(whose.name))) }
                },
            )
            TextAction(
                PageAction("None of ours", !asking.busy, writes = true) {
                    asking.ask { pages.noneOfOurs(page.comparison, whose.name) }
                },
            )
        }
    }
}

private fun LazyListScope.bucketItems(
    scope: PaneScope,
    pages: ChecksPages,
    page: ComparisonPage,
    view: BucketView,
    asking: Asking,
    listing: Listing,
) {
    val name = view.key.bucket.name
    item("bucket $name") {
        Folded(
            view.key.bucket.title,
            name in listing.open,
            { listing.toggle(name, it) },
            Modifier.padding(top = 8.dp),
            "${view.count}",
            named = true,
        ) {
            view.notes.forEach { Remark(it, Modifier.padding(vertical = 4.dp)) }
            if (view.key.bucket == ComparisonBucket.ONLY_THEIRS || view.key.bucket == ComparisonBucket.ONLY_OURS) {
                val all = view.groups.flatMap { group -> group.months.flatMap { it.records } }
                if (view.groups.size > 1 && all.size > 1) Many("of these", all, asking, listing.choosing)
                view.groups.forEach { scope.Group(pages, page, it, asking, listing) }
            } else {
                scope.Rows(pages, page, view.key, view.count, asking, listing)
            }
        }
    }
}

@Composable
private fun PaneScope.Group(
    pages: ChecksPages,
    page: ComparisonPage,
    group: AccountGroup,
    asking: Asking,
    listing: Listing,
) {
    val key = "${group.months.first().key.bucket.name} ${group.account}"
    Folded(group.title, key in listing.open, { listing.toggle(key, it) }, says = "${group.count}", named = true) {
        val all = group.months.flatMap { it.records }
        if (group.months.size > 1 && all.size > 1) Many("of these", all, asking, listing.choosing)
        group.months.forEach { Month(pages, page, it, asking, listing) }
    }
}

@Composable
private fun PaneScope.Month(
    pages: ChecksPages,
    page: ComparisonPage,
    month: MonthGroup,
    asking: Asking,
    listing: Listing,
) {
    val key = "${month.key.bucket.name} ${month.key.account} ${month.key.month}"
    Folded(month.title, key in listing.open, { listing.toggle(key, it) }, says = "${month.count}", named = true) {
        if (month.records.size > 1) Many("of these", month.records, asking, listing.choosing)
        Rows(pages, page, month.key, month.count, asking, listing)
    }
}

/** The rows of one part, read only once it is open. */
@Composable
private fun PaneScope.Rows(
    pages: ChecksPages,
    page: ComparisonPage,
    key: BucketKey,
    count: Int,
    asking: Asking,
    listing: Listing,
) {
    var limit by rememberSaveable(page.comparison, key.toString()) { mutableStateOf(ROWS) }
    val result by readCached("checks.comparisonRows", pages, page.comparison, key, limit, people, listing.filter) {
        pages.rows(page.comparison, people, key, limit, listing.filter)
    }
    ReadContent(result) { rows ->
        Column {
            rows.forEach { row ->
                val record = (row.ref as? ComparedEventRef)?.record
                if (key.bucket == ComparisonBucket.ONLY_THEIRS && record != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TickBox(
                            "",
                            record in listing.choosing.ticked,
                            { listing.choosing.tick(record) },
                            Modifier.semantics { contentDescription = "Choose ${row.title}" },
                        )
                        Column(Modifier.weight(1f)) { Compared(pages, row, asking) }
                    }
                } else {
                    Compared(pages, row, asking)
                }
            }
            if (count > rows.size) {
                TextAction(PageAction("${count - rows.size} more") { limit += ROWS })
            }
        }
    }
}

@Composable
private fun PaneScope.Compared(
    pages: ChecksPages,
    row: EventRow,
    asking: Asking,
) {
    ListRow(
        row.title,
        about = row.about,
        amounts = row.amounts,
        chosen = row.ref != null && chosen == row.ref,
        onClick = row.ref?.let { { open(it) } },
    )
    if (row.note.isNotEmpty()) Words(row.note, Modifier.padding(bottom = 2.dp))
    if (row.deeds.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            row.deeds.forEach { deed ->
                TextAction(
                    PageAction(deed.label, !asking.busy, writes = true) {
                        asking.ask {
                            when (deed) {
                                is RowDeed.ItsRight -> pages.sameEvent(deed.records, deed.transactions, true)
                                is RowDeed.NotTheSame -> pages.sameEvent(deed.records, deed.transactions, false)
                                is RowDeed.Undo -> pages.undo(deed.decisions)
                            }
                        }
                    },
                )
            }
        }
    }
}

private val RowDeed.label: String
    get() =
        when (this) {
            is RowDeed.ItsRight -> "It's right"
            is RowDeed.NotTheSame -> "Not the same"
            is RowDeed.Undo -> "Undo"
        }
