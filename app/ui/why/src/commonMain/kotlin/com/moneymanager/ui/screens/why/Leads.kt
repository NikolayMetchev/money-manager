package com.moneymanager.ui.screens.why

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.importdirectory.LeftOut
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.accounts.OrderRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.StrategyRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.presenter.setup.AssetPageRef
import com.moneymanager.presenter.setup.PersonRef
import com.moneymanager.query.Fate
import com.moneymanager.query.FateEntity
import com.moneymanager.query.FateWaiting
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PaneScope

/** Where a row or an item leads, and what it was read by. */
internal class Leads(
    val open: (PageRef) -> Unit,
    val toDo: () -> Unit,
    val source: Long,
    val strategy: String?,
)

internal fun PaneScope.leads(
    source: Long,
    strategy: String?,
) = Leads(::open, { goTo(Place.TO_DO) }, source, strategy)

/**
 * What became of one row or item: the payments it is part of, what is in the way of counting it, why it couldn't be read
 * or was left out, and what it says of an account.
 */
@Composable
internal fun Became(
    fate: Fate,
    leftOut: LeftOut?,
    leads: Leads,
) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Words("What it became", style = Theme.type.heading)
        for (payment in fate.payments) {
            val also =
                payment.alsoSaidBy
                    .takeIf { it.isNotEmpty() }
                    ?.let { "Also said by ${it.joinToString()}" }
                    .orEmpty()
            LinkRow(
                "${dayText(payment.date)}, ${payment.description.ifBlank { "A payment" }}",
                { leads.open(TransactionRef(payment.transaction)) },
                says = also,
            )
        }
        for (waiting in fate.waiting) Waiting(waiting, leads.toDo)
        for (reason in fate.unread) {
            Words("It couldn't be read: $reason")
            StrategyLink(leads.strategy, leads)
        }
        // Every payment names accounts and assets, which only matters where nothing else came of the row.
        if (fate.payments.isEmpty() && fate.waiting.isEmpty()) {
            for (entity in fate.entities) Entity(entity, leads.open)
        }
        for (order in fate.orders) LinkRow("It lists an exchange order", { leads.open(OrderRef(order)) })
        if (leftOut != null) {
            val rule = leftOut.rule?.let { "Rule $it of ${leftOut.strategy}" } ?: leftOut.strategy
            Words("The strategy left it out: ${leftOut.reason}")
            LinkRow(rule, { leads.open(StrategyRef(leftOut.strategy, leads.source)) })
        } else if (fate.nothing) {
            Words("Nothing was made of it")
        }
    }
}

@Composable
private fun StrategyLink(
    strategy: String?,
    leads: Leads,
) {
    if (strategy != null) LinkRow("The strategy $strategy", { leads.open(StrategyRef(strategy, leads.source)) })
}

@Composable
private fun Entity(
    entity: FateEntity,
    open: (PageRef) -> Unit,
) {
    val [ref, kind] =
        when (entity.kind) {
            "ACCOUNT" -> AccountRef(entity.id) to "account"
            "PERSON" -> PersonRef(entity.id) to "person"
            else -> AssetPageRef(entity.id) to "asset"
        }
    LinkRow(entity.name, { open(ref) }, says = "It says something about this $kind")
}

/** What is in the way of counting an event: the reason, each record of it, and the way to answer. */
@Composable
internal fun Waiting(
    waiting: FateWaiting,
    toDo: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Words("It isn't counted yet: ${waiting.reason}")
        for (record in waiting.records) {
            val says = listOf(record.source, dayText(record.date), record.amounts.joinToString(), record.description)
            Words(says.filter { it.isNotBlank() }.joinToString(" · "), style = Theme.type.small, color = Theme.colours.quiet)
        }
        LinkRow("Answer it in To do", toDo)
    }
}
