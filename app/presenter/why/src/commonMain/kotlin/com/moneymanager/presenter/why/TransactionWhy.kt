package com.moneymanager.presenter.why

import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.observationmatcher.ChosenFact
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.query.SourceSpot

/** What a person can ask for on the page. Each becomes one request of the engine. */
sealed interface WhyAction {
    /** Believe [record] for [fact]. */
    data class UseThis(
        val record: Long,
        val fact: ChosenFact,
    ) : WhyAction

    /** The records of [these] aren't the same payment as those of [others]. */
    data class NotTheSame(
        val these: List<Long>,
        val others: List<Long>,
    ) : WhyAction

    /** Takes a decision back. */
    data class Withdraw(
        val decision: Long,
    ) : WhyAction

    /** Takes back a whole change of the history. */
    data class Undo(
        val change: Long,
    ) : WhyAction
}

/** One record behind a fact. */
data class RecordLine(
    val record: Long,
    /** The line that [SourcePlaceRef] opens at, if the fact is an amount. */
    val line: Long?,
    val source: String,
    /** What the record says of the fact. */
    val says: String,
    val description: String,
)

/** Records that say the same are one of these, with a count. */
data class Support(
    val records: List<RecordLine>,
    val used: Boolean,
    /** What it says of the fact. */
    val says: String,
    /** Why it was used, or why it wasn't. */
    val note: String,
    /** What joined it to those above, as a sentence. Empty for the first. */
    val joined: String,
    val useThis: WhyAction.UseThis?,
    val notTheSame: WhyAction.NotTheSame?,
) {
    val title: String get() =
        records.first().source.let { name -> if (records.size == 1) name else "$name, ${records.size} times" }
}

/** A date, a description or whether it happened, with what it rests on. */
data class FactPart(
    val name: String,
    val value: String,
    /** What it rests on, in a sentence. Empty if it rests on what everything does. */
    val rests: String,
    val supports: List<Support>,
    /** What a newer record says, where it disagrees with what a person decided. */
    val newer: List<String>,
    val withdraw: WhyAction.Withdraw?,
)

data class AmountPartModel(
    val leg: Long,
    val account: String,
    /** Which account that is, to lead to it. */
    val key: AccountKey,
    val figure: Figure,
    val parts: List<Pair<String, Figure>>,
    val fact: FactPart,
    /** Its own date, said only where the amounts of the transaction differ in it. */
    val date: String = "",
)

/** Why a transaction looks as it does now. */
data class TransactionWhy(
    val id: Long,
    val title: String,
    val date: String,
    /** What everything rests on, said once. */
    val common: String,
    /** Why it didn't happen, or empty. */
    val didNotHappen: String,
    val dateFact: FactPart,
    val descriptionFact: FactPart,
    val happenedFact: FactPart?,
    val amounts: List<AmountPartModel>,
    /** "Gave 100.00 GBP for 115.00 EUR" of an exchange, else empty. */
    val exchange: String = "",
    /** "1 GBP was 1.15 EUR" of an exchange of one thing for one other, else empty. */
    val price: String = "",
    /** The places in [amounts] that are shown before the rest are asked for. */
    val largest: List<Int> = amounts.indices.toList(),
    val sources: List<TransactionSource> = emptyList(),
)

data class TransactionSource(
    val source: Long,
    val name: String,
    val spot: SourceSpot,
)
