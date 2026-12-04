package com.moneymanager.database.importer
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.NewAttribute
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.importengineapi.AccountMatchKey
import com.moneymanager.importengineapi.AccountMergeRequest
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.DedupePolicy
import com.moneymanager.importengineapi.ExistingUniqueKeyExtractor
import com.moneymanager.importengineapi.ImportAccountIntent
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportRowKey
import com.moneymanager.importengineapi.ImportTransfer
import com.moneymanager.importengineapi.LocalAccountKey
import com.moneymanager.importengineapi.getOrCreateAttributeType
import com.moneymanager.test.database.createAccount
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlin.uuid.Uuid

internal class ImportEngineCounterpartyIdentityTest : ImportEngineDbFixture() {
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
}
