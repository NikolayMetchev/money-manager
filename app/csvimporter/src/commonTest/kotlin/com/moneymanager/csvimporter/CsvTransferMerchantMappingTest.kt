package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.csv.CsvRow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock

internal class CsvTransferMerchantMappingTest : CsvTransferMapperFixture() {
    @Test
    fun `mapRow applies persisted mapping to the stripped pass-through merchant`() {
        val strategy = createStrategy()
        val mapper =
            passThroughMapper(
                strategy = strategy,
                existingAccounts = mapOf("Amazon" to amazonAccount, "Curve" to curveAccount),
                accountMappings = listOf(accountMapping(1, amazonAccount.id)),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Crv*Amazoncouk 1234", "-50.00", "Crv*Amazoncouk 1234"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals("Amazon", result.passThrough?.merchantName)
        assertEquals(amazonAccount.id, result.passThrough?.merchantAccountId)
        assertEquals(listOf("Amazoncouk 1234"), result.passThrough?.spendDescriptions)
        // No junk "Amazoncouk 1234" account is created — the mapping routed the spend leg to Amazon.
        assertEquals(emptySet(), result.newAccounts.map { it.name }.toSet())
    }

    @Test
    fun `mapRow prefers a strategy-scoped mapping over a global one for the merchant`() {
        val strategy = createStrategy()
        val otherAccount = Account(id = AccountId(8), name = "Amazon Business", openingDate = Clock.System.now())
        val mapper =
            passThroughMapper(
                strategy = strategy,
                existingAccounts =
                    mapOf(
                        "Amazon" to amazonAccount,
                        "Amazon Business" to otherAccount,
                        "Curve" to curveAccount,
                    ),
                accountMappings =
                    listOf(
                        accountMapping(1, amazonAccount.id),
                        accountMapping(2, otherAccount.id, strategyId = strategy.id),
                    ),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Crv*Amazoncouk 1234", "-50.00", "Crv*Amazoncouk 1234"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(otherAccount.id, result.passThrough?.merchantAccountId)
    }

    @Test
    fun `mapRow ignores a merchant mapping that targets the conduit account`() {
        val strategy = createStrategy()
        val mapper =
            passThroughMapper(
                strategy = strategy,
                existingAccounts = mapOf("Curve" to curveAccount),
                accountMappings = listOf(accountMapping(1, curveAccount.id)),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Crv*Amazoncouk 1234", "-50.00", "Crv*Amazoncouk 1234"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals("Amazoncouk 1234", result.passThrough?.merchantName)
        assertEquals(null, result.passThrough?.merchantAccountId)
        assertEquals(setOf("Amazoncouk 1234"), result.newAccounts.map { it.name }.toSet())
    }

    @Test
    fun `mapRow resolves an unmapped merchant through historical account names`() {
        val strategy = createStrategy()
        val mapper =
            passThroughMapper(
                strategy = strategy,
                existingAccounts = mapOf("Amazon" to amazonAccount, "Curve" to curveAccount),
                historicalAccountNames = mapOf("amazoncouk 1234" to amazonAccount.id),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Crv*Amazoncouk 1234", "-50.00", "Crv*Amazoncouk 1234"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(amazonAccount.id, result.passThrough?.merchantAccountId)
        assertEquals(emptySet(), result.newAccounts.map { it.name }.toSet())
    }

    @Test
    fun `mapRow applies the merchant mapping to an incoming Curve refund`() {
        val strategy = createStrategy(flipAccountsOnPositive = true)
        val mapper =
            passThroughMapper(
                strategy = strategy,
                existingAccounts = mapOf("Amazon" to amazonAccount, "Curve" to curveAccount),
                accountMappings = listOf(accountMapping(1, amazonAccount.id)),
            )

        val row =
            CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Refund: Crv*Amazoncouk 1234", "50.00", "Refund: Crv*Amazoncouk 1234"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(true, result.passThrough?.incoming)
        assertEquals("Amazon", result.passThrough?.merchantName)
        assertEquals(amazonAccount.id, result.passThrough?.merchantAccountId)
    }

    @Test
    fun `AttributeMatchAccountMapping resolves the target account by attribute regex`() {
        val mapper =
            TransferMapper(
                strategy = attributeMatchStrategy(),
                columns = columns,
                existingAccounts = mapOf("PayPal" to testTargetAccount.copy(name = "PayPal")),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                attributeAccountMatchers = cardLast4Matchers(testTargetAccountId),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Some payment", "-50.00", "9999"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(testTargetAccountId, result.transfer.targetAccountId)
        assertTrue(result.newAccounts.isEmpty())
    }

    @Test
    fun `AttributeMatchAccountMapping falls back to name lookup when no attribute matches`() {
        val mapper =
            TransferMapper(
                strategy = attributeMatchStrategy(),
                columns = columns,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                attributeAccountMatchers = cardLast4Matchers(testTargetAccountId),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Some payment", "-50.00", "Netflix"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // No attribute matched "Netflix", so it falls back to a name lookup that creates a new account.
        assertEquals(listOf("Netflix"), result.newAccounts.map { it.name })
    }
}
