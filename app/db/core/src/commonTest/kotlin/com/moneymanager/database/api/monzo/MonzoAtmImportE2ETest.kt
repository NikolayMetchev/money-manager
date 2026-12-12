package com.moneymanager.database.api.monzo
import com.moneymanager.apiimporter.discoverApiCounterpartiesToCreate
import com.moneymanager.apiimporter.downloadApiSessionAccounts
import com.moneymanager.apiimporter.downloadApiSessionTransactions
import com.moneymanager.apiimporter.importApiSessionTransactions
import com.moneymanager.domain.model.DeviceInfo
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.rules.ForeignAmount
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import com.moneymanager.rest.ApiSessionTrafficRecorder
import com.moneymanager.rest.createApiClient
import com.moneymanager.test.database.hasDisplayValue
import com.moneymanager.test.database.updateAccount
import com.moneymanager.test.database.upsertCurrencyByCode
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

internal class MonzoAtmImportE2ETest : MonzoImportFixture() {
    @Test
    fun `atm withdrawals with counterparty ids consolidate into one account and are excluded from discovery`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }
                    .let { strategy ->
                        strategy.copy(
                            config =
                                strategy.config.mapBankTransactionMappings { copy(counterpartyIdField = "counterparty.id") },
                        )
                    }
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> {
                                ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && !url.contains("before=") -> {
                                TRANSACTIONS_WITH_ATM_AND_COUNTERPARTY_IDS_JSON
                            }

                            url.contains("/transactions") && url.contains("before=") -> {
                                EMPTY_TRANSACTIONS_JSON
                            }

                            else -> {
                                error("Unexpected request: $url")
                            }
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val suggestions =
                discoverApiCounterpartiesToCreate(
                    apiSessionRepository = repositories.apiSessionRepository,
                    accountAttributeRepository = repositories.accountAttributeRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                )
            assertEquals(0, suggestions.size, "ATM counterpartyIds must not appear in counterparty discovery")

            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val atmAccounts =
                allAccounts.filter { account ->
                    repositories.accountAttributeRepository
                        .getByAccount(account.id)
                        .first()
                        .any { it.attributeType.name == "built-in type" && it.value == "ATM" }
                }
            assertEquals(1, atmAccounts.size, "All ATM withdrawals must consolidate into one built-in ATM account")
        }

    @Test
    fun `ordinary payments with a null atm_fees_detailed field are not routed to the ATM account`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> {
                                ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && !url.contains("before=") -> {
                                TRANSACTION_WITH_NULL_ATM_FEES_JSON
                            }

                            url.contains("/transactions") && url.contains("before=") -> {
                                EMPTY_TRANSACTIONS_JSON
                            }

                            else -> {
                                error("Unexpected request: $url")
                            }
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )
            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            assertEquals(1, importResult.transactionCount, "Transaction should be imported")
            assertEquals(0, importResult.errorCount, "Should have no import errors")

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val atmAccounts =
                allAccounts.filter { account ->
                    repositories.accountAttributeRepository
                        .getByAccount(account.id)
                        .first()
                        .any { it.attributeType.name == "built-in type" && it.value == "ATM" }
                }
            assertEquals(0, atmAccounts.size, "A present-but-null atm_fees_detailed field must not create an ATM account")
        }

    @Test
    fun `atm withdrawals reuse one built-in ATM counterparty account even after rename`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }

            suspend fun importAtmTransactions(
                sessionToken: String,
                transactionsJson: String,
            ) {
                val sessionId =
                    repositories.apiSessionRepository.createSession(
                        deviceId = deviceId,
                        createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                        expiresAt = null,
                    )
                val mockEngine =
                    MockEngine { request ->
                        val url = request.url.toString()
                        val json =
                            when {
                                url.contains("/accounts") -> ACCOUNTS_JSON
                                url.contains("/transactions") && !url.contains("before=") -> transactionsJson
                                url.contains("/transactions") && url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                                else -> error("Unexpected request: $url")
                            }
                        respond(
                            content = json,
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                val apiClient =
                    createApiClient(
                        trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                        engine = mockEngine,
                    )

                downloadApiSessionAccounts(
                    token = sessionToken,
                    apiClient = apiClient,
                    apiSessionRepository = repositories.apiSessionRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                )
                downloadApiSessionTransactions(
                    token = sessionToken,
                    apiClient = apiClient,
                    apiSessionRepository = repositories.apiSessionRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )
            }

            importAtmTransactions(
                sessionToken = "test-monzo-token-1",
                transactionsJson = TRANSACTIONS_WITH_ATM_WITHDRAWALS_JSON,
            )

            val initialAtmAccount =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .singleOrNull { account -> account.name.contains("ATM", ignoreCase = true) }
                    ?: error(
                        buildString {
                            appendLine("Expected ATM account")
                            appendLine("Imported accounts:")
                            repositories.accountRepository
                                .getAllAccounts()
                                .first()
                                .forEach { account ->
                                    val attributes =
                                        repositories.accountAttributeRepository
                                            .getByAccount(account.id)
                                            .first()
                                    appendLine("- ${account.name}: ${attributes.joinToString { it.attributeType.name + "=" + it.value }}")
                                }
                        },
                    )

            repositories.accountRepository.updateAccount(
                initialAtmAccount.copy(
                    name = "Renamed ATM",
                ),
            )

            importAtmTransactions(
                sessionToken = "test-monzo-token-2",
                transactionsJson = TRANSACTIONS_WITH_ATM_WITHDRAWALS_FOLLOW_UP_JSON,
            )

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val atmAccounts = allAccounts.filter { account -> account.name.contains("ATM", ignoreCase = true) }
            assertTrue(
                atmAccounts.size >= 2,
                "Expected the ATM import to preserve the renamed account and the follow-up import shape",
            )
            assertTrue(atmAccounts.any { it.name == "Renamed ATM" })
        }

    @Test
    fun `a foreign currency spend is booked in the local currency with the conversion as a trade`() =
        runDbTest {
            val deviceId =
                repositories.deviceRepository.getOrCreateDevice(
                    DeviceInfo.Jvm("test-machine", "Test OS"),
                )
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )

            // Ensure EUR currency exists in the database
            repositories.currencyRepository.upsertCurrencyByCode("EUR", "Euro")

            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> ACCOUNTS_JSON
                            url.contains("/transactions") && !url.contains("before=") -> TRANSACTIONS_WITH_LOCAL_CURRENCY_JSON
                            url.contains("/transactions") && url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                            else -> error("Unexpected request: $url")
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            // Configure the strategy to use local_amount / local_currency fields
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }
                    .let { baseStrategy ->
                        baseStrategy.copy(
                            config =
                                baseStrategy.config.mapBankTransactionMappings {
                                    copy(
                                        rules =
                                            rules +
                                                StrategyRule(
                                                    actions =
                                                        listOf(
                                                            RuleAction.Foreign(
                                                                ForeignAmount(
                                                                    amount = ValueExpr(listOf("local_amount")),
                                                                    currency = ValueExpr(listOf("local_currency")),
                                                                ),
                                                            ),
                                                        ),
                                                ),
                                    )
                                },
                        )
                    }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            assertEquals(2, importResult.transactionCount, "Both transactions should be imported")
            assertEquals(0, importResult.errorCount, "Should have no import errors")

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val transfers =
                repositories.transactionRepository
                    .getTransactionsByAccount(monzoAccount.id)
                    .first()
            assertEquals(2, transfers.size)

            // The merchant is paid what it asked for (EUR 14.47); the GBP 12.50 Monzo settled is its conversion.
            val foreignTransfer = transfers.single { it.description == "FOREIGN SPEND" }
            assertEquals("EUR", foreignTransfer.amount.asset.code, "Foreign transfer is booked in the local currency")
            assertTrue(foreignTransfer.amount.hasDisplayValue("14.47"), "Foreign transfer should use the local amount")
            val conversion =
                repositories.tradeRepository
                    .getTradesByAccount(monzoAccount.id)
                    .first()
                    .single()
            assertEquals(monzoAccount.id, conversion.fromAccountId)
            assertEquals(monzoAccount.id, conversion.toAccountId)
            assertTrue(conversion.from.hasDisplayValue("12.50") && conversion.from.asset.code == "GBP")
            assertTrue(conversion.to.hasDisplayValue("14.47") && conversion.to.asset.code == "EUR")

            val domesticTransfer = transfers.single { it.description == "DOMESTIC SPEND" }
            assertEquals("GBP", domesticTransfer.amount.asset.code, "A same-currency local amount changes nothing")
            assertTrue(
                domesticTransfer.amount.hasDisplayValue("50.00"),
                "Domestic transfer should use the main GBP amount",
            )
        }

    @Test
    fun `atm withdrawal fee imports as its own transfer linked to the withdrawal`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val sessionId =
                repositories.apiSessionRepository.createSession(
                    deviceId = deviceId,
                    createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
                    expiresAt = null,
                )

            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> ACCOUNTS_JSON
                            url.contains("/transactions") && !url.contains("before=") -> TRANSACTION_WITH_ATM_FEE_JSON
                            url.contains("/transactions") && url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                            else -> error("Unexpected request: $url")
                        }
                    respond(
                        content = json,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val apiClient =
                createApiClient(
                    trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                    engine = mockEngine,
                )
            // Use the seeded Monzo strategy unchanged: it already maps the fee via atm_fees_detailed.fee_amount.
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }

            downloadApiSessionAccounts(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-monzo-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val importResult =
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )

            // The fee is a separate movement, so it is not counted as an imported transaction.
            assertEquals(1, importResult.transactionCount, "Only the withdrawal counts as an imported transaction")
            assertEquals(0, importResult.errorCount, "Should have no import errors")

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val feeAccount = allAccounts.single { it.name == "Monzo Fees" }

            // The Monzo account has two movements: the £200 withdrawal and the £3.50 fee.
            val transfers =
                repositories.transactionRepository
                    .getTransactionsByAccount(monzoAccount.id)
                    .first()
            assertEquals(2, transfers.size, "Withdrawal plus its fee")

            // Monzo's `amount` (-20000) is gross: it already includes the £3.50 fee, so the fee is carved
            // out (main 19650 + fee 350 = 20000) rather than double-charged.
            val withdrawal = transfers.single { it.description == "FOREIGN ATM MADRID ESP" }
            assertTrue(withdrawal.amount.hasDisplayValue("196.50"), "Fee is carved out of the gross amount")

            val feeTransfer = transfers.single { it.description == "Fee" }
            assertTrue(feeTransfer.amount.hasDisplayValue("3.50"), "Fee transfer carries the atm fee amount")
            assertEquals("GBP", feeTransfer.amount.asset.code)
            assertEquals(monzoAccount.id, feeTransfer.sourceAccountId, "Fee leaves the Monzo account")
            assertEquals(feeAccount.id, feeTransfer.targetAccountId, "Fee goes to the consolidated Monzo Fees account")

            // The withdrawal (id1) links to the fee transfer (id2) via a `fee` relationship.
            val relationship =
                repositories.relationshipRepository
                    .getByTransaction(withdrawal.id)
                    .first()
                    .single()
            assertEquals(withdrawal.id, relationship.primary)
            assertEquals(feeTransfer.id, relationship.related)
            assertEquals("fee", relationship.relationshipType.name)

            // The fee's audit trail points at the JSON object holding the fee (atm_fees_detailed), not the
            // whole transaction nor the bare fee_amount leaf, so the user lands on that node in the viewer.
            val feeSource =
                repositories.auditRepository
                    .getAuditHistoryForTransfer(feeTransfer.id)
                    .single()
                    .source
            val feeApiSource = feeSource?.source
            assertIs<Source.Api>(feeApiSource)
            assertEquals("$.transactions[0].atm_fees_detailed", feeApiSource.jsonPath?.value)
        }
}
