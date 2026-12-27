package com.moneymanager.domain.model.setup

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AboutIdentifier
import com.moneymanager.domain.model.accounts.AboutMerge
import com.moneymanager.domain.model.accounts.AboutName
import com.moneymanager.domain.model.accounts.AccountEntry
import com.moneymanager.domain.model.accounts.Identifier
import com.moneymanager.domain.model.accounts.Said

data class AssetEntry(
    val id: Long,
    val symbol: String,
    val name: String,
    val kind: String?,
    val decimals: Long?,
    val identifiers: List<Identifier>,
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
