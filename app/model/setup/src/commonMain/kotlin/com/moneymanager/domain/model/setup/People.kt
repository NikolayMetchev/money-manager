package com.moneymanager.domain.model.setup

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AboutMerge
import com.moneymanager.domain.model.accounts.AboutName
import com.moneymanager.domain.model.accounts.AccountEntry
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.domain.model.accounts.Identifier
import com.moneymanager.domain.model.accounts.Said

data class PersonEntry(
    val id: Long,
    val name: String,
    val favourite: Boolean,
    val accounts: List<AccountName>,
    /** What else they have been called, old names among them. */
    val otherNames: List<String> = emptyList(),
    val identifiers: List<Identifier> = emptyList(),
)

/** One payment between an account of a person that isn't ours and an account of ours. */
data class PersonPayment(
    val transaction: Long,
    val date: String,
    val description: String,
    val from: String,
    val to: String,
    val asset: AssetName,
    /** What they got: below zero for what they paid. */
    val amount: BigDecimal,
)

/** Everything about a person that their page shows. */
data class PersonDetail(
    val id: Long,
    val name: String,
    val favourite: Boolean,
    val nameChosen: Boolean,
    val shownName: Said,
    /** Other than [name]. */
    val names: List<AboutName>,
    val details: List<Identifier>,
    /** Theirs, ours and others. */
    val accounts: List<AccountEntry>,
    /** Who says that each of [accounts] is theirs, by account. */
    val owned: Map<Long, Said>,
    /** Newest first. */
    val payments: List<PersonPayment>,
    val merged: List<AboutMerge>,
    /** Nothing but what a person typed says anything about them, so they can be deleted. */
    val deletable: Boolean,
)
