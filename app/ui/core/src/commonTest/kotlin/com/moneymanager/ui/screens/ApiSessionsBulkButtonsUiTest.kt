package com.moneymanager.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import com.moneymanager.credentialvault.CredentialBundle
import com.moneymanager.credentialvault.StoredApiCredential
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.database.di.toAppServices
import com.moneymanager.domain.model.ApiRequest
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.repository.ApiSessionReadRepository
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.session.apiImportService
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.MonzoApiFixtures
import com.moneymanager.test.database.reimports
import com.moneymanager.ui.foundation.LocalCredentialVault
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.screens.apistrategy.ApiSessionsScreen
import com.moneymanager.ui.tasks.LocalTaskManager
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * "Download all" only downloads and "Import all" only imports, asking for new counterparties' names with the
 * same dialog a card's import uses; "Import all" is disabled while nothing is left to import.
 */
@OptIn(ExperimentalTestApi::class)
class ApiSessionsBulkButtonsUiTest : DbTest() {
    override val installBuiltInStrategies: Boolean = true

    // A Compose test, so not runDbTest: see ApiConnectionsVaultE2ETest.
    @BeforeTest
    fun openDatabase() = runTest { openTestDatabase() }

    private val monzo =
        MockEngine { request ->
            val url = request.url.toString()
            respond(
                content =
                    when {
                        "/accounts" in url -> MonzoApiFixtures.ACCOUNTS_JSON
                        "before=" in url -> MonzoApiFixtures.EMPTY_TRANSACTIONS_JSON
                        else -> MonzoApiFixtures.COUNTERPARTY_TRANSACTIONS_JSON
                    },
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }

    @Test
    fun `download all then import all confirms the new counterparties and re-import reports its plan`() =
        runMoneyManagerComposeUiTest {
            val vault =
                runBlocking {
                    unlockedCredentialVault(
                        CredentialBundle(
                            apiCredentials = listOf(StoredApiCredential(strategyName = "Monzo", token = "t", createdAtEpochMillis = 1)),
                        ),
                    )
                }
            val services = repositories.toAppServices(repositories.importEngine)
            runBlocking { apiConnection("Monzo", Instant.fromEpochMilliseconds(1_700_000_000_000L)) }
            setContent {
                CompositionLocalProvider(
                    LocalImportEngine provides repositories.importEngine,
                    LocalCredentialVault provides vault,
                    LocalTaskManager provides TaskManager(CoroutineScope(Dispatchers.Default)),
                ) {
                    ProvideSchemaAwareScope {
                        ApiSessionsScreen(
                            apiSessionRepository = repositories.apiSessionRepository,
                            importTimelineRepository = repositories.importTimelineRepository,
                            apiImportStrategyRepository = repositories.apiImportStrategyRepository,
                            accountAttributeRepository = repositories.accountAttributeRepository,
                            accountRepository = repositories.accountRepository,
                            currencyRepository = repositories.currencyRepository,
                            cryptoRepository = repositories.cryptoRepository,
                            importRecordRepository = repositories.importRecordRepository,
                            accountMappingRepository = repositories.accountMappingRepository,
                            maintenance = repositories.maintenanceService,
                            deviceId = services.deviceId,
                            apiImportService = services.apiImportService(vault, Mutex(), monzo),
                            reimports = repositories.reimports(),
                        )
                    }
                }
            }

            waitUntilAtLeastOneExists(hasText("Download all (1)"), timeoutMillis = 10_000)
            onNodeWithText("Import all (0)").assertIsNotEnabled()

            onNodeWithText("Download all (1)").performClick()
            waitUntilAtLeastOneExists(hasText("Import all (1)"), timeoutMillis = 10_000)
            // The session appears (and Import all lights up) before its download finishes: importing it mid-download
            // would find no counterparties yet. "Download all" is enabled again once its task is done.
            waitUntilAtLeastOneExists(hasText("Download all (1)") and isEnabled(), timeoutMillis = 10_000)
            onNodeWithText("Import all (1)").assertIsEnabled().performClick()

            waitUntilAtLeastOneExists(hasText("Confirm Counterparties"), timeoutMillis = 10_000)
            onNodeWithText("Create and Import").performClick()
            waitUntilDoesNotExist(hasText("Confirm Counterparties"), timeoutMillis = 10_000)
            waitForIdle()

            waitUntilAtLeastOneExists(hasText("Import all (0)"), timeoutMillis = 10_000)
            onNodeWithText("Import all (0)").assertIsNotEnabled()
            // The imported session leaves Outstanding for Imported, where its row says how the import went.
            onNodeWithText("Imported (1)").performClick()
            waitUntilAtLeastOneExists(hasText("Import complete:", substring = true), timeoutMillis = 10_000)
            waitUntilAtLeastOneExists(hasText("Import took:", substring = true), timeoutMillis = 10_000)
            waitUntilAtLeastOneExists(hasText("Transactions ", substring = true), timeoutMillis = 10_000)
            val imported = runBlocking { repositories.apiSessionRepository.getImportedSessionRevisions() }
            assertTrue(imported.isNotEmpty(), "Import all imported the downloaded session")
            val accounts = runBlocking { repositories.accountRepository.getAllAccounts().first() }
            assertTrue(accounts.any { it.name == "Alice" }, "the counterparty's account is created: ${accounts.map { it.name }}")

            // Re-importing the session replays its stored responses: the same records make the same transactions.
            onNodeWithText("Imported (1)").performClick()
            waitUntilAtLeastOneExists(hasText("Re-import"), timeoutMillis = 10_000)
            onNodeWithText("Re-import").performClick()
            waitUntilAtLeastOneExists(hasText("Re-import session"), timeoutMillis = 10_000)
            waitUntilAtLeastOneExists(hasText("Re-import") and hasAnyAncestor(isDialog()) and isEnabled(), timeoutMillis = 10_000)
            onNode(hasText("Re-import") and hasAnyAncestor(isDialog())).performClick()
            waitUntilAtLeastOneExists(hasText("Re-import complete"), timeoutMillis = 10_000)
            onNodeWithText("no changes").assertExists()
            onNodeWithText("Done").performClick()
            waitUntilDoesNotExist(hasText("Re-import complete"), timeoutMillis = 10_000)
            waitForIdle()

            // "Re-import all" re-runs every imported session and reports the plan the same way. The screen has one for all
            // its connections (listed first) and each connection card has its own.
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Re-import all (1)").fetchSemanticsNodes().size == 2 }
            onAllNodesWithText("Re-import all (1)")[0].performClick()
            waitUntilAtLeastOneExists(hasText("Re-import all sessions"), timeoutMillis = 10_000)
            onNodeWithText("already-imported session retroactively", substring = true).assertExists()
            onNodeWithText("Re-import 1 session").performClick()
            waitUntilAtLeastOneExists(hasText("Re-import complete"), timeoutMillis = 10_000)
            onNodeWithText("Re-imported 1 session(s) under \"Monzo\".").assertExists()
            onNodeWithText("no changes").assertExists()
            onNodeWithText("Done").performClick()
            waitUntilDoesNotExist(hasText("Re-import complete"), timeoutMillis = 10_000)
            waitForIdle()
        }

    @Test
    fun sessionImport_showsItsPreparation_whileTheCounterpartyScanIsStillReading() {
        runMoneyManagerComposeUiTest {
            val vault =
                runBlocking {
                    unlockedCredentialVault(
                        CredentialBundle(
                            apiCredentials = listOf(StoredApiCredential(strategyName = "Monzo", token = "t", createdAtEpochMillis = 1)),
                        ),
                    )
                }
            val services = repositories.toAppServices(repositories.importEngine)
            val gatedSessions = GatedSessionRepository(services.imports.apiSessionRepository)
            runBlocking { apiConnection("Monzo", Instant.fromEpochMilliseconds(1_700_000_000_000L)) }
            // The same factory the other test uses, over services whose session reads go through the gate.
            val gatedServices = services.copy(imports = services.imports.copy(apiSessionRepository = gatedSessions))
            val importService = gatedServices.apiImportService(vault, Mutex(), monzo)
            setContent {
                CompositionLocalProvider(
                    LocalImportEngine provides repositories.importEngine,
                    LocalCredentialVault provides vault,
                    LocalTaskManager provides TaskManager(CoroutineScope(Dispatchers.Default)),
                ) {
                    ProvideSchemaAwareScope {
                        ApiSessionsScreen(
                            apiSessionRepository = repositories.apiSessionRepository,
                            importTimelineRepository = repositories.importTimelineRepository,
                            apiImportStrategyRepository = repositories.apiImportStrategyRepository,
                            accountAttributeRepository = repositories.accountAttributeRepository,
                            accountRepository = repositories.accountRepository,
                            currencyRepository = repositories.currencyRepository,
                            cryptoRepository = repositories.cryptoRepository,
                            importRecordRepository = repositories.importRecordRepository,
                            accountMappingRepository = repositories.accountMappingRepository,
                            maintenance = repositories.maintenanceService,
                            deviceId = services.deviceId,
                            apiImportService = importService,
                            reimports = repositories.reimports(),
                        )
                    }
                }
            }

            waitUntilAtLeastOneExists(hasText("Download all (1)"), timeoutMillis = 10_000)
            onNodeWithText("Download all (1)").performClick()
            waitUntilAtLeastOneExists(hasText("Import all (1)"), timeoutMillis = 10_000)
            waitUntilAtLeastOneExists(hasText("Download all (1)") and isEnabled(), timeoutMillis = 10_000)

            // Hold the scan at its read of the downloaded requests: the import is then in its preparation phase, with
            // progress that has no fraction yet, so its bar is indeterminate.
            val released = CompletableDeferred<Unit>()
            gatedSessions.gate = released
            // The session row's own Import: its scan reports progress to the row, which is where the preparation shows.
            val importButtons = onAllNodesWithText("Import").fetchSemanticsNodes().size
            onAllNodesWithText("Import")[importButtons - 1].performClick()
            waitUntilAtLeastOneExists(hasText("Reading downloaded transactions...", substring = true), timeoutMillis = 10_000)
            waitForIdle()

            released.complete(Unit)
            gatedSessions.gate = null
            waitUntilAtLeastOneExists(hasText("Confirm Counterparties"), timeoutMillis = 10_000)
            onNodeWithText("Create and Import").performClick()
            waitUntilDoesNotExist(hasText("Confirm Counterparties"), timeoutMillis = 10_000)
            waitForIdle()
        }
    }
}

/** Holds the session repository's reads while [gate] is set, so an import can be seen while its counterparty scan reads. */
private class GatedSessionRepository(
    private val delegate: ApiSessionReadRepository,
) : ApiSessionReadRepository by delegate {
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun getRequestsBySession(sessionId: ApiSessionId): List<ApiRequest> {
        gate?.await()
        return delegate.getRequestsBySession(sessionId)
    }
}
