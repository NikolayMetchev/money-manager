package com.moneymanager.ui.monzo
import com.moneymanager.apiimporter.downloadApiSessionAccounts
import com.moneymanager.apiimporter.downloadApiSessionTransactions
import com.moneymanager.apiimporter.importApiSessionTransactions
import com.moneymanager.domain.model.Account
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

internal class MonzoEphemeralCounterpartyE2ETest : MonzoImportFixture() {
    @Test
    fun `ephemeral anonuser counterparties with the same name collapse into one account`() =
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
            val mockEngine =
                MockEngine { request ->
                    val url = request.url.toString()
                    val json =
                        when {
                            url.contains("/accounts") -> {
                                ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && !url.contains("before=") -> {
                                TRANSACTIONS_WITH_EPHEMERAL_COUNTERPARTY_JSON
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
            assertEquals(3, importResult.transactionCount, "All three payments should import")
            assertEquals(0, importResult.errorCount, "Should have no import errors")

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val counterpartyAccounts = allAccounts.filter { it.id != monzoAccount.id }
            assertEquals(
                1,
                counterpartyAccounts.size,
                "Ephemeral anonuser ids must not fragment one real person into multiple accounts: $counterpartyAccounts",
            )
        }

    @Test
    fun `ephemeral counterparties reconcile onto one account across separate imports`() =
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

            // Runs a full account+transaction import session against the given transactions fixture.
            suspend fun importSession(transactionsJson: String) {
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
                importApiSessionTransactions(
                    apiSessionRepository = repositories.apiSessionRepository,
                    currencyRepository = repositories.currencyRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                    importEngine = repositories.importEngine,
                )
            }

            // First import creates the "Olga Zakharenko" counterparty (named after the first spelling).
            importSession(TRANSACTIONS_WITH_EPHEMERAL_COUNTERPARTY_JSON)
            // Second, separate import sees the same person under a brand-new ephemeral id and a spelling
            // that never appeared before — it must reconcile via the persisted name key, not the exact name.
            importSession(TRANSACTIONS_WITH_EPHEMERAL_COUNTERPARTY_SECOND_IMPORT_JSON)

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val counterpartyAccounts = allAccounts.filter { it.id != monzoAccount.id }
            assertEquals(
                1,
                counterpartyAccounts.size,
                "A second import of the same person must reuse the existing account, not create a duplicate: $counterpartyAccounts",
            )
            val nameKeyAttrs =
                repositories.accountAttributeRepository
                    .getByAccount(counterpartyAccounts.single().id)
                    .first()
                    .filter { it.attributeType.name == "counterparty-name-key" }
            assertEquals("olga zakharenko", nameKeyAttrs.single().value, "Account should carry one normalised name key")
        }
}
