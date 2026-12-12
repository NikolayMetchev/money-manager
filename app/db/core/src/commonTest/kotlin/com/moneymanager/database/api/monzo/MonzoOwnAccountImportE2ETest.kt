package com.moneymanager.database.api.monzo
import com.moneymanager.apiimporter.downloadApiSessionAccounts
import com.moneymanager.apiimporter.downloadApiSessionTransactions
import com.moneymanager.apiimporter.importApiSessionTransactions
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.DeviceInfo
import com.moneymanager.rest.ApiSessionTrafficRecorder
import com.moneymanager.rest.createApiClient
import com.moneymanager.test.database.createAccount
import com.moneymanager.test.database.hasDisplayValue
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

internal class MonzoOwnAccountImportE2ETest : MonzoImportFixture() {
    @Test
    fun `own accounts with no activity are never created and the personal account gets no id suffix`() =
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
                            url.contains("/accounts") -> {
                                THREE_ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && url.contains(PERSONAL_ACCOUNT_ID) && !url.contains("before=") -> {
                                PERSONAL_ACCOUNT_ACTIVITY_JSON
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

            assertEquals(1, importResult.transactionCount, "Only the personal account's transaction is downloaded")

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            assertEquals(
                setOf("Monzo", "Coffee Shop Ltd"),
                allAccounts.map { it.name }.toSet(),
                "Only the personal own account and its spend counterparty should be created, the personal " +
                    "account named exactly \"Monzo\" — no id-suffix collision with a pruned rewards/joint account",
            )
        }

    @Test
    fun `a self-transfer to the joint account resolves onto the joint own account not a new counterparty`() =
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
                            url.contains("/accounts") -> {
                                THREE_ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && url.contains(PERSONAL_ACCOUNT_ID) && !url.contains("before=") -> {
                                SELF_TRANSFER_TO_JOINT_JSON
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

            assertEquals(1, importResult.transactionCount, "The self-transfer should be imported")
            assertEquals(0, importResult.errorCount)

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            assertEquals(
                setOf("Monzo", "Monzo Joint"),
                allAccounts.map { it.name }.toSet(),
                "Rewards must stay pruned (no activity); the self-transfer's counterparty must reuse the " +
                    "joint own account instead of minting a third account",
            )

            val monzoAccount = allAccounts.single { it.name == "Monzo" }
            val jointAccount = allAccounts.single { it.name == "Monzo Joint" }
            val transfer =
                repositories.transactionRepository
                    .getTransactionsByAccount(monzoAccount.id)
                    .first()
                    .single()
            assertEquals(monzoAccount.id, transfer.sourceAccountId, "Money should leave the personal account")
            assertEquals(
                jointAccount.id,
                transfer.targetAccountId,
                "Money should land on the existing joint own account, not a new counterparty account",
            )
            assertTrue(transfer.amount.hasDisplayValue("1000.00"))

            // Neither account may have been keyed on the account holder's own Monzo user id — that was
            // the bug: the counterparty resolver fell through to "user:<id>" because counterparty.id was
            // absent, and a self-transfer's user_id is the holder's own id (not an ephemeral anonuser_…).
            val allExternalIds =
                allAccounts.flatMap { account ->
                    repositories.accountAttributeRepository
                        .getByAccount(account.id)
                        .first()
                        .filter { it.attributeType.name == "account-external-id" }
                        .map { it.value }
                }
            assertTrue(
                allExternalIds.none { it == "user:$PERSONAL_OWN_USER_ID" },
                "No account should be keyed on the account holder's own user id: $allExternalIds",
            )
        }

    @Test
    fun `a pre-existing bare account of the same name is adopted instead of duplicated`() =
        runDbTest {
            // Mirrors a CSV import (or a manually created account) getting to "Monzo Joint" first, with
            // no bank identity of its own — exactly what the import-directory auto-create-by-name feature
            // produces. The API import must fill in this account's identity/owner attributes rather than
            // forking a second "Monzo Joint".
            val preExisting =
                repositories.accountRepository.createAccount(
                    Account(id = AccountId(0), name = "Monzo Joint", openingDate = Instant.fromEpochMilliseconds(1_700_000_000_000L)),
                )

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
                            url.contains("/accounts") -> {
                                THREE_ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && url.contains(PERSONAL_ACCOUNT_ID) && !url.contains("before=") -> {
                                SELF_TRANSFER_TO_JOINT_JSON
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
            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            assertEquals(
                setOf("Monzo", "Monzo Joint"),
                allAccounts.map { it.name }.toSet(),
                "The API import must not fork a second account for the same name",
            )
            val jointAccount = allAccounts.single { it.name == "Monzo Joint" }
            assertEquals(preExisting, jointAccount.id, "The pre-existing bare account must be adopted, not replaced")

            val jointAttrs = repositories.accountAttributeRepository.getByAccount(jointAccount.id).first()
            assertEquals(
                JOINT_ACCOUNT_ID,
                jointAttrs.single { it.attributeType.name == "account-external-id" }.value,
                "The adopted account must gain Monzo's external id, so future imports match it directly",
            )
            assertTrue(
                jointAttrs.any { it.attributeType.name == "account-sort-code" },
                "The adopted account must gain the joint account's bank details",
            )

            // "including owner": both joint-account owners must be linked to THIS account, the one that
            // pre-existed, not to some other id.
            val allPeople = repositories.personRepository.getAllPeople().first()
            val ownerNames = allPeople.map { it.firstName }.toSet()
            assertTrue(
                ownerNames.containsAll(setOf("Nikolay", "Olga")),
                "Both joint-account owners should be created: $ownerNames",
            )
            val jointOwnerPersonIds =
                allPeople.filter { person ->
                    repositories.personAccountOwnershipRepository
                        .getOwnershipsByPerson(person.id)
                        .first()
                        .any { it.accountId == jointAccount.id }
                }
            assertEquals(2, jointOwnerPersonIds.size, "Both owners must be linked to the pre-existing (adopted) account")
        }

    @Test
    fun `the rewards account is created and named Monzo Rewards when it does carry activity`() =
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
                            url.contains("/accounts") -> {
                                THREE_ACCOUNTS_JSON
                            }

                            url.contains("/transactions") && url.contains(REWARDS_ACCOUNT_ID) && !url.contains("before=") -> {
                                REWARDS_ACTIVITY_JSON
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

            assertEquals(1, importResult.transactionCount, "The rewards transaction should be imported")

            val accountNames =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .map { it.name }
            assertTrue(
                "Monzo Rewards" in accountNames,
                "The rewards account should be created (it has activity) and named distinctly from " +
                    "\"Monzo\", not pruned and not carrying an id suffix: $accountNames",
            )
            assertTrue(
                accountNames.none { it.startsWith("Monzo Joint") },
                "The joint account has no activity in this scenario and must stay pruned: $accountNames",
            )
        }
}
