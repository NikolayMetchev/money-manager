package com.moneymanager.apiimporter

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.ApiImportStrategyId
import com.moneymanager.domain.model.apistrategy.ApiAccountMappings
import com.moneymanager.domain.model.apistrategy.ApiAccountsSource
import com.moneymanager.domain.model.apistrategy.ApiAmountFormat
import com.moneymanager.domain.model.apistrategy.ApiDataEndpoint
import com.moneymanager.domain.model.apistrategy.ApiEndpointConfig
import com.moneymanager.domain.model.apistrategy.ApiEndpointKind
import com.moneymanager.domain.model.apistrategy.ApiImportStrategy
import com.moneymanager.domain.model.apistrategy.ApiPeopleMappings
import com.moneymanager.domain.model.apistrategy.ApiStrategyConfig
import com.moneymanager.domain.model.apistrategy.ApiTransactionMappings
import com.moneymanager.domain.model.apistrategy.TimestampFormat
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import com.moneymanager.domain.model.rules.ForeignAmount
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.RuleValue
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlin.uuid.Uuid

class TransactionParsingTest {
    private val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)

    private fun strategy(mappings: ApiTransactionMappings = ApiTransactionMappings()) =
        ApiImportStrategy(
            id = ApiImportStrategyId(Uuid.random()),
            name = "test",
            config =
                ApiStrategyConfig(
                    baseUrl = "https://api.test.com",
                    accounts =
                        ApiAccountsSource.Downloaded(
                            endpoint = ApiEndpointConfig(path = "/accounts", responseArrayKey = "accounts"),
                            mappings = ApiAccountMappings(),
                        ),
                    dataEndpoints =
                        listOf(
                            ApiDataEndpoint(
                                endpoint = ApiEndpointConfig(path = "/transactions", responseArrayKey = "transactions"),
                                kind = ApiEndpointKind.BANK_TRANSACTIONS,
                                transactionMappings = mappings,
                            ),
                        ),
                ),
            createdAt = now,
            updatedAt = now,
        )

    private fun item(
        amount: String = "1234",
        extra: String = "",
    ) = """{"id":"t1","amount":$amount,"created":"2025-03-01T10:00:00Z","currency":"gbp","description":"Coffee"$extra}"""

    private fun parse(
        json: String,
        strategy: ApiImportStrategy = strategy(),
    ) = parseTransactionsWithPath(json, strategy)

    @Test
    fun `a complete item is parsed with its currency upper-cased`() {
        val parsed = parse("""{"transactions":[${item()}]}""").single()

        assertEquals(1234L, parsed.amountMinorUnits)
        assertEquals("GBP", parsed.currencyCode)
        assertEquals("Coffee", parsed.description)
    }

    @Test
    fun `bank transaction and balance timestamps use the configured pattern`() {
        val balance = RuleAction.Balance(amount = ValueExpr.of("amount"), at = ValueExpr.of("reported"))
        val mappings =
            ApiTransactionMappings(
                timestampFormat = TimestampFormat.PATTERN,
                timestampPattern = "yyyy-MM-dd HH:mm:ss",
                rules = listOf(StrategyRule(actions = listOf(balance))),
            )
        val record = """{"amount":12,"currency":"GBP","created":"2025-03-01 10:00:00","reported":"2025-03-01 11:00:00"}"""
        val result = parse("""{"transactions":[$record]}""", strategy(mappings)).single()
        assertEquals(Instant.parse("2025-03-01T10:00:00Z"), result.created)
        assertEquals(Instant.parse("2025-03-01T11:00:00Z"), result.balanceAt)
    }

    @Test
    fun `an item missing a required field is skipped`() {
        val json = """{"transactions":[{"id":"t1","amount":5,"created":"2025-03-01T10:00:00Z"}]}"""

        assertEquals(emptyList(), parse(json))
    }

    @Test
    fun `a body that is not json yields no items`() {
        assertEquals(emptyList(), parse("not json"))
    }

    @Test
    fun `a body without the response array yields no items`() {
        assertEquals(emptyList(), parse("""{"other":[]}"""))
    }

    @Test
    fun `a rule that skips an item drops it`() {
        val skip = StrategyRule(actions = listOf(RuleAction.Skip))

        assertEquals(emptyList(), parse("""{"transactions":[${item()}]}""", strategy(ApiTransactionMappings(rules = listOf(skip)))))
    }

    @Test
    fun `a balance rule reads the reported balance and its time`() {
        val balance =
            StrategyRule(
                actions =
                    listOf(
                        RuleAction.Balance(
                            amount = ValueExpr.of("balance"),
                            at = ValueExpr.of("balanceAt"),
                        ),
                    ),
            )
        val withBalance = strategy(ApiTransactionMappings(rules = listOf(balance)))

        val parsed =
            parse(
                """{"transactions":[${item(extra = ""","balance":5000,"balanceAt":"2025-03-01T11:00:00Z"""")}]}""",
                withBalance,
            ).single()

        assertEquals(5000L, parsed.balance?.minorUnits)
        assertEquals(Instant.parse("2025-03-01T11:00:00Z"), parsed.balanceAt)
    }

    @Test
    fun `an unparsable balance time is an error`() {
        val balance =
            StrategyRule(
                actions = listOf(RuleAction.Balance(amount = ValueExpr.of("balance"), at = ValueExpr.of("balanceAt"))),
            )
        val withBalance = strategy(ApiTransactionMappings(rules = listOf(balance)))

        assertFailsWith<IllegalStateException> {
            parse(
                """{"transactions":[${item(extra = ""","balance":5000,"balanceAt":"garbage"""")}]}""",
                withBalance,
            )
        }
    }

    @Test
    fun `a decimal amount keeps its major units`() {
        val decimal = strategy(ApiTransactionMappings(amountFormat = ApiAmountFormat.DECIMAL_MAJOR_UNITS))

        val parsed = parse("""{"transactions":[${item(amount = "\"12.34\"")}]}""", decimal).single()

        assertNull(parsed.amountMinorUnits)
        assertEquals(0, BigDecimal("12.34").compareTo(assertNotNull(parsed.amountDecimalMajor)))
    }

    @Test
    fun `values a rule rewrites are the ones the item is read with`() {
        val rewrite =
            StrategyRule(
                actions =
                    listOf(
                        RuleAction.SetValue("currency", RuleValue.constant("eur")),
                        RuleAction.SetValue("description", RuleValue.Template("{description} ({id})")),
                        RuleAction.SetValue("amount", RuleValue.read("gross")),
                        RuleAction.SwapValues("created", "posted"),
                    ),
            )
        val json = """{"transactions":[${item(extra = ""","gross":2000,"posted":"2025-03-02T09:00:00Z"""")}]}"""

        val parsed = parse(json, strategy(ApiTransactionMappings(rules = listOf(rewrite)))).single()

        assertEquals("EUR", parsed.currencyCode)
        assertEquals("Coffee (t1)", parsed.description)
        assertEquals(2000L, parsed.amountMinorUnits)
        assertEquals(Instant.parse("2025-03-02T09:00:00Z"), parsed.created)
    }

    @Test
    fun `a foreign amount reads the values a rule fills in`() {
        val foreign =
            ForeignAmount(
                amount = ValueExpr.of("local_amount"),
                currency = ValueExpr.of("local_currency"),
                movedAt = ValueExpr.of("settled"),
            )
        val rules =
            listOf(
                StrategyRule(
                    conditions = listOf(Condition("settled", ConditionOp.MISSING)),
                    actions = listOf(RuleAction.SetValue("settled", RuleValue.read("created"))),
                ),
                StrategyRule(actions = listOf(RuleAction.SetValue("local_currency", RuleValue.constant("usd")))),
                StrategyRule(actions = listOf(RuleAction.Foreign(foreign))),
            )
        val json = """{"transactions":[${item(extra = ""","local_amount":1500,"local_currency":"eur"""")}]}"""

        val parsed = parse(json, strategy(ApiTransactionMappings(rules = rules))).single()

        assertEquals(1500L, parsed.foreignAmount?.minorUnits)
        assertEquals("USD", parsed.foreignCurrencyCode)
        assertEquals(Instant.parse("2025-03-01T10:00:00Z"), parsed.foreignMovedAt)
    }

    @Test
    fun `a counterparty identity reads the values a rule rewrites`() {
        val rewrite = StrategyRule(actions = listOf(RuleAction.SetValue("counterparty.account_id", RuleValue.read("merchant_account"))))
        val json = """{"transactions":[${item(extra = ""","counterparty":{"user_id":"u1"},"merchant_account":"acc_9"""")}]}"""

        val parsed = parse(json, strategy(ApiTransactionMappings(rules = listOf(rewrite)))).single()

        assertEquals("acc_9", parsed.counterpartyIdentity(counterpartyIdField = "counterparty.id", peopleMappings = ApiPeopleMappings()))
    }

    @Test
    fun `a counterparty field a rule sets counts where the item has no counterparty`() {
        val rewrite = StrategyRule(actions = listOf(RuleAction.SetValue("counterparty.account_id", RuleValue.constant("acc_9"))))

        val parsed = parse("""{"transactions":[${item()}]}""", strategy(ApiTransactionMappings(rules = listOf(rewrite)))).single()

        assertEquals("acc_9", parsed.counterpartyIdentity(counterpartyIdField = "counterparty.id", peopleMappings = ApiPeopleMappings()))
    }
}
