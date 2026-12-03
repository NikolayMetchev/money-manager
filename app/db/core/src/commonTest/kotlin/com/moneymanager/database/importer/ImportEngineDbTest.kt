package com.moneymanager.database.importer
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.Category
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.NewAttribute
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.importengineapi.AccountMatchKey
import com.moneymanager.importengineapi.AccountMergeRequest
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.DedupePolicy
import com.moneymanager.importengineapi.ExistingUniqueKeyExtractor
import com.moneymanager.importengineapi.ImportAccountIntent
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportCategoryIntent
import com.moneymanager.importengineapi.ImportConversion
import com.moneymanager.importengineapi.ImportOperation
import com.moneymanager.importengineapi.ImportOrderIntent
import com.moneymanager.importengineapi.ImportOwnershipIntent
import com.moneymanager.importengineapi.ImportPassThrough
import com.moneymanager.importengineapi.ImportPersonIntent
import com.moneymanager.importengineapi.ImportRowKey
import com.moneymanager.importengineapi.ImportTradeIntent
import com.moneymanager.importengineapi.ImportTransfer
import com.moneymanager.importengineapi.LocalAccountKey
import com.moneymanager.importengineapi.LocalCategoryKey
import com.moneymanager.importengineapi.LocalOrderKey
import com.moneymanager.importengineapi.LocalPersonKey
import com.moneymanager.importengineapi.LocalTradeKey
import com.moneymanager.importengineapi.PersonMatchKey
import com.moneymanager.importengineapi.createAccounts
import com.moneymanager.importengineapi.createCrypto
import com.moneymanager.importengineapi.createTrade
import com.moneymanager.importengineapi.deleteTransaction
import com.moneymanager.importengineapi.getOrCreateAttributeType
import com.moneymanager.importengineapi.personalCounterpartyKey
import com.moneymanager.importengineapi.updateTrade
import com.moneymanager.tasks.Progress
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.createAccount
import com.moneymanager.test.database.upsertCurrencyByCode
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlin.uuid.Uuid

class ImportEngineDbTest : DbTest() {
    private val baseTime = Instant.fromEpochMilliseconds(1_700_000_000_000)

    private suspend fun gbp(): Currency =
        repositories.currencyRepository
            .getAllCurrencies()
            .first()
            .first { it.code == "GBP" }

    @Test
    fun manualTradeEditUpdatesTheExistingTrade() =
        runDbTest {
            val accountId = createSourceAccount()
            val currencies = repositories.currencyRepository.getAllCurrencies().first()
            val gbp = currencies.first { it.code == "GBP" }
            val eur = currencies.first { it.code == "EUR" }
            val engine = repositories.importEngine
            val tradeId =
                engine.createTrade(
                    timestamp = baseTime,
                    description = "Original trade",
                    fromAccountId = accountId,
                    fromAmount = Money(500, gbp),
                    toAccountId = accountId,
                    toAmount = Money(200, eur),
                )
            val original = repositories.tradeRepository.getTradeById(tradeId).first()!!

            engine.updateTrade(
                original.copy(
                    timestamp = baseTime + 1.hours,
                    description = "Edited trade",
                    from = Money(600, gbp),
                    to = Money(250, eur),
                ),
            )

            val updated = repositories.tradeRepository.getTradeById(tradeId).first()!!
            assertEquals(tradeId, updated.id)
            assertEquals(baseTime + 1.hours, updated.timestamp)
            assertEquals("Edited trade", updated.description)
            assertEquals(Money(600, gbp), updated.from)
            assertEquals(Money(250, eur), updated.to)
            assertEquals(2L, updated.revisionId)
        }

    @Test
    fun deleteTransactionRemovesATrade() =
        runDbTest {
            val accountId = createSourceAccount()
            val currencies = repositories.currencyRepository.getAllCurrencies().first()
            val gbp = currencies.first { it.code == "GBP" }
            val eur = currencies.first { it.code == "EUR" }
            val engine = repositories.importEngine
            val tradeId =
                engine.createTrade(
                    timestamp = baseTime,
                    description = "Trade to delete",
                    fromAccountId = accountId,
                    fromAmount = Money(500, gbp),
                    toAccountId = accountId,
                    toAmount = Money(200, eur),
                )
            assertTrue(repositories.tradeRepository.getTradeById(tradeId).first() != null)

            engine.deleteTransaction(tradeId)

            assertNull(repositories.tradeRepository.getTradeById(tradeId).first())
        }

    @Test
    fun deleteTransactionRemovesATransfer() =
        runDbTest {
            val sourceId = createSourceAccount()
            val created =
                repositories.importEngine.import(
                    batchWithCounterparty(sourceId, gbp(), "Transfer to delete", Source.Manual),
                )
            val transferId = created.createdTransferIds.values.single()
            assertTrue(repositories.transactionRepository.getTransactionById(transferId.id).first() != null)

            repositories.importEngine.deleteTransaction(transferId)

            assertNull(repositories.transactionRepository.getTransactionById(transferId.id).first())
        }

    private suspend fun createSourceAccount(): AccountId {
        repositories.accountRepository.createAccount(Account(id = AccountId(0), name = "Checking", openingDate = baseTime))
        return repositories.accountRepository
            .getAllAccounts()
            .first()
            .first { it.name == "Checking" }
            .id
    }

    private fun batchWithCounterparty(
        sourceId: AccountId,
        currency: Currency,
        description: String,
        source: Source,
        counterpartyKey: String = "coffee-shop",
        counterpartyName: String = "Coffee Shop",
    ): ImportBatch {
        val counterparty = LocalAccountKey(counterpartyKey)
        return ImportBatch(
            transfers =
                listOf(
                    ImportTransfer(
                        rowKey = ImportRowKey.CsvRow(0),
                        fromAccount = AccountRef.Existing(sourceId),
                        toAccount = AccountRef.Local(counterparty),
                        source = source,
                        timestamp = baseTime,
                        description = description,
                        amount = Money(500, currency),
                    ),
                ),
            dedupePolicy = DedupePolicy.FuzzyAllFields(),
            accountsToCreate =
                listOf(
                    ImportAccountIntent(
                        key = counterparty,
                        match = AccountMatchKey.ByName(counterpartyName),
                        name = counterpartyName,
                        openingDate = baseTime,
                        source = source,
                    ),
                ),
        )
    }

    /**
     * An API counterparty intent: matched by the provider's external id, carrying it as an attribute.
     * [sortCode] + [accountNumber] give it a bank identity, marking it a real bank account rather than
     * a merchant.
     */
    private fun counterpartyByExternalId(
        key: LocalAccountKey,
        name: String,
        externalId: String,
        sortCode: String? = null,
        accountNumber: String? = null,
    ): ImportAccountIntent {
        val externalIdType = AttributeTypeId(WellKnownIds.ACCOUNT_EXTERNAL_ID_ATTR_TYPE_ID)
        val attributes = mutableListOf(NewAttribute(externalIdType, externalId))
        if (sortCode != null && accountNumber != null) {
            attributes += bankIdentityAttrs(sortCode, accountNumber)
        }
        return ImportAccountIntent(
            key = key,
            match = AccountMatchKey.ByExternalId(externalIdType, externalId),
            name = name,
            openingDate = baseTime,
            source = Source.SampleGenerator,
            attributes = attributes,
        )
    }

    /** A bank identity as the API importer writes it: both halves sharing the natural-key group. */
    private fun bankIdentityAttrs(
        sortCode: String,
        accountNumber: String,
    ): List<NewAttribute> {
        val group = personalCounterpartyKey(sortCode, accountNumber)
        return listOf(
            NewAttribute(AttributeTypeId(WellKnownIds.ACCOUNT_SORT_CODE_ATTR_TYPE_ID), sortCode, group),
            NewAttribute(AttributeTypeId(WellKnownIds.ACCOUNT_ACCOUNT_NUMBER_ATTR_TYPE_ID), accountNumber, group),
        )
    }

    private suspend fun accountsNamed(name: String): Int =
        repositories.accountRepository
            .getAllAccounts()
            .first()
            .count { it.name == name }

    @Test
    fun counterpartiesWithDifferentExternalIdsButOneName_collapseToOneAccount() =
        runDbTest {
            // A provider can mint several external ids for one merchant within a single import (Monzo
            // issued two ids for "Curve"). Both intents must land on one account, not fork a duplicate.
            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        accountsToCreate =
                            listOf(
                                counterpartyByExternalId(LocalAccountKey("a"), "Curve", "id-1"),
                                counterpartyByExternalId(LocalAccountKey("b"), "Curve", "id-2"),
                            ),
                    ),
                )

            assertEquals(1, result.accountsCreated)
            assertEquals(1, accountsNamed("Curve"))
        }

    @Test
    fun uniqueIdMatch_holdsFarOutsideTheBatchDates() =
        runDbTest {
            // A unique-id policy loads only the existing transfers near the batch, plus those its ids name:
            // an export that re-dates a row by a year must still update the row, not import it a second time.
            val checking = createSourceAccount()
            repositories.accountRepository.createAccount(Account(id = AccountId(0), name = "Savings", openingDate = baseTime))
            val savings =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .first { it.name == "Savings" }
                    .id
            val currency = gbp()
            val txId = repositories.importEngine.getOrCreateAttributeType("Transaction ID")

            fun batch(
                timestamp: Instant,
                description: String,
            ) = ImportBatch(
                transfers =
                    listOf(
                        ImportTransfer(
                            rowKey = ImportRowKey.CsvRow(0),
                            fromAccount = AccountRef.Existing(checking),
                            toAccount = AccountRef.Existing(savings),
                            source = Source.SampleGenerator,
                            timestamp = timestamp,
                            description = description,
                            amount = Money(500, currency),
                            attributes = listOf(NewAttribute(txId, "T1")),
                            uniqueKey = mapOf("Transaction ID" to "T1"),
                        ),
                    ),
                dedupePolicy = DedupePolicy.UniqueIdentifier(),
                uniqueKeyExtractor =
                    ExistingUniqueKeyExtractor { transfer ->
                        transfer.attributes.filter { it.attributeType.id == txId }.associate { it.attributeType.name to it.value }
                    },
            )

            assertEquals(1, repositories.importEngine.import(batch(baseTime, "Rent")).transfersImported)
            val result = repositories.importEngine.import(batch(baseTime + 365.days, "Rent (corrected)"))

            assertEquals(0, result.transfersImported)
            assertEquals(1, result.updated)
            assertEquals(
                1,
                repositories.transactionRepository
                    .getTransactionsByAccount(checking)
                    .first()
                    .size,
            )
        }

    @Test
    fun personalCounterpartiesSharingAName_stayDistinctAccounts() =
        runDbTest {
            // Two people can share a name while owning different bank accounts, so a name collision must
            // not merge them — the name fallback applies only to accounts with no bank identity. Account
            // names are globally unique, so the second one is disambiguated by account-number last-4
            // rather than colliding — but it remains a genuinely separate account, not a merge.
            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        accountsToCreate =
                            listOf(
                                counterpartyByExternalId(
                                    LocalAccountKey("a"),
                                    "Nikolay Metchev",
                                    "bank:090128:76266558",
                                    sortCode = "090128",
                                    accountNumber = "76266558",
                                ),
                                counterpartyByExternalId(
                                    LocalAccountKey("b"),
                                    "Nikolay Metchev",
                                    "bank:040004:74006361",
                                    sortCode = "040004",
                                    accountNumber = "74006361",
                                ),
                            ),
                    ),
                )

            assertEquals(2, result.accountsCreated)
            assertEquals(1, accountsNamed("Nikolay Metchev"))
            assertEquals(1, accountsNamed("Nikolay Metchev (6361)"))
        }

    /**
     * An account can own several bank identities: Crypto.com moved its fiat destination from one sort
     * code to another, so payments to the same account arrive under two. Both must resolve to it, or the
     * second one forks a duplicate account that money flows into and never out of.
     */
    @Test
    fun accountWithTwoBankIdentities_matchesOnEither() =
        runDbTest {
            val key = LocalAccountKey("cash")
            val externalIdType = AttributeTypeId(WellKnownIds.ACCOUNT_EXTERNAL_ID_ATTR_TYPE_ID)
            val created =
                repositories.importEngine.import(
                    ImportBatch(
                        accountsToCreate =
                            listOf(
                                ImportAccountIntent(
                                    key = key,
                                    match = AccountMatchKey.ByExternalId(externalIdType, "crypto-com-cash"),
                                    name = "Crypto.com Cash",
                                    openingDate = baseTime,
                                    source = Source.SampleGenerator,
                                    attributes =
                                        listOf(NewAttribute(externalIdType, "crypto-com-cash")) +
                                            bankIdentityAttrs("040541", "00002490") +
                                            bankIdentityAttrs("040736", "01311504"),
                                ),
                            ),
                    ),
                )
            val cashId = created.createdAccountIds.getValue(key)

            // A later import knows the account only by its bank details — once by the old identity, once by
            // the new one. Neither may create an account.
            val second =
                repositories.importEngine.import(
                    ImportBatch(
                        accountsToCreate =
                            listOf(
                                counterpartyByExternalId(
                                    LocalAccountKey("old"),
                                    "FORIS MT LIMITED",
                                    "bank:040541:00002490",
                                    sortCode = "040541",
                                    accountNumber = "00002490",
                                ),
                                counterpartyByExternalId(
                                    LocalAccountKey("new"),
                                    "NIKOLAY IVANOV METCHEV",
                                    "bank:040736:01311504",
                                    sortCode = "040736",
                                    accountNumber = "01311504",
                                ),
                            ),
                    ),
                )

            assertEquals(0, second.accountsCreated)
            assertEquals(cashId, second.createdAccountIds.getValue(LocalAccountKey("old")))
            assertEquals(cashId, second.createdAccountIds.getValue(LocalAccountKey("new")))
        }

    /**
     * Re-importing an account that already holds both identities must upsert the same two groups rather
     * than duplicate them — the group key is seeded from the identity's own values precisely so this is a
     * no-op.
     */
    @Test
    fun reimportOfBothBankIdentities_isIdempotent() =
        runDbTest {
            val externalIdType = AttributeTypeId(WellKnownIds.ACCOUNT_EXTERNAL_ID_ATTR_TYPE_ID)

            fun batch() =
                ImportBatch(
                    accountsToCreate =
                        listOf(
                            ImportAccountIntent(
                                key = LocalAccountKey("cash"),
                                match = AccountMatchKey.ByExternalId(externalIdType, "crypto-com-cash"),
                                name = "Crypto.com Cash",
                                openingDate = baseTime,
                                source = Source.SampleGenerator,
                                adoptOnBankMatch = true,
                                attributes =
                                    listOf(NewAttribute(externalIdType, "crypto-com-cash")) +
                                        bankIdentityAttrs("040541", "00002490") +
                                        bankIdentityAttrs("040736", "01311504"),
                            ),
                        ),
                )

            val cashId =
                repositories.importEngine
                    .import(batch())
                    .createdAccountIds
                    .getValue(LocalAccountKey("cash"))
            val afterFirst = repositories.accountAttributeRepository.getByAccount(cashId).first()
            repositories.importEngine.import(batch())
            val afterSecond = repositories.accountAttributeRepository.getByAccount(cashId).first()

            assertEquals(5, afterFirst.size)
            assertEquals(
                afterFirst.map { Triple(it.attributeType.id, it.value, it.groupKey) }.toSet(),
                afterSecond.map { Triple(it.attributeType.id, it.value, it.groupKey) }.toSet(),
            )
            // Both identities remain distinct groups rather than collapsing into one.
            assertEquals(2, afterSecond.count { it.groupKey.isNotEmpty() } / 2)
            // Stored group keys are opaque UUIDs (minted by the engine), not the natural key seeded by the
            // intent — and stable across the re-import, which is what keeps it idempotent.
            afterSecond.filter { it.groupKey.isNotEmpty() }.forEach { val _ = Uuid.parse(it.groupKey) }
        }

    /**
     * The invariant the API import relies on: a sort code and account number always land in ONE non-empty
     * group, so the two halves of an identity can never be paired with another identity's.
     */
    @Test
    fun importedBankIdentity_storesSortCodeAndAccountNumberInOneUuidGroup() =
        runDbTest {
            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        accountsToCreate =
                            listOf(
                                counterpartyByExternalId(
                                    LocalAccountKey("cp"),
                                    "NIKOLAY IVANOV METCHEV",
                                    "bank:040736:01311504",
                                    sortCode = "040736",
                                    accountNumber = "01311504",
                                ),
                            ),
                    ),
                )
            val id = result.createdAccountIds.getValue(LocalAccountKey("cp"))
            val bankAttrs =
                repositories.accountAttributeRepository
                    .getByAccount(id)
                    .first()
                    .filter {
                        it.attributeType.id.id == WellKnownIds.ACCOUNT_SORT_CODE_ATTR_TYPE_ID ||
                            it.attributeType.id.id == WellKnownIds.ACCOUNT_ACCOUNT_NUMBER_ATTR_TYPE_ID
                    }
            assertEquals(2, bankAttrs.size)
            val groupKeys = bankAttrs.map { it.groupKey }.toSet()
            assertEquals(1, groupKeys.size)
            val groupKey = groupKeys.single()
            assertTrue(groupKey.isNotEmpty())
            val _ = Uuid.parse(groupKey)
        }

    /**
     * The headline regression. Merging the duplicate account away must CARRY its bank identity onto the
     * survivor; otherwise the cascade delete drops the identity and the next import sees an unknown sort
     * code / account number pair and re-creates the very account just merged away.
     */
    @Test
    fun mergedAwayBankIdentity_doesNotResurrectTheAccountOnReimport() =
        runDbTest {
            fun incoming() =
                ImportBatch(
                    accountsToCreate =
                        listOf(
                            counterpartyByExternalId(
                                LocalAccountKey("old"),
                                "Crypto.com Cash",
                                "bank:040541:00002490",
                                sortCode = "040541",
                                accountNumber = "00002490",
                            ),
                            counterpartyByExternalId(
                                LocalAccountKey("new"),
                                "NIKOLAY IVANOV METCHEV",
                                "bank:040736:01311504",
                                sortCode = "040736",
                                accountNumber = "01311504",
                            ),
                        ),
                )

            val created = repositories.importEngine.import(incoming())
            assertEquals(2, created.accountsCreated)
            val keepId = created.createdAccountIds.getValue(LocalAccountKey("old"))
            val dropId = created.createdAccountIds.getValue(LocalAccountKey("new"))

            repositories.importEngine.import(
                ImportBatch.manualEdits(accountMerges = listOf(AccountMergeRequest(deletedId = dropId, survivingId = keepId))),
            )
            assertNull(repositories.accountRepository.getAccountById(dropId).first())

            // The survivor now owns both identities, so re-importing the same data creates nothing.
            val second = repositories.importEngine.import(incoming())
            assertEquals(0, second.accountsCreated)
            assertEquals(0, accountsNamed("NIKOLAY IVANOV METCHEV"))
            assertEquals(keepId, second.createdAccountIds.getValue(LocalAccountKey("new")))
        }

    /** Unmerging must hand the carried identity back, leaving neither account holding both. */
    @Test
    fun unmergingReturnsTheCarriedBankIdentityToTheRestoredAccount() =
        runDbTest {
            val created =
                repositories.importEngine.import(
                    ImportBatch(
                        accountsToCreate =
                            listOf(
                                counterpartyByExternalId(
                                    LocalAccountKey("keep"),
                                    "Crypto.com Cash",
                                    "bank:040541:00002490",
                                    sortCode = "040541",
                                    accountNumber = "00002490",
                                ),
                                counterpartyByExternalId(
                                    LocalAccountKey("drop"),
                                    "NIKOLAY IVANOV METCHEV",
                                    "bank:040736:01311504",
                                    sortCode = "040736",
                                    accountNumber = "01311504",
                                ),
                            ),
                    ),
                )
            val keepId = created.createdAccountIds.getValue(LocalAccountKey("keep"))
            val dropId = created.createdAccountIds.getValue(LocalAccountKey("drop"))
            val keepBefore = repositories.accountAttributeRepository.getByAccount(keepId).first()
            val dropBefore = repositories.accountAttributeRepository.getByAccount(dropId).first()

            repositories.importEngine.import(
                ImportBatch.manualEdits(accountMerges = listOf(AccountMergeRequest(deletedId = dropId, survivingId = keepId))),
            )
            val merge =
                repositories.accountRepository
                    .getReversibleMerges()
                    .first()
                    .first()
            repositories.importEngine.import(ImportBatch.manualEdits(accountUnmerges = listOf(merge.id)))

            fun signature(attrs: List<com.moneymanager.domain.model.AccountAttribute>) =
                attrs.map { Triple(it.attributeType.id, it.value, it.groupKey) }.toSet()

            assertEquals(signature(keepBefore), signature(repositories.accountAttributeRepository.getByAccount(keepId).first()))
            assertEquals(signature(dropBefore), signature(repositories.accountAttributeRepository.getByAccount(dropId).first()))
        }

    @Test
    fun createAccounts_reusesAnExistingAccountWithTheSameName() =
        runDbTest {
            val existing = createSourceAccount()

            val ids =
                repositories.importEngine.createAccounts(
                    listOf(
                        Account(id = AccountId(0), name = "Checking", openingDate = baseTime),
                        // The same name twice in one list must also collapse onto one account.
                        Account(id = AccountId(0), name = "Curve", openingDate = baseTime),
                        Account(id = AccountId(0), name = "Curve", openingDate = baseTime),
                    ),
                ) { Source.SampleGenerator }

            assertEquals(existing, ids[0])
            assertEquals(ids[1], ids[2])
            assertEquals(1, accountsNamed("Curve"))
        }

    @Test
    fun createsAccountAndTransfer_thenDedupesOnReimport() =
        runDbTest {
            val sourceId = createSourceAccount()
            val currency = gbp()
            val source = Source.SampleGenerator

            val first = repositories.importEngine.import(batchWithCounterparty(sourceId, currency, "Coffee", source))
            assertEquals(1, first.accountsCreated)
            assertEquals(1, first.transfersImported)
            assertEquals(0, first.duplicates)

            // Re-import the identical batch: counterparty reused by name, transfer deduped.
            val second = repositories.importEngine.import(batchWithCounterparty(sourceId, currency, "Coffee", source))
            assertEquals(0, second.accountsCreated)
            assertEquals(0, second.transfersImported)
            assertEquals(1, second.duplicates)

            val coffeeShopId =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .first { it.name == "Coffee Shop" }
                    .id
            val transfers = repositories.transactionRepository.getTransactionsByAccount(coffeeShopId).first()
            assertEquals(1, transfers.size)
        }

    /**
     * A re-import deletes every transfer its session created before re-running it, and with a big
     * session that is the slower half of the run — so the delete phase must report progress too,
     * not leave the caller's bar frozen until the re-run starts.
     */
    @Test
    fun deletingTransfers_reportsProgress() =
        runDbTest {
            val sourceId = createSourceAccount()
            val currency = gbp()
            val counterparty = LocalAccountKey("shop")
            val created =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            (0 until 3).map { i ->
                                ImportTransfer(
                                    rowKey = ImportRowKey.CsvRow(i.toLong()),
                                    fromAccount = AccountRef.Existing(sourceId),
                                    toAccount = AccountRef.Local(counterparty),
                                    source = Source.SampleGenerator,
                                    timestamp = baseTime.plus(i.hours),
                                    description = "Row $i",
                                    amount = Money(500 + i.toLong(), currency),
                                )
                            },
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate =
                            listOf(
                                ImportAccountIntent(
                                    key = counterparty,
                                    match = AccountMatchKey.ByName("Shop"),
                                    name = "Shop",
                                    openingDate = baseTime,
                                    source = Source.SampleGenerator,
                                ),
                            ),
                    ),
                )
            val ids = created.createdTransferIds.values.toList()
            assertEquals(3, ids.size)

            val progress = mutableListOf<Progress>()
            repositories.importEngine.import(
                ImportBatch(
                    transfers =
                        ids.map { id ->
                            ImportTransfer(source = Source.Manual, operation = ImportOperation.DELETE, existingId = id)
                        },
                    dedupePolicy = DedupePolicy.None,
                ),
                onProgress = { progress += it },
            )

            val last = progress.last { it.detail == "Deleting transactions" }
            assertEquals(3, last.processed)
            assertEquals(3, last.total)
            assertEquals(1f, last.fraction)
        }

    private fun batchWithAttributes(
        sourceId: AccountId,
        currency: Currency,
        source: Source,
        attributes: List<NewAttribute>,
        description: String = "Coffee",
    ): ImportBatch =
        batchWithCounterparty(sourceId, currency, description, source).let { base ->
            base.copy(transfers = base.transfers.map { it.copy(attributes = attributes) })
        }

    /**
     * Re-importing a row whose existing transfer already carries an attribute of the same type must not
     * violate the UNIQUE(transaction_id, attribute_type_id) constraint: the update path upserts (updates a
     * changed value, keeps an unchanged one, inserts a genuinely new type) instead of blindly inserting.
     * Regression for a Crypto.com CSV re-import crash (existing transfer had an extra reconciliation
     * attribute, so the re-import was classified UPDATED and re-supplied its already-present attributes).
     */
    @Test
    fun reimportUpdatingAttributes_upsertsWithoutUniqueConstraintCrash() =
        runDbTest {
            val sourceId = createSourceAccount()
            val currency = gbp()
            val source = Source.SampleGenerator
            val extId = repositories.importEngine.getOrCreateAttributeType("external-id")
            val note = repositories.importEngine.getOrCreateAttributeType("note")

            // First import creates the transfer with two attributes.
            repositories.importEngine.import(
                batchWithAttributes(
                    sourceId,
                    currency,
                    source,
                    listOf(NewAttribute(extId, "abc"), NewAttribute(note, "keep")),
                ),
            )
            val transferId =
                repositories.transactionRepository
                    .getTransactionsByAccount(sourceId)
                    .first()
                    .single()
                    .id

            // Re-import the same row (same core fields) but drop one attribute and change the other's value.
            // Core fields match, attributes differ -> UPDATED; the re-supplied external-id already exists.
            val result =
                repositories.importEngine.import(
                    batchWithAttributes(sourceId, currency, source, listOf(NewAttribute(extId, "xyz"))),
                )
            assertEquals(0, result.transfersImported)
            assertEquals(1, result.updated)

            // external-id was updated in place; the untouched note attribute is preserved (nothing deleted).
            val attrs =
                repositories.transferAttributeRepository
                    .getByTransaction(transferId)
                    .first()
                    .associate { it.attributeType.name to it.value }
            assertEquals(mapOf("external-id" to "xyz", "note" to "keep"), attrs)
        }

    @Test
    fun dissimilarTransfer_isImportedNotDeduped() =
        runDbTest {
            val sourceId = createSourceAccount()
            val currency = gbp()
            val source = Source.SampleGenerator

            repositories.importEngine.import(
                batchWithCounterparty(sourceId, currency, "Tesco groceries weekly shop", source, "tesco", "Tesco"),
            )

            // A genuinely different description (low similarity) must NOT be treated as a fuzzy duplicate.
            val changedBatch =
                batchWithCounterparty(sourceId, currency, "British Gas direct debit", source, "tesco", "Tesco")
            val result = repositories.importEngine.import(changedBatch)
            assertEquals(1, result.transfersImported)
            assertEquals(0, result.duplicates)
            assertEquals(0, result.accountsCreated) // counterparty reused by name

            val tescoId =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .first { it.name == "Tesco" }
                    .id
            val transfers = repositories.transactionRepository.getTransactionsByAccount(tescoId).first()
            assertEquals(2, transfers.size)
        }

    @Test
    fun createsPeopleAndOwnership() =
        runDbTest {
            val sourceId = createSourceAccount()
            val currency = gbp()
            val source = Source.SampleGenerator
            val aliceKey = LocalPersonKey("alice")
            val bobKey = LocalPersonKey("bob")

            val batch =
                batchWithCounterparty(sourceId, currency, "Coffee", source).copy(
                    peopleToCreate =
                        listOf(
                            ImportPersonIntent(
                                key = aliceKey,
                                match = PersonMatchKey.ByNameKey("alice smith"),
                                firstName = "Alice",
                                lastName = "Smith",
                                source = source,
                            ),
                            ImportPersonIntent(
                                key = bobKey,
                                match = PersonMatchKey.ByNameKey("bob jones"),
                                firstName = "Bob",
                                lastName = "Jones",
                                source = source,
                            ),
                        ),
                    ownerships =
                        listOf(
                            ImportOwnershipIntent(personKey = aliceKey, account = AccountRef.Existing(sourceId), source = source),
                            ImportOwnershipIntent(personKey = bobKey, account = AccountRef.Existing(sourceId), source = source),
                        ),
                )

            val result = repositories.importEngine.import(batch)
            assertEquals(2, result.peopleCreated)

            val people = repositories.personRepository.getAllPeople().first()
            assertEquals(2, people.size)
            assertEquals(setOf("Alice Smith", "Bob Jones"), people.map { it.fullName }.toSet())
            val ownerships = repositories.personAccountOwnershipRepository.getOwnershipsByAccount(sourceId).first()
            assertEquals(2, ownerships.size)
        }

    @Test
    fun categoryCreateUpdateDeleteViaImport() =
        runDbTest {
            val key = LocalCategoryKey("food")
            val created =
                repositories.importEngine.import(
                    ImportBatch.manualEdits(
                        categories = listOf(ImportCategoryIntent(key = key, source = Source.Manual, name = "Food")),
                    ),
                )
            val id = created.createdCategoryIds.getValue(key)
            assertTrue(
                repositories.categoryRepository
                    .getAllCategories()
                    .first()
                    .any { it.id == id && it.name == "Food" },
            )

            repositories.importEngine.import(
                ImportBatch.manualEdits(
                    categories =
                        listOf(
                            ImportCategoryIntent(
                                key = key,
                                source = Source.Manual,
                                operation = ImportOperation.UPDATE,
                                existingId = id,
                                category = Category(id = id, name = "Groceries"),
                            ),
                        ),
                ),
            )
            assertEquals(
                "Groceries",
                repositories.categoryRepository
                    .getCategoryById(id)
                    .first()
                    ?.name,
            )

            repositories.importEngine.import(
                ImportBatch.manualEdits(
                    categories =
                        listOf(
                            ImportCategoryIntent(
                                key = key,
                                source = Source.Manual,
                                operation = ImportOperation.DELETE,
                                existingId = id,
                            ),
                        ),
                ),
            )
            assertNull(repositories.categoryRepository.getCategoryById(id).first())
        }

    @Test
    fun createAccountThenOwnByLocalKey() =
        runDbTest {
            val accountKey = LocalAccountKey("savings")
            val personKey = LocalPersonKey("owner")
            val result =
                repositories.importEngine.import(
                    ImportBatch.manualEdits(
                        accounts =
                            listOf(
                                ImportAccountIntent(
                                    key = accountKey,
                                    source = Source.Manual,
                                    name = "Savings",
                                    openingDate = baseTime,
                                ),
                            ),
                        people =
                            listOf(
                                ImportPersonIntent(key = personKey, source = Source.Manual, firstName = "Dana"),
                            ),
                        ownerships =
                            listOf(
                                ImportOwnershipIntent(
                                    source = Source.Manual,
                                    personKey = personKey,
                                    account = AccountRef.Local(accountKey),
                                ),
                            ),
                    ),
                )
            val accountId = result.createdAccountIds.getValue(accountKey)
            val personId = result.createdPersonIds.getValue(personKey)
            val ownerships = repositories.personAccountOwnershipRepository.getOwnershipsByAccount(accountId).first()
            assertEquals(listOf(personId), ownerships.map { it.personId })
        }

    @Test
    fun accountUpdateAndDeleteViaImport() =
        runDbTest {
            val key = LocalAccountKey("acct")
            val accountId =
                repositories.importEngine
                    .import(
                        ImportBatch.manualEdits(
                            accounts =
                                listOf(
                                    ImportAccountIntent(key = key, source = Source.Manual, name = "Old", openingDate = baseTime),
                                ),
                        ),
                    ).createdAccountIds
                    .getValue(key)

            repositories.importEngine.import(
                ImportBatch.manualEdits(
                    accounts =
                        listOf(
                            ImportAccountIntent(
                                key = key,
                                source = Source.Manual,
                                operation = ImportOperation.UPDATE,
                                existingId = accountId,
                                account =
                                    repositories.accountRepository
                                        .getAccountById(accountId)
                                        .first()!!
                                        .copy(name = "New"),
                            ),
                        ),
                ),
            )
            assertEquals(
                "New",
                repositories.accountRepository
                    .getAccountById(accountId)
                    .first()
                    ?.name,
            )

            repositories.importEngine.import(
                ImportBatch.manualEdits(
                    accounts =
                        listOf(
                            ImportAccountIntent(
                                key = key,
                                source = Source.Manual,
                                operation = ImportOperation.DELETE,
                                existingId = accountId,
                            ),
                        ),
                ),
            )
            assertNull(repositories.accountRepository.getAccountById(accountId).first())
        }

    @Test
    fun personDeleteViaImport() =
        runDbTest {
            val key = LocalPersonKey("p")
            val personId: PersonId =
                repositories.importEngine
                    .import(
                        ImportBatch.manualEdits(
                            people = listOf(ImportPersonIntent(key = key, source = Source.Manual, firstName = "Temp")),
                        ),
                    ).createdPersonIds
                    .getValue(key)
            assertTrue(
                repositories.personRepository
                    .getAllPeople()
                    .first()
                    .any { it.id == personId },
            )

            repositories.importEngine.import(
                ImportBatch.manualEdits(
                    people =
                        listOf(
                            ImportPersonIntent(
                                key = key,
                                source = Source.Manual,
                                operation = ImportOperation.DELETE,
                                existingId = personId,
                            ),
                        ),
                ),
            )
            assertTrue(
                repositories.personRepository
                    .getAllPeople()
                    .first()
                    .none { it.id == personId },
            )
        }

    @Test
    fun accountMergeAndUnmergeViaImport() =
        runDbTest {
            val currency = gbp()
            val keepKey = LocalAccountKey("keep")
            val dropKey = LocalAccountKey("drop")
            val funded = LocalAccountKey("funded")
            // Create two accounts plus one transfer into the dropped account, so the merge reassigns it.
            val created =
                repositories.importEngine.import(
                    ImportBatch.manualEdits(
                        accounts =
                            listOf(
                                ImportAccountIntent(key = keepKey, source = Source.Manual, name = "Keep", openingDate = baseTime),
                                ImportAccountIntent(key = dropKey, source = Source.Manual, name = "Drop", openingDate = baseTime),
                                ImportAccountIntent(key = funded, source = Source.Manual, name = "Funder", openingDate = baseTime),
                            ),
                        transfers =
                            listOf(
                                ImportTransfer(
                                    source = Source.Manual,
                                    fromAccount = AccountRef.Local(funded),
                                    toAccount = AccountRef.Local(dropKey),
                                    timestamp = baseTime,
                                    description = "seed",
                                    amount = Money.fromDisplayValue("5", currency),
                                ),
                            ),
                    ),
                )
            val keepId = created.createdAccountIds.getValue(keepKey)
            val dropId = created.createdAccountIds.getValue(dropKey)

            repositories.importEngine.import(
                ImportBatch.manualEdits(accountMerges = listOf(AccountMergeRequest(deletedId = dropId, survivingId = keepId))),
            )
            assertNull(repositories.accountRepository.getAccountById(dropId).first())

            val merge =
                repositories.accountRepository
                    .getReversibleMerges()
                    .first()
                    .first()
            repositories.importEngine.import(ImportBatch.manualEdits(accountUnmerges = listOf(merge.id)))
            assertTrue(repositories.accountRepository.getAccountById(dropId).first() != null)
        }

    @Test
    fun conversion_isBookedAsATradeOnTheOwnAccount_excludedWithItsTransfer_andOnlyOnce() =
        runDbTest {
            val checkingId = createSourceAccount()
            val gbp = gbp()
            repositories.currencyRepository.upsertCurrencyByCode("USD", "US Dollar")
            val usd =
                repositories.currencyRepository
                    .getAllCurrencies()
                    .first()
                    .first { it.code == "USD" }
            val excluded = AttributeTypeId(WellKnownIds.EXCLUDED_ATTR_TYPE_ID)

            // A USD 13.84 purchase the GBP account settled as GBP 10.98, and a declined one.
            fun payment(
                row: Long,
                declined: Boolean,
            ) = ImportTransfer(
                rowKey = ImportRowKey.CsvRow(row),
                fromAccount = AccountRef.Existing(checkingId),
                toAccount = AccountRef.Local(LocalAccountKey("uber")),
                source = Source.SampleGenerator,
                timestamp = baseTime + row.hours,
                description = "Uber",
                amount = Money.fromDisplayValue(BigDecimal("13.84"), usd),
                attributes = if (declined) listOf(NewAttribute(excluded, "declined")) else emptyList(),
                conversion = ImportConversion(settled = Money.fromDisplayValue(BigDecimal("10.98"), gbp), incoming = false),
            )

            suspend fun importBoth() =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers = listOf(payment(0, declined = false), payment(1, declined = true)),
                        accountsToCreate =
                            listOf(
                                ImportAccountIntent(
                                    key = LocalAccountKey("uber"),
                                    match = AccountMatchKey.ByName("Uber"),
                                    name = "Uber",
                                    openingDate = baseTime,
                                    source = Source.SampleGenerator,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.FuzzyAllFields(),
                    ),
                )
            importBoth()
            importBoth()

            val trades =
                repositories.tradeRepository
                    .getTradesByAccount(checkingId)
                    .first()
                    .sortedBy { it.timestamp }
            assertEquals(2, trades.size, "one conversion per payment, and none again for the re-imported duplicates")
            trades.forEach {
                assertEquals(checkingId, it.fromAccountId)
                assertEquals(checkingId, it.toAccountId)
                assertEquals("GBP", it.from.asset.code)
                assertEquals("USD", it.to.asset.code)
            }
            assertTrue(
                repositories.tradeRepository
                    .getAttributes(trades[0].id)
                    .first()
                    .none { it.attributeType.id == excluded },
            )
            assertEquals(
                "declined",
                repositories.tradeRepository
                    .getAttributes(trades[1].id)
                    .first()
                    .single { it.attributeType.id == excluded }
                    .value,
                "the declined payment's conversion is excluded with it",
            )
        }

    @Test
    fun passThrough_expandsIntoTwoLinkedLegs_conduitNetsToZero() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val source = Source.SampleGenerator
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(1010, currency)

            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                // The funding leg: card -> Curve. The engine synthesises the spend leg
                                // (Curve -> merchant) from [passThrough] and links the two.
                                ImportTransfer(
                                    rowKey = ImportRowKey.CsvRow(0),
                                    fromAccount = AccountRef.Existing(cardId),
                                    toAccount = AccountRef.Local(curve),
                                    source = source,
                                    timestamp = baseTime,
                                    description = "Curve",
                                    amount = amount,
                                    passThrough =
                                        ImportPassThrough(
                                            conduits = listOf(AccountRef.Local(curve)),
                                            merchantTarget = AccountRef.Local(merchant),
                                            amount = amount,
                                            spendDescriptions = listOf("National Lottery"),
                                            relationshipTypeId =
                                                RelationshipTypeId(WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID),
                                        ),
                                ),
                            ),
                        dedupePolicy = DedupePolicy.FuzzyAllFields(),
                        accountsToCreate =
                            listOf(
                                ImportAccountIntent(
                                    key = curve,
                                    match = AccountMatchKey.ByName("Curve"),
                                    name = "Curve",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = merchant,
                                    match = AccountMatchKey.ByName("National Lottery"),
                                    name = "National Lottery",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                            ),
                    ),
                )

            // Only the funding leg counts as an imported transfer (the spend leg is interleaved like a fee).
            assertEquals(2, result.accountsCreated)
            assertEquals(1, result.transfersImported)

            val accounts = repositories.accountRepository.getAllAccounts().first()
            val curveId = accounts.first { it.name == "Curve" }.id
            val merchantId = accounts.first { it.name == "National Lottery" }.id

            // The conduit nets to zero: one leg in (card -> Curve), one out (Curve -> merchant).
            val curveRows = repositories.transactionRepository.getTransactionsByAccount(curveId).first()
            assertEquals(2, curveRows.size)
            val curveNet =
                curveRows.fold(BigInteger.ZERO) { acc, t ->
                    acc +
                        when (curveId) {
                            t.targetAccountId -> t.amount.amount
                            t.sourceAccountId -> -t.amount.amount
                            else -> BigInteger.ZERO
                        }
                }
            assertEquals(BigInteger.ZERO, curveNet)

            // The merchant receives the spend exactly once.
            val merchantRows = repositories.transactionRepository.getTransactionsByAccount(merchantId).first()
            assertEquals(1, merchantRows.size)

            // The funding leg (id1) links to the spend leg (id2) via the pass-through relationship.
            val fundingId = result.createdTransferIds.getValue(ImportRowKey.CsvRow(0))
            val relationship =
                repositories.relationshipRepository
                    .getByTransaction(fundingId)
                    .first()
                    .single()
            assertEquals(fundingId, relationship.primary)
            assertEquals("pass-through", relationship.relationshipType.name)
        }

    @Test
    fun passThrough_spendLegFollowsTheFundingLegsExclusionOnReimport() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val excluded = AttributeTypeId(WellKnownIds.EXCLUDED_ATTR_TYPE_ID)

            // The same row twice: first reported deleted (excluded), then un-deleted. The source owns the
            // excluded attribute, so the re-import drops it — and the spend leg must follow.
            suspend fun importRow(deleted: Boolean) =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                ImportTransfer(
                                    rowKey = ImportRowKey.CsvRow(0),
                                    fromAccount = AccountRef.Existing(cardId),
                                    toAccount = AccountRef.Local(LocalAccountKey("curve")),
                                    source = Source.SampleGenerator,
                                    timestamp = baseTime,
                                    description = "Curve",
                                    amount = Money(1010, currency),
                                    attributes = if (deleted) listOf(NewAttribute(excluded, "deleted")) else emptyList(),
                                    ownedAttributes = mapOf(excluded to setOf("deleted")),
                                    passThrough =
                                        ImportPassThrough(
                                            conduits = listOf(AccountRef.Local(LocalAccountKey("curve"))),
                                            merchantTarget = AccountRef.Local(LocalAccountKey("merchant")),
                                            amount = Money(1010, currency),
                                            spendDescriptions = listOf("National Lottery"),
                                            relationshipTypeId = RelationshipTypeId(WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID),
                                        ),
                                ),
                            ),
                        dedupePolicy = DedupePolicy.FuzzyAllFields(),
                        accountsToCreate =
                            listOf("curve" to "Curve", "merchant" to "National Lottery").map { [key, name] ->
                                ImportAccountIntent(
                                    key = LocalAccountKey(key),
                                    match = AccountMatchKey.ByName(name),
                                    name = name,
                                    openingDate = baseTime,
                                    source = Source.SampleGenerator,
                                )
                            },
                    ),
                )

            suspend fun spendLegExcluded(): Boolean {
                val merchantId =
                    repositories.accountRepository
                        .getAllAccounts()
                        .first()
                        .first { it.name == "National Lottery" }
                        .id
                val spend =
                    repositories.transactionRepository
                        .getTransactionsByAccount(merchantId)
                        .first()
                        .single()
                return spend.attributes.any { it.attributeType.id == excluded }
            }

            importRow(deleted = true)
            assertTrue(spendLegExcluded(), "a deleted row's spend leg is excluded with it")

            importRow(deleted = false)
            assertEquals(false, spendLegExcluded(), "un-deleting the row brings its spend leg back")
        }

    @Test
    fun passThrough_chainExpandsIntoLinkedLegs_everyConduitNetsToZero() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val source = Source.SampleGenerator
            val curve = LocalAccountKey("curve")
            val paypal = LocalAccountKey("paypal")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(2700, currency)

            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                // Funding leg card -> Curve; the engine synthesises Curve -> PayPal and
                                // PayPal -> merchant, chained via pass-through relationships.
                                ImportTransfer(
                                    rowKey = ImportRowKey.CsvRow(0),
                                    fromAccount = AccountRef.Existing(cardId),
                                    toAccount = AccountRef.Local(curve),
                                    source = source,
                                    timestamp = baseTime,
                                    description = "CRV*PAYPAL *THEPIHUT 0",
                                    amount = amount,
                                    passThrough =
                                        ImportPassThrough(
                                            conduits = listOf(AccountRef.Local(curve), AccountRef.Local(paypal)),
                                            merchantTarget = AccountRef.Local(merchant),
                                            amount = amount,
                                            spendDescriptions = listOf("PAYPAL *THEPIHUT 0", "THEPIHUT 0"),
                                            relationshipTypeId =
                                                RelationshipTypeId(WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID),
                                        ),
                                ),
                            ),
                        dedupePolicy = DedupePolicy.FuzzyAllFields(),
                        accountsToCreate =
                            listOf(
                                ImportAccountIntent(
                                    key = curve,
                                    match = AccountMatchKey.ByName("Curve"),
                                    name = "Curve",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = paypal,
                                    match = AccountMatchKey.ByName("PayPal"),
                                    name = "PayPal",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = merchant,
                                    match = AccountMatchKey.ByName("THEPIHUT 0"),
                                    name = "THEPIHUT 0",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                            ),
                    ),
                )

            assertEquals(3, result.accountsCreated)
            assertEquals(1, result.transfersImported)

            val accounts = repositories.accountRepository.getAllAccounts().first()
            val curveId = accounts.first { it.name == "Curve" }.id
            val paypalId = accounts.first { it.name == "PayPal" }.id
            val merchantId = accounts.first { it.name == "THEPIHUT 0" }.id

            // Every intermediate conduit nets to zero; the merchant receives the spend exactly once.
            for (conduitId in listOf(curveId, paypalId)) {
                val rows = repositories.transactionRepository.getTransactionsByAccount(conduitId).first()
                assertEquals(2, rows.size)
                val net =
                    rows.fold(BigInteger.ZERO) { acc, t ->
                        acc +
                            when (conduitId) {
                                t.targetAccountId -> t.amount.amount
                                t.sourceAccountId -> -t.amount.amount
                                else -> BigInteger.ZERO
                            }
                    }
                assertEquals(BigInteger.ZERO, net)
            }
            val merchantRows = repositories.transactionRepository.getTransactionsByAccount(merchantId).first()
            assertEquals(1, merchantRows.size)

            // Relationships chain main -> leg1 -> leg2 (each id1 links to the next leg as id2).
            val fundingId2 = result.createdTransferIds.getValue(ImportRowKey.CsvRow(0))
            val leg1 = spendLegOf(fundingId2)
            val leg2 = spendLegOf(leg1)
            val leg1Transfer = repositories.transactionRepository.getTransactionById(leg1.id).first()
            val leg2Transfer = repositories.transactionRepository.getTransactionById(leg2.id).first()
            assertEquals("PAYPAL *THEPIHUT 0", leg1Transfer?.description)
            assertEquals(curveId, leg1Transfer?.sourceAccountId)
            assertEquals(paypalId, leg1Transfer?.targetAccountId)
            assertEquals("THEPIHUT 0", leg2Transfer?.description)
            assertEquals(paypalId, leg2Transfer?.sourceAccountId)
            assertEquals(merchantId, leg2Transfer?.targetAccountId)
        }

    @Test
    fun passThrough_chainCancellation_linksEachLegToItsOriginal() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val source = Source.SampleGenerator
            val curve = LocalAccountKey("curve")
            val paypal = LocalAccountKey("paypal")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(2700, currency)

            fun chainRow(
                rowIndex: Long,
                timestamp: Instant,
                description: String,
                incoming: Boolean,
            ) = ImportTransfer(
                rowKey = ImportRowKey.CsvRow(rowIndex),
                fromAccount = if (incoming) AccountRef.Local(curve) else AccountRef.Existing(cardId),
                toAccount = if (incoming) AccountRef.Existing(cardId) else AccountRef.Local(curve),
                source = source,
                timestamp = timestamp,
                description = description,
                amount = amount,
                passThrough =
                    ImportPassThrough(
                        conduits = listOf(AccountRef.Local(curve), AccountRef.Local(paypal)),
                        merchantTarget = AccountRef.Local(merchant),
                        amount = amount,
                        spendDescriptions = listOf("PAYPAL *THEPIHUT 0", "THEPIHUT 0"),
                        relationshipTypeId = RelationshipTypeId(WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID),
                        incoming = incoming,
                    ),
            )

            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                chainRow(0, baseTime, "CRV*PAYPAL *THEPIHUT 0", incoming = false),
                                chainRow(1, baseTime.plus(1.hours), "Cancellation: Crv*Paypal *Thepihut 0", incoming = true),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate =
                            listOf(
                                ImportAccountIntent(
                                    key = curve,
                                    match = AccountMatchKey.ByName("Curve"),
                                    name = "Curve",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = paypal,
                                    match = AccountMatchKey.ByName("PayPal"),
                                    name = "PayPal",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = merchant,
                                    match = AccountMatchKey.ByName("THEPIHUT 0"),
                                    name = "THEPIHUT 0",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                            ),
                    ),
                )
            assertEquals(2, result.transfersImported)

            val chargeLeg1 = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(0)))
            val chargeLeg2 = spendLegOf(chargeLeg1)
            val cancelLeg1 = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(1)))
            val cancelLeg2 = spendLegOf(cancelLeg1)

            // Each cancellation leg reverses the corresponding original leg (per-hop pairing), and
            // every chain account nets to zero across charge + cancellation.
            val cancelLeg1Reversal = reversalLinksOf(cancelLeg1).single()
            assertEquals(cancelLeg1, cancelLeg1Reversal.primary)
            assertEquals(chargeLeg1, cancelLeg1Reversal.related)
            val cancelLeg2Reversal = reversalLinksOf(cancelLeg2).single()
            assertEquals(cancelLeg2, cancelLeg2Reversal.primary)
            assertEquals(chargeLeg2, cancelLeg2Reversal.related)

            val accounts = repositories.accountRepository.getAllAccounts().first()
            for (name in listOf("Curve", "PayPal", "THEPIHUT 0")) {
                val accountId = accounts.first { it.name == name }.id
                val net =
                    repositories.transactionRepository
                        .getTransactionsByAccount(accountId)
                        .first()
                        .fold(BigInteger.ZERO) { acc, t ->
                            acc +
                                when (accountId) {
                                    t.targetAccountId -> t.amount.amount
                                    t.sourceAccountId -> -t.amount.amount
                                    else -> BigInteger.ZERO
                                }
                        }
                assertEquals(BigInteger.ZERO, net, "account $name should net to zero")
            }

            // The originals are consumed: a second identical cancellation finds nothing to reverse.
            // The account intents resolve to the already-created accounts by name (nothing new is made).
            val second =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(chainRow(2, baseTime.plus(2.hours), "Cancellation: Crv*Paypal *Thepihut 0", incoming = true)),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate =
                            listOf(
                                ImportAccountIntent(
                                    key = curve,
                                    match = AccountMatchKey.ByName("Curve"),
                                    name = "Curve",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = paypal,
                                    match = AccountMatchKey.ByName("PayPal"),
                                    name = "PayPal",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                                ImportAccountIntent(
                                    key = merchant,
                                    match = AccountMatchKey.ByName("THEPIHUT 0"),
                                    name = "THEPIHUT 0",
                                    openingDate = baseTime,
                                    source = source,
                                ),
                            ),
                    ),
                )
            val secondCancelLeg1 = spendLegOf(second.createdTransferIds.getValue(ImportRowKey.CsvRow(2)))
            val secondCancelLeg2 = spendLegOf(secondCancelLeg1)
            assertEquals(emptyList(), reversalLinksOf(secondCancelLeg1))
            assertEquals(emptyList(), reversalLinksOf(secondCancelLeg2))
        }

    /** A pass-through row: the funding leg card <-> Curve plus the [ImportPassThrough] spend leg. */
    private fun passThroughRow(
        rowIndex: Long,
        cardId: AccountId,
        curve: LocalAccountKey,
        merchant: LocalAccountKey,
        amount: Money,
        timestamp: Instant,
        description: String,
        incoming: Boolean,
        merchantName: String = "Navan",
    ) = ImportTransfer(
        rowKey = ImportRowKey.CsvRow(rowIndex),
        fromAccount = if (incoming) AccountRef.Local(curve) else AccountRef.Existing(cardId),
        toAccount = if (incoming) AccountRef.Existing(cardId) else AccountRef.Local(curve),
        source = Source.SampleGenerator,
        timestamp = timestamp,
        description = description,
        amount = amount,
        passThrough =
            ImportPassThrough(
                conduits = listOf(AccountRef.Local(curve)),
                merchantTarget = AccountRef.Local(merchant),
                amount = amount,
                spendDescriptions = listOf(merchantName),
                relationshipTypeId = RelationshipTypeId(WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID),
                incoming = incoming,
            ),
    )

    private fun passThroughAccountIntents(
        curve: LocalAccountKey,
        merchant: LocalAccountKey,
        merchantName: String = "Navan",
    ) = listOf(
        ImportAccountIntent(
            key = curve,
            match = AccountMatchKey.ByName("Curve"),
            name = "Curve",
            openingDate = baseTime,
            source = Source.SampleGenerator,
        ),
        ImportAccountIntent(
            key = merchant,
            match = AccountMatchKey.ByName(merchantName),
            name = merchantName,
            openingDate = baseTime,
            source = Source.SampleGenerator,
        ),
    )

    /** The next leg linked FROM [fundingId] via its outgoing pass-through relationship (chains walk leg by leg). */
    private suspend fun spendLegOf(fundingId: TransferId): TransferId =
        repositories.relationshipRepository
            .getByTransaction(fundingId)
            .first()
            .single { it.relationshipType.name == "pass-through" && it.primary == fundingId }
            .related as TransferId

    private suspend fun reversalLinksOf(transferId: TransferId) =
        repositories.relationshipRepository
            .getByTransaction(transferId)
            .first()
            .filter { it.relationshipType.name == WellKnownIds.REVERSAL_RELATIONSHIP_TYPE_NAME }

    @Test
    fun passThrough_incomingRefund_reversesLegsAndLinksToChargeInSameBatch() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(36358, currency)

            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                passThroughRow(0, cardId, curve, merchant, amount, baseTime, "Crv*Navan", incoming = false),
                                passThroughRow(
                                    1,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(1.hours),
                                    "Refund: Crv*Navan",
                                    incoming = true,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                )
            assertEquals(2, result.transfersImported)

            val accounts = repositories.accountRepository.getAllAccounts().first()
            val curveId = accounts.first { it.name == "Curve" }.id
            val merchantId = accounts.first { it.name == "Navan" }.id

            // The refund's funding leg runs conduit -> card and its spend leg merchant -> conduit.
            val refundFundingId = result.createdTransferIds.getValue(ImportRowKey.CsvRow(1))
            val refundFunding =
                repositories.transactionRepository
                    .getTransactionById(refundFundingId.id)
                    .first()!!
            assertEquals(curveId, refundFunding.sourceAccountId)
            assertEquals(cardId, refundFunding.targetAccountId)
            val refundSpendId = spendLegOf(refundFundingId)
            val refundSpend = repositories.transactionRepository.getTransactionById(refundSpendId.id).first()!!
            assertEquals(merchantId, refundSpend.sourceAccountId)
            assertEquals(curveId, refundSpend.targetAccountId)

            // Charge + refund cancel out on both the conduit and the merchant.
            listOf(curveId, merchantId).forEach { accountId ->
                val net =
                    repositories.transactionRepository
                        .getTransactionsByAccount(accountId)
                        .first()
                        .fold(BigInteger.ZERO) { acc, t ->
                            acc +
                                when (accountId) {
                                    t.targetAccountId -> t.amount.amount
                                    t.sourceAccountId -> -t.amount.amount
                                    else -> BigInteger.ZERO
                                }
                        }
                assertEquals(BigInteger.ZERO, net, "account $accountId should net to zero")
            }

            // The refund's spend leg (id1) links to the original charge's spend leg (id2) via the
            // seeded reversal relationship type.
            val chargeSpendId = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(0)))
            val reversal = reversalLinksOf(refundSpendId).single()
            assertEquals(refundSpendId, reversal.primary)
            assertEquals(chargeSpendId, reversal.related)
            // The seeded reversal relationship type carries id 4 (see StaticSeed.sq).
            assertEquals(RelationshipTypeId(4), reversal.relationshipType.id)
        }

    @Test
    fun passThrough_refundInLaterImport_linksToPersistedCharge() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(36358, currency)

            val first =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(passThroughRow(0, cardId, curve, merchant, amount, baseTime, "Crv*Navan", incoming = false)),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                )
            val second =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                passThroughRow(
                                    0,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(1.hours),
                                    "Refund: Crv*Navan",
                                    incoming = true,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                )

            val chargeSpendId = spendLegOf(first.createdTransferIds.getValue(ImportRowKey.CsvRow(0)))
            val refundSpendId = spendLegOf(second.createdTransferIds.getValue(ImportRowKey.CsvRow(0)))
            val reversal = reversalLinksOf(refundSpendId).single()
            assertEquals(refundSpendId, reversal.primary)
            assertEquals(chargeSpendId, reversal.related)
        }

    @Test
    fun passThrough_chainOfRefundsAndReversals_linksPairwiseConsumingEachLegOnce() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(36358, currency)

            // The observed Crypto.com sequence: charge, refund, refund reversal, refund again.
            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                passThroughRow(0, cardId, curve, merchant, amount, baseTime, "Crv*Navan", incoming = false),
                                passThroughRow(
                                    1,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(1.hours),
                                    "Refund: Crv*Navan",
                                    incoming = true,
                                ),
                                passThroughRow(
                                    2,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(2.hours),
                                    "Refund reversal: Crv*Navan",
                                    incoming = false,
                                ),
                                passThroughRow(
                                    3,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(3.hours),
                                    "Refund: Crv*Navan",
                                    incoming = true,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                )

            val spendIds =
                (0L..3L).map { spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(it))) }
            // Pairwise: refund -> charge, reversal -> refund, second refund -> reversal.
            (1..3).forEach { i ->
                val reversal = reversalLinksOf(spendIds[i]).single { it.primary == spendIds[i] }
                assertEquals(spendIds[i - 1], reversal.related, "row $i should reverse row ${i - 1}")
            }
            // Each leg is consumed at most once: exactly 3 links, all id2s distinct.
            val allLinks = spendIds.flatMap { reversalLinksOf(it) }.distinct()
            assertEquals(3, allLinks.size)
            assertEquals(3, allLinks.map { it.related }.toSet().size)
        }

    @Test
    fun passThrough_refundInLaterChunk_linksAcrossChunkBoundary() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(36358, currency)

            // batchSize = 1 puts every row in its own chunk (own transaction), so the refund's in-batch
            // reversal target lives in an earlier chunk and must resolve to the already-created real id.
            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                passThroughRow(0, cardId, curve, merchant, amount, baseTime, "Crv*Navan", incoming = false),
                                passThroughRow(
                                    1,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(1.hours),
                                    "Refund: Crv*Navan",
                                    incoming = true,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                    batchSize = 1,
                )
            assertEquals(2, result.transfersImported)

            val chargeSpendId = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(0)))
            val refundSpendId = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(1)))
            val reversal = reversalLinksOf(refundSpendId).single()
            assertEquals(refundSpendId, reversal.primary)
            assertEquals(chargeSpendId, reversal.related)
        }

    @Test
    fun passThrough_refundWithDifferentAmount_getsNoReversalLink() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")

            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                passThroughRow(0, cardId, curve, merchant, Money(36358, currency), baseTime, "Crv*Navan", incoming = false),
                                passThroughRow(
                                    1,
                                    cardId,
                                    curve,
                                    merchant,
                                    Money(12345, currency),
                                    baseTime.plus(1.hours),
                                    "Refund: Crv*Navan",
                                    incoming = true,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                )

            val refundSpendId = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(1)))
            assertTrue(reversalLinksOf(refundSpendId).isEmpty())
        }

    @Test
    fun passThrough_repeatChargesSameDirection_getNoReversalLink() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(1400, currency)

            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                passThroughRow(0, cardId, curve, merchant, amount, baseTime, "Crv*Zipcar Trip Oct05", incoming = false),
                                passThroughRow(
                                    1,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(1.hours),
                                    "Crv*Zipcar Trip Oct05",
                                    incoming = false,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                )

            (0L..1L).forEach { row ->
                val spendId = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(row)))
                assertTrue(reversalLinksOf(spendId).isEmpty(), "row $row must not link")
            }
        }

    @Test
    fun updateWithoutExistingIdFailsValidation() =
        runDbTest {
            assertFailsWith<IllegalArgumentException> {
                repositories.importEngine.import(
                    ImportBatch.manualEdits(
                        categories =
                            listOf(
                                ImportCategoryIntent(
                                    key = LocalCategoryKey("x"),
                                    source = Source.Manual,
                                    operation = ImportOperation.UPDATE,
                                    category = Category(id = 1, name = "X"),
                                ),
                            ),
                    ),
                )
            }
        }

    @Test
    fun cryptoTrade_createsCryptoAssetAndTrade_withFullPrecisionBalances() =
        runDbTest {
            val e = repositories.importEngine
            val bank = repositories.accountRepository.createAccount(Account(id = AccountId(0), name = "Bank", openingDate = baseTime))
            val wallet =
                repositories.accountRepository.createAccount(
                    Account(id = AccountId(0), name = "ETH Wallet", openingDate = baseTime),
                )
            val gbp = repositories.currencyRepository.getCurrencyByCode("GBP").first()!!

            // Crypto asset created on demand via the engine; scale/name come from the registry.
            val ethId = e.createCrypto("ETH")
            val eth = repositories.cryptoRepository.getCryptoAssetById(ethId).first()!!
            assertEquals("Ethereum", eth.name)
            assertEquals(1_000_000_000_000_000_000L, eth.scaleFactor)

            // Buy 100 ETH for £250,000. 100 ETH = 1e20 wei — far beyond Long.MAX, must stay exact.
            val tradeId =
                e.createTrade(
                    timestamp = baseTime,
                    description = "Buy ETH",
                    fromAccountId = bank,
                    fromAmount = Money.fromDisplayValue("250000", gbp),
                    toAccountId = wallet,
                    toAmount = Money.fromDisplayValue("100", eth),
                )
            repositories.maintenanceService.refreshMaterializedViews()

            // The trade round-trips with both legs' assets.
            val trade = repositories.tradeRepository.getTradeById(tradeId).first()!!
            assertEquals("GBP", trade.from.asset.code)
            assertEquals("ETH", trade.to.asset.code)
            assertEquals(BigInteger("100000000000000000000"), trade.to.amount)

            // Balances reflect the trade's two legs at full precision.
            val balances = repositories.transactionRepository.getAccountBalances().first()
            val walletBalance = balances.first { it.accountId == wallet }.balance
            assertEquals("ETH", walletBalance.asset.code)
            assertEquals("100", walletBalance.toDisplayValue().toString())
            assertEquals(BigInteger("100000000000000000000"), walletBalance.amount)

            val bankBalance = balances.first { it.accountId == bank }.balance
            assertEquals("GBP", bankBalance.asset.code)
            assertEquals("-250000", bankBalance.toDisplayValue().toString())

            // The trade appears in the wallet's transaction list (running balance) as a +100 ETH row.
            val walletRows =
                repositories.transactionRepository
                    .getRunningBalanceByAccountPaginated(wallet, pageSize = 10, pagingInfo = null)
                    .items
            val tradeRow = walletRows.single { it.transactionId.id == tradeId.id }
            assertEquals("ETH", tradeRow.transactionAmount.asset.code)
            assertEquals(BigInteger("100000000000000000000"), tradeRow.transactionAmount.amount)
            assertEquals(bank, tradeRow.sourceAccountId)
            assertEquals(wallet, tradeRow.targetAccountId)
        }

    @Test
    fun orderIntents_upsertOrdersAndLinkFills_andStandaloneOrdersImport() =
        runDbTest {
            val e = repositories.importEngine
            val exchange =
                repositories.accountRepository.createAccount(
                    Account(id = AccountId(0), name = "Exchange", openingDate = baseTime),
                )
            val gbp = repositories.currencyRepository.getCurrencyByCode("GBP").first()!!
            val eth = repositories.cryptoRepository.getCryptoAssetById(e.createCrypto("ETH")).first()!!

            val tradeKey = LocalTradeKey("t1")
            val result =
                e.import(
                    ImportBatch(
                        trades =
                            listOf(
                                ImportTradeIntent(
                                    key = tradeKey,
                                    source = Source.Manual,
                                    timestamp = baseTime,
                                    description = "Buy ETH/GBP",
                                    fromAccountId = exchange,
                                    fromAmount = Money.fromDisplayValue("100", gbp),
                                    toAccountId = exchange,
                                    toAmount = Money.fromDisplayValue("0.05", eth),
                                ),
                            ),
                        orders =
                            listOf(
                                ImportOrderIntent(
                                    key = LocalOrderKey("o1"),
                                    source = Source.Manual,
                                    accountId = exchange,
                                    orderRef = "ref-1",
                                    side = "BUY",
                                    status = "FILLED",
                                    createdAt = baseTime,
                                    tradeKeys = listOf(tradeKey),
                                ),
                                // An order with no fills in the batch (open limit order) imports standalone.
                                ImportOrderIntent(
                                    key = LocalOrderKey("o2"),
                                    source = Source.Manual,
                                    accountId = exchange,
                                    orderRef = "ref-2",
                                    side = "SELL",
                                    status = "ACTIVE",
                                    createdAt = baseTime,
                                ),
                            ),
                    ),
                )

            val orders = repositories.exchangeOrderRepository.getOrdersByAccount(exchange).first()
            assertEquals(2, orders.size)
            val o1 = orders.single { it.orderRef == "ref-1" }
            val fills = repositories.exchangeOrderRepository.getFillTradesForOrder(o1.id).first()
            assertEquals(listOf(result.createdTradeIds.getValue(tradeKey)), fills.map { it.id })

            // A tradeKey that resolves to nothing in the batch must fail loudly, not drop the link.
            assertFailsWith<IllegalArgumentException> {
                e.import(
                    ImportBatch(
                        orders =
                            listOf(
                                ImportOrderIntent(
                                    key = LocalOrderKey("o3"),
                                    source = Source.Manual,
                                    accountId = exchange,
                                    orderRef = "ref-3",
                                    side = "BUY",
                                    createdAt = baseTime,
                                    tradeKeys = listOf(LocalTradeKey("missing")),
                                ),
                            ),
                    ),
                )
            }
        }
}
