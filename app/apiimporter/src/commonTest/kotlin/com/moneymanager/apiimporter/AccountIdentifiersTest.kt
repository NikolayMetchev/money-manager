package com.moneymanager.apiimporter

import com.moneymanager.domain.model.ApiImportStrategyId
import com.moneymanager.domain.model.ApiRequest
import com.moneymanager.domain.model.ApiRequestId
import com.moneymanager.domain.model.ApiResponse
import com.moneymanager.domain.model.ApiResponseId
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.JsonPath
import com.moneymanager.domain.model.apistrategy.ApiAccountMappings
import com.moneymanager.domain.model.apistrategy.ApiAccountsSource
import com.moneymanager.domain.model.apistrategy.ApiEndpointConfig
import com.moneymanager.domain.model.apistrategy.ApiImportStrategy
import com.moneymanager.domain.model.apistrategy.ApiStrategyConfig
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.RuleValue
import com.moneymanager.domain.model.rules.StrategyRule
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Instant
import kotlin.uuid.Uuid

class AccountIdentifiersTest {
    private val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)

    private fun strategy(rules: List<StrategyRule>) =
        ApiImportStrategy(
            id = ApiImportStrategyId(Uuid.random()),
            name = "test",
            config =
                ApiStrategyConfig(
                    baseUrl = "https://api.test.com",
                    accounts =
                        ApiAccountsSource.Downloaded(
                            endpoint = ApiEndpointConfig(path = "/accounts", responseArrayKey = "accounts"),
                            mappings = ApiAccountMappings(rules = rules),
                            identifiersEndpoint = ApiEndpointConfig(path = "/accounts/{account.id}/identifiers", responseArrayKey = ""),
                        ),
                ),
            createdAt = now,
            updatedAt = now,
        )

    private fun enriched(rules: List<StrategyRule>): ApiImportAccount {
        val strategy = strategy(rules)
        val account =
            assertNotNull(
                parseAccount(
                    Json.parseToJsonElement("""{"id":"a1","description":"Current"}""").jsonObject,
                    strategy,
                    JsonPath("accounts[0]"),
                ),
            )
        val request =
            ApiRequest(ApiRequestId(1), ApiSessionId(1), now, "GET", "https://api.test.com/accounts/a1/identifiers", emptyList())
        val response =
            ApiResponse(ApiResponseId(1), ApiRequestId(1), ApiSessionId(1), now, """{"sort_code":"111111","account_number":"12345678"}""")
        return enrichAccountsWithIdentifiers(mapOf("a1" to account), strategy, listOf(request to response)).getValue("a1")
    }

    @Test
    fun `the identifiers endpoint fills in the bank details`() {
        val account = enriched(rules = emptyList())

        assertEquals("111111", account.sortCode)
        assertEquals("12345678", account.accountNumber)
    }

    @Test
    fun `bank details a rule sets win over the identifiers endpoint`() {
        val rule = StrategyRule(actions = listOf(RuleAction.SetValue("sort_code", RuleValue.constant("222222"))))

        val account = enriched(rules = listOf(rule))

        assertEquals("222222", account.sortCode)
        assertEquals("12345678", account.accountNumber)
    }
}
