package com.moneymanager.presenter.setup

import com.moneymanager.database.Ledger
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetKind
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.accounts.Saving
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.counted
import com.moneymanager.query.SetupQueries

/** The list of assets and the page of each. */
class AssetPages internal constructor(
    ledger: Ledger,
    stamp: () -> ChangeStamp,
) : EntityPages(
        Saving(ledger) { "They were exchanged for each other in ${counted(it.toLong(), "payment")}, so they can't be one." },
        stamp,
    ) {
    private val queries = SetupQueries(ledger.database)
    private val assetsRead = ledger.database.repositories.assets

    suspend fun list(): List<AssetGroup> = assetGroups(assetsRead.assetsHeld(), queries.defaults().currency)

    /** Null if there is no such asset. */
    suspend fun page(id: Long): AssetPage? = assetsRead.asset(id)?.let(::assetPage)

    suspend fun add(
        code: String,
        name: String,
        kind: AssetKind,
    ): SaveOutcome<Preview> {
        val identifier =
            if (kind == AssetKind.CURRENCY) AssetIdentifier.CurrencyCode(code.trim()) else AssetIdentifier.Ticker(code.trim())
        val facts = listOf(TypedFact.AssetId(identifier), TypedFact.Kind(kind))
        return save(Edit.Create(EntityKind.ASSET, name.trim().ifEmpty { code.trim() }, facts))
    }

    /** The asset shown as [code], to open what was just added. */
    suspend fun named(code: String): Long? =
        assetsRead
            .assetsHeld()
            .lastOrNull { held -> held.asset.symbol.equals(code.trim(), ignoreCase = true) }
            ?.asset
            ?.id

    suspend fun setKind(
        asset: Long,
        kind: AssetKind,
    ): SaveOutcome<Preview> = addFact(asset, TypedFact.Kind(kind))

    suspend fun setDecimals(
        asset: Long,
        decimals: Int,
    ): SaveOutcome<Preview> = addFact(asset, TypedFact.Decimals(decimals))

    suspend fun showAs(
        asset: Long,
        symbol: Symbol,
    ): SaveOutcome<Preview> = save(Edit.ShowAs(asset, symbol.type, symbol.value))

    /** Those that [asset] can be merged with. */
    suspend fun others(asset: Long): List<Option> =
        assetsRead
            .assetsHeld()
            .filter { it.asset.id != asset }
            .map { Option(it.asset.id, it.asset.symbol, it.asset.name) }
            .sortedBy { it.name.lowercase() }

    /** Merges [other] into [asset], after saying what moves. */
    suspend fun merge(
        asset: Long,
        other: Long,
    ): SaveOutcome<Preview> {
        val kept = assetsRead.asset(asset)?.symbol.orEmpty()
        val note =
            assetsRead.asset(other)?.let { gone ->
                val held = gone.holdings.map { it.account.name }
                val where = if (held.isEmpty()) "no account of ours" else held.joinToString()
                "${gone.symbol} is held by $where. Its amounts, names and codes move here. This can be undone on the page of $kept."
            }
        return saving.preview("Merge", request(Edit.Merge(other, asset)), note.orEmpty())
    }
}
