package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.csv.CsvRow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.uuid.Uuid

internal class PersistedCsvAccountMappingTest : CsvAccountMappingFixture() {
    @Test
    fun `global mapping applies under any strategy`() {
        val target = AccountId(30)
        val mapper = mapperWith(listOf(createAccountMapping(1, "^Foo$", target)))
        val result = mapper.mapRow(payeeRow())
        assertIs<MappingResult.Success>(result)
        assertEquals(target, result.transfer.targetAccountId)
    }

    @Test
    fun `mapping scoped to a different strategy is ignored`() {
        val target = AccountId(30)
        val otherStrategy = CsvImportStrategyId(Uuid.random())
        val mapper = mapperWith(listOf(createAccountMapping(1, "^Foo$", target, strategyId = otherStrategy)))
        val result = mapper.mapRow(payeeRow())
        assertIs<MappingResult.Success>(result)
        // Not matched: "Foo" is discovered as a new account instead of routing to the scoped target.
        assertEquals("Foo", result.newAccountName)
    }

    @Test
    fun `strategy-specific mapping wins over a global one for the same value`() {
        val globalTarget = AccountId(30)
        val strategyTarget = AccountId(31)
        val mapper =
            mapperWith(
                listOf(
                    createAccountMapping(1, "^Foo$", globalTarget),
                    createAccountMapping(2, "^Foo$", strategyTarget, strategyId = strategyId),
                ),
            )
        val result = mapper.mapRow(payeeRow())
        assertIs<MappingResult.Success>(result)
        assertEquals(strategyTarget, result.transfer.targetAccountId)
    }

    @Test
    fun `persisted mapping resolves renamed account correctly`() {
        // Account was created as "Nikolay Metchev & Olga Zakharenko" during import
        // User renamed it to "Monzo Joint Account"
        // Mapping: pattern="^Nikolay Metchev & Olga Zakharenko$" -> accountId=1
        val renamedAccountId = AccountId(10)
        // The renamed name
        val renamedAccount =
            Account(
                id = renamedAccountId,
                name = "Monzo Joint Account",
                openingDate = Clock.System.now(),
            )

        // Create exact-match mapping for the original CSV value
        val mapping =
            createAccountMapping(
                id = 1,
                pattern = "^Nikolay Metchev & Olga Zakharenko$",
                accountId = renamedAccountId,
            )

        val mapper =
            TransferMapper(
                strategy = createStrategy(),
                columns = columns,
                existingAccounts = mapOf("Monzo Joint Account" to renamedAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = listOf(mapping),
            )

        // CSV still has the original name
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Transfer", "-50.00", "Nikolay Metchev & Olga Zakharenko"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // Should use the renamed account, not create a new one
        assertEquals(renamedAccountId, result.transfer.targetAccountId)
        // No new account should be created
        assertNull(result.newAccountName)
        // No discovered mapping since we used a persisted one
        assertNull(result.discoveredMapping)
    }

    @Test
    fun `historical name resolves renamed account without a persisted mapping`() {
        // Account created as "Nikolay Metchev & Olga Zakharenko", later renamed to "Monzo Joint Account".
        // No exact mapping is stored (redundant); the old name lives in audit history instead.
        val renamedAccountId = AccountId(10)
        val renamedAccount =
            Account(
                id = renamedAccountId,
                name = "Monzo Joint Account",
                openingDate = Clock.System.now(),
            )

        val mapper =
            TransferMapper(
                strategy = createStrategy(),
                columns = columns,
                existingAccounts = mapOf("Monzo Joint Account" to renamedAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = emptyList(),
                // getPreviousAccountNames() lowercases keys.
                historicalAccountNames = mapOf("nikolay metchev & olga zakharenko" to renamedAccountId),
            )

        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Transfer", "-50.00", "Nikolay Metchev & Olga Zakharenko"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // Resolves to the renamed account via history, not a new account.
        assertEquals(renamedAccountId, result.transfer.targetAccountId)
        assertNull(result.newAccountName)
        assertNull(result.discoveredMapping)
    }

    @Test
    fun `persisted mapping routes to existing account with regex pattern`() {
        // Account "Paxos" exists (ID=21)
        // Mapping: pattern="(?i).*paxos.*" -> accountId=21
        // CSV value: "Paxos Technology LTD"
        val paxosAccountId = AccountId(21)
        val paxosAccount =
            Account(
                id = paxosAccountId,
                name = "Paxos",
                openingDate = Clock.System.now(),
            )

        val mapping =
            createAccountMapping(
                id = 1,
                pattern = ".*paxos.*",
                accountId = paxosAccountId,
            )

        val mapper =
            TransferMapper(
                strategy = createStrategy(),
                columns = columns,
                existingAccounts = mapOf("Paxos" to paxosAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = listOf(mapping),
            )

        // CSV has a different paxos variation
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Salary", "1500.00", "Paxos Technology LTD"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(paxosAccountId, result.transfer.targetAccountId)
        assertNull(result.newAccountName)
    }

    @Test
    fun `persisted mapping is case insensitive`() {
        val paxosAccountId = AccountId(21)
        val paxosAccount =
            Account(
                id = paxosAccountId,
                name = "Paxos",
                openingDate = Clock.System.now(),
            )

        val mapping =
            createAccountMapping(
                id = 1,
                pattern = ".*paxos.*",
                accountId = paxosAccountId,
            )

        val mapper =
            TransferMapper(
                strategy = createStrategy(),
                columns = columns,
                existingAccounts = mapOf("Paxos" to paxosAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = listOf(mapping),
            )

        // CSV has uppercase PAXOS
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Salary", "1500.00", "PAXOS HOLDINGS"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(paxosAccountId, result.transfer.targetAccountId)
    }

    @Test
    fun `first matching mapping wins when multiple patterns match`() {
        val account1Id = AccountId(10)
        val account2Id = AccountId(20)

        val account1 =
            Account(
                id = account1Id,
                name = "Account 1",
                openingDate = Clock.System.now(),
            )
        val account2 =
            Account(
                id = account2Id,
                name = "Account 2",
                openingDate = Clock.System.now(),
            )

        // Both patterns match "Test Corp" but mapping with lower id should win
        val mapping1 =
            createAccountMapping(
                id = 1,
                pattern = ".*test.*",
                accountId = account1Id,
            )
        val mapping2 =
            createAccountMapping(
                id = 2,
                pattern = ".*corp.*",
                accountId = account2Id,
            )

        val mapper =
            TransferMapper(
                strategy = createStrategy(),
                columns = columns,
                existingAccounts =
                    mapOf(
                        "Account 1" to account1,
                        "Account 2" to account2,
                    ),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = listOf(mapping1, mapping2),
            )

        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Payment", "-100.00", "Test Corp Ltd"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // First mapping (id=1) should win
        assertEquals(account1Id, result.transfer.targetAccountId)
    }

    @Test
    fun `falls back to name lookup when no persisted mapping matches`() {
        val existingAccountId = AccountId(5)
        val existingAccount =
            Account(
                id = existingAccountId,
                name = "Amazon UK",
                openingDate = Clock.System.now(),
            )

        // Mapping for a different pattern that won't match
        val mapping =
            createAccountMapping(
                id = 1,
                pattern = ".*paxos.*",
                accountId = AccountId(99),
            )

        val mapper =
            TransferMapper(
                strategy = createStrategy(),
                columns = columns,
                existingAccounts = mapOf("Amazon UK" to existingAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = listOf(mapping),
            )

        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Purchase", "-50.00", "Amazon UK"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // Should use name lookup since no mapping matched
        assertEquals(existingAccountId, result.transfer.targetAccountId)
    }

    @Test
    fun `identifies new account when no persisted mapping and no existing account`() {
        // No mappings, no existing account with this name
        val mapper =
            TransferMapper(
                strategy = createStrategy(),
                columns = columns,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = emptyList(),
            )

        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Payment", "-100.00", "New Vendor Inc"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals("New Vendor Inc", result.newAccountName)
        // Discovered mapping should be captured for auto-capture
        assertEquals("New Vendor Inc", result.discoveredMapping?.csvValue)
    }

    @Test
    fun `does not suggest new account when persisted mapping matches`() {
        // Even if the target account name doesn't match the CSV value,
        // we should not create a new account when a mapping matches
        val targetAccountId = AccountId(30)
        // Different from CSV value
        val targetAccount =
            Account(
                id = targetAccountId,
                name = "Consolidated Payments",
                openingDate = Clock.System.now(),
            )

        val mapping =
            createAccountMapping(
                id = 1,
                pattern = "^Vendor XYZ$",
                accountId = targetAccountId,
            )

        val mapper =
            TransferMapper(
                strategy = createStrategy(),
                columns = columns,
                existingAccounts = mapOf("Consolidated Payments" to targetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = listOf(mapping),
            )

        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Payment", "-100.00", "Vendor XYZ"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(targetAccountId, result.transfer.targetAccountId)
        // No new account should be suggested
        assertNull(result.newAccountName)
        assertNull(result.discoveredMapping)
    }

    @Test
    fun `prepareImport uses persisted mappings for multiple rows`() {
        val monzoAccountId = AccountId(10)
        val monzoAccount =
            Account(
                id = monzoAccountId,
                name = "Monzo Joint Account",
                openingDate = Clock.System.now(),
            )

        val paxosAccountId = AccountId(21)
        val paxosAccount =
            Account(
                id = paxosAccountId,
                name = "Paxos",
                openingDate = Clock.System.now(),
            )

        val mappings =
            listOf(
                createAccountMapping(
                    id = 1,
                    pattern = "^Nikolay Metchev & Olga Zakharenko$",
                    accountId = monzoAccountId,
                ),
                createAccountMapping(
                    id = 2,
                    pattern = ".*paxos.*",
                    accountId = paxosAccountId,
                ),
            )

        val mapper =
            TransferMapper(
                strategy = createStrategy(),
                columns = columns,
                existingAccounts =
                    mapOf(
                        "Monzo Joint Account" to monzoAccount,
                        "Paxos" to paxosAccount,
                    ),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = mappings,
            )

        val rows =
            listOf(
                CsvRow(1, listOf("15/12/2024", "Transfer 1", "-50.00", "Nikolay Metchev & Olga Zakharenko")),
                CsvRow(2, listOf("16/12/2024", "Salary", "1500.00", "Paxos Technology LTD")),
                CsvRow(3, listOf("17/12/2024", "Transfer 2", "-25.00", "Nikolay Metchev & Olga Zakharenko")),
            )

        val preparation = mapper.prepareImport(rows)

        assertEquals(3, preparation.validTransfers.size)
        assertEquals(0, preparation.errorRows.size)
        // No new accounts needed - all mapped to existing
        assertEquals(0, preparation.newAccounts.size)

        // Verify all transfers use correct mapped accounts
        assertEquals(monzoAccountId, preparation.validTransfers[0].transfer.targetAccountId)
        assertEquals(paxosAccountId, preparation.validTransfers[1].transfer.targetAccountId)
        assertEquals(monzoAccountId, preparation.validTransfers[2].transfer.targetAccountId)
    }

    @Test
    fun `persisted mapping takes precedence over RegexAccountMapping rules`() {
        val specificAccountId = AccountId(50)
        val specificAccount =
            Account(
                id = specificAccountId,
                name = "Specific Vendor",
                openingDate = Clock.System.now(),
            )

        // Persisted mapping for a specific value that would also match the regex rule
        val mapping =
            createAccountMapping(
                id = 1,
                pattern = "^Generic Corp$",
                accountId = specificAccountId,
            )

        val mapper =
            TransferMapper(
                strategy = createStrategyWithRegex(),
                columns = columnsWithType,
                existingAccounts = mapOf("Specific Vendor" to specificAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = listOf(mapping),
            )

        // This value matches both the persisted mapping AND the regex rule
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Payment", "-100.00", "Generic Corp", "Card payment"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // Persisted mapping should take precedence
        assertEquals(specificAccountId, result.transfer.targetAccountId)
    }
}
