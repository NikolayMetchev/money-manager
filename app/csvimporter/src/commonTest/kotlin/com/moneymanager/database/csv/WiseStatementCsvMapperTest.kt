package com.moneymanager.database.csv

import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.builtin.WiseStrategies
import com.moneymanager.csvimporter.AttributeAccountMatcher
import com.moneymanager.csvimporter.MappingResult
import com.moneymanager.csvimporter.OWN_FEE_ACCOUNT_ID
import com.moneymanager.csvimporter.TransferMapper
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvColumnId
import com.moneymanager.domain.model.csv.CsvRow
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.uuid.Uuid

/** The built-in "Wise Statement CSV" strategy against the row shapes of Wise's balance statement export. */
class WiseStatementCsvMapperTest {
    private val strategy = WiseStrategies.buildWiseStatementCsvStrategy(Clock.System.now())

    private val eur = Currency(id = CurrencyId(1), code = "EUR", name = "Euro", scaleFactor = 100)
    private val gbp = Currency(id = CurrencyId(2), code = "GBP", name = "British Pound", scaleFactor = 100)
    private val currencies = listOf(eur, gbp)
    private val wise = Account(id = AccountId(10), name = "Wise", openingDate = Clock.System.now())
    private val wiseInterest = Account(id = AccountId(21), name = "Wise Interest", openingDate = Clock.System.now())

    private val monzoEur = Account(id = AccountId(30), name = "Monzo EUR", openingDate = Clock.System.now())
    private val alex = Account(id = AccountId(31), name = "Alex", openingDate = Clock.System.now())
    private val alexWithNumber = Account(id = AccountId(32), name = "Alex NL00XXXX0000000000", openingDate = Clock.System.now())

    private val columnNames = strategy.config.identificationColumns.toList()
    private val columns = columnNames.mapIndexed { index, name -> CsvColumn(CsvColumnId(Uuid.random()), index, name) }

    private val mapper =
        TransferMapper(
            strategy = strategy,
            columns = columns,
            existingAccounts = listOf(wise, wiseInterest, monzoEur, alex, alexWithNumber).associateBy { it.name },
            existingCurrencies = currencies.associateBy { it.id },
            existingCurrenciesByCode = currencies.associateBy { it.code },
            existingTransfers = emptyList(),
            accountMappings = emptyList(),
            attributeAccountMatchers =
                mapOf(
                    WellKnownIds.ACCOUNT_EXTERNAL_ID_ATTR_TYPE_NAME to
                        AttributeAccountMatcher.of(listOf(monzoEur.id to "NL41CCBV1000512215")),
                ),
        )

    private fun row(vararg values: Pair<String, String>): CsvRow {
        val byName =
            mapOf(
                "TransferWise ID" to "TRANSFER-1",
                "Date Time" to "10-04-2026 17:47:19",
                "Amount" to "-22.1",
                "Currency" to "EUR",
                "Description" to "Description",
                "Running Balance" to "431.74",
                "Transaction Details Type" to "TRANSFER",
            ) + values
        return CsvRow(rowIndex = 1, values = columnNames.map { byName[it].orEmpty() })
    }

    private fun map(vararg values: Pair<String, String>): MappingResult.Success = assertIs(mapper.mapRow(row(*values)))

    @Test
    fun `times are UK time with or without milliseconds and a leading hour zero`() {
        val london = TimeZoneContext.System.get("Europe/London")
        val expected =
            mapOf(
                "20-04-2026 12:39:52.429" to LocalDateTime(2026, 4, 20, 12, 39, 52, 429_000_000),
                "10-04-2026 17:47:19" to LocalDateTime(2026, 4, 10, 17, 47, 19),
                "11-04-2026 9:01:19" to LocalDateTime(2026, 4, 11, 9, 1, 19),
            )

        expected.forEach { [text, local] ->
            assertEquals(local.toInstant(london, TransitionHandler.USE_OFFSET_BEFORE), map("Date Time" to text).transfer.timestamp, text)
        }
    }

    @Test
    fun `money in comes into the Wise account`() {
        val result = map("Amount" to "80000.00", "Payer Name" to "A Payer", "Transaction Details Type" to "DEPOSIT")

        assertEquals(wise.id, result.transfer.targetAccountId)
        assertEquals(BigInteger(8_000_000L), result.transfer.amount.amount)
        assertEquals("A Payer", result.newAccounts.single().name)
    }

    @Test
    fun `a payee account number picks the account holding it whatever the payee is called`() {
        val result = map("Payee Name" to "N Metchev", "Payee Account Number" to "NL41CCBV1000512215")

        assertEquals(monzoEur.id, result.transfer.targetAccountId)
        assertTrue(result.newAccounts.isEmpty())
    }

    @Test
    fun `an account number printed in groups is the same number`() {
        val result = map("Payee Name" to "N Metchev", "Payee Account Number" to "NL41 CCBV 1000 5122 15")

        assertEquals(monzoEur.id, result.transfer.targetAccountId)
    }

    @Test
    fun `an account number sharing a group with a held one is not held`() {
        val result = map("Payee Name" to "N Metchev", "Payee Account Number" to "BG77 UBBS 8888 1000 3716 51")

        assertEquals(
            listOf(WellKnownIds.ACCOUNT_EXTERNAL_ID_ATTR_TYPE_NAME to "BG77UBBS88881000371651"),
            result.newAccounts.single().attributes,
        )
    }

    @Test
    fun `an account number nobody holds creates an account holding it`() {
        val result = map("Payee Name" to "N Metchev", "Payee Account Number" to "NL00XXXX0000000000")

        val account = result.newAccounts.single()
        assertEquals("N Metchev", account.name)
        assertEquals(listOf(WellKnownIds.ACCOUNT_EXTERNAL_ID_ATTR_TYPE_NAME to "NL00XXXX0000000000"), account.attributes)
    }

    @Test
    fun `a payee name already in use gets the account number in its name`() {
        val result = map("Payee Name" to "Monzo EUR", "Payee Account Number" to "NL00XXXX0000000000")

        assertEquals("Monzo EUR NL00XXXX0000000000", result.newAccounts.single().name)
    }

    @Test
    fun `a new account takes a name nothing holds even when the name with the number is taken`() {
        val result = map("Payee Name" to "Alex", "Payee Account Number" to "NL00XXXX0000000000")

        assertEquals("Alex NL00XXXX0000000000 (2)", result.newAccounts.single().name)
    }

    @Test
    fun `an account number differing only in case is another number`() {
        val result = map("Payee Name" to "N Metchev", "Payee Account Number" to "nl41ccbv1000512215")

        assertEquals("N Metchev", result.newAccounts.single().name)
    }

    @Test
    fun `rows with no account number are named by the payee`() {
        val result = map("Payee Name" to "N Metchev")

        assertTrue(
            result.newAccounts
                .single()
                .attributes
                .isEmpty(),
        )
    }

    @Test
    fun `a charge is a fee and interest comes from Wise Interest`() {
        val charge = map("Amount" to "-0.07", "Transaction Details Type" to "ACCRUAL_CHARGE")
        val interest = map("Amount" to "1.04", "Transaction Details Type" to "ASSETS_DISTRIBUTION")

        assertEquals(OWN_FEE_ACCOUNT_ID, charge.transfer.targetAccountId)
        assertEquals(wiseInterest.id, interest.transfer.sourceAccountId)
    }

    @Test
    fun `a conversion is booked once from its debit`() {
        val debit =
            map(
                "TransferWise ID" to "BALANCE-1",
                "Amount" to "-100.00",
                "Exchange To" to "GBP",
                "Exchange To Amount" to "85.00",
                "Transaction Details Type" to "CONVERSION",
            )
        val credit =
            mapper.mapRow(
                row(
                    "TransferWise ID" to "BALANCE-1",
                    "Amount" to "85.00",
                    "Currency" to "GBP",
                    "Transaction Details Type" to "CONVERSION",
                ),
            )

        assertEquals(wise.id, debit.transfer.targetAccountId)
        assertEquals(BigInteger(8500L), debit.tradeTo?.amount)
        assertEquals(gbp, debit.tradeTo?.asset)
        assertIs<MappingResult.Skipped>(credit)
    }
}
