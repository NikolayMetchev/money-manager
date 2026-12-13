package com.moneymanager.database.api.monzo

import com.moneymanager.apiimporter.downloadApiSessionAccounts
import com.moneymanager.apiimporter.downloadApiSessionTransactions
import com.moneymanager.apiimporter.importApiSessionTransactions
import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.DeviceInfo
import com.moneymanager.rest.ApiSessionTrafficRecorder
import com.moneymanager.rest.createApiClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * Monzo reports a conversion between the holder's own accounts once per account: the euro account's item sends €2,100
 * (its local amount £1,749.11) and the personal account's item receives £1,749.11 (its local amount €2,100). Both
 * describe one movement, counted once whichever account is imported first: a trade on the euro account (€ into £) and
 * the £1,749.11 it sends to the personal account, which the euro account's item alone records.
 */
internal class MonzoCurrencyConversionE2ETest : MonzoImportFixture() {
    @Test
    fun `a conversion between own accounts is booked once with the euro account first`() = assertBookedOnce(euroFirst = true)

    @Test
    fun `a conversion between own accounts is booked once with the personal account first`() = assertBookedOnce(euroFirst = false)

    private fun assertBookedOnce(euroFirst: Boolean) =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val both = listOf(EURO_ACCOUNT_JSON, PERSONAL_GBP_ACCOUNT_JSON)
            val accounts = (if (euroFirst) both else both.reversed()).joinToString(", ")
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> """{"accounts": [$accounts]}"""
                            url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                            url.contains(EURO_ID) -> """{"transactions": [$EURO_SIDE_JSON]}"""
                            url.contains(PERSONAL_ID) -> """{"transactions": [$PERSONAL_SIDE_JSON]}"""
                            else -> error("Unexpected request: $url")
                        }
                    respond(json, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }
            downloadApiSessionAccounts("test-monzo-token", apiClient, repositories.apiSessionRepository, sessionId, strategy)
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )
            val result =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )
            assertEquals(0, result.errorCount)
            repositories.maintenanceService.refreshMaterializedViews()

            val euro = accountWithExternalId(EURO_ID)
            val personal = accountWithExternalId(PERSONAL_ID)

            val trade =
                repositories.tradeRepository
                    .getTradesByAccount(euro)
                    .first()
                    .single()
            assertEquals(euro, trade.fromAccountId)
            assertEquals(euro, trade.toAccountId)
            assertEquals("EUR 2100", "${trade.from.asset.code} ${trade.from.toDisplayValue()}")
            assertEquals("GBP 1749.11", "${trade.to.asset.code} ${trade.to.toDisplayValue()}")
            assertEquals(Instant.parse("2026-12-08T12:19:36.015Z"), trade.timestamp, "converted when the euro account committed it")
            assertEquals(emptyList(), repositories.tradeRepository.getTradesByAccount(personal).first())

            val transfers = repositories.transactionRepository.getTransactionsByAccount(personal).first()
            val transfer = transfers.single()
            assertEquals(euro, transfer.sourceAccountId)
            assertEquals(personal, transfer.targetAccountId)
            assertEquals("GBP 1749.11", "${transfer.amount.asset.code} ${transfer.amount.toDisplayValue()}")
            assertEquals(Instant.parse("2026-12-08T12:19:37.18Z"), transfer.timestamp, "the pounds move once settled, after the conversion")

            val balances =
                repositories.transactionRepository
                    .getAccountBalances()
                    .first()
                    .filter { it.balance.amount != BigInteger.ZERO }
                    .map { "${it.accountId == euro} ${it.balance.asset.code} ${it.balance.toDisplayValue()}" }
                    .toSet()
            assertEquals(setOf("true EUR -2100", "false GBP 1749.11"), balances)
        }

    private suspend fun accountWithExternalId(externalId: String): AccountId =
        repositories.accountRepository
            .getAllAccounts()
            .first()
            .single { account ->
                repositories.accountAttributeRepository
                    .getByAccount(account.id)
                    .first()
                    .any { it.attributeType.name == "account-external-id" && it.value == externalId }
            }.id

    private companion object {
        const val PERSONAL_ID = "acc_00009TEST0000000PERSONAL"
        const val EURO_ID = "acc_00009TEST000000000EURO"
        const val OWNER = """"owners": [{ "user_id": "user_00009TESTowner", "preferred_name": "Alice Example" }]"""

        const val PERSONAL_GBP_ACCOUNT_JSON =
            """{ "id": "$PERSONAL_ID", "closed": false, "created": "2022-01-01T00:00:00.000Z", "description": "user_00009TESTowner",
                 "type": "uk_retail", "currency": "GBP", $OWNER }"""

        const val EURO_ACCOUNT_JSON =
            """{ "id": "$EURO_ID", "closed": false, "created": "2026-12-08T12:03:01.965Z", "description": "",
                 "type": "uk_multi_currency_personal_eur", "currency": "EUR", $OWNER }"""

        const val EURO_SIDE_JSON =
            """{ "id": "tx_00009TESTeuroside", "account_id": "$EURO_ID", "created": "2026-12-08T12:19:36.015Z",
                 "amount": -210000, "currency": "EUR", "local_amount": -174911, "local_currency": "GBP",
                 "description": "Currency Conversion (Personal)", "category": "transfers", "scheme": "multi_currency_account_conversion",
                 "counterparty": { "account_id": "$PERSONAL_ID", "account_name": "Personal", "amount_minor_units": "174911",
                                   "currency": "GBP", "user_id": "anonuser_00009TESTa" },
                 "metadata": { "move_money_transfer_id": "mvmnytrnsfr_00009TEST" }, "settled": "2026-12-08T12:19:37.18Z" }"""

        const val PERSONAL_SIDE_JSON =
            """{ "id": "tx_00009TESTpersonalside", "account_id": "$PERSONAL_ID", "created": "2026-12-08T12:19:37.18Z",
                 "amount": 174911, "currency": "GBP", "local_amount": 210000, "local_currency": "EUR",
                 "description": "Currency Conversion (Euro)", "category": "transfers", "scheme": "multi_currency_account_conversion",
                 "counterparty": { "account_id": "$EURO_ID", "account_name": "Euro", "amount_minor_units": "-210000",
                                   "currency": "EUR", "user_id": "anonuser_00009TESTb" },
                 "metadata": { "move_money_transfer_id": "mvmnytrnsfr_00009TEST" }, "settled": "2026-12-08T12:19:37.18Z" }"""
    }
}
