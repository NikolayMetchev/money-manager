package com.moneymanager.ui.screens.why

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.accounts.UnidentifiedRef
import com.moneymanager.presenter.core.ChangeRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.imports.SourceRequestRef
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.parts.VerdictLine
import com.moneymanager.presenter.parts.counted
import com.moneymanager.presenter.why.FileRowRef
import com.moneymanager.presenter.why.GoneWhy
import com.moneymanager.presenter.why.History
import com.moneymanager.presenter.why.SourcePlaceRef
import com.moneymanager.presenter.why.TransactionWhy
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.query.SourceSpot
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.LocalWriteLock
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

/** A transaction with its Why, one fact's reasons open at a time, and its History. */
@Composable
internal fun PaneScope.TransactionPage(
    pages: WhyPages,
    ref: TransactionRef,
    extras: TransactionExtras?,
) {
    val result by readCached("why.transactionDetails", pages, ref.transaction) {
        val why = pages.transaction(ref.transaction)
        Triple(why, if (why == null) pages.gone(ref.transaction) else null, pages.history(ref.transaction))
    }
    ReadContent(result) { [why, gone, history] ->
        val asking = rememberWhyAsking(pages, ref.transaction)
        if (why == null) {
            Gone(gone, history, asking, ref.change)
        } else {
            val added = extras?.run { extrasOf(ref.transaction) } ?: PageExtras()
            WhyOf(why, history, asking, ref, added)
        }
    }
}

/** What the page says first while nothing can be saved. */
@Composable
private fun lockedLine(): VerdictLine? = LocalWriteLock.current?.let { VerdictLine(Standing.NOT_CHECKED, "Nothing can be changed: $it") }

@Composable
private fun PaneScope.Gone(
    gone: GoneWhy?,
    history: History,
    asking: WhyAsking,
    change: Long?,
) {
    DetailPage(
        "This payment is gone",
        facts = listOfNotNull(gone?.let { "${it.title}, ${it.date}" }),
        back = back,
        verdict =
            listOfNotNull(
                VerdictLine(
                    Standing.NOT_CHECKED,
                    gone?.because?.let { "${it.title}, ${it.at}" } ?: "It is no longer in the ledger",
                ),
                lockedLine(),
            ),
        history = historyPart(history, asking, { open(ChangeRef(it)) }, change) { open(it) },
    ) {
        if (gone != null) {
            items(gone.replacedBy.size) { index ->
                val [transaction, says] = gone.replacedBy[index]
                LinkRow("Now part of $says", { open(TransactionRef(transaction)) })
            }
            items(gone.waiting.size) { Waiting(gone.waiting[it]) { goTo(Place.TO_DO) } }
        }
    }
}

/** The page of an account of an amount, opened at the transaction. */
internal fun accountRef(
    key: AccountKey,
    name: String,
    transaction: Long,
): PageRef? =
    when (key) {
        is AccountKey.Linked -> AccountRef(key.id, at = transaction)
        is AccountKey.Named -> UnidentifiedRef(name)
        is AccountKey.Comparison -> null
    }

@Composable
private fun PaneScope.WhyOf(
    why: TransactionWhy,
    history: History,
    asking: WhyAsking,
    ref: TransactionRef,
    extras: PageExtras,
) {
    var open by rememberSaveable(why.id) { mutableStateOf(ref.unfolded?.let { "leg $it" }.orEmpty()) }
    // Hundreds of amounts, as when small coins are swept, show the largest until the rest are asked for.
    var all by rememberSaveable(why.id) {
        mutableStateOf(why.amounts.indexOfFirst { it.leg == ref.unfolded }.let { it >= 0 && it !in why.largest })
    }
    val toggle = { key: String -> open = if (open == key) "" else key }
    DetailPage(
        why.title,
        facts = listOf(why.date),
        actions = extras.actions,
        back = back,
        answer = {
            if (why.exchange.isNotEmpty()) Words(why.exchange, style = Theme.type.name)
            if (why.price.isNotEmpty()) Words(why.price)
            Words(why.common)
        },
        verdict =
            listOfNotNull(
                why.didNotHappen.ifEmpty { null }?.let { VerdictLine(Standing.DIFFERS, it) },
                lockedLine(),
            ),
        history = historyPart(history, asking, { open(ChangeRef(it)) }, ref.change) { open(it) },
    ) {
        if (why.sources.isNotEmpty()) item("sources") { Words("Sources", style = Theme.type.heading) }
        items(why.sources.size) { index ->
            val source = why.sources[index]
            when (val spot = source.spot) {
                is SourceSpot.Row -> {
                    ListRow(
                        source.name,
                        about =
                            "Row ${spot.position.row + 1}" +
                                if (spot.position.sheet > 0) ", sheet ${spot.position.sheet + 1}" else "",
                        onClick = { open(FileRowRef(source.source, spot.position)) },
                    )
                }

                is SourceSpot.Item -> {
                    ListRow(
                        source.name,
                        about = "API request and response · ${spot.path}",
                        onClick = { open(SourceRequestRef(source.source, spot.request, spot.path)) },
                    )
                }
            }
        }
        extras.details(this)
        val shown = if (all) why.amounts.indices.toList() else why.largest
        items(shown.size) { index ->
            val amount = why.amounts[shown[index]]
            val key = "leg ${amount.leg}"
            FactReasons(
                amount.fact,
                open = open == key,
                onToggle = { toggle(key) },
                asking = asking,
                name = amount.account,
                figure = amount.figure,
                under = amount.parts,
                onName = accountRef(amount.key, amount.account, why.id)?.let { account -> { open(account) } },
                date = amount.date,
                onSource = { record -> record.line?.let { open(SourcePlaceRef(amount.leg, it)) } },
            )
        }
        if (shown.size < why.amounts.size) item { LinkRow("${counted(why.amounts.size - shown.size)} more", { all = true }) }
        val facts = listOfNotNull(why.dateFact, why.descriptionFact, why.happenedFact)
        items(facts.size) { index ->
            val fact = facts[index]
            FactReasons(fact, open = open == fact.name, onToggle = { toggle(fact.name) }, asking = asking)
        }
    }
}
