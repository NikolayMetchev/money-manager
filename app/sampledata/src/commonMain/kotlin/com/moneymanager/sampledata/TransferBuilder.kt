package com.moneymanager.sampledata

import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.CryptoAsset
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.NewAttribute
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.BatchRelationship
import com.moneymanager.importengineapi.ImportFee
import com.moneymanager.importengineapi.ImportPassThrough
import com.moneymanager.importengineapi.ImportRowKey
import com.moneymanager.importengineapi.ImportTransfer
import kotlin.random.Random
import kotlin.time.Instant

private const val ATTRIBUTE_COUNT_UPPER_BOUND = 4
private const val MAX_TRANSACTION_FEE = 5L

internal const val CONVERSION_RELATIONSHIP_TYPE_NAME = "conversion"

internal val ATTRIBUTE_TYPE_NAMES =
    listOf(
        "Reference Number",
        "Merchant ID",
        "Order ID",
        "Invoice Number",
        "Receipt Number",
        "Confirmation Code",
        "Transaction Code",
        "Check Number",
    )

internal class TransferBuilder(
    private val random: Random,
    private val size: DataSize,
    private val accounts: AccountPlan,
    private val currencies: List<Currency>,
    private val cryptoAssets: List<CryptoAsset>,
    private val attributeTypeIds: List<AttributeTypeId>,
    private val source: Source,
) {
    private val startDate = Instant.parse("2015-01-01T00:00:00Z")
    private val endDate = Instant.parse("2025-12-31T23:59:59Z")
    private val dateRangeMillis = endDate.toEpochMilliseconds() - startDate.toEpochMilliseconds()
    private var rowIndex = 0L

    fun build(transactionCounts: List<Int>): List<ImportTransfer> =
        buildList {
            addAll(plainTransfers(transactionCounts))
            addAll(cryptoTransfers())
            addAll(passThroughTransfers())
            addAll(conversionTransfers())
        }

    /** Row keys deliberately alternate across the producer kinds so provenance covers each. */
    private fun nextRowKey(): ImportRowKey {
        val index = rowIndex++
        return if (index % 2 == 0L) ImportRowKey.CsvRow(index) else ImportRowKey.Manual(index)
    }

    private fun randomTimestamp(): Instant =
        Instant.fromEpochMilliseconds(startDate.toEpochMilliseconds() + random.nextLong(dateRangeMillis))

    private fun randomAttributes(): List<NewAttribute> =
        if (random.nextBoolean()) {
            attributeTypeIds.shuffled(random).take(random.nextInt(1, ATTRIBUTE_COUNT_UPPER_BOUND)).map { typeId ->
                NewAttribute(typeId, generateAttributeValue(random))
            }
        } else {
            emptyList()
        }

    private fun plainTransfers(transactionCounts: List<Int>): List<ImportTransfer> {
        val keys = accounts.genericKeys
        val transfers = ArrayList<ImportTransfer>(transactionCounts.sum())
        for (accountIndex in keys.indices) {
            repeat(transactionCounts[accountIndex]) { transferIndex ->
                var targetIndex = random.nextInt(keys.size - 1)
                if (targetIndex >= accountIndex) targetIndex++

                val currency = currencies.random(random)
                val amount = randomMoney(random, currency, 1, 10_000)
                val rowKey = nextRowKey()

                transfers.add(
                    ImportTransfer(
                        rowKey = rowKey,
                        fromAccount = AccountRef.Local(keys[accountIndex]),
                        toAccount = AccountRef.Local(keys[targetIndex]),
                        source = source,
                        timestamp = randomTimestamp(),
                        description = generateTransactionDescription(random),
                        amount = amount,
                        attributes = randomAttributes(),
                        // A slice of rows carries a bank fee, an importer-style unique key, or is kept
                        // out of balances — the corner cases the transactions UI has to render.
                        fee =
                            if (transferIndex % 17 == 0) {
                                ImportFee(
                                    source = AccountRef.Local(keys[accountIndex]),
                                    target = AccountRef.Local(accounts.feeKey),
                                    amount = randomMoney(random, currency, 1, MAX_TRANSACTION_FEE),
                                    description = "Transaction fee",
                                    relationshipTypeId = RelationshipTypeId(WellKnownIds.FEE_RELATIONSHIP_TYPE_ID),
                                    rowKey = rowKey,
                                )
                            } else {
                                null
                            },
                        uniqueKey =
                            if (transferIndex % 11 == 0) {
                                mapOf("Transaction Code" to "TXN-$accountIndex-$transferIndex")
                            } else {
                                null
                            },
                        excludedFromBalances = transferIndex % 23 == 0,
                    ),
                )
            }
        }
        return transfers
    }

    /** Crypto moves between an exchange account and a wallet, denominated in a crypto asset. */
    private fun cryptoTransfers(): List<ImportTransfer> =
        List(size.cryptoTransferCount) {
            val exchange = accounts.exchangeKeys.random(random)
            val wallet = accounts.walletKeys.random(random)
            val asset = cryptoAssets.random(random)
            val withdrawal = random.nextBoolean()
            ImportTransfer(
                rowKey = nextRowKey(),
                fromAccount = AccountRef.Local(if (withdrawal) exchange else wallet),
                toAccount = AccountRef.Local(if (withdrawal) wallet else exchange),
                source = source,
                timestamp = randomTimestamp(),
                description = if (withdrawal) "Withdraw ${asset.code}" else "Deposit ${asset.code}",
                amount = randomMoney(random, asset, 0, 2),
                attributes = randomAttributes(),
            )
        }

    /**
     * Charges routed through conduit accounts: a single-hop chain (card → Curve → merchant), a
     * multi-hop one (card → Curve → PayPal → merchant) and refunds coming back the other way.
     */
    private fun passThroughTransfers(): List<ImportTransfer> =
        List(size.passThroughCount) { index ->
            val card = accounts.genericKeys.random(random)
            val merchant = accounts.merchantKeys.random(random)
            val multiHop = index % 3 == 0
            val incoming = index % 5 == 0
            val conduits = if (multiHop) accounts.conduitKeys else listOf(accounts.conduitKeys.first())
            val currency = currencies.random(random)
            val amount = randomMoney(random, currency, 1, 500)
            val rowKey = nextRowKey()
            val merchantName = MERCHANT_ACCOUNT_NAMES[accounts.merchantKeys.indexOf(merchant)]

            ImportTransfer(
                rowKey = rowKey,
                // The funding leg: card → first conduit, or first conduit → card for a refund.
                fromAccount = AccountRef.Local(if (incoming) conduits.first() else card),
                toAccount = AccountRef.Local(if (incoming) card else conduits.first()),
                source = source,
                timestamp = randomTimestamp(),
                description = if (incoming) "Refund from $merchantName" else "Card payment to $merchantName",
                amount = amount,
                passThrough =
                    ImportPassThrough(
                        conduits = conduits.map { AccountRef.Local(it) },
                        merchantTarget = AccountRef.Local(merchant),
                        amount = amount,
                        spendDescriptions = conduits.indices.map { merchantName },
                        relationshipTypeId = RelationshipTypeId(WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID),
                        rowKey = rowKey,
                        incoming = incoming,
                    ),
            )
        }

    /**
     * A conversion (e.g. a crypto.com wallet swap): several debits into a shared conversion account
     * and one credit out of it, linked by an in-batch `conversion` relationship.
     */
    private fun conversionTransfers(): List<ImportTransfer> =
        List(size.conversionPairCount) {
            val wallet = accounts.exchangeKeys.random(random)
            val timestamp = randomTimestamp()
            val debitAssets = cryptoAssets.shuffled(random).take(2)
            val creditAsset = cryptoAssets.random(random)

            val debits =
                debitAssets.map { asset ->
                    ImportTransfer(
                        rowKey = nextRowKey(),
                        fromAccount = AccountRef.Local(wallet),
                        toAccount = AccountRef.Local(accounts.conversionKey),
                        source = source,
                        timestamp = timestamp,
                        description = "Convert ${asset.code}",
                        amount = randomMoney(random, asset, 0, 1),
                    )
                }
            val credit =
                ImportTransfer(
                    rowKey = nextRowKey(),
                    fromAccount = AccountRef.Local(accounts.conversionKey),
                    toAccount = AccountRef.Local(wallet),
                    source = source,
                    timestamp = timestamp,
                    description = "Converted to ${creditAsset.code}",
                    amount = randomMoney(random, creditAsset, 0, 1),
                    batchRelationships =
                        debits.map { debit ->
                            BatchRelationship(
                                relatedRowKey = requireNotNull(debit.rowKey),
                                typeName = CONVERSION_RELATIONSHIP_TYPE_NAME,
                            )
                        },
                )
            debits + credit
        }.flatten()
}

private fun generateAttributeValue(random: Random): String {
    val prefixes = listOf("REF", "ORD", "INV", "TXN", "CHK", "REC", "CNF", "MID")
    val prefix = prefixes.random(random)
    val number = random.nextInt(100000, 999999)
    return "$prefix-$number"
}

private fun generateTransactionDescription(random: Random): String {
    val descriptions =
        listOf(
            // Income
            "Salary deposit",
            "Freelance payment",
            "Dividend income",
            "Interest earned",
            "Bonus payment",
            "Refund received",
            "Gift received",
            "Cashback reward",
            // Expenses
            "Grocery shopping",
            "Restaurant bill",
            "Gas station",
            "Online shopping",
            "Utility bill",
            "Rent payment",
            "Mortgage payment",
            "Insurance premium",
            "Phone bill",
            "Internet bill",
            "Gym membership",
            "Subscription service",
            "Coffee shop",
            "Taxi fare",
            "Public transport",
            "Parking fee",
            "Medical expense",
            "Pharmacy purchase",
            "Book purchase",
            "Movie ticket",
            "Concert ticket",
            "Hotel booking",
            "Flight ticket",
            "Car maintenance",
            "Home repair",
            "Clothing purchase",
            "Electronics purchase",
            "Gift purchase",
            "Charity donation",
            "ATM withdrawal",
            // Transfers
            "Transfer to savings",
            "Transfer from savings",
            "Account rebalancing",
            "Fund allocation",
            "Investment transfer",
            "Emergency fund deposit",
            "Budget allocation",
        )

    return descriptions.random(random)
}
