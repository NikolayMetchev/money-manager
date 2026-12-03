package com.moneymanager.database.service

import com.moneymanager.database.json.AccountMappingExportCodec
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.accountmapping.export.AccountMappingExport
import com.moneymanager.domain.model.accountmapping.export.AccountMappingsExport
import com.moneymanager.domain.strategy.CsvReferenceType
import com.moneymanager.domain.strategy.CsvResolution
import com.moneymanager.domain.strategy.CsvUnresolvedReference
import com.moneymanager.domain.strategy.StrategyFileNaming
import com.moneymanager.domain.strategy.StrategyKey
import com.moneymanager.domain.strategy.StrategyKind
import com.moneymanager.importengineapi.createAccount
import com.moneymanager.importengineapi.createAccountMapping
import com.moneymanager.regex.compileRegex
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.installBuiltInPassThroughs
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

/** The library's global account mappings and the kinds of file that name no account at all. */
class StrategyLibraryGlobalMappingsTest : DbTest() {
    private val version = AppVersion("test")
    private val key = StrategyKey(StrategyKind.GLOBAL_MAPPINGS, StrategyFileNaming.GLOBAL_MAPPINGS_NAME)

    private suspend fun createAccount(name: String): AccountId =
        repositories.importEngine.createAccount(Account(id = AccountId(0), name = name, openingDate = Clock.System.now()), Source.Manual)

    private fun incoming(vararg mappings: AccountMappingExport) =
        AccountMappingExportCodec.encode(AccountMappingsExport(version = version.value, mappings = mappings.toList()))

    private suspend fun globalPatterns() =
        repositories.accountMappingRepository
            .getAllMappings()
            .first()
            .filter { it.strategyId == null }
            .map { it.valuePattern.pattern }
            .toSet()

    @Test
    fun `global mappings are listed as one file once there is one`() =
        runDbTest {
            val library = repositories.strategyLibrary
            assertTrue(library.listLocal(version).none { it.key == key }, "no mapping yet, so no file")

            repositories.importEngine.createAccountMapping(compileRegex("tesco"), createAccount("Groceries"))

            val entry = library.listLocal(version).single { it.key == key }
            assertTrue(entry.json.contains("tesco") && entry.json.contains("Groceries"))
        }

    @Test
    fun `a global mappings file names the accounts it lacks`() =
        runDbTest {
            createAccount("Groceries")

            val parsed =
                repositories.strategyLibrary.parseIncoming(
                    key,
                    incoming(AccountMappingExport("tesco", "Groceries"), AccountMappingExport("lidl", "Missing Shop")),
                )

            assertEquals(
                listOf(CsvUnresolvedReference(CsvReferenceType.ACCOUNT, "Missing Shop", null)),
                parsed.unresolvedReferences,
            )
        }

    @Test
    fun `applying global mappings creates the missing account and never duplicates a mapping`() =
        runDbTest {
            val library = repositories.strategyLibrary
            repositories.importEngine.createAccountMapping(compileRegex("tesco"), createAccount("Groceries"))
            val json = incoming(AccountMappingExport("tesco", "Groceries"), AccountMappingExport("lidl", "Missing Shop"))

            library.applyIncoming(key, json, emptyMap())
            library.applyIncoming(key, json, emptyMap())

            assertEquals(setOf("tesco", "lidl"), globalPatterns())
            val created =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .single { it.name == "Missing Shop" }
            val lidl =
                repositories.accountMappingRepository
                    .getAllMappings()
                    .first()
                    .single { it.valuePattern.pattern == "lidl" }
            assertEquals(created.id, lidl.accountId)
        }

    @Test
    fun `applying global mappings uses the account the person picked`() =
        runDbTest {
            val library = repositories.strategyLibrary
            val picked = createAccount("Chosen")
            val missing = CsvUnresolvedReference(CsvReferenceType.ACCOUNT, "Missing Shop", null)

            library.applyIncoming(
                key,
                incoming(AccountMappingExport("lidl", "Missing Shop")),
                mapOf(missing to CsvResolution.MapToExisting(picked.id)),
            )

            val lidl =
                repositories.accountMappingRepository
                    .getAllMappings()
                    .first()
                    .single { it.valuePattern.pattern == "lidl" }
            assertEquals(picked, lidl.accountId)
            assertTrue(
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .none { it.name == "Missing Shop" },
            )
        }

    @Test
    fun `a pass-through definition and the asset list name no account to resolve`() =
        runDbTest {
            val library = repositories.strategyLibrary
            repositories.installBuiltInPassThroughs()

            val curve = library.listLocal(version).first { it.key == StrategyKey(StrategyKind.PASS_THROUGH, "Curve") }
            assertTrue(library.parseIncoming(curve.key, curve.json).unresolvedReferences.isEmpty())

            val assets = library.listLocal(version).first { it.key.kind == StrategyKind.ASSET_LIST }
            val parsed = library.parseIncoming(assets.key, assets.json)
            assertTrue(parsed.unresolvedReferences.isEmpty())
            assertTrue("GBP" in parsed.provides.getValue(CsvReferenceType.CURRENCY))
        }
}
