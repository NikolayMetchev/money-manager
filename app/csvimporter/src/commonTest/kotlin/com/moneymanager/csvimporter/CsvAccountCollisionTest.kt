package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.rules.AccountNaming
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

internal class CsvAccountCollisionTest : CsvAccountMappingFixture() {
    @Test
    fun `persisted counterparty mapping does not hijack the fixed source leg into a self-transfer`() {
        val card = Account(id = AccountId(70), name = "My Card", openingDate = Clock.System.now())
        val vendor = Account(id = AccountId(71), name = "Vendor", openingDate = Clock.System.now())
        // A persisted mapping the user created for the merchant "Amazon" — it matches the row's
        // Description, which BOTH the source (always-match) and target legs read.
        val mapper =
            TransferMapper(
                strategy = createStrategySharingDescriptionColumn(),
                columns = columnsWithType,
                existingAccounts = mapOf("My Card" to card, "Vendor" to vendor),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = listOf(createAccountMapping(1, "Amazon", vendor.id)),
            )
        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Amazon purchase", "-10.00", "", ""))

        val result = mapper.mapRow(row)
        assertIs<MappingResult.Success>(result)
        // The counterparty mapping applies to the target; the source falls back to its fixed "My Card".
        assertEquals(card.id, result.transfer.sourceAccountId)
        assertEquals(vendor.id, result.transfer.targetAccountId)
    }

    @Test
    fun `a source re-resolved off a collision is still discovered as a new account`() {
        // No "My Card" account exists yet: the re-resolved source is genuinely new. It must be discovered
        // for creation despite the persisted counterparty mapping that hijacked (and still matches) the row.
        val vendor = Account(id = AccountId(71), name = "Vendor", openingDate = Clock.System.now())
        val mapper =
            TransferMapper(
                strategy = createStrategySharingDescriptionColumn(),
                columns = columnsWithType,
                existingAccounts = mapOf("Vendor" to vendor),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = listOf(createAccountMapping(1, "Amazon", vendor.id)),
            )
        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Amazon purchase", "-10.00", "", ""))

        val result = mapper.mapRow(row)
        assertIs<MappingResult.Success>(result)
        assertEquals(vendor.id, result.transfer.targetAccountId)
        assertTrue(result.newAccounts.any { it.name == "My Card" }, "the re-resolved source account must be discovered")
    }

    @Test
    fun `a row that genuinely resolves to one account on both legs is an error row not a crash`() {
        val card = Account(id = AccountId(70), name = "My Card", openingDate = Clock.System.now())
        // The strategy's own rules name the card on both legs, so with or without persisted mappings
        // there is no distinct counterparty — the row can't be a transfer and must error, not crash.
        val mapper =
            TransferMapper(
                strategy = createStrategySharingDescriptionColumn(),
                columns = columnsWithType,
                existingAccounts = mapOf("My Card" to card),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )
        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "My Card", "-10.00", "", ""))

        val result = mapper.mapRow(row)
        assertIs<MappingResult.Error>(result)
    }

    @Test
    fun `a persisted mapping that would make the counterparty the own account yields to the strategy rule`() {
        // A global mapping made for another export's spelling ("^MY CARD$" for a merchant elsewhere) also
        // matches this export's own corrections, which it attributes to itself. The strategy sends those to
        // an adjustments account; the mapping would make them self-transfers, so the rule decides instead.
        val card = Account(id = AccountId(70), name = "My Card", openingDate = Clock.System.now())
        val adjustments = Account(id = AccountId(72), name = "Card Adjustments", openingDate = Clock.System.now())
        val base = createStrategySharingDescriptionColumn()
        val strategy =
            base.copy(
                config =
                    base.config.copy(
                        // The source rule stays; the target rule is replaced.
                        rules =
                            base.config.rules.take(1) +
                                StrategyRule.accounts(
                                    AccountSide.TARGET,
                                    listOf(
                                        AccountNaming(
                                            value = ValueExpr(listOf("Description")),
                                            pattern = "^My Card$",
                                            name = "Card Adjustments",
                                        ),
                                        AccountNaming(value = ValueExpr(listOf("Description"))),
                                    ),
                                ),
                    ),
            )
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columnsWithType,
                existingAccounts = mapOf("My Card" to card, "Card Adjustments" to adjustments),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = listOf(createAccountMapping(1, "^MY CARD$", card.id)),
            )
        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "My Card", "2.00", "", ""))

        val result = mapper.mapRow(row)
        assertIs<MappingResult.Success>(result)
        assertEquals(
            setOf(card.id, adjustments.id),
            setOf(result.transfer.sourceAccountId, result.transfer.targetAccountId),
        )
    }

    @Test
    fun `a blank counterparty a broad mapping put on the own account is an error row`() {
        // ".*" also matches a blank payee; once it is ignored the rules name no account to create.
        val mapper = mapperWith(listOf(createAccountMapping(1, ".*", testSourceAccountId)))
        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Transfer", "-50.00", ""))

        assertIs<MappingResult.Error>(mapper.mapRow(row))
    }

    @Test
    fun `mapping matches whatever column the strategy reads accounts from`() {
        // Mappings carry no column: the value tested is whatever the strategy's account
        // field-mapping resolves. A global mapping therefore works across strategies that
        // read accounts from differently named columns ("Payee" here, "Name" elsewhere).
        val vendorAccountId = AccountId(40)

        val mapping =
            createAccountMapping(
                id = 1,
                pattern = "^Some Vendor$",
                accountId = vendorAccountId,
            )

        // This strategy reads the target account from the "Payee" column
        val mapper =
            TransferMapper(
                strategy = createStrategy(),
                columns = columns,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = listOf(mapping),
            )

        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Payment", "-100.00", "Some Vendor"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(vendorAccountId, result.transfer.targetAccountId)
        assertNull(result.newAccountName)
    }

    @Test
    fun `same global mapping fires for a strategy reading accounts from a different column`() {
        // The same mapping as above, but under a strategy whose account source is the
        // "Name" column (with "Type" fallback) instead of "Payee".
        val vendorAccountId = AccountId(40)

        val mapping =
            createAccountMapping(
                id = 1,
                pattern = "^Some Vendor$",
                accountId = vendorAccountId,
            )

        val mapper =
            TransferMapper(
                strategy = createStrategyWithRegex(),
                columns = columnsWithType,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
                accountMappings = listOf(mapping),
            )

        val row =
            CsvRow(
                rowIndex = 1,
                values = listOf("15/12/2024", "Payment", "-100.00", "Some Vendor", "Card payment"),
            )
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(vendorAccountId, result.transfer.targetAccountId)
        assertNull(result.newAccountName)
    }
}
