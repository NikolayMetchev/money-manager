package com.moneymanager.database.api.starling
import com.moneymanager.apiimporter.downloadApiSessionAccountIdentifiers
import com.moneymanager.apiimporter.downloadApiSessionAccounts
import com.moneymanager.apiimporter.downloadApiSessionTransactions
import com.moneymanager.apiimporter.importApiSessionTransactions
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.DeviceInfo
import com.moneymanager.domain.model.JsonPath
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.rest.ApiSessionTrafficRecorder
import com.moneymanager.rest.createApiClient
import com.moneymanager.test.database.createAccount
import com.moneymanager.test.database.hasDisplayValue
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

internal class StarlingAccountIdentityE2ETest : StarlingImportFixture() {
    @Test
    fun `starling counterparties sharing a bank account collapse into one despite different uids`() =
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
                    engine = mockEngine(feedJson = FEED_SAME_BANK_JSON),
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
            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val ownAccount = allAccounts.single { it.name == "Starling" }

            // Both feed items name a different counterparty (cp-one/"ACME Ltd" vs cp-two/"ACME Limited")
            // but the same bank account, so exactly one counterparty account must be created.
            val counterparties = allAccounts.filter { it.id != ownAccount.id }
            assertEquals(1, counterparties.size, "The shared bank account must yield a single counterparty: $counterparties")
            val counterparty = counterparties.single()

            val sortCode =
                repositories.accountAttributeRepository
                    .getByAccount(counterparty.id)
                    .first()
                    .single { it.attributeType.name == "account-sort-code" }
                    .value
            assertEquals("040004", sortCode)

            // Both incoming transfers arrive from that single counterparty account.
            val transfers = repositories.transactionRepository.getTransactionsByAccount(ownAccount.id).first()
            assertEquals(2, transfers.size)
            assertEquals(
                setOf(counterparty.id),
                transfers.map { it.sourceAccountId }.toSet(),
                "Both transfers should originate from the one deduped counterparty account",
            )
        }

    @Test
    fun `starling counterparty merges into a pre-existing account that shares its bank details`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)

            // An account that already carries these bank details — e.g. your own account imported from
            // another provider. ACME in STARLING_IMPORT_FEED_JSON has the same sort code + account number (040004/12345678).
            val existingId =
                repositories.accountRepository.createAccount(
                    Account(id = AccountId(0), name = "Starling", openingDate = now),
                )
            repositories.accountAttributeRepository
                .insert(existingId, AttributeTypeId(WellKnownIds.ACCOUNT_SORT_CODE_ATTR_TYPE_ID), "040004")
            repositories.accountAttributeRepository
                .insert(existingId, AttributeTypeId(WellKnownIds.ACCOUNT_ACCOUNT_NUMBER_ATTR_TYPE_ID), "12345678")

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
            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val allAccounts = repositories.accountRepository.getAllAccounts().first()

            // No separate "ACME Ltd" counterparty account should be created — the counterparty
            // merges into the pre-existing account sharing 040004/12345678.
            assertTrue(
                allAccounts.none { it.name == "ACME Ltd" },
                "ACME must merge into the existing account, not create a counterparty duplicate: $allAccounts",
            )

            // The incoming ACME transfer originates from the pre-existing account.
            // The own account shares the bare name "Starling" with the pre-existing fixture account, and
            // account names are unique, so the own account (created second) is disambiguated. This test
            // doesn't stage the identifiers endpoint, so the own account carries no sort/account-number
            // attributes; the discriminator falls back to its external id (STARLING_IMPORT_ACCOUNT_UID) last 6 chars.
            val ownAccount = allAccounts.single { it.name == "Starling (111111)" }
            val transfers = repositories.transactionRepository.getTransactionsByAccount(ownAccount.id).first()
            val acmeIncoming = transfers.single { it.amount.hasDisplayValue("500.00") }
            assertEquals(existingId, acmeIncoming.sourceAccountId, "The ACME transfer should link to the pre-existing account")
        }

    @Test
    fun `starling source account adopts a pre-existing account that shares its bank details`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)

            // A counterparty another provider already created for this same bank account (the Starling own
            // account's identifiers report 099999/55556666). The Starling import must adopt it as its
            // source account rather than creating a duplicate — making cross-provider order irrelevant.
            val existingId =
                repositories.accountRepository.createAccount(
                    Account(id = AccountId(0), name = "Nikolay", openingDate = now),
                )
            repositories.accountAttributeRepository
                .insert(existingId, AttributeTypeId(WellKnownIds.ACCOUNT_SORT_CODE_ATTR_TYPE_ID), "099999")
            repositories.accountAttributeRepository
                .insert(existingId, AttributeTypeId(WellKnownIds.ACCOUNT_ACCOUNT_NUMBER_ATTR_TYPE_ID), "55556666")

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
                    engine = mockEngine(identifiersJson = STARLING_IMPORT_IDENTIFIERS_JSON),
                )

            downloadApiSessionAccounts(
                token = "test-starling-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionAccountIdentifiers(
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
            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val allAccounts = repositories.accountRepository.getAllAccounts().first()

            // The Starling source account IS the adopted pre-existing account (same id), now renamed; the
            // old counterparty name is gone and no second account carries 099999/55556666.
            val ownAccount = allAccounts.single { it.name == "Starling" }
            assertEquals(existingId, ownAccount.id, "The source account should reuse the pre-existing account's id")
            assertTrue(
                allAccounts.none { it.name == "Nikolay" },
                "The adopted account should have been renamed, not left as a duplicate: $allAccounts",
            )

            suspend fun hasBankDetails(account: Account): Boolean {
                val attrs = repositories.accountAttributeRepository.getByAccount(account.id).first()
                return attrs.any { it.attributeType.name == "account-sort-code" && it.value == "099999" }
            }
            assertEquals(
                listOf(existingId),
                allAccounts.filter { hasBankDetails(it) }.map { it.id },
                "Exactly one account should carry 099999/55556666",
            )

            // The adopted account gains the accounts-endpoint origin, so the audit trail can jump to its
            // "$.accounts[0]" source rather than only the counterparty row it was first created from.
            val originPaths =
                repositories.auditRepository
                    .getAuditHistoryForAccount(ownAccount.id)
                    .mapNotNull { (it.source?.source as? Source.Api)?.jsonPath }
            assertTrue(
                originPaths.contains(JsonPath("$.accounts[0]")),
                "Adopted source account should record the accounts-endpoint origin: $originPaths",
            )
        }

    @Test
    fun `starling source account adopts a pre-existing account identified only by a bank external-id`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)

            // A counterparty another provider created for this same bank account (099999/55556666) whose only
            // identity is the synthetic "bank:<sort>:<account>" external-id — no sort-code/account-number
            // attributes. The bank-match index must still recognise it so the Starling source adopts it
            // rather than creating a duplicate, keeping cross-provider imports order-independent.
            val existingId =
                repositories.accountRepository.createAccount(
                    Account(id = AccountId(0), name = "Nikolay", openingDate = now),
                )
            repositories.accountAttributeRepository
                .insert(existingId, AttributeTypeId(WellKnownIds.ACCOUNT_EXTERNAL_ID_ATTR_TYPE_ID), "bank:099999:55556666")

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
                    engine = mockEngine(identifiersJson = STARLING_IMPORT_IDENTIFIERS_JSON),
                )

            downloadApiSessionAccounts(
                token = "test-starling-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionAccountIdentifiers(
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
            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val ownAccount = allAccounts.single { it.name == "Starling" }
            assertEquals(existingId, ownAccount.id, "The source account should adopt the bank-external-id account")
            assertTrue(
                allAccounts.none { it.name == "Nikolay" },
                "The adopted account should have been renamed, not left as a duplicate: $allAccounts",
            )
        }

    @Test
    fun `starling source account gets its bank details from the identifiers endpoint`() =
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
                    engine = mockEngine(identifiersJson = STARLING_IMPORT_IDENTIFIERS_JSON),
                )

            downloadApiSessionAccounts(
                token = "test-starling-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            downloadApiSessionAccountIdentifiers(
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
            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            // The own account carries the sort code + account number returned by the identifiers endpoint,
            // so cross-provider counterparties for this same account can later match and merge into it.
            val ownAccount =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .single { it.name == "Starling" }
            val attrs = repositories.accountAttributeRepository.getByAccount(ownAccount.id).first()
            assertEquals("099999", attrs.single { it.attributeType.name == "account-sort-code" }.value)
            assertEquals("55556666", attrs.single { it.attributeType.name == "account-account-number" }.value)
        }
}
