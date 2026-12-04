package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.csv.CsvRow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Clock

internal class CsvAccountMappingDiscoveryTest : CsvAccountMappingFixture() {
    @Test
    fun `RegexAccountMapping discovered mapping includes matched pattern for auto-capture`() {
        // When a RegexAccountMapping creates a new account via a regex rule,
        // the discoveredMapping should contain:
        // - csvValue: The actual value from the CSV (e.g., "Some generic vendor")
        // - targetAccountName: The extracted account name (e.g., "Generic")
        // - matchedPattern: The regex pattern that matched (e.g., ".*generic.*")
        //
        // This allows auto-capture to create a single mapping using the regex pattern,
        // not multiple exact-match mappings for each CSV value.
        val mapper =
            TransferMapper(
                strategy = createStrategyWithRegex(),
                columns = columnsWithType,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = emptyList(),
            )

        // CSV value "Some generic vendor" matches regex rule ".*generic.*" -> "Generic"
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Payment", "-100.00", "Some generic vendor", "Card"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // New account should be "Generic" (from the regex rule)
        assertEquals("Generic", result.newAccountName)
        // Discovered mapping should contain enough info for auto-capture
        val discovered = result.discoveredMapping
        // CSV value is "Some generic vendor"
        assertEquals("Some generic vendor", discovered?.csvValue)
        // Target account name should be "Generic" so auto-capture can find the right account
        assertEquals("Generic", discovered?.targetAccountName)
        // matchedPattern should be the regex pattern from the rule
        assertEquals(".*generic.*", discovered?.matchedPattern)
    }

    @Test
    fun `AccountLookupMapping discovered mapping has null matchedPattern`() {
        // For AccountLookupMapping, the csvValue equals the account name,
        // and matchedPattern should be null (exact match should be used for auto-capture)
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
                values = listOf("15/12/2024", "Payment", "-100.00", "New Payee Account"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals("New Payee Account", result.newAccountName)
        val discovered = result.discoveredMapping
        assertEquals("New Payee Account", discovered?.csvValue)
        // For AccountLookupMapping, csvValue == targetAccountName
        assertEquals("New Payee Account", discovered?.targetAccountName)
        // matchedPattern should be null for AccountLookupMapping
        assertNull(discovered?.matchedPattern)
    }

    @Test
    fun `RegexAccountMapping fallback has null matchedPattern`() {
        // When no regex rule matches and fallback logic is used,
        // matchedPattern should be null (exact match should be used for auto-capture).
        // The fallback logic uses the first non-blank value from allColumns
        // (primary column + fallback columns).
        val mapper =
            TransferMapper(
                strategy = createStrategyWithRegex(),
                columns = columnsWithType,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = emptyList(),
            )

        // CSV value "Special Vendor" doesn't match any regex rule (".*generic.*"),
        // so fallback logic kicks in and uses the first non-blank value from allColumns,
        // which is "Special Vendor" (from the primary "Name" column)
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Payment", "-100.00", "Special Vendor", "Card payment"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // Fallback uses first non-blank from allColumns, which is the primary column value
        assertEquals("Special Vendor", result.newAccountName)
        val discovered = result.discoveredMapping
        assertEquals("Special Vendor", discovered?.csvValue)
        // targetAccountName equals the fallback value (same as csvValue in this case)
        assertEquals("Special Vendor", discovered?.targetAccountName)
        // matchedPattern should be null when fallback is used (no regex rule matched)
        assertNull(discovered?.matchedPattern)
    }

    @Test
    fun `RegexAccountMapping fallback to secondary column captures the fallback value`() {
        // When the primary column is blank and fallback to a secondary column is used,
        // the discovered mapping should capture the FALLBACK column's value,
        // not the primary column's.
        val mapper =
            TransferMapper(
                strategy = createStrategyWithRegex(),
                columns = columnsWithType,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = emptyList(),
            )

        // Primary "Name" column is blank, so fallback to "Type" column
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Payment", "-100.00", "", "Card payment"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // Account name comes from fallback column "Type"
        assertEquals("Card payment", result.newAccountName)
        val discovered = result.discoveredMapping
        // CSV value should be "Card payment" (the value from the fallback column)
        assertEquals("Card payment", discovered?.csvValue)
        assertEquals("Card payment", discovered?.targetAccountName)
        // matchedPattern should be null when fallback is used
        assertNull(discovered?.matchedPattern)
    }

    @Test
    fun `persisted mapping for fallback column is reused on second import`() {
        // Scenario:
        // 1. First import: Primary "Name" is blank, fallback "Type" = "Card payment" → creates account
        // 2. User renames account "Card payment" → "Credit Card Payments"
        // 3. Mapping exists: pattern="^Card payment$", accountId=renamedAccountId
        // 4. Second import: Same CSV with blank "Name" and "Type" = "Card payment"
        // 5. Should reuse the renamed account via the persisted mapping

        val renamedAccountId = AccountId(100)
        val renamedAccount =
            Account(
                id = renamedAccountId,
                name = "Credit Card Payments",
                openingDate = Clock.System.now(),
            )

        // Persisted mapping for the value the fallback column carries
        val mapping =
            createAccountMapping(
                id = 1,
                pattern = "^Card payment$",
                accountId = renamedAccountId,
            )

        val mapper =
            TransferMapper(
                strategy = createStrategyWithRegex(),
                columns = columnsWithType,
                existingAccounts = mapOf("Credit Card Payments" to renamedAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = listOf(mapping),
            )

        // Second import: Primary "Name" is blank, "Type" = "Card payment"
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Payment", "-100.00", "", "Card payment"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // Should use the renamed account via persisted mapping
        assertEquals(renamedAccountId, result.transfer.targetAccountId)
        // No new account should be created
        assertNull(result.newAccountName)
        // No discovered mapping since we used a persisted one
        assertNull(result.discoveredMapping)
    }
}
