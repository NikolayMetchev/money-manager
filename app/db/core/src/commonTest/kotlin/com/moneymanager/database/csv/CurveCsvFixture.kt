package com.moneymanager.database.csv

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.csvimporter.AttributeAccountMatcher
import com.moneymanager.csvimporter.BulkApplyResult
import com.moneymanager.csvimporter.BulkReimportResult
import com.moneymanager.csvimporter.applyFundingReferenceMoves
import com.moneymanager.csvimporter.bulkApplyCsv
import com.moneymanager.csvimporter.findFundingReferences
import com.moneymanager.csvimporter.planFundingReferenceMoves
import com.moneymanager.database.assertBulkProgress
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.tasks.Progress
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.reimportFile
import com.moneymanager.test.database.reimports
import kotlinx.coroutines.flow.first
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration

/**
 * End-to-end test for the Curve CSV import and its interaction with the pass-through pipeline.
 *
 * Curve is a card aggregator, so a Curve payment shows up twice: once on the underlying card's
 * statement as "Crv*<merchant>" (which the pass-through detector expands into a Curve -> merchant
 * spend leg), and once in Curve's own export as a direct Curve -> merchant row. Because the merchant
 * account is derived from the merchant text on BOTH sides, the two representations line up in one of
 * three ways, all exercised here:
 *  - same merchant text  -> the Curve row is a plain (fuzzy) duplicate and is dropped;
 *  - different text mapped to the same account -> cross-source reconciliation keeps it, excluded+linked;
 *  - a foreign-currency row -> no GBP card counterpart, so it imports standalone in its own currency.
 */
internal abstract class CurveCsvFixture : DbTest() {
    override val installBuiltInStrategies: Boolean = true

    protected val now = Clock.System.now()

    protected val maintenance =
        object : Maintenance {
            override suspend fun reindex(): Duration = Duration.ZERO

            override suspend fun vacuum(): Duration = Duration.ZERO

            override suspend fun analyze(): Duration = Duration.ZERO

            override suspend fun refreshMaterializedViews(): Duration = Duration.ZERO

            override suspend fun fullRefreshMaterializedViews(): Duration = Duration.ZERO
        }

    // crypto.com card export headers, reused to produce the underlying "Crv*<merchant>" statement row.
    protected val cardHeaders =
        listOf(
            "Timestamp (UTC)",
            "Transaction Description",
            "Currency",
            "Amount",
            "To Currency",
            "To Amount",
            "Native Currency",
            "Native Amount",
            "Native Amount (in USD)",
            "Transaction Kind",
            "Transaction Hash",
        )

    protected fun cardRow(
        timestamp: String,
        description: String,
        nativeAmount: String,
    ): List<String> = listOf(timestamp, description, "GBP", nativeAmount, "", "", "GBP", nativeAmount, "0.0", "", "")

    protected val curveHeaders =
        listOf(
            "",
            "Created Date",
            "Merchant Name",
            "Funding Card Last 4 Digits",
            "Merchant MCC Code",
            "Txn Currency",
            "Txn Amount",
        )

    protected fun curveRow(
        index: String,
        date: String,
        merchant: String,
        currency: String,
        amount: String,
        fundingCard: String = "7721",
    ): List<String> = listOf(index, date, merchant, fundingCard, "5999", currency, amount)

    protected suspend fun stage(
        fileName: String,
        headers: List<String>,
        rows: List<List<String>>,
    ): CsvImport {
        val id =
            repositories.csvImportRepository.createImport(
                fileName = fileName,
                headers = headers,
                rows = rows,
                fileChecksum = "checksum-$fileName",
                fileLastModified = now,
            )
        return repositories.csvImportRepository.getImport(id).first()!!
    }

    protected suspend fun applyAll(imports: List<CsvImport>): BulkApplyResult {
        val progress = mutableListOf<Progress>()
        val attributeMatchers =
            AttributeAccountMatcher.registry(repositories.accountAttributeRepository.getAll().first())
        val result =
            bulkApplyCsv(
                imports = imports,
                sourceAccountOverride = null,
                strategies = repositories.csvImportStrategyRepository.getAllStrategies().first(),
                currencies = repositories.currencyRepository.getAllCurrencies().first(),
                accountMappingRepository = repositories.accountMappingRepository,
                accountRepository = repositories.accountRepository,
                csvImportRepository = repositories.csvImportRepository,
                maintenance = maintenance,
                importEngine = repositories.importEngine,
                onProgress = { progress += it },
                passThroughAccounts = repositories.passThroughAccountRepository.getAll().first(),
                cryptoRepository = repositories.cryptoRepository,
                attributeAccountMatchers = attributeMatchers,
            )
        assertBulkProgress(progress, imports.size)
        return result
    }

    /** Registers a card last-4 (or space-separated list) on the Crypto.com Card account so Curve rows reconcile to it. */
    protected suspend fun registerCryptoComCard(last4: String) {
        val accounts = repositories.accountRepository.getAllAccounts().first()
        val accountId = accounts.first { it.name == "Crypto.com Card" }.id
        repositories.accountAttributeRepository.insert(
            accountId,
            AttributeTypeId(WellKnownIds.ACCOUNT_CARD_LAST4_ATTR_TYPE_ID),
            last4,
        )
    }

    /** Re-imports an already-imported file (plan + execute), threading the funding-card index. */
    protected suspend fun reimport(
        importId: CsvImportId,
        strategyName: String = "Curve CSV",
    ) {
        val current = repositories.csvImportRepository.getImport(importId).first()!!
        val strategy =
            repositories.csvImportStrategyRepository
                .getAllStrategies()
                .first()
                .first { it.name == strategyName }
        repositories.reimports(maintenance).reimportFile(current.id, strategy = strategy)
    }

    protected suspend fun transfersBetween(
        sourceName: String,
        targetName: String,
    ): List<Transfer> {
        val accounts = repositories.accountRepository.getAllAccounts().first()
        val sourceId = accounts.firstOrNull { it.name == sourceName }?.id ?: return emptyList()
        val targetId = accounts.firstOrNull { it.name == targetName }?.id ?: return emptyList()
        return repositories.transactionRepository
            .getTransactionsByAccount(sourceId)
            .first()
            .filter { it.sourceAccountId == sourceId && it.targetAccountId == targetId }
    }

    protected fun Transfer.isExcluded(): Boolean = attributes.any { it.attributeType.name == "excluded" }

    /** The account's balance in [assetCode] over its counted (non-excluded) transfers. */
    protected suspend fun countedBalance(
        accountName: String,
        assetCode: String = "GBP",
    ): BigDecimal {
        val account =
            repositories.accountRepository
                .getAllAccounts()
                .first()
                .firstOrNull { it.name == accountName } ?: return BigDecimal.ZERO
        return repositories.transactionRepository
            .getTransactionsByAccount(account.id)
            .first()
            .filter { !it.isExcluded() && it.amount.asset.code == assetCode }
            .fold(BigDecimal.ZERO) { sum, t ->
                val amount = t.amount.toDisplayValue()
                if (t.targetAccountId == account.id) sum + amount else sum - amount
            }
    }

    protected suspend fun assertCurveNetsToZero(assetCode: String = "GBP") {
        assertEquals(0, countedBalance("Curve", assetCode).compareTo(BigDecimal.ZERO), "Curve nets to zero in $assetCode")
    }

    /** Creates the Crypto.com Card account owning card 7721 before any card statement is imported. */
    protected suspend fun registerCardAccount() {
        val warmup =
            stage(
                "card_transactions_record_20230101_000000.csv",
                cardHeaders,
                listOf(cardRow("2023-01-01 10:00:00", "Coffee", "-3.00")),
            )
        applyAll(listOf(warmup))
        registerCryptoComCard("7721")
    }

    protected val transactionsHeaders =
        listOf(
            "Export Format",
            "Date (YYYY-MM-DD as UTC)",
            "Time (HH:MM:SS as UTC)",
            "Merchant",
            "Txn Amount (Funding Card)",
            "Txn Currency (Funding Card)",
            "Txn Amount (Foreign Spend)",
            "Txn Currency (Foreign Spend)",
            "Card Name",
            "Card Last 4 Digits",
            "Type",
            "Category",
            "Notes",
            "Fees",
        )

    protected fun transactionsRow(
        dateTime: String,
        merchant: String,
        amount: String,
        currency: String = "GBP",
        cardName: String = "Visa Debit",
        last4: String = "7721",
        type: String = "Personal",
        foreign: Pair<String, String>? = null,
        fees: String = "",
    ): List<String> {
        val [date, time] = dateTime.split(" ")
        return listOf(
            "CSV",
            date,
            time,
            merchant,
            amount,
            currency,
            foreign?.first.orEmpty(),
            foreign?.second.orEmpty(),
            cardName,
            last4,
            type,
            "General",
            "",
            fees,
        )
    }

    protected suspend fun unmatchedFundingReferences() = fundingReferences().filterNot { it.assigned }

    protected suspend fun fundingReferences() =
        findFundingReferences(
            imports = repositories.csvImportRepository.getAllImports().first(),
            strategies = repositories.csvImportStrategyRepository.getAllStrategies().first(),
            csvImportRepository = repositories.csvImportRepository,
            attributeAccountMatchers = AttributeAccountMatcher.registry(repositories.accountAttributeRepository.getAll().first()),
        )

    protected suspend fun accountId(name: String) =
        repositories.accountRepository
            .getAllAccounts()
            .first()
            .first { it.name == name }
            .id

    /** What Card Last-4's Apply does: moves each card to its account, then re-imports the files that reference any of them, once. */
    protected suspend fun assignCards(vararg assignments: Pair<String, String>): BulkReimportResult {
        val observed = fundingReferences()
        val changes = assignments.associate { [value, accountName] -> observed.single { it.value == value } to accountId(accountName) }
        val moves = planFundingReferenceMoves(changes, observed, repositories.accountAttributeRepository)
        val reimports = repositories.reimports(maintenance)
        val files =
            moves.affected
                .flatMap { it.imports }
                .distinct()
                .map { repositories.csvImportRepository.getImport(it).first()!! }
        val reimport = reimports.prepareAll(files, onProgress = {})
        repositories.importEngine.applyFundingReferenceMoves(moves)
        return reimport()
    }

    protected val cardXlsxHeaders =
        listOf(
            "Transaction Date",
            "Transaction Time",
            "Service Abbreviation",
            "Card Acceptor Name",
            "Description",
            "Merchant Category Code",
            "Amount Processed",
            "Available Balance",
            "Currency ",
            "Amount Requested",
        )

    /** A row of the Excel export at 22:28:06 on 27 Feb 2022, when the subscription's refund settled. */
    protected fun cardXlsxRow(
        description: String,
        amount: String,
    ): List<String> =
        listOf(
            "02/27/2022",
            "22:28:06",
            "POS",
            "CRV*3 YEAR SUBSCRIPTION  London         GBR",
            description,
            "5734",
            amount,
            "0",
            "GBP",
            amount,
        )

    /** Every pass-through link into a leg on [account]: the leg and the movement it hangs off, one per leg. */
    protected suspend fun passThroughLinksInto(account: AccountId): Map<TransactionId, TransactionId> {
        val legs =
            repositories.transactionRepository
                .getTransactionsByAccount(account)
                .first()
                .map { it.id }
        val links =
            repositories.relationshipRepository
                .getByTransactions(legs)
                .filter { it.relationshipType.id.id == WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID }
                .map { requireNotNull(it.related) to requireNotNull(it.primary) }
        assertEquals(links.map { it.first }.distinct(), links.map { it.first }, "an onward leg hangs off one movement")
        return links.toMap()
    }

    /** Whether the merchant-side leg [leg] leaves [merchant]: a refund. */
    protected suspend fun isRefund(
        leg: TransactionId,
        merchant: AccountId,
    ): Boolean = requireNotNull(repositories.transactionRepository.getTransactionById(leg.id).first()).sourceAccountId == merchant

    protected suspend fun merchantRows(account: AccountId) =
        repositories.transactionRepository
            .getRunningBalanceByAccountPaginated(account, pageSize = 50, pagingInfo = null)
            .items
}
