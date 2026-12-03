package com.moneymanager.database.importer
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.NewAttribute
import com.moneymanager.domain.model.Source
import com.moneymanager.importengineapi.AccountMatchKey
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.DedupePolicy
import com.moneymanager.importengineapi.ImportAccountIntent
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportOperation
import com.moneymanager.importengineapi.ImportRowKey
import com.moneymanager.importengineapi.ImportTransfer
import com.moneymanager.importengineapi.LocalAccountKey
import com.moneymanager.importengineapi.createAccounts
import com.moneymanager.importengineapi.getOrCreateAttributeType
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours

internal class ImportEngineDedupeTest : ImportEngineDbFixture() {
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
}
