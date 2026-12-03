package com.moneymanager.database.service

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.Category
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.accountmapping.export.AccountMappingExport
import com.moneymanager.domain.model.csvstrategy.AccountFromRulesMapping
import com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig
import com.moneymanager.domain.model.csvstrategy.HardCodedAccountMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedCurrencyMapping
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.csvstrategy.export.AccountFromRulesExport
import com.moneymanager.domain.model.csvstrategy.export.CsvStrategyExport
import com.moneymanager.domain.model.csvstrategy.export.FieldMappingExport
import com.moneymanager.domain.model.csvstrategy.export.HardCodedAccountExport
import com.moneymanager.domain.model.csvstrategy.export.HardCodedCurrencyExport
import com.moneymanager.domain.strategy.CsvReferenceType
import com.moneymanager.domain.strategy.CsvResolution
import com.moneymanager.domain.strategy.CsvUnresolvedReference
import com.moneymanager.importengineapi.createAccount
import com.moneymanager.test.database.DbTest
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * A strategy file names the accounts, categories and currencies it uses, so importing one into a database that lacks
 * them has to report each and then create or map it as the person chooses.
 */
class CsvStrategyExportReferencesTest : DbTest() {
    private fun service() =
        CsvStrategyExportService(
            accountRepository = repositories.accountRepository,
            currencyRepository = repositories.currencyRepository,
            categoryRepository = repositories.categoryRepository,
            accountMappingRepository = repositories.accountMappingRepository,
            importEngine = repositories.importEngine,
        )

    private fun export(
        mappings: List<FieldMappingExport>,
        accountMappings: List<AccountMappingExport> = emptyList(),
    ) = CsvStrategyExport(
        version = AppVersion("1.0.0-test").value,
        name = "References",
        config =
            CsvStrategyConfig(
                identificationColumns = setOf("Date"),
                fieldMappings = mappings.associateBy { it.fieldType },
            ),
        accountMappings = accountMappings,
    )

    private val missingReferences =
        export(
            mappings =
                listOf(
                    HardCodedAccountExport(TransferField.SOURCE_ACCOUNT, "Missing Wallet"),
                    AccountFromRulesExport(TransferField.TARGET_ACCOUNT, "Missing Category"),
                    HardCodedCurrencyExport(TransferField.CURRENCY, "XYZ"),
                ),
            accountMappings = listOf(AccountMappingExport("coffee", "Missing Mapped Account")),
        )

    @Test
    fun `parsing reports every account category and currency the database lacks`() =
        runDbTest {
            val parsed = service().parseExport(missingReferences)

            assertEquals(
                setOf(
                    CsvUnresolvedReference(CsvReferenceType.ACCOUNT, "Missing Wallet", TransferField.SOURCE_ACCOUNT),
                    CsvUnresolvedReference(CsvReferenceType.CATEGORY, "Missing Category", TransferField.TARGET_ACCOUNT),
                    CsvUnresolvedReference(CsvReferenceType.CURRENCY, "XYZ", TransferField.CURRENCY),
                    CsvUnresolvedReference(CsvReferenceType.ACCOUNT, "Missing Mapped Account", null),
                ),
                parsed.unresolvedReferences.toSet(),
            )
        }

    @Test
    fun `parsing leaves out what already exists and the uncategorized category`() =
        runDbTest {
            val now = Clock.System.now()
            repositories.importEngine.createAccount(Account(id = AccountId(0), name = "Savings", openingDate = now), Source.Manual)

            val parsed =
                service().parseExport(
                    export(
                        mappings =
                            listOf(
                                HardCodedAccountExport(TransferField.SOURCE_ACCOUNT, "Savings"),
                                AccountFromRulesExport(TransferField.TARGET_ACCOUNT, Category.UNCATEGORIZED_NAME),
                                HardCodedCurrencyExport(TransferField.CURRENCY, "GBP"),
                            ),
                        accountMappings = listOf(AccountMappingExport("rent", "Savings")),
                    ),
                )

            assertTrue(parsed.unresolvedReferences.isEmpty(), "Unexpected: ${parsed.unresolvedReferences}")
        }

    @Test
    fun `creating from an export makes each entity the person asked to create and maps to it`() =
        runDbTest {
            val service = service()
            val parsed = service.parseExport(missingReferences)

            val result =
                service.createStrategyFromExport(
                    missingReferences,
                    resolutions =
                        parsed.unresolvedReferences.associateWith { reference ->
                            CsvResolution.CreateNew("New ${reference.name}")
                        },
                )

            val accounts =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .associateBy { it.name }
            val wallet = assertNotNull(accounts["New Missing Wallet"])
            val mapped = assertNotNull(accounts["New Missing Mapped Account"])
            val category =
                assertNotNull(
                    repositories.categoryRepository
                        .getAllCategories()
                        .first()
                        .find { it.name == "New Missing Category" },
                )
            val currency =
                assertNotNull(
                    repositories.currencyRepository
                        .getAllCurrencies()
                        .first()
                        .find { it.code == "New XYZ" },
                )

            val mappings = result.strategy.config.fieldMappings
            assertEquals(wallet.id, (mappings.getValue(TransferField.SOURCE_ACCOUNT) as HardCodedAccountMapping).accountId)
            assertEquals(category.id, (mappings.getValue(TransferField.TARGET_ACCOUNT) as AccountFromRulesMapping).defaultCategoryId)
            assertEquals(currency.id, (mappings.getValue(TransferField.CURRENCY) as HardCodedCurrencyMapping).currencyId)
            assertEquals(listOf(mapped.id), result.accountMappings.map { it.accountId })
            assertEquals(result.strategy.id, result.accountMappings.single().strategyId)
        }

    @Test
    fun `creating from an export maps a reference to the existing entity the person picked`() =
        runDbTest {
            val service = service()
            val now = Clock.System.now()
            val existing =
                repositories.importEngine.createAccount(Account(id = AccountId(0), name = "Current", openingDate = now), Source.Manual)
            val gbp =
                repositories.currencyRepository
                    .getAllCurrencies()
                    .first()
                    .single { it.code == "GBP" }

            val result =
                service.createStrategyFromExport(
                    missingReferences,
                    resolutions =
                        mapOf(
                            CsvUnresolvedReference(CsvReferenceType.ACCOUNT, "Missing Wallet", TransferField.SOURCE_ACCOUNT) to
                                CsvResolution.MapToExisting(existing.id),
                            CsvUnresolvedReference(CsvReferenceType.CATEGORY, "Missing Category", TransferField.TARGET_ACCOUNT) to
                                CsvResolution.MapToExisting(Category.UNCATEGORIZED_ID),
                            CsvUnresolvedReference(CsvReferenceType.CURRENCY, "XYZ", TransferField.CURRENCY) to
                                CsvResolution.MapToExistingCurrency(gbp.id.id.toString()),
                            CsvUnresolvedReference(CsvReferenceType.ACCOUNT, "Missing Mapped Account", null) to
                                CsvResolution.MapToExisting(existing.id),
                        ),
                )

            val mappings = result.strategy.config.fieldMappings
            assertEquals(existing, (mappings.getValue(TransferField.SOURCE_ACCOUNT) as HardCodedAccountMapping).accountId)
            assertEquals(
                Category.UNCATEGORIZED_ID,
                (mappings.getValue(TransferField.TARGET_ACCOUNT) as AccountFromRulesMapping).defaultCategoryId,
            )
            assertEquals(gbp.id, (mappings.getValue(TransferField.CURRENCY) as HardCodedCurrencyMapping).currencyId)
            assertEquals(listOf(existing), result.accountMappings.map { it.accountId })
        }
}
