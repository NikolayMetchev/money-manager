package com.moneymanager.pages.setup

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.Edit
import com.moneymanager.core.engine.EntityKind
import com.moneymanager.core.engine.TypedFact
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.AssetKind
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.pages.accounts.Saving
import com.moneymanager.pages.accounts.counted
import com.moneymanager.pages.parts.Outcome

/** The list of assets and the page of each. */
class AssetPages internal constructor(
    database: MoneyManagerDatabase,
    stamp: () -> ChangeStamp,
) : EntityPages(
        Saving(database) { "They were exchanged for each other in ${counted(it.toLong(), "payment")}, so they can't be one." },
        stamp,
    ) {
    private val queries = SetupQueries(database)

    suspend fun list(): List<AssetGroup> = assetGroups(queries.assetsHeld(), queries.defaults().currency)

    /** Null if there is no such asset. */
    suspend fun page(id: Long): AssetPage? = queries.asset(id)?.let(::assetPage)

    suspend fun add(
        code: String,
        name: String,
        kind: AssetKind,
    ): Outcome {
        val identifier =
            if (kind == AssetKind.CURRENCY) AssetIdentifier.CurrencyCode(code.trim()) else AssetIdentifier.Ticker(code.trim())
        val facts = listOf(TypedFact.AssetId(identifier), TypedFact.Kind(kind))
        return save(Edit.Create(EntityKind.ASSET, name.trim().ifEmpty { code.trim() }, facts))
    }

    /** The asset shown as [code], to open what was just added. */
    suspend fun named(code: String): Long? =
        queries
            .assetsHeld()
            .lastOrNull { held -> held.asset.symbol.equals(code.trim(), ignoreCase = true) }
            ?.asset
            ?.id

    suspend fun setKind(
        asset: Long,
        kind: AssetKind,
    ): Outcome = addFact(asset, TypedFact.Kind(kind))

    suspend fun setDecimals(
        asset: Long,
        decimals: Int,
    ): Outcome = addFact(asset, TypedFact.Decimals(decimals))

    suspend fun showAs(
        asset: Long,
        symbol: Symbol,
    ): Outcome = save(Edit.ShowAs(asset, symbol.type, symbol.value))

    /** Those that [asset] can be merged with. */
    suspend fun others(asset: Long): List<Option> =
        queries
            .assetsHeld()
            .filter { it.asset.id != asset }
            .map { Option(it.asset.id, it.asset.symbol, it.asset.name) }
            .sortedBy { it.name.lowercase() }

    /** Merges [other] into [asset], after saying what moves. */
    suspend fun merge(
        asset: Long,
        other: Long,
    ): Outcome {
        val note =
            queries.asset(other)?.let { gone ->
                val held = gone.holdings.map { it.account.name }
                val where = if (held.isEmpty()) "no account of ours" else held.joinToString()
                "${gone.symbol} is held by $where. Its amounts, names and codes move here. This can be undone on this page."
            }
        return saving.preview("Merge", request(Edit.Merge(other, asset)), note.orEmpty())
    }
}
