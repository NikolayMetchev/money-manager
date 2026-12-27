package com.moneymanager.ui.screens.why

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.why.SourcePlaceRef
import com.moneymanager.presenter.why.TransactionWhy
import com.moneymanager.ui.components.FoldedPart

/** The Why of a transaction as a part of another page, such as a payslip's: each fact's reasons, one open at a time. */
fun whyPart(
    why: TransactionWhy,
    says: String,
    asking: WhyAsking,
    open: (PageRef) -> Unit,
): FoldedPart =
    FoldedPart(says) {
        var shown by rememberSaveable(why.id) { mutableStateOf("") }
        val toggle = { key: String -> shown = if (shown == key) "" else key }
        for (amount in why.amounts) {
            val key = "leg ${amount.leg}"
            FactReasons(
                amount.fact,
                open = shown == key,
                onToggle = { toggle(key) },
                asking = asking,
                name = amount.account,
                figure = amount.figure,
                under = amount.parts,
                onName = accountRef(amount.key, amount.account, why.id)?.let { account -> { open(account) } },
                onSource = { record -> record.line?.let { open(SourcePlaceRef(amount.leg, it)) } },
            )
        }
        for (fact in listOfNotNull(why.dateFact, why.descriptionFact, why.happenedFact)) {
            FactReasons(fact, open = shown == fact.name, onToggle = { toggle(fact.name) }, asking = asking)
        }
    }
