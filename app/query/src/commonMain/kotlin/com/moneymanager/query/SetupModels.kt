package com.moneymanager.query

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AccountEntry
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.domain.model.accounts.Identifier
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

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

/** An asset and what our accounts hold of it. */
data class AssetHeld(
    val asset: AssetEntry,
    val held: BigDecimal,
)

/** Everything about an asset that its page shows. */
data class AssetDetail(
    val id: Long,
    val symbol: String,
    val name: String,
    val kind: String?,
    val decimals: Long?,
    val shownName: Said,
    /** Other than [name]. */
    val names: List<AboutName>,
    val codes: List<AboutIdentifier>,
    /** The accounts of ours that have had an amount in it, each with that balance alone. */
    val holdings: List<AccountEntry>,
    val details: List<Identifier>,
    val merged: List<AboutMerge>,
    val deletable: Boolean,
)

/** A category, with how many payments it and those inside it were given to. */
data class CategoryEntry(
    val id: Long,
    val name: String,
    val parent: Long?,
    val payments: Int,
)

data class LocationEntry(
    val id: Long,
    val name: String,
    val zone: String,
    val weekend: Set<DayOfWeek>,
    val holidays: List<LocalDate>,
    /** The accounts that are at it, by their own setting. */
    val accounts: List<String>,
    val isDefault: Boolean,
)
