package com.moneymanager.database.api.starling
import com.moneymanager.apiimporter.downloadApiSessionAccounts
import com.moneymanager.apiimporter.downloadApiSessionPeople
import com.moneymanager.apiimporter.downloadApiSessionTransactions
import com.moneymanager.apiimporter.importApiSessionPeople
import com.moneymanager.apiimporter.importApiSessionTransactions
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.DeviceInfo
import com.moneymanager.rest.ApiSessionTrafficRecorder
import com.moneymanager.rest.createApiClient
import com.moneymanager.test.database.hasDisplayValue
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

internal class StarlingAccountOwnershipE2ETest : StarlingImportFixture() {
    @Test
    fun `starling account holder is imported and linked to every account`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Starling" }

            // One session holds accounts, transactions and the account holder.
            val sessionId = repositories.apiSessionRepository.createSession(deviceId, now, null)
            val apiClient =
                createApiClient(
                    trafficRecorder =
                        ApiSessionTrafficRecorder(sessionId = sessionId, importEngine = repositories.importEngine),
                    engine = mockEngine(),
                )

            downloadApiSessionAccounts(
                token = "test-starling-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-starling-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )
            val downloadResult =
                downloadApiSessionPeople(
                    token = "test-starling-token",
                    apiClient = apiClient,
                    apiSessionRepository = repositories.apiSessionRepository,
                    sessionId = sessionId,
                    strategy = strategy,
                )
            assertEquals(1, downloadResult.personCount, "The single account holder object should be counted")

            // Mirrors the UI's combined import: transactions first (creates accounts), then people.
            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )
            importApiSessionPeople(
                apiSessionRepository = repositories.apiSessionRepository,
                accountAttributeRepository = repositories.accountAttributeRepository,
                importEngine = repositories.importEngine,
                sessionId = sessionId,
                strategy = strategy,
                accountsSessionId = sessionId,
            )

            val people = repositories.personRepository.getAllPeople().first()
            val ada = people.single { it.firstName == "Ada" && it.lastName == "Lovelace" }
            val accounts = repositories.accountRepository.getAllAccounts().first()
            val ownAccount = accounts.single { it.name == "Starling" }
            val owners =
                repositories.personAccountOwnershipRepository
                    .getOwnershipsByAccount(ownAccount.id)
                    .first()
            assertTrue(owners.any { it.personId == ada.id }, "The account holder should own the Starling account")
            assertNotNull(ada)
        }

    @Test
    fun `account holder owns the own account even when people are imported before accounts`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Starling" }

            // Accounts and the holder are downloaded into one session; importing people before the
            // transactions still ends with the holder owning the own account.
            val sessionId = repositories.apiSessionRepository.createSession(deviceId, now, null)
            val apiClient =
                createApiClient(
                    trafficRecorder =
                        ApiSessionTrafficRecorder(sessionId = sessionId, importEngine = repositories.importEngine),
                    engine = mockEngine(),
                )
            downloadApiSessionAccounts(
                token = "test-starling-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionPeople(
                token = "test-starling-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            // An own account with no transfers referencing it is never created (see
            // BatchAccountResolver.pruneUnreferencedSourceAccounts), so the feed must be downloaded too.
            downloadApiSessionTransactions(
                token = "test-starling-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            // 1) People FIRST, before any accounts exist — the holder is created but can link to nothing.
            importApiSessionPeople(
                apiSessionRepository = repositories.apiSessionRepository,
                accountAttributeRepository = repositories.accountAttributeRepository,
                importEngine = repositories.importEngine,
                sessionId = sessionId,
                strategy = strategy,
                accountsSessionId = sessionId,
            )

            // 2) Accounts AFTER the holder — the transactions import back-links the holder to the own
            // account by reading the people responses from the same session.
            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val ada =
                repositories.personRepository
                    .getAllPeople()
                    .first()
                    .single { it.firstName == "Ada" && it.lastName == "Lovelace" }
            val ownAccount =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .single { it.name == "Starling" }
            val owners = repositories.personAccountOwnershipRepository.getOwnershipsByAccount(ownAccount.id).first()
            assertTrue(owners.any { it.personId == ada.id }, "The holder should own the own account regardless of import order")
        }

    @Test
    fun `backfilling a matched person external id does not create an orphan revision`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Starling" }

            fun clientFor(session: ApiSessionId) =
                createApiClient(
                    trafficRecorder =
                        ApiSessionTrafficRecorder(sessionId = session, importEngine = repositories.importEngine),
                    engine = mockEngine(feedJson = FEED_HOLDER_COUNTERPARTY_JSON),
                )

            // Import the holder first — "Ada Lovelace" is created at revision 1 with no Starling external id.
            val peopleSessionId = repositories.apiSessionRepository.createSession(deviceId, now, null)
            downloadApiSessionPeople(
                token = "test-starling-token",
                apiClient = clientFor(peopleSessionId),
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = peopleSessionId,
                strategy = strategy,
            )
            importApiSessionPeople(
                apiSessionRepository = repositories.apiSessionRepository,
                accountAttributeRepository = repositories.accountAttributeRepository,
                importEngine = repositories.importEngine,
                sessionId = peopleSessionId,
                strategy = strategy,
            )

            // Importing the SENDER counterparty "Ada Lovelace" matches the holder by name and backfills
            // its external id — this must NOT bump the person to a new (source-less) revision.
            val txSessionId = repositories.apiSessionRepository.createSession(deviceId, now, null)
            downloadApiSessionAccounts(
                token = "test-starling-token",
                apiClient = clientFor(txSessionId),
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = txSessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-starling-token",
                apiClient = clientFor(txSessionId),
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = txSessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )
            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = txSessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val ada =
                repositories.personRepository
                    .getAllPeople()
                    .first()
                    .single { it.firstName == "Ada" && it.lastName == "Lovelace" }
            assertEquals(1L, ada.revisionId, "Backfilling an external id must not bump the person revision")
            // The backfill still happened: the external id is now stored.
            val externalId =
                repositories.personAttributeRepository
                    .getByPerson(ada.id)
                    .first()
                    .single { it.attributeType.name == "starling-external-id" }
                    .value
            assertEquals("cp-ada", externalId)
        }

    @Test
    fun `declined starling feed items are imported but excluded from the account balance`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)
            val sessionId = repositories.apiSessionRepository.createSession(deviceId, now, null)
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Starling" }

            val apiClient =
                createApiClient(
                    trafficRecorder =
                        ApiSessionTrafficRecorder(sessionId = sessionId, importEngine = repositories.importEngine),
                    engine = mockEngine(feedJson = FEED_WITH_DECLINED_JSON),
                )

            downloadApiSessionAccounts(
                token = "test-starling-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionTransactions(
                token = "test-starling-token",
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

            // All three items are imported, including the declined one (kept for the record).
            assertEquals(3, importResult.transactionCount, "All feed items import, declined included")

            // Balances are served from a materialized view that import does not refresh inline.
            repositories.maintenanceService.refreshMaterializedViews()

            val accounts = repositories.accountRepository.getAllAccounts().first()
            val ownAccount = accounts.single { it.name == "Starling" }
            val balances = repositories.transactionRepository.getAccountBalances().first()
            val ownBalance = balances.single { it.accountId == ownAccount.id }

            // Balance reflects only the two settled items (+500.00 in, -12.50 out); the 2000.00 declined
            // outgoing is excluded. Were it counted, the balance would be -1512.50 instead of 487.50.
            assertTrue(
                ownBalance.balance.hasDisplayValue("487.50"),
                "Declined item must not affect the balance",
            )
        }
}
