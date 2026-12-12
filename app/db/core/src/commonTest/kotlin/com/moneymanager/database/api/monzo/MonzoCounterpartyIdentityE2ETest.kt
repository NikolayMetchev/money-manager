package com.moneymanager.database.api.monzo
import com.moneymanager.apiimporter.downloadApiSessionAccounts
import com.moneymanager.apiimporter.downloadApiSessionTransactions
import com.moneymanager.apiimporter.importApiSessionTransactions
import com.moneymanager.domain.model.DeviceInfo
import com.moneymanager.domain.model.Person
import com.moneymanager.domain.model.PersonId
import com.moneymanager.rest.ApiSessionTrafficRecorder
import com.moneymanager.rest.createApiClient
import com.moneymanager.test.database.createPerson
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

internal class MonzoCounterpartyIdentityE2ETest : MonzoImportFixture() {
    @Test
    fun `counterparty id creates one account attribute and prevents duplicate counterparty accounts`() =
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
                            url.contains("/accounts") -> ACCOUNTS_JSON
                            url.contains("/transactions") && !url.contains("before=") -> TRANSACTIONS_WITH_COUNTERPARTY_IDS_JSON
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

            assertEquals(2, importResult.transactionCount)
            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val counterpartyAccounts = allAccounts.filter { it.id != monzoAccount.id }
            assertEquals(1, counterpartyAccounts.size, "The same counterparty.id should create one account")
            val counterpartyAttributes =
                counterpartyAccounts
                    .flatMap { account ->
                        repositories.accountAttributeRepository.getByAccount(account.id).first()
                    }.filter { it.attributeType.name == "account-external-id" }
            assertEquals(1, counterpartyAttributes.size, "account-external-id should be stored once as an account attribute")
            assertEquals("cp_alice_001", counterpartyAttributes.single().value)
        }

    @Test
    fun `account owners with same external user id create one person with monzo-external-id attribute`() =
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
                                ACCOUNTS_WITH_SHARED_OWNER_ID_JSON
                            }

                            url.contains("/transactions") && url.contains(ACCOUNT_ID) && !url.contains("before=") -> {
                                SHARED_OWNER_FIRST_ACCOUNT_ACTIVITY_JSON
                            }

                            url.contains("/transactions") && url.contains(SHARED_OWNER_SECOND_ACCOUNT_ID) && !url.contains("before=") -> {
                                SHARED_OWNER_SECOND_ACCOUNT_ACTIVITY_JSON
                            }

                            url.contains("/transactions") -> {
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

            assertEquals(1, importResult.personCount)

            val allPeople = repositories.personRepository.getAllPeople().first()
            assertEquals(1, allPeople.size, "Same owner.user_id must map to one person even when names differ")
            val personExternalIdAttr =
                repositories.personAttributeRepository
                    .getByPerson(allPeople.single().id)
                    .first()
                    .single { it.attributeType.name == "monzo-external-id" }
            assertEquals("user_shared_001", personExternalIdAttr.value)

            val ownerships =
                repositories.personAccountOwnershipRepository
                    .getOwnershipsByPerson(allPeople.single().id)
                    .first()
            assertEquals(2, ownerships.size, "Shared owner.user_id should be linked to both imported accounts")
        }

    @Test
    fun `counterparty bank details are used when configured counterparty id is absent`() =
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
                            url.contains("/accounts") -> ACCOUNTS_JSON
                            url.contains("/transactions") && !url.contains("before=") -> TRANSACTIONS_WITH_BANK_COUNTERPARTY_JSON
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
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Monzo" }
                    .let { strategy ->
                        strategy.copy(
                            config =
                                strategy.config.mapBankTransactionMappings {
                                    copy(
                                        counterpartyIdField = "counterparty.account_id",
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

            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val counterpartyAccounts = allAccounts.filter { it.id != monzoAccount.id }
            assertEquals(1, counterpartyAccounts.size, "Matching bank details should create one counterparty account")
            val counterpartyAttrs =
                repositories.accountAttributeRepository
                    .getByAccount(counterpartyAccounts.single().id)
                    .first()
            assertEquals(
                "bank:041307:29900313",
                counterpartyAttrs.single { it.attributeType.name == "account-external-id" }.value,
            )
            // The bank identity is ALSO persisted as sort-code / account-number attributes (not only the
            // synthetic external-id), so a later import of another provider can bank-match this account by
            // attribute — this is what makes cross-provider reconciliation order-independent.
            assertEquals("041307", counterpartyAttrs.single { it.attributeType.name == "account-sort-code" }.value)
            assertEquals("29900313", counterpartyAttrs.single { it.attributeType.name == "account-account-number" }.value)
        }

    @Test
    fun `personal counterparties create one owner person keyed by external id`() =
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
                            url.contains("/accounts") -> ACCOUNTS_JSON
                            url.contains("/transactions") && !url.contains("before=") -> TRANSACTIONS_WITH_PERSONAL_COUNTERPARTY_JSON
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
            assertEquals(2, importResult.transactionCount, "Should import both personal-counterparty transactions")
            assertEquals(1, importResult.personCount, "Should create one person for the shared external id")
            assertEquals(0, importResult.errorCount, "Should not produce import errors")

            val people = repositories.personRepository.getAllPeople().first()
            val matchingPeople =
                people.filter { person ->
                    repositories.personAttributeRepository
                        .getByPerson(person.id)
                        .first()
                        .any { it.attributeType.name == "monzo-external-id" && it.value == "anonuser_95515c2ea95c19a58aad7b" }
                }
            assertTrue(matchingPeople.isNotEmpty())
            val person = matchingPeople.first()
            assertEquals("John Doe", person.fullName)
            val personExternalId =
                repositories.personAttributeRepository
                    .getByPerson(person.id)
                    .first()
                    .singleOrNull { it.attributeType.name == "monzo-external-id" }
                    ?: error("Expected monzo-external-id on imported person, but found none")
            assertEquals("anonuser_95515c2ea95c19a58aad7b", personExternalId.value)

            val ownerships =
                repositories.personAccountOwnershipRepository
                    .getOwnershipsByPerson(person.id)
                    .first()
            assertEquals(2, ownerships.size, "Expected the person to own both counterparty accounts")
            val ownedAccounts =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .filter { it.id in ownerships.map { ownership -> ownership.accountId }.toSet() }
            assertEquals(2, ownedAccounts.size)
            val ownedAttributesByAccountId =
                ownedAccounts.associate { account ->
                    account.id to repositories.accountAttributeRepository.getByAccount(account.id).first()
                }
            assertTrue(
                ownedAttributesByAccountId.values.any { attrs ->
                    attrs.any {
                        it.attributeType.name == "account-sort-code" &&
                            it.value == "040404"
                    } &&
                        attrs.any {
                            it.attributeType.name == "account-account-number" &&
                                it.value == "12345678"
                        }
                },
                "Expected the first personal counterparty account attributes to be preserved",
            )
            assertTrue(
                ownedAttributesByAccountId.values.any { attrs ->
                    attrs.any {
                        it.attributeType.name == "account-sort-code" &&
                            it.value == "050505"
                    } &&
                        attrs.any {
                            it.attributeType.name == "account-account-number" &&
                                it.value == "87654321"
                        }
                },
                "Expected the second personal counterparty account attributes to be preserved",
            )
        }

    @Test
    fun `personal counterparty import matches existing person ignoring middle names`() =
        runDbTest {
            repositories.personRepository.createPerson(
                Person(
                    id = PersonId(0L),
                    firstName = "Nikolay",
                    middleName = null,
                    lastName = "Metchev",
                ),
            )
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
                            url.contains("/accounts") -> ACCOUNTS_JSON
                            url.contains("/transactions") && !url.contains("before=") -> TRANSACTIONS_WITH_MIDDLE_NAME_COUNTERPARTY_JSON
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

            assertEquals(0, importResult.personCount, "Middle-name variants should match the existing first/last person")
            val people = repositories.personRepository.getAllPeople().first()
            assertEquals(1, people.size)
            assertEquals("Nikolay Metchev", people.single().fullName)
        }
}
