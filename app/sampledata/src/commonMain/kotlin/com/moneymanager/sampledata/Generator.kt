package com.moneymanager.sampledata

import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.importengineapi.DedupePolicy
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.getOrCreateAttributeTypes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlin.random.Random

// Transfers are written one chunk per database transaction so the engine reports fine-grained progress
// instead of freezing on one giant transaction for the hundreds of thousands of rows this generates.
private const val SAMPLE_IMPORT_BATCH_SIZE = 5000

// An order and its fills must be imported together (the engine resolves the fills' keys), so this is a
// count of orders rather than of rows.
private const val ORDER_IMPORT_CHUNK_SIZE = 10

/**
 * Generates sample data through the central [ImportEngine] — the sole DB writer — so every entity is
 * created exactly the way a real import creates it (with `Source.SampleGenerator` provenance).
 *
 * The batches deliberately populate the whole [ImportBatch] surface that a real import can produce:
 * categories, people, accounts, ownerships, crypto assets, transfers (plain, fee-bearing,
 * pass-through chains, conversion pairs, excluded, unique-keyed, fiat and crypto denominated),
 * trades, and exchange orders (fully filled, partially filled and unfilled).
 */
suspend fun generateSampleData(
    currencyRepository: CurrencyReadRepository,
    importEngine: ImportEngine,
    maintenance: Maintenance,
    progressFlow: MutableStateFlow<GenerationProgress>,
    size: DataSize = DataSize.LARGE,
    random: Random = Random.Default,
) {
    val sampleSource = Source.SampleGenerator

    progressFlow.emit(GenerationProgress(size = size, currentOperation = "Fetching currencies..."))

    val currencies = selectCurrencies(currencyRepository)

    // Step 1: categories. Children need their parent's real id, so parents go in first.
    val categoryHierarchy = generateCategoryHierarchy()
    progressFlow.emit(GenerationProgress(size = size, currentOperation = "Creating categories..."))
    val categoryIds = createCategories(importEngine, categoryHierarchy, sampleSource)

    // Step 2: crypto assets, so their ids are available to denominate crypto transfers and trades.
    progressFlow.emit(
        GenerationProgress(size = size, currentOperation = "Creating crypto assets..."),
    )
    val cryptoAssets = createCryptoAssets(importEngine, sampleSource)

    val accounts = AccountPlan(size)
    val baseProgress =
        GenerationProgress(size = size, totalAccounts = accounts.totalAccounts)

    // Step 3: people, accounts, ownerships.
    progressFlow.emit(baseProgress.copy(currentOperation = "Preparing accounts..."))

    val peopleIntents = buildPeopleIntents(sampleSource)
    val accountIntents = accounts.intents(random, categoryIds, sampleSource)
    val ownershipIntents = buildOwnershipIntents(accounts.allKeys, peopleIntents, random, sampleSource)

    // Step 4: attribute types (no engine creation path; resolved up front like real importers do).
    progressFlow.emit(baseProgress.copy(currentOperation = "Creating attribute types..."))
    val attributeTypeIdsByName = importEngine.getOrCreateAttributeTypes(ATTRIBUTE_TYPE_NAMES)
    val attributeTypeIds = ATTRIBUTE_TYPE_NAMES.map { attributeTypeIdsByName.getValue(it) }

    // Step 5: transfers.
    val transactionCounts = List(size.accountCount) { size.transactionCount(it, random) }
    val totalExpectedTransactions =
        transactionCounts.sum() + size.cryptoTransferCount + size.passThroughCount + size.conversionPairCount * 3
    progressFlow.emit(
        baseProgress.copy(
            totalTransactions = totalExpectedTransactions,
            currentOperation = "Generating transactions...",
        ),
    )

    val transfers =
        TransferBuilder(
            random = random,
            size = size,
            accounts = accounts,
            currencies = currencies,
            cryptoAssets = cryptoAssets,
            attributeTypeIds = attributeTypeIds,
            source = sampleSource,
        ).build(transactionCounts)

    // Step 6: hand the whole batch to the import engine — the single writer for accounts, people,
    // ownerships and transfers. No deduplication: every generated transfer is imported.
    val result =
        importEngine.import(
            batch =
                ImportBatch(
                    transfers = transfers,
                    dedupePolicy = DedupePolicy.None,
                    accountsToCreate = accountIntents,
                    peopleToCreate = peopleIntents,
                    ownerships = ownershipIntents,
                    relationshipTypeNames = listOf(CONVERSION_RELATIONSHIP_TYPE_NAME),
                ),
            onProgress = { progress ->
                val processed = progress.processed
                progressFlow.emit(
                    baseProgress.copy(
                        // Accounts are created before the transfer-write phase, so by the time the engine
                        // reports processed counts every account exists.
                        accountsCreated = if (processed != null) accounts.totalAccounts else 0,
                        transactionsCreated = processed ?: 0,
                        totalTransactions = progress.total ?: totalExpectedTransactions,
                        currentOperation =
                            if (processed != null) {
                                "Created $processed/${progress.total} transactions..."
                            } else {
                                progress.detail
                            },
                    ),
                )
            },
            batchSize = SAMPLE_IMPORT_BATCH_SIZE,
        )

    val transfersProgress =
        baseProgress.copy(
            accountsCreated = accounts.totalAccounts,
            transactionsCreated = result.transfersImported,
            totalTransactions = totalExpectedTransactions,
        )

    // Step 7: trades and orders. Both reference real account ids, so they can only be built once the
    // accounts of the previous batch exist.
    val exchangeAccountIds = accounts.exchangeKeys.map { result.createdAccountIds.getValue(it) }
    val [trades, orders] = buildTradesAndOrders(random, size, exchangeAccountIds, currencies, cryptoAssets, sampleSource)

    val tradesProgress = transfersProgress.copy(totalTrades = trades.size, totalOrders = orders.size)
    progressFlow.emit(tradesProgress.copy(currentOperation = "Creating trades and orders..."))

    // Imported a chunk of orders at a time (each with its own fills, which an order must be batched
    // with) so this phase reports progress instead of leaving the dialog pinned while it runs.
    val tradesByKey = trades.associateBy { it.key }
    var tradesCreated = 0
    var ordersCreated = 0
    for (orderChunk in orders.chunked(ORDER_IMPORT_CHUNK_SIZE)) {
        val chunkTrades = orderChunk.flatMap { order -> order.tradeKeys.map { tradesByKey.getValue(it) } }
        importEngine.import(ImportBatch(trades = chunkTrades, orders = orderChunk))
        tradesCreated += chunkTrades.size
        ordersCreated += orderChunk.size
        progressFlow.emit(
            tradesProgress.copy(
                tradesCreated = tradesCreated,
                ordersCreated = ordersCreated,
                currentOperation = "Created $ordersCreated/${orders.size} orders with $tradesCreated/${trades.size} fills...",
            ),
        )
    }

    val refreshProgress =
        tradesProgress.copy(
            tradesCreated = trades.size,
            ordersCreated = orders.size,
        )
    progressFlow.emit(refreshProgress.copy(currentOperation = "Refreshing balances (this takes a moment)..."))
    maintenance.refreshMaterializedViews()

    progressFlow.emit(refreshProgress.copy(refreshed = true, currentOperation = "Sample data generation complete!"))
}

private suspend fun selectCurrencies(currencyRepository: CurrencyReadRepository): List<Currency> {
    val allCurrencies = currencyRepository.getAllCurrencies().first()
    check(allCurrencies.isNotEmpty()) { "No currencies found in database. Please create currencies first." }

    // Deliberately spans 0-decimal (JPY, KRW), 2-decimal and 3-decimal (BHD, KWD) currencies so the
    // generated data exercises every scale factor.
    val popularCurrencyCodes =
        listOf(
            "USD",
            "EUR",
            "GBP",
            "JPY",
            "CAD",
            "AUD",
            "CHF",
            "CNY",
            "INR",
            "MXN",
            "BRL",
            "KRW",
            "SGD",
            "NZD",
            "SEK",
            "NOK",
            "DKK",
            "PLN",
            "BHD",
            "KWD",
        )
    val selected =
        allCurrencies
            .filter { it.code in popularCurrencyCodes }
            .ifEmpty { allCurrencies.take(20) }

    check(selected.isNotEmpty()) { "No currencies available for sample data generation." }
    return selected
}
