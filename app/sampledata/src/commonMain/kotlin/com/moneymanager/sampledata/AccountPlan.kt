package com.moneymanager.sampledata

import com.moneymanager.domain.model.Source
import com.moneymanager.importengineapi.AccountMatchKey
import com.moneymanager.importengineapi.ImportAccountIntent
import com.moneymanager.importengineapi.LocalAccountKey
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

private const val MAX_ACCOUNT_AGE_DAYS = 3650
private const val NAMES_PER_NUMBER = 10

// Named accounts that exist so the batch can exercise the features that need dedicated counterparties.
internal val EXCHANGE_ACCOUNT_NAMES = listOf("Crypto.com Exchange", "Kraken Spot", "Binance Spot")
internal val WALLET_ACCOUNT_NAMES = listOf("Ledger Cold Wallet", "MetaMask Wallet")
internal val CONDUIT_ACCOUNT_NAMES = listOf("Curve", "PayPal")
internal val MERCHANT_ACCOUNT_NAMES = listOf("Tesco", "Amazon", "Uber", "Steam", "Apple")
private const val CONVERSION_ACCOUNT_NAME = "Crypto.com Conversion"
private const val FEE_ACCOUNT_NAME = "Bank Fees"

/** The accounts of the batch: the generic ones plus the named ones each feature needs. */
internal class AccountPlan(
    size: DataSize,
) {
    val genericNames = generateAccountNames(size.accountCount)
    val genericKeys = genericNames.indices.map { LocalAccountKey("acct-$it") }
    val exchangeKeys = EXCHANGE_ACCOUNT_NAMES.indices.map { LocalAccountKey("exchange-$it") }
    val walletKeys = WALLET_ACCOUNT_NAMES.indices.map { LocalAccountKey("wallet-$it") }
    val conduitKeys = CONDUIT_ACCOUNT_NAMES.indices.map { LocalAccountKey("conduit-$it") }
    val merchantKeys = MERCHANT_ACCOUNT_NAMES.indices.map { LocalAccountKey("merchant-$it") }
    val conversionKey = LocalAccountKey("conversion")
    val feeKey = LocalAccountKey("fees")

    private val namesByKey: Map<LocalAccountKey, String> =
        buildMap {
            genericKeys.forEachIndexed { index, key -> put(key, genericNames[index]) }
            exchangeKeys.forEachIndexed { index, key -> put(key, EXCHANGE_ACCOUNT_NAMES[index]) }
            walletKeys.forEachIndexed { index, key -> put(key, WALLET_ACCOUNT_NAMES[index]) }
            conduitKeys.forEachIndexed { index, key -> put(key, CONDUIT_ACCOUNT_NAMES[index]) }
            merchantKeys.forEachIndexed { index, key -> put(key, MERCHANT_ACCOUNT_NAMES[index]) }
            put(conversionKey, CONVERSION_ACCOUNT_NAME)
            put(feeKey, FEE_ACCOUNT_NAME)
        }

    val allKeys: List<LocalAccountKey> = namesByKey.keys.toList()
    val totalAccounts: Int get() = allKeys.size

    fun intents(
        random: Random,
        categoryIds: List<Long>,
        source: Source,
    ): List<ImportAccountIntent> {
        val now = Clock.System.now()
        return allKeys.map { key ->
            ImportAccountIntent(
                key = key,
                // The generator always creates fresh accounts; it never reuses existing ones.
                match = AccountMatchKey.AlwaysCreate,
                name = namesByKey.getValue(key),
                openingDate = now.minus(random.nextInt(1, MAX_ACCOUNT_AGE_DAYS).days),
                source = source,
                categoryId = categoryIds.random(random),
            )
        }
    }
}

private fun generateAccountNames(count: Int): List<String> {
    val prefixes =
        listOf(
            "Personal",
            "Business",
            "Savings",
            "Emergency",
            "Investment",
            "Retirement",
            "Travel",
            "Education",
            "Health",
            "Entertainment",
            "Shopping",
            "Food",
            "Transport",
            "Utilities",
            "Mortgage",
            "Rent",
            "Vacation",
            "Hobby",
            "Charity",
            "Gift",
            "Project",
            "Revenue",
            "Expense",
            "Cash",
        )

    val suffixes =
        listOf(
            "Checking",
            "Savings",
            "Account",
            "Fund",
            "Wallet",
            "Reserve",
            "Portfolio",
            "Budget",
            "Stash",
            "Pool",
            "Treasury",
            "Vault",
        )

    val names = mutableListOf<String>()
    var index = 0
    while (names.size < count) {
        val prefix = prefixes.random()
        val suffix = suffixes.random()
        if (index < count / 2) {
            val name = "$prefix $suffix"
            if (!names.contains(name)) {
                names.add(name)
            }
        } else {
            // Second half: add numbers to ensure uniqueness
            names.add("$prefix $suffix ${(names.size / NAMES_PER_NUMBER) + 1}")
        }
        index++
    }

    return names.take(count)
}
