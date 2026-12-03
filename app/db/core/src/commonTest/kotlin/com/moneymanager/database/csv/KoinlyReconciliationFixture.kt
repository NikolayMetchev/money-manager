package com.moneymanager.database.csv

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.csvimporter.BulkReimportResult
import com.moneymanager.csvimporter.bulkApplyCsv
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Trade
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.reconciliation.reconcile
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.reimportFile
import com.moneymanager.test.database.reimports
import kotlinx.coroutines.flow.first
import kotlin.test.assertNotNull
import kotlin.time.Clock
import kotlin.time.Duration

/**
 * End-to-end cover for the built-in Koinly strategy — a reconciliation source. Koinly rows must land
 * only on shadow accounts (so they never count towards real balances nor take part in real imports'
 * dedupe), overlapping exports must dedupe like any CSV import, and the reconciliation read side must
 * match them against the real accounts their wallets are linked to.
 */
internal abstract class KoinlyReconciliationFixture : DbTest() {
    override val installBuiltInStrategies: Boolean = true

    protected val now = Clock.System.now()

    protected val headers =
        listOf(
            "ID (read-only)",
            "Date (UTC)",
            "Type",
            "Tag",
            "From Wallet (read-only)",
            "From Wallet ID",
            "From Amount",
            "From Currency",
            "To Wallet (read-only)",
            "To Wallet ID",
            "To Amount",
            "To Currency",
            "Fee Amount",
            "Fee Currency",
            "Net Worth Amount",
            "Net Worth Currency",
            "Fee Worth Amount",
            "Fee Worth Currency",
            "Net Value (read-only)",
            "Fee Value (read-only)",
            "Value Currency (read-only)",
            "Deleted",
            "From Source (read-only)",
            "To Source (read-only)",
            "Negative Balances (read-only)",
            "Missing Rates (read-only)",
            "Missing Cost Basis (read-only)",
            "Synced To Accounting At (UTC read-only)",
            "TxSrc",
            "TxDest",
            "TxHash",
            "Description",
        )

    protected val maintenance =
        object : Maintenance {
            override suspend fun reindex(): Duration = Duration.ZERO

            override suspend fun vacuum(): Duration = Duration.ZERO

            override suspend fun analyze(): Duration = Duration.ZERO

            override suspend fun refreshMaterializedViews(): Duration = Duration.ZERO

            override suspend fun fullRefreshMaterializedViews(): Duration = Duration.ZERO
        }

    protected fun row(vararg cells: Pair<String, String>): List<String> {
        val byName = cells.toMap() + ("Deleted" to "false")
        return headers.map { byName[it].orEmpty() }
    }

    protected val binanceReward =
        row(
            "ID (read-only)" to "K1",
            "Date (UTC)" to "2021-05-15 00:56:32",
            "Type" to "deposit",
            "Tag" to "reward",
            "To Wallet (read-only)" to "Binance;binance",
            "To Amount" to "0.00051544",
            "To Currency" to "ADA;1865",
            "From Amount" to "0.0",
            "Fee Amount" to "0.0",
        )

    protected val coinbaseDeposit =
        row(
            "ID (read-only)" to "K2",
            "Date (UTC)" to "2020-06-01 10:00:00",
            "Type" to "deposit",
            "To Wallet (read-only)" to "Coinbase;coinbase",
            "To Amount" to "1000.0",
            "To Currency" to "GBP;12",
        )

    protected val coinbaseTrade =
        row(
            "ID (read-only)" to "K3",
            "Date (UTC)" to "2020-07-03 08:22:32",
            "Type" to "trade",
            "From Wallet (read-only)" to "Coinbase;coinbase",
            "From Amount" to "492.66",
            "From Currency" to "GBP;12",
            "To Wallet (read-only)" to "Coinbase;coinbase",
            "To Amount" to "358.32414347",
            "To Currency" to "KNCL;1841",
            "Fee Amount" to "7.34",
            "Fee Currency" to "GBP;12",
        )

    protected val walletTransfer =
        row(
            "ID (read-only)" to "K4",
            "Date (UTC)" to "2021-06-23 10:02:14",
            "Type" to "transfer",
            "From Wallet (read-only)" to "Coinbase Pro;gdax",
            "From Amount" to "47.0",
            "From Currency" to "AMP;9984",
            "To Wallet (read-only)" to "Coinbase;coinbase",
            "To Amount" to "47.0",
            "To Currency" to "AMP;9984",
            "Fee Amount" to "0.5",
            "Fee Currency" to "BNB;1749",
        )

    protected val withdrawal =
        row(
            "ID (read-only)" to "K5",
            "Date (UTC)" to "2020-07-31 23:11:35",
            "Type" to "withdrawal",
            "From Wallet (read-only)" to "Coinbase;coinbase",
            "From Amount" to "100.0",
            "From Currency" to "GBP;12",
        )

    protected suspend fun stage(
        fileName: String,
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

    protected suspend fun applyAll(imports: List<CsvImport>) =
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
            onProgress = { },
            cryptoRepository = repositories.cryptoRepository,
            tradeRepository = repositories.tradeRepository,
        )

    protected suspend fun accountByName(name: String) =
        repositories.accountRepository
            .getAllAccounts()
            .first()
            .firstOrNull { it.name == name }

    protected suspend fun shadowIds(): Set<AccountId> =
        repositories.accountRepository.getAccountIdsByAttribute(WellKnownIds.ACCOUNT_RECONCILIATION_SOURCE_ATTR_TYPE_ID, "Koinly")

    protected suspend fun balanceOf(
        accountName: String,
        assetCode: String,
    ): String? {
        repositories.maintenanceService.refreshMaterializedViews()
        val account = assertNotNull(accountByName(accountName), "account '$accountName' exists")
        return repositories.transactionRepository
            .getAccountBalances()
            .first()
            .firstOrNull { it.accountId == account.id && it.balance.asset.code == assetCode }
            ?.balance
            ?.toDisplayValue()
            ?.toString()
    }

    protected fun List<String>.deleted(): List<String> = headers.zip(this).map { [name, value] -> if (name == "Deleted") "true" else value }

    protected suspend fun koinlyTrade(): Trade {
        val coinbase = assertNotNull(accountByName("Koinly · Coinbase")).id
        return repositories.tradeRepository
            .getTradesByAccount(coinbase)
            .first()
            .single()
    }

    protected suspend fun transfersOn(account: AccountId) = repositories.transactionRepository.getTransactionsByAccount(account).first()

    // The 1000 GBP deposit into Koinly's Coinbase wallet (the wallet's other transfer is the trade's fee).
    protected suspend fun koinlyDeposit() =
        transfersOn(assertNotNull(accountByName("Koinly · Coinbase")).id).single {
            it.amount.toDisplayValue().compareTo(BigDecimal("1000")) ==
                0
        }

    protected suspend fun reimport(file: CsvImport): BulkReimportResult = repositories.reimports(maintenance).reimportFile(file.id)

    protected suspend fun excludedReason(trade: TradeId): String? =
        repositories.tradeRepository
            .getAttributes(trade)
            .first()
            .singleOrNull { it.attributeType.id.id == WellKnownIds.EXCLUDED_ATTR_TYPE_ID }
            ?.value

    protected suspend fun reconcileKoinly() =
        repositories.reconciliationLinkRepository.let { reconciliation ->
            val links = reconciliation.getLinks().first()
            reconcile(
                sourceLegs = reconciliation.getLegs(shadowIds()),
                links = links,
                realLegs = reconciliation.getLegs(links.map { it.realAccountId }.toSet()),
            )
        }
}
