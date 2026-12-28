package com.moneymanager.tools.strategycatalog

import com.moneymanager.domain.model.AssetKind
import java.util.Locale
import java.util.Currency as JavaCurrency

/**
 * The ISO 4217 list as this JDK reports it: the currencies of the catalog's asset list. Names are English so the list is the same
 * whatever locale the build runs under. A code with no minor unit (gold, SDR, testing codes: -1 to the JDK) has no
 * fraction digits. Each code carries its [currencyNameAliases].
 */
internal fun jdkIsoCurrencies(): List<ListedAsset> =
    JavaCurrency
        .getAvailableCurrencies()
        .map {
            ListedAsset(
                code = it.currencyCode,
                name = it.getDisplayName(Locale.ENGLISH),
                kind = AssetKind.CURRENCY,
                fractionDigits = it.defaultFractionDigits.takeIf { d -> d >= 0 },
                aliases = currencyNameAliases[it.currencyCode].orEmpty(),
            )
        }.sortedBy { it.code }

/**
 * Names statements write a currency as that differ from the JDK's English name. An asset's own name already
 * resolves (Barclaycard's `EURO`, `US DOLLAR`), so only the others are listed: ISO 4217's own wording, and
 * Barclaycard's dotted `U.S. DOLLAR`.
 */
internal val currencyNameAliases: Map<String, Set<String>> =
    mapOf(
        "GBP" to setOf("POUND STERLING"),
        "USD" to setOf("U.S. DOLLAR"),
    )
