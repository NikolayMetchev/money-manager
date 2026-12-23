package com.moneymanager.screens.checks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.core.engine.AnswerAccount
import com.moneymanager.pages.checks.AccountGroup
import com.moneymanager.pages.checks.BucketKey
import com.moneymanager.pages.checks.BucketView
import com.moneymanager.pages.checks.ChecksPages
import com.moneymanager.pages.checks.ComparisonBucket
import com.moneymanager.pages.checks.ComparisonPage
import com.moneymanager.pages.checks.ComparisonRef
import com.moneymanager.pages.checks.EventRow
import com.moneymanager.pages.checks.MonthGroup
import com.moneymanager.pages.checks.RowDeed
import com.moneymanager.pages.checks.Whose
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.Asking
import com.moneymanager.screens.parts.DetailPage
import com.moneymanager.screens.parts.Folded
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.Remark
import com.moneymanager.screens.parts.Section
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Words
import com.moneymanager.screens.parts.rememberAsking

/** How many rows of a part are read at first, and then each time more are asked for. */
private const val ROWS = 50

/** A comparison: what doesn't agree first, and everything else as a number that can be opened. */
@Composable
internal fun PaneScope.ComparisonPane(
    pages: ChecksPages,
    ref: ComparisonRef,
) {
    val result by read(pages, ref, people) { pages.comparison(ref.comparison, people) }
    val asking = rememberAsking(ref)
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("This comparison is gone", back = back)
        } else {
            Comparison(pages, page, asking)
        }
    }
}

@Composable
private fun PaneScope.Comparison(
    pages: ChecksPages,
    page: ComparisonPage,
    asking: Asking,
) {
    var open by rememberSaveable(page.comparison) { mutableStateOf(listOf(ComparisonBucket.ONLY_THEIRS.name)) }
    val toggle = { key: String, opened: Boolean -> open = if (opened) open + key else open - key }
    val files = if (page.files == 1) "1 file" else "${page.files} files"
    DetailPage(
        page.comparison,
        back = back,
        facts = listOfNotNull(page.says, page.covered.ifEmpty { null }),
        actions = listOfNotNull(page.sources.firstOrNull()?.let { PageAction(files) { open(SourceRef(it)) } }),
    ) {
        whoseItems(pages, page, asking)
        for (bucket in page.buckets) {
            bucketItems(this@Comparison, pages, page, bucket, asking, open, toggle)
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
                                PageAction("Undo", !asking.busy) { asking.ask { pages.undo(link.decisions) } },
                            )
                        }
                    }
                }
            }
        }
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
                    PageAction("Yes to all ${suggested.size}", !asking.busy) {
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
                    PageAction("Make an account for each of the ${page.whose.size}", !asking.busy) {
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
                    PageAction("${suggested.name}? Yes", !asking.busy) {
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
            )
            TextAction(
                PageAction("A new one", !asking.busy) {
                    asking.ask { pages.link(page.comparison, mapOf(whose.name to AnswerAccount.New(whose.name))) }
                },
            )
            TextAction(
                PageAction("None of ours", !asking.busy) {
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
    open: List<String>,
    toggle: (String, Boolean) -> Unit,
) {
    val name = view.key.bucket.name
    item("bucket $name") {
        Folded(
            view.key.bucket.title,
            name in open,
            { toggle(name, it) },
            Modifier.padding(top = 8.dp),
            "${view.count}",
            named = true,
        ) {
            view.notes.forEach { Remark(it, Modifier.padding(vertical = 4.dp)) }
            if (view.key.bucket == ComparisonBucket.ONLY_THEIRS || view.key.bucket == ComparisonBucket.ONLY_OURS) {
                view.groups.forEach { scope.Group(pages, page, it, asking, open, toggle) }
            } else {
                scope.Rows(pages, page, view.key, view.count, asking)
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
    open: List<String>,
    toggle: (String, Boolean) -> Unit,
) {
    val key = "${group.months.first().key.bucket.name} ${group.account}"
    Folded(group.title, key in open, { toggle(key, it) }, says = "${group.count}", named = true) {
        group.months.forEach { Month(pages, page, it, asking, open, toggle) }
    }
}

@Composable
private fun PaneScope.Month(
    pages: ChecksPages,
    page: ComparisonPage,
    month: MonthGroup,
    asking: Asking,
    open: List<String>,
    toggle: (String, Boolean) -> Unit,
) {
    val key = "${month.key.bucket.name} ${month.key.account} ${month.key.month}"
    Folded(month.title, key in open, { toggle(key, it) }, says = "${month.count}", named = true) {
        if (month.records.size > 1) {
            TextAction(
                PageAction("Ignore these ${month.records.size}", !asking.busy) {
                    asking.ask { pages.ignore(month.records) }
                },
            )
        }
        Rows(pages, page, month.key, month.count, asking)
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
) {
    var limit by rememberSaveable(page.comparison, key.toString()) { mutableStateOf(ROWS) }
    val result by read(pages, page.comparison, key, limit, people) { pages.rows(page.comparison, people, key, limit) }
    ReadContent(result) { rows ->
        Column {
            rows.forEach { Compared(pages, it, asking) }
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
                    PageAction(deed.label, !asking.busy) {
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
