package com.moneymanager.cli

import com.github.ajalt.clikt.core.ParameterHolder
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.parameters.options.convert
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountRef
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetRef
import com.moneymanager.domain.model.accounts.NameMatch
import com.moneymanager.domain.model.accounts.OwnerRef
import com.moneymanager.domain.model.accounts.UnresolvedReferenceException

// The options that commands share. Each only parses; what a value matches is app/query' call, so every front end agrees.

internal fun ParameterHolder.ownerOption() =
    option("--owner", metavar = "NAME|ID", help = "Only accounts owned by this person (full name, any case, or id); repeatable")
        .convert { value -> value.toLongOrNull()?.let { OwnerRef.Id(it) } ?: OwnerRef.Name(value) }
        .multiple()

internal fun ParameterHolder.accountNameOption() =
    option("--account", metavar = "REGEX", help = "Only accounts whose name matches this regular expression (any case)")
        .convert { nameMatch(it) }

/** One account: an id, or a regular expression that must match exactly one account's name. */
internal fun ParameterHolder.accountRefOption() =
    option("--account", metavar = "REGEX|ID", help = "The account: its id, or a regular expression matching one account's name")
        .convert { value -> value.toLongOrNull()?.let { AccountRef.Key(AccountKey.Linked(it)) } ?: AccountRef.Name(nameMatch(value)) }

/** An asset by symbol, or by id where several share one. */
internal fun assetRef(value: String): AssetRef = value.toLongOrNull()?.let { AssetRef.Key(AssetKey.Linked(it)) } ?: AssetRef.Symbol(value)

internal fun ParameterHolder.assetsOption() =
    option("--asset", metavar = "SYMBOL|ID", help = "Only this asset, e.g. GBP or BTC; repeatable").convert { assetRef(it) }.multiple()

internal fun ParameterHolder.includeComparisonOption() =
    option("--include-comparison", help = "Also show the accounts that comparison sources keep (e.g. Koinly's)").flag()

private fun nameMatch(value: String): NameMatch =
    try {
        NameMatch.Pattern(value)
    } catch (expectedInvalid: IllegalArgumentException) {
        throw UsageError("'$value' isn't a valid regular expression: ${expectedInvalid.message}")
    }

/** Runs [block], turning a name that matches nobody, or several, into a usage error that lists the candidates. */
internal inline fun <T> resolvingNames(block: () -> T): T =
    try {
        block()
    } catch (expectedUnresolved: UnresolvedReferenceException) {
        throw UsageError(expectedUnresolved.message)
    }
