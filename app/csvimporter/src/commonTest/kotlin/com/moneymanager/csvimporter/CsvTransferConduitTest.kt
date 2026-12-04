package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.passthrough.PassThroughAccount
import com.moneymanager.domain.model.passthrough.PassThroughAccountId
import com.moneymanager.domain.model.passthrough.PassThroughRule
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import com.moneymanager.importengineapi.PassThroughDetector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Clock

internal class CsvTransferConduitTest : CsvTransferMapperFixture() {
    @Test
    fun `mapRow routes a Curve pass-through row through the conduit and cleans the merchant`() {
        val strategy = createStrategy()
        val curve =
            PassThroughAccount(
                id = PassThroughAccountId(1),
                name = "Curve",
                conduitAccountName = "Curve",
                rules =
                    listOf(
                        PassThroughRule(
                            detectionPattern = "(?i)^CRV\\*",
                            merchantPattern = """(?i)^CRV\*\s*(.+?)(?:\s{2,}.*)?$""",
                        ),
                    ),
            )
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                passThroughDetector = PassThroughDetector(listOf(curve)),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Crv*Sainsburys", "-50.00", "Crv*Sainsburys"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // The funding leg targets the conduit; the merchant is cleaned and carried on passThrough.
        assertEquals("Sainsburys", result.passThrough?.merchantName)
        assertEquals("Curve", result.passThrough?.conduitName)
        // The conduit + cleaned merchant are created; the raw "Crv*Sainsburys" junk account is not.
        val newNames = result.newAccounts.map { it.name }.toSet()
        assertEquals(setOf("Curve", "Sainsburys"), newNames)
    }

    @Test
    fun `mapRow routes every row of a strategy with a conduit through it to the row's counterparty`() {
        val result = conduitMapper(throughCurve()).mapRow(CsvRow(1, listOf("15/12/2024", "Tesco", "-10.00", "Tesco")))

        assertIs<MappingResult.Success>(result)
        assertEquals(testSourceAccountId, result.transfer.sourceAccountId, "the row's own account funds the chain")
        assertEquals(listOf("Curve"), result.passThrough?.conduitNames)
        assertEquals("Tesco", result.passThrough?.merchantName)
        assertEquals(listOf("Tesco"), result.passThrough?.spendDescriptions)
        assertEquals(setOf("Curve", "Tesco"), result.newAccounts.map { it.name }.toSet())
    }

    @Test
    fun `mapRow puts a strategy conduit ahead of the conduits the description names`() {
        val payPal =
            PassThroughAccount(
                id = PassThroughAccountId(2),
                name = "PayPal",
                conduitAccountName = "PayPal",
                rules =
                    listOf(
                        PassThroughRule(
                            detectionPattern = "(?i)^PAYPAL\\s*\\*",
                            merchantPattern = """(?i)^PAYPAL\s*\*\s*(.+?)(?:\s{2,}.*)?$""",
                        ),
                    ),
            )
        val result =
            conduitMapper(throughCurve(), listOf(payPal))
                .mapRow(CsvRow(1, listOf("15/12/2024", "Paypal *Thepihut", "-10.00", "Paypal *Thepihut")))

        assertIs<MappingResult.Success>(result)
        assertEquals(listOf("Curve", "PayPal"), result.passThrough?.conduitNames)
        assertEquals("Thepihut", result.passThrough?.merchantName)
        assertEquals(listOf("Paypal *Thepihut", "Thepihut"), result.passThrough?.spendDescriptions)
        assertEquals(setOf("Curve", "PayPal", "Thepihut"), result.newAccounts.map { it.name }.toSet())
    }

    @Test
    fun `mapRow leaves a row out of the strategy conduit when its conditions do not hold`() {
        val conduit = throughCurve(listOf(Condition("Payee", ConditionOp.NOT_EQUALS, "Curve Cash")))
        val result = conduitMapper(conduit).mapRow(CsvRow(1, listOf("15/12/2024", "Points", "-10.00", "Curve Cash")))

        assertIs<MappingResult.Success>(result)
        assertNull(result.passThrough)
    }

    @Test
    fun `mapRow resolves a conduit whose account is only reachable under its historical name`() {
        val strategy = createStrategy()
        val payPal =
            PassThroughAccount(
                id = PassThroughAccountId(2),
                name = "PayPal",
                conduitAccountName = "PayPal",
                rules =
                    listOf(
                        PassThroughRule(
                            detectionPattern = "(?i)^PAYPAL\\s*\\*",
                            merchantPattern = """(?i)^PAYPAL\s*\*\s*(.+?)(?:\s{2,}.*)?$""",
                        ),
                    ),
            )
        // The live account is "PAYPAL", so the conduit name "PayPal" only resolves through the
        // historical-name index — the same index accountExists() consults when deciding whether the
        // conduit needs creating. Resolving it any more narrowly left the conduit side unresolved and
        // the transfer failed the account foreign key on insert.
        val payPalAccount = Account(id = AccountId(48), name = "PAYPAL", openingDate = Clock.System.now())
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = mapOf(payPalAccount.name to payPalAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                historicalAccountNames = mapOf("paypal" to payPalAccount.id),
                passThroughDetector = PassThroughDetector(listOf(payPal)),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Paypal *Thepihut", "-50.00", "Paypal *Thepihut"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(payPalAccount.id, result.transfer.targetAccountId)
        // The conduit already exists, so only the merchant is created.
        assertEquals(listOf("Thepihut"), result.newAccounts.map { it.name })
    }

    @Test
    fun `mapRow routes a chained Curve-PayPal row through both conduits`() {
        val strategy = createStrategy()
        val curve =
            PassThroughAccount(
                id = PassThroughAccountId(1),
                name = "Curve",
                conduitAccountName = "Curve",
                rules =
                    listOf(
                        PassThroughRule(
                            detectionPattern = "(?i)^CRV\\*",
                            merchantPattern = """(?i)^CRV\*\s*(.+?)(?:\s{2,}.*)?$""",
                        ),
                    ),
            )
        val paypal =
            PassThroughAccount(
                id = PassThroughAccountId(2),
                name = "PayPal",
                conduitAccountName = "PayPal",
                rules =
                    listOf(
                        PassThroughRule(
                            detectionPattern = "(?i)^PAYPAL\\s*\\*",
                            merchantPattern = """(?i)^PAYPAL\s*\*\s*(.+?)(?:\s{2,}.*)?$""",
                        ),
                    ),
            )
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                passThroughDetector = PassThroughDetector(listOf(curve, paypal)),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "CRV*PAYPAL *THEPIHUT 0", "-27.00", "CRV*PAYPAL *THEPIHUT 0"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // The whole chain is carried, outermost first; the merchant is fully stripped.
        assertEquals(listOf("Curve", "PayPal"), result.passThrough?.conduitNames)
        assertEquals("THEPIHUT 0", result.passThrough?.merchantName)
        assertEquals(listOf("PAYPAL *THEPIHUT 0", "THEPIHUT 0"), result.passThrough?.spendDescriptions)
        // The transfer's own counterparty side is the FIRST conduit; every chain account is created.
        assertEquals(setOf("Curve", "PayPal", "THEPIHUT 0"), result.newAccounts.map { it.name }.toSet())
    }

    @Test
    fun `mapRow routes an incoming Curve refund through the conduit on the source side`() {
        val strategy = createStrategy(flipAccountsOnPositive = true)
        val curveAccountId = AccountId(5)
        val curveAccount = Account(id = curveAccountId, name = "Curve", openingDate = Clock.System.now())
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = mapOf("Curve" to curveAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                passThroughDetector = PassThroughDetector(listOf(curveWithCancellations)),
            )

        // A cancelled charge refunded onto the card: positive amount, so the row is incoming (flipped).
        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Refund: Crv*Navan", "363.58", "Refund: Crv*Navan"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        // The funding leg runs conduit -> card: the conduit replaces the row's source account.
        assertEquals(curveAccountId, result.transfer.sourceAccountId)
        assertEquals(testSourceAccountId, result.transfer.targetAccountId)
        assertEquals(true, result.passThrough?.incoming)
        // The merchant is the bare name, so the refund hits the same account as the original charge.
        assertEquals("Navan", result.passThrough?.merchantName)
        // Only the merchant is new; no junk "Refund: Crv*Navan" account is created.
        assertEquals(setOf("Navan"), result.newAccounts.map { it.name }.toSet())
    }

    @Test
    fun `mapRow routes an outgoing Curve refund reversal through the conduit like an ordinary charge`() {
        val strategy = createStrategy(flipAccountsOnPositive = true)
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                passThroughDetector = PassThroughDetector(listOf(curveWithCancellations)),
            )

        // A refund reversal is negative (money leaves the card again), so it takes the outgoing path.
        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Refund reversal: Crv*Navan", "-363.58", "Refund reversal: Crv*Navan"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(testSourceAccountId, result.transfer.sourceAccountId)
        assertEquals(false, result.passThrough?.incoming)
        assertEquals("Navan", result.passThrough?.merchantName)
        assertEquals(setOf("Curve", "Navan"), result.newAccounts.map { it.name }.toSet())
    }
}
