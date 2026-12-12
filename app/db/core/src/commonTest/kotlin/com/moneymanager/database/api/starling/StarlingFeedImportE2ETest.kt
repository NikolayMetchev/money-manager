package com.moneymanager.database.api.starling
import com.moneymanager.apiimporter.downloadApiSessionAccounts
import com.moneymanager.apiimporter.downloadApiSessionTransactions
import com.moneymanager.apiimporter.importApiSessionTransactions
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AuditType
import com.moneymanager.domain.model.DeviceInfo
import com.moneymanager.domain.model.JsonPath
import com.moneymanager.domain.model.Source
import com.moneymanager.rest.ApiSessionTrafficRecorder
import com.moneymanager.rest.createApiClient
import com.moneymanager.test.database.hasDisplayValue
import io.ktor.http.Url
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

internal class StarlingFeedImportE2ETest : StarlingImportFixture() {
    @Test
    fun `starling feed items import with direction-based sign and minor-unit amounts`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)
            val sessionId = repositories.apiSessionRepository.createSession(deviceId, now, null)
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Starling" }

            val feedRequestUrls = mutableListOf<String>()
            val apiClient =
                createApiClient(
                    trafficRecorder =
                        ApiSessionTrafficRecorder(sessionId = sessionId, importEngine = repositories.importEngine),
                    engine = mockEngine(feedRequestUrls = feedRequestUrls, paginateAndRateLimit = true),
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

            assertEquals(2, importResult.transactionCount, "Both feed items should import")
            assertEquals(0, importResult.errorCount, "No import errors expected")

            assertEquals(3, feedRequestUrls.size)
            val [first, retry, next] = feedRequestUrls.map { Url(it) }
            assertEquals(first, retry)
            assertEquals(first.host, next.host)
            assertEquals(first.encodedPath, next.encodedPath)
            assertEquals(first.parameters["minTransactionTimestamp"], next.parameters["minTransactionTimestamp"])
            assertEquals(first.parameters["maxTransactionTimestamp"], next.parameters["maxTransactionTimestamp"])

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val ownAccount = allAccounts.single { it.name == "Starling" }
            val transfers = repositories.transactionRepository.getTransactionsByAccount(ownAccount.id).first()
            assertEquals(2, transfers.size)

            val coffee = allAccounts.single { it.name == "Coffee Shop" }
            val acme = allAccounts.single { it.name == "ACME Ltd" }

            val outgoing = transfers.single { it.amount.hasDisplayValue("12.50") }
            assertEquals(ownAccount.id, outgoing.sourceAccountId, "OUT direction: money leaves the user's account")
            assertEquals(coffee.id, outgoing.targetAccountId)

            val incoming = transfers.single { it.amount.hasDisplayValue("500.00") }
            assertEquals(acme.id, incoming.sourceAccountId)
            assertEquals(ownAccount.id, incoming.targetAccountId, "IN direction: money arrives at the user's account")
        }

    @Test
    fun `starling import of a saved legacy feed keeps identifying attributes and counterparty ownership`() =
        runDbTest {
            val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
            val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)
            val sessionId = repositories.apiSessionRepository.createSession(deviceId, now, null)
            val strategy =
                repositories.apiImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .single { it.name == "Starling" }

            val recorder = ApiSessionTrafficRecorder(sessionId = sessionId, importEngine = repositories.importEngine)
            val apiClient =
                createApiClient(
                    trafficRecorder = recorder,
                    engine = mockEngine(),
                )

            downloadApiSessionAccounts(
                token = "test-starling-token",
                apiClient = apiClient,
                apiSessionRepository = repositories.apiSessionRepository,
                sessionId = sessionId,
                strategy = strategy,
            )
            val legacyRequest =
                recorder.recordRequest(
                    "GET",
                    "https://api.starlingbank.com/api/v2/feed/account/$STARLING_IMPORT_ACCOUNT_UID/category/$STARLING_IMPORT_CATEGORY_UID/transactions-between",
                    emptyMap(),
                )
            recorder.recordResponse(legacyRequest, STARLING_IMPORT_FEED_JSON)
            importApiSessionTransactions(
                apiSessionRepository = repositories.apiSessionRepository,
                currencyRepository = repositories.currencyRepository,
                sessionId = sessionId,
                strategy = strategy,
                importEngine = repositories.importEngine,
            )

            val allAccounts = repositories.accountRepository.getAllAccounts().first()
            val ownAccount = allAccounts.single { it.name == "Starling" }
            val coffee = allAccounts.single { it.name == "Coffee Shop" }
            val acme = allAccounts.single { it.name == "ACME Ltd" }

            // Each transfer carries the feed item's stable id as an identifying attribute.
            val transfers = repositories.transactionRepository.getTransactionsByAccount(ownAccount.id).first()
            val txIds =
                transfers.map { t -> t.attributes.single { it.attributeType.name == "starling-transaction-id" }.value }
            assertEquals(setOf("f1", "f2"), txIds.toSet(), "Each transfer should record its feedItemUid")

            suspend fun attr(
                account: Account,
                typeName: String,
            ) = repositories.accountAttributeRepository
                .getByAccount(account.id)
                .first()
                .firstOrNull { it.attributeType.name == typeName }
                ?.value

            // The MERCHANT has no bank details, so its account is keyed by counterPartyUid.
            assertEquals("cp-coffee", attr(coffee, "account-external-id"))
            assertEquals(null, attr(coffee, "account-sort-code"))

            // The SENDER carries sub-entity bank details, which take precedence: the account is keyed
            // by its bank identity and the sort code + account number are stored as attributes.
            assertEquals("bank:040004:12345678", attr(acme, "account-external-id"))
            assertEquals("040004", attr(acme, "account-sort-code"))
            assertEquals("12345678", attr(acme, "account-account-number"))

            // Audit-trail origin points at the feed item itself — Starling's counterparty fields are
            // flat on the item, so there is no ".counterparty" node to expand in the API-traffic view.
            suspend fun originPath(account: Account): JsonPath? =
                repositories.auditRepository
                    .getAuditHistoryForAccount(account.id)
                    .first { it.auditType == AuditType.INSERT }
                    .source
                    ?.source
                    ?.let { it as? Source.Api }
                    ?.jsonPath
            assertEquals(JsonPath("$.feedItems[0]"), originPath(coffee))
            assertEquals(JsonPath("$.feedItems[1]"), originPath(acme))

            // The SENDER counterparty is a person and becomes an owner; the MERCHANT is not.
            val acmeOwners = repositories.personAccountOwnershipRepository.getOwnershipsByAccount(acme.id).first()
            assertEquals(1, acmeOwners.size, "The SENDER counterparty should gain a linked owner")
            val coffeeOwners = repositories.personAccountOwnershipRepository.getOwnershipsByAccount(coffee.id).first()
            assertTrue(coffeeOwners.isEmpty(), "The MERCHANT counterparty should not gain an owner")

            val acmePerson =
                repositories.personRepository
                    .getAllPeople()
                    .first()
                    .single { it.firstName == "ACME" }
            assertEquals(acmeOwners.single().personId, acmePerson.id)
        }
}
