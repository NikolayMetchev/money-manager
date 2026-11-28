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
import com.moneymanager.domain.model.RelationshipMember
import com.moneymanager.domain.model.RelationshipRole
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.repository.write.RelationshipWrite
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.getOrCreateAttributeType
import com.moneymanager.importengineapi.updateCsvStrategy
import com.moneymanager.tasks.Progress
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.reimportFile
import com.moneymanager.test.database.reimports
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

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
class CurveCsvE2ETest : DbTest() {
    override val installBuiltInStrategies: Boolean = true

    private val now = Clock.System.now()

    private val maintenance =
        object : Maintenance {
            override suspend fun reindex(): Duration = Duration.ZERO

            override suspend fun vacuum(): Duration = Duration.ZERO

            override suspend fun analyze(): Duration = Duration.ZERO

            override suspend fun refreshMaterializedViews(): Duration = Duration.ZERO

            override suspend fun fullRefreshMaterializedViews(): Duration = Duration.ZERO
        }

    // crypto.com card export headers, reused to produce the underlying "Crv*<merchant>" statement row.
    private val cardHeaders =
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

    private fun cardRow(
        timestamp: String,
        description: String,
        nativeAmount: String,
    ): List<String> = listOf(timestamp, description, "GBP", nativeAmount, "", "", "GBP", nativeAmount, "0.0", "", "")

    private val curveHeaders =
        listOf(
            "",
            "Created Date",
            "Merchant Name",
            "Funding Card Last 4 Digits",
            "Merchant MCC Code",
            "Txn Currency",
            "Txn Amount",
        )

    private fun curveRow(
        index: String,
        date: String,
        merchant: String,
        currency: String,
        amount: String,
        fundingCard: String = "7721",
    ): List<String> = listOf(index, date, merchant, fundingCard, "5999", currency, amount)

    private suspend fun stage(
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

    private suspend fun applyAll(imports: List<CsvImport>): BulkApplyResult {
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
    private suspend fun registerCryptoComCard(last4: String) {
        val accounts = repositories.accountRepository.getAllAccounts().first()
        val accountId = accounts.first { it.name == "Crypto.com Card" }.id
        repositories.accountAttributeRepository.insert(
            accountId,
            AttributeTypeId(WellKnownIds.ACCOUNT_CARD_LAST4_ATTR_TYPE_ID),
            last4,
        )
    }

    /** Re-imports an already-imported file (plan + execute), threading the funding-card index. */
    private suspend fun reimport(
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

    private suspend fun transfersBetween(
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

    private fun Transfer.isExcluded(): Boolean = attributes.any { it.attributeType.name == "excluded" }

    /** The account's balance in [assetCode] over its counted (non-excluded) transfers. */
    private suspend fun countedBalance(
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

    private suspend fun assertCurveNetsToZero(assetCode: String = "GBP") {
        assertEquals(0, countedBalance("Curve", assetCode).compareTo(BigDecimal.ZERO), "Curve nets to zero in $assetCode")
    }

    @Test
    fun curveCsvRow_isAChainThroughCurve_supersedingTheCardsGuessedMerchant_andForeignRowStandsAlone() =
        runDbTest {
            // Underlying card statement: a Curve payment forwarded to the crypto.com card. The
            // pass-through detector expands it into Crypto.com Card -> Curve (funding) and
            // Curve -> Amazon (spend, described "Amazon").
            val card =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(cardRow("2023-11-19 21:15:00", "Crv*Amazon", "-12.99")),
                )
            assertEquals(1, applyAll(listOf(card)).filesImported)
            assertEquals(1, transfersBetween("Curve", "Amazon").size, "card import creates the spend leg")

            // Curve's own export: the same GBP spend under its own merchant name, plus a foreign-currency
            // spend with no card counterpart. The card isn't registered to any account.
            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(
                        curveRow("1", "2023-11-19", "AMZN Mktp UK", "GBP", "12.99"),
                        curveRow("2", "2023-11-18", "Mavroni", "EUR", "50.00"),
                    ),
                )
            val result = applyAll(listOf(curve))
            assertEquals(1, result.filesImported)
            assertEquals(0, result.filesSkippedNoStrategy, "the Curve file matches the Curve CSV strategy")
            assertEquals(0, result.filesFailed)
            repositories.maintenanceService.refreshMaterializedViews()

            // The Curve row is the chain "Curve card 7721" -> Curve -> AMZN Mktp UK. Its movement into Curve is
            // the card's funding leg again, so it is excluded and linked to it; its merchant leg names the
            // real merchant and supersedes the card's guess, which is excluded.
            val placeholderLeg = transfersBetween("Curve card 7721", "Curve").single { it.amount.asset.code == "GBP" }
            assertTrue(placeholderLeg.isExcluded(), "the card's funding leg stays the record of the money into Curve")
            val fundingLeg = transfersBetween("Crypto.com Card", "Curve").single()
            assertTrue(!fundingLeg.isExcluded())
            val link =
                repositories.relationshipRepository
                    .getByTransaction(placeholderLeg.id)
                    .first()
                    .filter { it.relationshipType.name == "reconciled" }
            assertTrue(link.any { it.related == fundingLeg.id }, "the placeholder leg is linked to the card's funding leg")
            assertTrue(!transfersBetween("Curve", "AMZN Mktp UK").single().isExcluded(), "Curve's merchant leg is counted")
            assertTrue(transfersBetween("Curve", "Amazon").single().isExcluded(), "the card's guessed merchant leg is superseded")
            assertCurveNetsToZero()
            assertEquals(0, countedBalance("Crypto.com Card").compareTo(BigDecimal("-12.99")))

            // The foreign-currency row has no card counterpart, so its placeholder funds it — in EUR, keeping
            // Curve's real FX amount — and Curve still nets to zero.
            val mavroni = transfersBetween("Curve", "Mavroni").single()
            assertEquals("EUR", mavroni.amount.asset.code)
            assertEquals("50", mavroni.amount.toDisplayValue().toString())
            assertTrue(!mavroni.isExcluded(), "the foreign-currency spend is counted")
            assertTrue(!transfersBetween("Curve card 7721", "Curve").single { it.amount.asset.code == "EUR" }.isExcluded())
            assertCurveNetsToZero("EUR")
        }

    @Test
    fun curveCsvRow_reconcilesAgainstFundingLegByCardNumber_evenWhenMerchantDiffers() =
        runDbTest {
            // The card statement records the Curve charge as "Crv*Sainsburys London"; the pass-through
            // makes a funding leg (Crypto.com Card -> Curve) and a spend leg (Curve -> "Sainsburys London").
            val card =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(cardRow("2023-11-19 21:15:00", "Crv*Sainsburys London", "-22.93")),
                )
            assertEquals(1, applyAll(listOf(card)).filesImported)
            // Register the funding card's last-4 on the Crypto.com Card account (as a user would).
            registerCryptoComCard("7721")

            // A second row is funded by an unregistered card (1142) with no counterpart anywhere.
            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(
                        curveRow("1", "2023-11-19", "SAINSBURYS", "GBP", "22.93"),
                        curveRow("2", "2023-11-19", "ALDI", "GBP", "31.25", fundingCard = "1142"),
                    ),
                )
            assertEquals(1, applyAll(listOf(curve)).filesImported)
            repositories.maintenanceService.refreshMaterializedViews()

            // The 7721 row's movement into Curve reconciled against the funding leg identified by the card
            // number; its merchant leg supersedes the card's.
            val placeholderLeg = transfersBetween("Curve card 7721", "Curve").single()
            assertTrue(placeholderLeg.isExcluded(), "the 7721 row's funding is the card's funding leg")
            val fundingLeg = transfersBetween("Crypto.com Card", "Curve").single()
            val link =
                repositories.relationshipRepository
                    .getByTransaction(placeholderLeg.id)
                    .first()
                    .first { it.relationshipType.name == "reconciled" && it.related == fundingLeg.id }
            assertEquals(placeholderLeg.id, link.primary)
            assertTrue(!transfersBetween("Curve", "SAINSBURYS").single().isExcluded())
            assertTrue(transfersBetween("Curve", "Sainsburys London").single().isExcluded())

            // The 1142 row has no counterpart: its placeholder funds it, and the spend counts.
            assertTrue(!transfersBetween("Curve card 1142", "Curve").single().isExcluded())
            assertTrue(!transfersBetween("Curve", "ALDI").single().isExcluded(), "unregistered-card row is counted")
            assertEquals(0, countedBalance("Curve card 1142").compareTo(BigDecimal("-31.25")))
            assertEquals(0, countedBalance("Crypto.com Card").compareTo(BigDecimal("-22.93")), "the card account is untouched")
            assertCurveNetsToZero()
        }

    @Test
    fun curveCsvImportedFirst_thenTheCard_reachesTheSameResult() =
        runDbTest {
            registerCardAccount()
            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(
                        curveRow("1", "2023-11-19", "SAINSBURYS", "GBP", "22.93"),
                        curveRow("2", "2023-11-19", "ALDI", "GBP", "31.25", fundingCard = "1142"),
                    ),
                )
            assertEquals(1, applyAll(listOf(curve)).filesImported)
            // No funding leg exists yet, so even the registered card's row is funded by its placeholder,
            // leaving the card account as its own statement says (only the warm-up row's -3.00).
            assertEquals(0, countedBalance("Crypto.com Card").compareTo(BigDecimal("-3.00")))
            assertCurveNetsToZero()

            val card =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(cardRow("2023-11-19 21:15:00", "Crv*Sainsburys London", "-22.93")),
                )
            assertEquals(1, applyAll(listOf(card)).filesImported)
            repositories.maintenanceService.refreshMaterializedViews()

            // The card's funding leg replaces the placeholder; Curve's merchant leg stays the record.
            assertTrue(transfersBetween("Curve card 7721", "Curve").single().isExcluded())
            assertTrue(!transfersBetween("Crypto.com Card", "Curve").single().isExcluded())
            assertTrue(!transfersBetween("Curve", "SAINSBURYS").single().isExcluded())
            assertTrue(transfersBetween("Curve", "Sainsburys London").single().isExcluded())
            assertTrue(!transfersBetween("Curve card 1142", "Curve").single().isExcluded())
            assertEquals(0, countedBalance("Crypto.com Card").compareTo(BigDecimal("-25.93")))
            assertCurveNetsToZero()
        }

    /** Creates the Crypto.com Card account owning card 7721 before any card statement is imported. */
    private suspend fun registerCardAccount() {
        val warmup =
            stage(
                "card_transactions_record_20230101_000000.csv",
                cardHeaders,
                listOf(cardRow("2023-01-01 10:00:00", "Coffee", "-3.00")),
            )
        applyAll(listOf(warmup))
        registerCryptoComCard("7721")
    }

    private val transactionsHeaders =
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

    private fun transactionsRow(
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
        val (date, time) = dateTime.split(" ")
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

    @Test
    fun curveTransactionsExport_reconcilesByCard_tracksCurveCash_andSkipsOverlap() =
        runDbTest {
            val card =
                stage(
                    "card_transactions_record_20260510_100000.csv",
                    cardHeaders,
                    listOf(cardRow("2026-05-02 11:05:08", "Crv*Lastpasscom London", "-32.31")),
                )
            assertEquals(1, applyAll(listOf(card)).filesImported)

            val rows =
                listOf(
                    transactionsRow(
                        "2026-05-02 11:05:01",
                        "Lastpass.com",
                        "32.31",
                        foreign = "43.2" to "USD",
                        fees = "Weekend Currency Conversion Fee: £0.48",
                    ),
                    transactionsRow("2026-05-03 09:00:00", "Curve Cash: Deliveroo", "25", "CPT", "Curve Cash", last4 = "", type = ""),
                    transactionsRow("2026-05-04 09:00:00", "Amazon", "208", "CPT", "Curve Cash", last4 = "", foreign = "2.08" to "GBP"),
                )
            val first = stage("Transactions 20260101-20260505.csv", transactionsHeaders, rows)
            // A later export covering the same period repeats every row.
            val overlap = stage("Transactions 20260101-20260601.csv", transactionsHeaders, rows.reversed())
            val result = applyAll(listOf(first, overlap))
            assertEquals(0, result.filesSkippedNoStrategy, "both files match the Curve Transactions strategy")
            assertEquals(0, result.filesFailed)

            // The card is unassigned, so the Card Last-4 tab lists it — but the card's movement into Curve
            // already reconciles the row on its own, and Curve's merchant leg supersedes the card's guess.
            assertEquals(listOf("7721" to 2), unmatchedFundingReferences().map { it.value to it.rowCount })
            val lastpass = transfersBetween("Curve", "Lastpass.com").single()
            assertEquals("32.31", lastpass.amount.toDisplayValue().toString())
            assertEquals("GBP", lastpass.amount.asset.code)
            assertTrue(!lastpass.isExcluded())
            val funding = transfersBetween("Curve card 7721", "Curve").single()
            assertTrue(funding.isExcluded())
            assertTrue(funding.attributes.any { it.attributeType.name == "curve-fee" })
            assertTrue(transfersBetween("Curve", "Lastpasscom London").single().isExcluded())
            assertCurveNetsToZero()

            // Curve Cash is tracked in points: earned from Curve Cashback, then spent on a merchant.
            val earned = transfersBetween("Curve Cashback", "Curve Cash").single()
            assertEquals("CURVECASH", earned.amount.asset.code)
            assertEquals("25", earned.amount.toDisplayValue().toString())
            val spent = transfersBetween("Curve Cash", "Amazon").single()
            assertEquals("208", spent.amount.toDisplayValue().toString())
            // Points never pass through the Curve conduit.
            assertEquals(0, countedBalance("Curve", "CURVECASH").compareTo(BigDecimal.ZERO))
            assertEquals(0, countedBalance("Curve Cash", "CURVECASH").compareTo(BigDecimal("-183")))

            // Assigning the card changes nothing more: the row is already reconciled.
            registerCryptoComCard("7721")
            reimport(first.id)
            repositories.maintenanceService.refreshMaterializedViews()
            assertTrue(unmatchedFundingReferences().isEmpty())
            assertTrue(!transfersBetween("Curve", "Lastpass.com").single().isExcluded())
            assertTrue(transfersBetween("Curve card 7721", "Curve").single().isExcluded())
            assertCurveNetsToZero()
        }

    @Test
    fun assigningUnmatchedCard_addsItToTheAccountSet_andReconcilesTheCurveSpend() =
        runDbTest {
            val card =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(cardRow("2023-11-19 21:15:00", "Crv*Sainsburys London", "-22.93")),
                )
            assertEquals(1, applyAll(listOf(card)).filesImported)
            // The card account already owns another card, which the assignment must keep.
            registerCryptoComCard("9999")

            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(
                        curveRow("1", "2023-11-19", "SAINSBURYS", "GBP", "22.93"),
                        curveRow("2", "2023-11-19", "ALDI", "GBP", "31.25", fundingCard = "1142"),
                        curveRow("3", "2023-11-20", "TESCO", "GBP", "4.10", fundingCard = "1142"),
                    ),
                )
            assertEquals(1, applyAll(listOf(curve)).filesImported)

            val unmatched = unmatchedFundingReferences()
            assertEquals(listOf("7721" to 1, "1142" to 2), unmatched.map { it.value to it.rowCount })
            val reference = unmatched.first { it.value == "7721" }
            assertEquals(listOf(curve.id), reference.imports)
            assertEquals(listOf("Curve CSV"), reference.strategyNames)

            // A wrong pick first: the card lands on ALDI, and its row follows it there.
            val wrong = assignCards("7721" to "ALDI")
            assertEquals(1, wrong.filesImported)
            assertEquals(0, wrong.filesFailed)
            val typeId = repositories.importEngine.getOrCreateAttributeType(reference.attributeTypeName)
            val aldi = fundingReferences().single { it.value == "7721" }
            assertEquals(accountId("ALDI"), aldi.owner)
            assertTrue(aldi.ownedByToken)

            // Changing it takes the card off ALDI and gives it to the card account, which keeps its other card. 1142
            // joins the same account in the same apply, and the Curve file both reference is re-imported once.
            val cardAccountId = accountId("Crypto.com Card")
            val rerun = assignCards("7721" to "Crypto.com Card", "1142" to "Crypto.com Card")
            assertEquals(1, rerun.filesImported)
            assertEquals(0, rerun.filesFailed)
            assertTrue(
                repositories.accountAttributeRepository
                    .getByAccount(accountId("ALDI"))
                    .first()
                    .none { it.attributeType.id == typeId },
                "ALDI's emptied card attribute is deleted",
            )
            assertEquals(cardAccountId, fundingReferences().single { it.value == "7721" }.owner)

            val cardAttributes =
                repositories.accountAttributeRepository
                    .getByAccount(cardAccountId)
                    .first()
                    .filter { it.attributeType.id == typeId }
            assertEquals(listOf("9999 7721 1142"), cardAttributes.map { it.value }, "the card joins the account set")
            assertEquals(emptyList(), unmatchedFundingReferences().map { it.value })

            repositories.maintenanceService.refreshMaterializedViews()
            assertTrue(transfersBetween("Curve card 7721", "Curve").single().isExcluded(), "the 7721 row is reconciled")
            assertTrue(!transfersBetween("Curve", "SAINSBURYS").single().isExcluded())
            assertEquals(1, transfersBetween("Crypto.com Card", "Curve").size)
            assertCurveNetsToZero()
        }

    private suspend fun unmatchedFundingReferences() = fundingReferences().filterNot { it.assigned }

    private suspend fun fundingReferences() =
        findFundingReferences(
            imports = repositories.csvImportRepository.getAllImports().first(),
            strategies = repositories.csvImportStrategyRepository.getAllStrategies().first(),
            csvImportRepository = repositories.csvImportRepository,
            attributeAccountMatchers = AttributeAccountMatcher.registry(repositories.accountAttributeRepository.getAll().first()),
        )

    private suspend fun accountId(name: String) =
        repositories.accountRepository
            .getAllAccounts()
            .first()
            .first { it.name == name }
            .id

    /** What Card Last-4's Apply does: moves each card to its account, then re-imports the files that reference any of them, once. */
    private suspend fun assignCards(vararg assignments: Pair<String, String>): BulkReimportResult {
        val observed = fundingReferences()
        val changes = assignments.associate { (value, accountName) -> observed.single { it.value == value } to accountId(accountName) }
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

    @Test
    fun reimport_afterCardRegistered_isANoOp() =
        runDbTest {
            // The card statement is imported, then the Curve file BEFORE any card is registered: the card's
            // movement into Curve reconciles the row anyway. Registering the card and re-importing changes
            // nothing, however often it runs.
            val card =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(cardRow("2023-11-19 21:15:00", "Crv*Sainsburys London", "-22.93")),
                )
            applyAll(listOf(card))
            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(curveRow("1", "2023-11-19", "SAINSBURYS", "GBP", "22.93")),
                )
            applyAll(listOf(curve))
            assertTrue(transfersBetween("Curve card 7721", "Curve").single().isExcluded())

            registerCryptoComCard("7721")
            repeat(2) {
                reimport(curve.id)
                repositories.maintenanceService.refreshMaterializedViews()
                assertTrue(transfersBetween("Curve card 7721", "Curve").single().isExcluded())
                assertTrue(!transfersBetween("Curve", "SAINSBURYS").single().isExcluded())
                assertTrue(transfersBetween("Curve", "Sainsburys London").single().isExcluded())
                assertCurveNetsToZero()
            }
        }

    @Test
    fun aStrategyCanNotStopSettingItsSourceAccountOrCurrency() =
        runDbTest {
            val builtIn =
                repositories.csvImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .first { it.name == "Curve CSV" }
            for (field in listOf(TransferField.SOURCE_ACCOUNT, TransferField.CURRENCY)) {
                assertNotNull(builtIn.config.fieldMappings[field], "Curve CSV sets $field")
                assertFailsWith<IllegalArgumentException>("dropping $field") {
                    repositories.importEngine.updateCsvStrategy(
                        builtIn.copy(config = builtIn.config.copy(fieldMappings = builtIn.config.fieldMappings - field)),
                    )
                }
            }
            assertEquals(
                builtIn.config,
                repositories.csvImportStrategyRepository
                    .getStrategyById(builtIn.id)
                    .first()
                    ?.config,
            )
        }

    @Test
    fun reimport_rewritesARowImportedAsAPlainSpend_intoAChain() =
        runDbTest {
            // A database that imported Curve's export before it was a conduit holds plain rows that never
            // pass through Curve. Re-importing with the conduit strategy rewrites them into chains.
            val builtIn =
                repositories.csvImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .first { it.name == "Curve CSV" }
            repositories.importEngine.updateCsvStrategy(
                builtIn.copy(
                    config =
                        builtIn.config.copy(
                            rules =
                                builtIn.config.rules.filterNot { rule ->
                                    rule.actions.any { it is RuleAction.ThroughConduit }
                                },
                        ),
                ),
            )
            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(curveRow("1", "2023-11-19", "ALDI", "GBP", "31.25", fundingCard = "1142")),
                )
            applyAll(listOf(curve))
            assertTrue(transfersBetween("Curve", "ALDI").isEmpty())
            assertEquals(1, transfersBetween("Curve card 1142", "ALDI").size)

            repositories.importEngine.updateCsvStrategy(builtIn)
            reimport(curve.id)
            repositories.maintenanceService.refreshMaterializedViews()
            assertTrue(!transfersBetween("Curve card 1142", "Curve").single().isExcluded())
            assertTrue(!transfersBetween("Curve", "ALDI").single().isExcluded())
            assertTrue(transfersBetween("Curve card 1142", "ALDI").isEmpty())
            assertCurveNetsToZero()
            reimport(curve.id)
            assertEquals(1, transfersBetween("Curve", "ALDI").size)
        }

    @Test
    fun curveCsvRow_withIdenticalMerchant_countsTheSpendOnce() =
        runDbTest {
            // Same merchant text on both sides: the card's spend leg and the Curve row's merchant leg are
            // both Curve -> Amazon, £12.99. The spend still counts once and Curve nets to zero.
            val card =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(cardRow("2023-11-19 21:15:00", "Crv*Amazon", "-12.99")),
                )
            applyAll(listOf(card))

            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(curveRow("1", "2023-11-19", "Amazon", "GBP", "12.99")),
                )
            applyAll(listOf(curve))
            repositories.maintenanceService.refreshMaterializedViews()
            assertEquals(1, transfersBetween("Curve", "Amazon").count { !it.isExcluded() }, "spend counted once")
            assertEquals(0, countedBalance("Amazon").compareTo(BigDecimal("12.99")))
            assertCurveNetsToZero()
        }

    @Test
    fun reimportingTheCurveFile_producesOnlyDuplicates() =
        runDbTest {
            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(
                        curveRow("1", "2023-11-19", "Amazon", "GBP", "12.99"),
                        curveRow("2", "2023-11-18", "Mavroni", "EUR", "50.00"),
                    ),
                )
            applyAll(listOf(curve))

            suspend fun allTransfers(): List<Transfer> =
                repositories.transactionRepository
                    .getTransactionsByDateRange(
                        startDate = Instant.parse("2023-01-01T00:00:00Z"),
                        endDate = Instant.parse("2024-12-31T00:00:00Z"),
                    ).first()
            val afterFirst = allTransfers().size

            // Curve has no stable per-row id (col 0 is a running index), so re-import relies on
            // all-fields dedupe. Re-staging the same content under a new name must import nothing.
            val curveAgain =
                stage(
                    "Transaction History 2024-01-01.csv",
                    curveHeaders,
                    listOf(
                        curveRow("1", "2023-11-19", "Amazon", "GBP", "12.99"),
                        curveRow("2", "2023-11-18", "Mavroni", "EUR", "50.00"),
                    ),
                )
            val second = applyAll(listOf(curveAgain))
            assertEquals(0, second.filesFailed, "re-import must not fail")
            assertEquals(0, second.transfersCreated, "everything is a duplicate on re-import")
            assertEquals(afterFirst, allTransfers().size)
        }

    private val cardXlsxHeaders =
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

    private fun cardXlsxRow(
        date: String,
        time: String,
        description: String,
        amount: String,
    ): List<String> =
        listOf(date, time, "POS", "CRV*3 YEAR SUBSCRIPTION  London         GBR", description, "5734", amount, "0", "GBP", amount)

    @Test
    fun `a sync re-links each onward leg to the movement its records are on`() =
        runDbTest {
            // The Excel export records the refund, a hold on it and the hold's reversal, all in one second; the CSV export
            // the refund and the reversal. Each record's onward leg hangs off its own movement by a pass-through link.
            val xlsx =
                stage(
                    "Card Transaction History.xlsx",
                    cardXlsxHeaders,
                    listOf(
                        cardXlsxRow(
                            "02/27/2022",
                            "22:28:06",
                            "Reversal Transaction [Credit Hold Transaction- POS Signature Purchase]",
                            "259",
                        ),
                        cardXlsxRow(
                            "02/27/2022",
                            "22:28:06",
                            "Reversal Transaction [Pending Credit Transaction- POS Signature Return]",
                            "-259",
                        ),
                        cardXlsxRow("02/27/2022", "22:28:06", "POS Signature Return", "259"),
                    ),
                )
            val csv =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(
                        cardRow("2022-02-27 22:28:06", "Refund: Crv*3 Year Subscription", "259.0"),
                        cardRow("2022-02-27 22:28:06", "Refund reversal: Crv*3 Year Subscription", "-259.0"),
                    ),
                )
            assertEquals(0, applyAll(listOf(xlsx, csv)).filesFailed)
            val merchant =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .single { it.name.equals("3 Year Subscription", ignoreCase = true) }
            val links = passThroughLinksInto(merchant.id)
            assertEquals(3, links.size, "the two exports' records of one movement are one onward leg, linked once")

            // A match that moved a record's movement onto its twin left the record's link on the movement it was on
            // before (another refund of that second): the onward leg now hangs off two movements, and shows twice.
            val (onward, movement) = links.entries.first { (leg, _) -> isRefund(leg, merchant.id) }
            val otherMovement = links.entries.first { (leg, m) -> leg != onward && m != movement && isRefund(leg, merchant.id) }.value
            repositories.relationshipRepository.apply(
                listOf(
                    RelationshipWrite.Create(
                        RelationshipTypeId(WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID),
                        listOf(
                            RelationshipMember(otherMovement, RelationshipRole.PRIMARY),
                            RelationshipMember(onward, RelationshipRole.RELATED),
                        ),
                        Source.Reconciler,
                    ),
                ),
            )
            repositories.maintenanceService.fullRefreshMaterializedViews()
            assertEquals(4, merchantRows(merchant.id).size, "the stale link shows the onward leg twice")

            repositories.importEngine.import(ImportBatch(syncMatches = true))
            repositories.maintenanceService.fullRefreshMaterializedViews()

            assertEquals(links, passThroughLinksInto(merchant.id), "each onward leg is linked to its own movement again")
            val rows = merchantRows(merchant.id)
            assertEquals(rows.map { it.transactionId.id }.distinct(), rows.map { it.transactionId.id }, "each transaction is one row")
            assertEquals(0, countedBalance(merchant.name).compareTo(BigDecimal("-259")), "refunded once, net")
            assertCurveNetsToZero()
        }

    /** Every pass-through link into a leg on [account]: the leg and the movement it hangs off, one per leg. */
    private suspend fun passThroughLinksInto(account: AccountId): Map<TransactionId, TransactionId> {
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
    private suspend fun isRefund(
        leg: TransactionId,
        merchant: AccountId,
    ): Boolean = requireNotNull(repositories.transactionRepository.getTransactionById(leg.id).first()).sourceAccountId == merchant

    private suspend fun merchantRows(account: AccountId) =
        repositories.transactionRepository
            .getRunningBalanceByAccountPaginated(account, pageSize = 50, pagingInfo = null, assetId = null)
            .items
}
