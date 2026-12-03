package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.rules.AccountNaming
import com.moneymanager.domain.model.rules.ValueExpr
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Clock

internal class CsvTransferAccountLookupTest : CsvTransferMapperFixture() {
    @Test
    fun `mapRow uses fallback column when primary column is empty`() {
        val chequeAccount =
            Account(
                id = AccountId(3),
                name = "Cheque",
                openingDate = Clock.System.now(),
            )

        val strategy = createStrategyWithFallback()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columnsWithType,
                existingAccounts = mapOf("Cheque" to chequeAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        // Name is empty, should fall back to Type
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Cheque credited", "2.40", "", "Cheque"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(chequeAccount.id, result.transfer.targetAccountId)
    }

    @Test
    fun `mapRow uses primary column when it has value`() {
        val strategy = createStrategyWithFallback()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columnsWithType,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        // Name has value, should use it (not fallback)
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Payment", "-50.00", "Payee Account", "Faster payment"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(testTargetAccountId, result.transfer.targetAccountId)
    }

    @Test
    fun `mapRow identifies new account from fallback column when primary is empty`() {
        val strategy = createStrategyWithFallback()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columnsWithType,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        // Name is empty, should identify "Cheque" from Type as new account
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Cheque credited", "2.40", "", "Cheque"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals("Cheque", result.newAccountName)
    }

    @Test
    fun `mapRow returns empty account name when both primary and fallback are empty`() {
        val strategy = createStrategyWithFallback()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columnsWithType,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        // Both Name and Type are empty
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Unknown transaction", "10.00", "", ""),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // newAccountName should be null (empty string is not a valid account name)
        assertEquals(null, result.newAccountName)
    }

    @Test
    fun `prepareImport handles mix of primary and fallback account lookups`() {
        val chequeAccount =
            Account(
                id = AccountId(3),
                name = "Cheque",
                openingDate = Clock.System.now(),
            )

        val strategy = createStrategyWithFallback()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columnsWithType,
                existingAccounts =
                    mapOf(
                        "Payee Account" to testTargetAccount,
                        "Cheque" to chequeAccount,
                    ),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val rows =
            listOf(
                // Normal payment - uses Name column
                CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Payment 1", "-50.00", "Payee Account", "Faster payment")),
                // Cheque - Name empty, uses Type column
                CsvRow(rowIndex = 2, values = listOf("16/12/2024", "Cheque credited", "2.40", "", "Cheque")),
                // Another normal payment
                CsvRow(rowIndex = 3, values = listOf("17/12/2024", "Payment 2", "-25.00", "Payee Account", "Card payment")),
            )

        val preparation = mapper.prepareImport(rows)

        assertEquals(3, preparation.validTransfers.size)
        assertEquals(0, preparation.errorRows.size)
        assertEquals(0, preparation.newAccounts.size) // All accounts exist
    }

    @Test
    fun `mapRow with RegexAccountMapping uses matched account when pattern matches`() {
        val strategy = createStrategyWithRegex()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columnsWithType,
                existingAccounts = mapOf("Paxos" to paxosAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        // Name contains "paxos" - should match and map to Paxos account
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Salary payment", "1500.00", "103611797paxos Te", "Faster payment"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(paxosAccount.id, result.transfer.targetAccountId)
    }

    @Test
    fun `mapRow with RegexAccountMapping is case insensitive`() {
        val strategy = createStrategyWithRegex()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columnsWithType,
                existingAccounts = mapOf("Paxos" to paxosAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        // Name contains "PAXOS" (uppercase) - should still match due to case-insensitive matching
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Salary payment", "1500.00", "PAXOS TECHNOLOGY LIMITED", "Faster payment"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(paxosAccount.id, result.transfer.targetAccountId)
    }

    @Test
    fun `mapRow with RegexAccountMapping uses column value when no pattern matches`() {
        val strategy = createStrategyWithRegex()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columnsWithType,
                existingAccounts = mapOf("Amazon UK" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        // Name doesn't match regex - should use raw column value
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Purchase", "-50.00", "Amazon UK", "Card payment"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(testTargetAccountId, result.transfer.targetAccountId)
    }

    @Test
    fun `mapRow with RegexAccountMapping identifies new account from matched name`() {
        val strategy = createStrategyWithRegex()
        // Paxos account doesn't exist yet
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columnsWithType,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Salary payment", "1500.00", "103611797paxos Te", "Faster payment"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals("Paxos", result.newAccountName)
    }

    @Test
    fun `mapRow with RegexAccountMapping identifies new account from fallback when primary empty and no match`() {
        val strategy = createStrategyWithRegex()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columnsWithType,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        // Name is empty, Type is "Cheque" - should fall back to column value
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Cheque credited", "100.00", "", "Cheque"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals("Cheque", result.newAccountName)
    }

    @Test
    fun `mapRow with RegexAccountMapping uses first matching rule when multiple rules exist`() {
        val strategy =
            createStrategyWithRegex(
                rules =
                    listOf(
                        AccountNaming(value = ValueExpr(listOf("Name")), pattern = ".*paxos.*", name = "Paxos"),
                        AccountNaming(value = ValueExpr(listOf("Name")), pattern = ".*crypto.*", name = "Crypto.com"),
                    ),
            )
        val cryptoAccount =
            Account(
                id = AccountId(5),
                name = "Crypto.com",
                openingDate = Clock.System.now(),
            )
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columnsWithType,
                existingAccounts =
                    mapOf(
                        "Paxos" to paxosAccount,
                        "Crypto.com" to cryptoAccount,
                    ),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        // Should match crypto pattern
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Crypto purchase", "-100.00", "crypto.com app", "Card payment"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(cryptoAccount.id, result.transfer.targetAccountId)
    }

    @Test
    fun `prepareImport with RegexAccountMapping handles mix of matched and unmatched values`() {
        val strategy = createStrategyWithRegex()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columnsWithType,
                existingAccounts =
                    mapOf(
                        "Paxos" to paxosAccount,
                        "Amazon UK" to testTargetAccount,
                    ),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val rows =
            listOf(
                // Matches paxos regex
                CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Salary", "1500.00", "103611797paxos Te", "Faster payment")),
                // Doesn't match, uses column value
                CsvRow(rowIndex = 2, values = listOf("16/12/2024", "Purchase", "-50.00", "Amazon UK", "Card payment")),
                // Matches paxos regex (different prefix)
                CsvRow(rowIndex = 3, values = listOf("17/12/2024", "Salary", "1500.00", "350709785paxos Te", "Faster payment")),
            )

        val preparation = mapper.prepareImport(rows)

        assertEquals(3, preparation.validTransfers.size)
        assertEquals(0, preparation.errorRows.size)
        assertEquals(0, preparation.newAccounts.size) // All map to existing accounts
    }
}
