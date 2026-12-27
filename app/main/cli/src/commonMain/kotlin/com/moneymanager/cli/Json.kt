package com.moneymanager.cli

import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.query.LegLine
import kotlinx.serialization.Serializable

// The JSON that several commands share. Amounts are decimal strings, so that nothing rounds them.

/** [id] is null for an account that amounts only name, such as Unidentified. */
@Serializable
internal data class AccountNameJson(
    val id: Long?,
    val name: String,
)

/** One amount in or out of an account. [assetId] is null for an asset that only a source's text names. */
@Serializable
internal data class LegJson(
    val id: Long,
    val accountId: Long?,
    val account: String,
    val assetId: Long?,
    val asset: String,
    val amount: String,
    /** The listed account's balance in this asset after this amount; null on every other amount. */
    val balanceAfter: String?,
)

/** A comparison's accounts are numbered apart from ours, so theirs have no id here. */
internal val AccountKey.id: Long? get() = (this as? AccountKey.Linked)?.id

internal val AssetKey.id: Long? get() = (this as? AssetKey.Linked)?.id

internal fun AccountName.toJson() = AccountNameJson(key.id, name)

internal fun LegLine.toJson() =
    LegJson(id, account.key.id, account.name, asset.key.id, asset.symbol, amount.toString(), balanceAfter?.toString())
