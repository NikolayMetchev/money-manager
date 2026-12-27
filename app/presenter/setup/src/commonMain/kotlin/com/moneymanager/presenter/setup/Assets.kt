package com.moneymanager.presenter.setup

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetKind
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.Amount
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.domain.model.setup.AssetDetail
import com.moneymanager.domain.model.setup.AssetHeld
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.accounts.dayText
import com.moneymanager.presenter.accounts.written
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.matchesQuery
import com.moneymanager.presenter.why.according
import com.moneymanager.presenter.why.sourcesOf

data class AssetRow(
    val id: Long,
    val symbol: String,
    val name: String,
    val held: Figure,
    /** Every name and code, to find it by. */
    val words: List<String>,
) {
    fun matches(query: String): Boolean = matchesQuery(query, symbol, name, *words.toTypedArray())
}

data class AssetGroup(
    val title: String,
    val rows: List<AssetRow>,
)

/** The kinds in the order they are listed, with what their group is called. An asset of no kind is "Other". */
private val KINDS =
    listOf(
        AssetKind.CURRENCY to "Currencies",
        AssetKind.CRYPTO to "Crypto",
        AssetKind.SECURITY to "Securities",
        AssetKind.PROPERTY to "Property",
    )

val AssetKind.label: String
    get() =
        when (this) {
            AssetKind.CURRENCY -> "Currency"
            AssetKind.CRYPTO -> "Crypto"
            AssetKind.SECURITY -> "Security"
            AssetKind.PROPERTY -> "Property"
        }

private fun AssetHeld.name(): AssetName = AssetName(AssetKey.Linked(asset.id), asset.symbol, asset.kind, asset.decimals?.toInt())

internal fun assetGroups(
    assets: List<AssetHeld>,
    defaultCurrency: String?,
): List<AssetGroup> {
    val rows =
        assets.map { held ->
            held.asset.kind to
                AssetRow(
                    held.asset.id,
                    held.asset.symbol,
                    held.asset.name,
                    written(held.held, held.name()),
                    held.asset.identifiers.map { it.value },
                )
        }

    fun group(
        title: String,
        inGroup: List<Pair<String?, AssetRow>>,
    ) = AssetGroup(
        title,
        inGroup.map { it.second }.sortedWith(compareBy({ it.symbol != defaultCurrency }, { it.symbol.lowercase() })),
    ).takeIf { inGroup.isNotEmpty() }
    return KINDS.mapNotNull { [kind, title] -> group(title, rows.filter { it.first == kind.name }) } +
        listOfNotNull(group("Other", rows.filter { row -> KINDS.none { it.first.name == row.first } }))
}

data class Holding(
    val account: String,
    val owners: String,
    val amount: Figure,
    val ref: PageRef,
)

/** An identifier of an asset that it can be shown by. */
data class Symbol(
    val type: String,
    val value: String,
)

data class AssetPage(
    val id: Long,
    val symbol: String,
    val name: String,
    val kind: AssetKind?,
    val decimals: Int?,
    val held: Figure,
    val verdict: String?,
    val holdings: List<Holding>,
    /** Those that held it and now have none. */
    val emptied: List<Holding>,
    /** Every name and code, with who says it. */
    val names: List<NameLine>,
    val symbols: List<Symbol>,
    /** Who says the name it has. */
    val why: List<NameLine>,
    val details: List<DetailLine>,
    val merged: List<MergedLine>,
    val deletable: Boolean,
)

/** The fact that a code is, so that taking it away finds it. */
internal fun codeFact(
    type: String,
    value: String,
): TypedFact =
    TypedFact.AssetId(
        when (type) {
            "Currency code" -> AssetIdentifier.CurrencyCode(value)
            "Ticker" -> AssetIdentifier.Ticker(value)
            else -> AssetIdentifier.Other(type, value)
        },
    )

internal fun assetPage(detail: AssetDetail): AssetPage {
    val asset = AssetName(AssetKey.Linked(detail.id), detail.symbol, detail.kind, detail.decimals?.toInt())
    val balances =
        detail.holdings.map { entry ->
            val amount = entry.balances.fold(BigDecimal.ZERO) { sum, one: Amount -> sum + one.value }
            val id = (entry.account.key as AccountKey.Linked).id
            amount to
                Holding(
                    entry.account.name,
                    entry.owners.joinToString(" and ") { it.name },
                    written(amount, asset),
                    AccountRef(id),
                )
        }
    val [emptied, holding] = balances.partition { it.first.compareTo(BigDecimal.ZERO) == 0 }
    return AssetPage(
        detail.id,
        detail.symbol,
        detail.name,
        detail.kind?.let { AssetKind.valueOf(it) },
        detail.decimals?.toInt(),
        written(balances.fold(BigDecimal.ZERO) { sum, one -> sum + one.first }, asset),
        "Nothing says what kind it is".takeIf { detail.kind == null },
        holding.map { it.second },
        emptied.map { it.second },
        detail.names.map { NameLine(it.name, "Name", according(it.said), TypedFact.Name(it.name), sourcesOf(it.said)) } +
            detail.codes.map {
                NameLine(it.value, it.type, according(it.said), codeFact(it.type, it.value), sourcesOf(it.said))
            },
        detail.codes.map { Symbol(it.type, it.value) },
        listOf(NameLine(detail.name, "Name", according(detail.shownName), null, sourcesOf(detail.shownName))),
        detail.details.map { DetailLine(it.type, it.value) },
        detail.merged.map { MergedLine(it.name, "Merged on ${dayText(it.at.take(DAY_LENGTH))}", it.decision) },
        detail.deletable,
    )
}
