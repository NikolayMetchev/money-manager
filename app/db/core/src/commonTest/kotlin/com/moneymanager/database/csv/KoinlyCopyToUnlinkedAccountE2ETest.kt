package com.moneymanager.database.csv

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.csvimporter.bulkApplyCsv
import com.moneymanager.csvimporter.stageQifImport
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.importengineapi.AccountMergeRequest
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.createAccount
import com.moneymanager.importengineapi.setReconciliationLinks
import com.moneymanager.reconciliation.CopyPlan
import com.moneymanager.reconciliation.acceptMatches
import com.moneymanager.reconciliation.copyToMoneyManager
import com.moneymanager.reconciliation.planCopy
import com.moneymanager.reconciliation.reconcile
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.reimportFile
import com.moneymanager.test.database.reimports
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * Copy to Money Manager of a Koinly row whose other side is "Koinly: External", an account no wallet stands for, so no
 * link decides where it lands: the person chooses the real account, and the copy keeps it through the source's
 * re-import.
 */
class KoinlyCopyToUnlinkedAccountE2ETest : DbTest() {
    private companion object {
        const val RECEIPT_PAYEE = "FASTER PAYMENTS RECEIPT REF.TRANSFER FROM GEMINI"
    }

    override val installBuiltInStrategies: Boolean = true

    private val now = Clock.System.now()

    private val headers =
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

    // A wire out of Gemini to a bank Koinly doesn't know: Koinly books it to "Koinly: External".
    private val wire =
        mapOf(
            "ID (read-only)" to "K1",
            "Date (UTC)" to "2021-08-23 13:16:23",
            "Type" to "withdrawal",
            "From Wallet (read-only)" to "Gemini;gemini",
            "From Amount" to "100.0",
            "From Currency" to "GBP;12",
            "Description" to "Wire",
            "Deleted" to "false",
        ).let { cells -> headers.map { cells[it].orEmpty() } }

    private suspend fun stage(): CsvImport {
        val id =
            repositories.csvImportRepository.createImport(
                fileName = "koinly.csv",
                headers = headers,
                rows = listOf(wire),
                fileChecksum = "checksum-koinly",
                fileLastModified = now,
            )
        return repositories.csvImportRepository.getImport(id).first()!!
    }

    private suspend fun account(name: String): AccountId =
        repositories.importEngine.createAccount(Account(id = AccountId(0), name = name, openingDate = now), Source.Manual)

    private suspend fun accountId(name: String): AccountId =
        assertNotNull(
            repositories.accountRepository
                .getAllAccounts()
                .first()
                .firstOrNull { it.name == name },
        ).id

    private suspend fun unmatchedOnWallet(wallet: AccountId) =
        repositories.reconciliationLinkRepository.let { reconciliation ->
            val links = reconciliation.getLinks().first()
            val shadows =
                repositories.accountRepository.getAccountIdsByAttribute(WellKnownIds.ACCOUNT_RECONCILIATION_SOURCE_ATTR_TYPE_ID, "Koinly")
            reconcile(
                sourceLegs = reconciliation.getLegs(shadows),
                links = links,
                realLegs = reconciliation.getLegs(links.map { it.realAccountId }.toSet()),
            ).missingInMm.filter { it.walletAccountId == wallet }.map { it.leg }
        }

    private suspend fun importKoinly(): CsvImport {
        val file = stage()
        bulkApplyCsv(
            imports = listOf(file),
            sourceAccountOverride = null,
            strategies = repositories.csvImportStrategyRepository.getAllStrategies().first(),
            currencies = repositories.currencyRepository.getAllCurrencies().first(),
            accountMappingRepository = repositories.accountMappingRepository,
            accountRepository = repositories.accountRepository,
            csvImportRepository = repositories.csvImportRepository,
            maintenance = repositories.maintenanceService,
            importEngine = repositories.importEngine,
            onProgress = { },
            cryptoRepository = repositories.cryptoRepository,
            tradeRepository = repositories.tradeRepository,
        )
        return file
    }

    private suspend fun plan(
        wallet: AccountId,
        chosen: Map<AccountId, AccountId> = emptyMap(),
    ): Pair<List<ReconciliationLeg>, CopyPlan> {
        val reconciliation = repositories.reconciliationLinkRepository
        val names =
            repositories.accountRepository
                .getAllAccounts()
                .first()
                .associate { it.id to it.name }
        val movement = unmatchedOnWallet(wallet)
        return movement to planCopy(movement, reconciliation.getShadowAccounts().first(), reconciliation.getLinks().first(), names, chosen)
    }

    @Test
    fun theAccountChosenForKoinlysExternalSideIsWhereTheCopyLandsAndStays() =
        runDbTest {
            val file = importKoinly()
            val gemini = account("Gemini")
            val bank = account("Bank")
            val wallet = accountId("Koinly · Gemini")
            val external = accountId("Koinly: External")
            repositories.importEngine.setReconciliationLinks(wallet, setOf(gemini))

            assertEquals(CopyPlan.NeedsAccount(external, "Koinly: External"), plan(wallet).second)
            val [movement, ready] = plan(wallet, chosen = mapOf(external to bank))
            val plan = assertIs<CopyPlan.Ready>(ready)
            val copy = repositories.importEngine.copyToMoneyManager(movement, plan).single()

            suspend fun copied() = repositories.transactionRepository.getTransactionsByAccount(bank).first()
            val booked = copied().single()
            assertEquals(copy, booked.id)
            assertEquals(gemini to bank, booked.sourceAccountId to booked.targetAccountId)
            assertEquals(0, booked.amount.toDisplayValue().compareTo(BigDecimal("100")))
            assertTrue(unmatchedOnWallet(wallet).isEmpty())

            // Koinly's re-import rebuilds the copy from its row, and no link says where External goes: the copy keeps the bank.
            repositories.reimports(skipUnchanged = false).reimportFile(file.id)

            val after = copied().single()
            assertEquals(copy, after.id)
            assertEquals(gemini to bank, after.sourceAccountId to after.targetAccountId)
            assertTrue(unmatchedOnWallet(wallet).isEmpty())
            // Every revision of the copy names the Koinly row it copies, so its audit trail links to the Koinly file.
            val sources = repositories.transferSourceRepository.getSourcesForTransaction(after.id).map { it.source }
            assertTrue(sources.isNotEmpty())
            assertEquals(setOf<Source>(Source.Reconciliation(copiedFrom = Source.Csv(file.id, 1))), sources.toSet())
        }

    @Test
    fun theChosenAccountStaysWhenTheWalletIsLinkedToAnotherAccount() =
        runDbTest {
            val file = importKoinly()
            val gemini = account("Gemini")
            val bank = account("Bank")
            val wallet = accountId("Koinly · Gemini")
            val external = accountId("Koinly: External")
            repositories.importEngine.setReconciliationLinks(wallet, setOf(gemini))
            val [movement, plan] = plan(wallet, chosen = mapOf(external to bank))
            val copy = repositories.importEngine.copyToMoneyManager(movement, assertIs<CopyPlan.Ready>(plan)).single()

            // The wallet now mirrors another account: its side follows the link, External's stays where it was chosen.
            val geminiUk = account("Gemini UK")
            repositories.importEngine.setReconciliationLinks(wallet, setOf(geminiUk))
            repositories.reimports(skipUnchanged = false).reimportFile(file.id)

            val after =
                repositories.transactionRepository
                    .getTransactionsByAccount(bank)
                    .first()
                    .single()
            assertEquals(copy, after.id)
            assertEquals(geminiUk to bank, after.sourceAccountId to after.targetAccountId)
        }

    /** Stages and imports the bank's statement of the wire, received on [account]; returns the staged file. */
    private suspend fun importBankStatement(account: AccountId): CsvImport {
        val id =
            repositories.importEngine.stageQifImport(
                fileName = "santander.qif",
                content = """!Type:Bank${'\n'}D23/08/2021${'\n'}T100.00${'\n'}P$RECEIPT_PAYEE${'\n'}^${'\n'}""",
                fileChecksum = "checksum-santander-qif",
                fileLastModified = now,
            )
        val file = repositories.csvImportRepository.getImport(id).first()!!
        bulkApplyCsv(
            imports = listOf(file),
            sourceAccountOverride = account,
            strategies = repositories.csvImportStrategyRepository.getAllStrategies().first(),
            currencies = repositories.currencyRepository.getAllCurrencies().first(),
            accountMappingRepository = repositories.accountMappingRepository,
            accountRepository = repositories.accountRepository,
            csvImportRepository = repositories.csvImportRepository,
            maintenance = repositories.maintenanceService,
            importEngine = repositories.importEngine,
            onProgress = { },
        )
        return file
    }

    @Test
    fun aCopyJoinsTheRecordAnotherSourceKeepsOfTheSameMovementOnceAMergeBringsThemTogether() =
        runDbTest {
            val koinly = importKoinly()
            val gemini = account("Gemini")
            val bank = account("Bank")
            val wallet = accountId("Koinly · Gemini")
            val external = accountId("Koinly: External")
            repositories.importEngine.setReconciliationLinks(wallet, setOf(gemini))
            val [movement, plan] = plan(wallet, chosen = mapOf(external to bank))
            val copy = repositories.importEngine.copyToMoneyManager(movement, assertIs<CopyPlan.Ready>(plan)).single()
            val copied = repositories.observationRepository.getObservationsOfTransaction(copy).single()

            // The bank's statement records the wire from an account named after its payee, and a person accepts it into the
            // copy's match too: Koinly's row, the copy and the bank's record, every observation pinned to its own transaction.
            val statement = importBankStatement(bank)
            val payee = accountId(RECEIPT_PAYEE)
            val received =
                repositories.transactionRepository
                    .getTransactionsByAccount(payee)
                    .first()
                    .single()
            repositories.importEngine.acceptMatches(listOf(listOf(movement.single().transactionRef, received.id)))

            suspend fun onBank() = repositories.transactionRepository.getTransactionsByAccount(bank).first()
            assertEquals(2, onBank().size)

            // Merging the payee's account into Gemini makes the two one movement: the re-import the merge offers joins them.
            repositories.importEngine.import(
                ImportBatch.manualEdits(
                    accountMerges = listOf(AccountMergeRequest(deletedId = payee, survivingId = gemini, mapDeletedName = true)),
                ),
            )
            repositories.reimports(skipUnchanged = false).reimportFile(statement.id)

            val joined = onBank().single()
            assertEquals(gemini to bank, joined.sourceAccountId to joined.targetAccountId)
            assertEquals(2, repositories.observationRepository.getObservationsOfTransaction(joined.id).size)
            assertEquals(
                joined.id,
                repositories.personOverrideRepository
                    .getAllPins()
                    .single { it.observationId == copied.id }
                    .transactionId,
            )
            assertTrue(unmatchedOnWallet(wallet).isEmpty())

            // Koinly's re-import brings its copy up to date in place: still one transfer.
            repositories.reimports(skipUnchanged = false).reimportFile(koinly.id)

            assertEquals(listOf(joined.id), onBank().map { it.id })
            assertTrue(unmatchedOnWallet(wallet).isEmpty())
        }

    @Test
    fun aSideCannotBeChosenToBeTheWalletsOwnAccount() =
        runDbTest {
            importKoinly()
            val gemini = account("Gemini")
            val wallet = accountId("Koinly · Gemini")
            val external = accountId("Koinly: External")
            repositories.importEngine.setReconciliationLinks(wallet, setOf(gemini))

            assertEquals(CopyPlan.Blocked("Both sides would be Gemini"), plan(wallet, chosen = mapOf(external to gemini)).second)
        }
}
