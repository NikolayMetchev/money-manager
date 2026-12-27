package com.moneymanager.tools.strategycatalog

import com.moneymanager.domain.model.AssetKind
import com.moneymanager.tools.cryptodataset.CryptoDatasetEntry

/** A currency or a coin of the list, and the other codes and names it goes by. */
internal data class ListedAsset(
    val code: String,
    val name: String,
    val kind: AssetKind,
    val fractionDigits: Int? = null,
    val aliases: Set<String> = emptySet(),
)

/**
 * The catalog's asset list: every ISO 4217 currency and the crypto dataset's coins, each with its aliases. A row that is
 * an alias isn't an asset, and an alias can name a currency (Kraken's `ZUSD`), joining that currency's own aliases. A
 * coin sharing an ISO code is left out, as an import reads that code as the currency.
 */
internal fun assetListExport(
    rows: List<CryptoDatasetEntry>,
    currencies: List<ListedAsset>,
): List<ListedAsset> {
    val aliases = rows.filter { it.aliasOf != null }.groupBy({ requireNotNull(it.aliasOf) }, { it.symbol })
    val coins = rows.filter { it.aliasOf == null }
    val currencyCodes = currencies.mapTo(mutableSetOf()) { it.code }
    val coinCodes = coins.mapTo(mutableSetOf()) { it.symbol }
    aliases.keys.forEach { target ->
        require(target in coinCodes || target in currencyCodes) { "The alias target $target is neither a coin nor a currency" }
    }
    val currencyEntries = currencies.map { it.copy(aliases = it.aliases + aliases[it.code].orEmpty()) }
    val coinEntries =
        coins.filter { it.symbol !in currencyCodes }.map {
            ListedAsset(it.symbol, it.name, AssetKind.CRYPTO, aliases = aliases[it.symbol].orEmpty().toSet())
        }
    return currencyEntries + coinEntries
}
