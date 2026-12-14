package com.moneymanager.database.api.monzo

import com.moneymanager.apiimporter.downloadApiSessionAccounts
import com.moneymanager.apiimporter.downloadApiSessionTransactions
import com.moneymanager.apiimporter.importApiSessionTransactions
import com.moneymanager.csvimporter.bulkApplyCsv
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.DeviceInfo
import com.moneymanager.domain.model.Transfer
import com.moneymanager.importengineapi.AccountMergeRequest
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.createCsvImport
import com.moneymanager.importengineapi.ensureApiCredential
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
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Euros sent from Wise to Monzo's euro account are on both statements, and each names the other end by its IBAN: Wise's
 * payee holds Monzo's, and Monzo's payer Wise's. Once a person merges each IBAN's account into the account it belongs
 * to, the two records are one transfer from Wise to the euro account, matched by the merge itself.
 */
internal class MonzoIbanCounterpartyE2ETest : MonzoImportFixture() {
    private val maintenance =
        object : Maintenance {
            override suspend fun reindex(): Duration = Duration.ZERO

            override suspend fun vacuum(): Duration = Duration.ZERO

            override suspend fun analyze(): Duration = Duration.ZERO

            override suspend fun refreshMaterializedViews(): Duration = Duration.ZERO

            override suspend fun fullRefreshMaterializedViews(): Duration = Duration.ZERO
        }

    @Test
    fun `a payer known by IBAN is the account holding it`() =
        runDbTest {
            importMonzo()
            val payer = accountHolding(WISE_IBAN)
            assertEquals(
                "Alice Example",
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .single { it.id == payer }
                    .name,
            )
            val deposits = transfersOf(accountHolding(EURO_ID))
            assertEquals(listOf(payer), deposits.map { it.sourceAccountId })
        }

    @Test
    fun `merging each IBAN into its account makes the two records of a deposit one transfer`() =
        runDbTest {
            importWiseStatement()
            importMonzo()
            val euro = accountHolding(EURO_ID)
            assertEquals(1, transfersOf(euro).size, "before the merges only Monzo's record reaches the euro account")

            val payee = accountHolding(MONZO_IBAN)
            val wise = transfersOf(payee).single().sourceAccountId
            merge(payee, euro)
            merge(accountHolding(WISE_IBAN), wise)

            val deposit = transfersOf(euro).single()
            assertEquals(wise, deposit.sourceAccountId)
            assertEquals(euro, deposit.targetAccountId)
            assertEquals("EUR 2000", "${deposit.amount.asset.code} ${deposit.amount.toDisplayValue()}")
            assertEquals(listOf(deposit.id), transfersOf(wise).map { it.id })
        }

    @Test
    fun `two payers of one name with different IBANs each keep an account holding theirs`() =
        runDbTest {
            importMonzo(deposit("tx_00009TESTfirst", WISE_IBAN), deposit("tx_00009TESTsecond", OTHER_IBAN))
            val first = accountHolding(WISE_IBAN)
            val second = accountHolding(OTHER_IBAN)
            assertEquals(false, first == second, "one account would leave the other IBAN unheld")
            assertEquals(setOf(first, second), transfersOf(accountHolding(EURO_ID)).map { it.sourceAccountId }.toSet())
        }

    @Test
    fun `a merge whose records matching made one can be undone`() =
        runDbTest {
            importWiseStatement()
            importMonzo()
            val euro = accountHolding(EURO_ID)
            val payee = accountHolding(MONZO_IBAN)
            val wise = transfersOf(payee).single().sourceAccountId
            merge(payee, euro)
            merge(accountHolding(WISE_IBAN), wise)
            val payerMerge =
                repositories.accountRepository
                    .getMergesForSurvivingAccount(wise)
                    .first()
                    .single()

            repositories.importEngine.import(ImportBatch.manualEdits(accountUnmerges = listOf(payerMerge.id)))

            val payer = accountHolding(WISE_IBAN)
            assertEquals(false, payer == wise)
            assertEquals(setOf(wise, payer), transfersOf(euro).map { it.sourceAccountId }.toSet())
        }

    private suspend fun merge(
        deleted: AccountId,
        surviving: AccountId,
    ) {
        repositories.importEngine.import(
            ImportBatch.manualEdits(accountMerges = listOf(AccountMergeRequest(deletedId = deleted, survivingId = surviving))),
        )
    }

    private suspend fun transfersOf(account: AccountId): List<Transfer> =
        repositories.transactionRepository
            .getTransactionsByAccount(account)
            .first()

    private suspend fun accountHolding(externalId: String): AccountId =
        repositories.accountRepository
            .getAllAccounts()
            .first()
            .single { account ->
                repositories.accountAttributeRepository
                    .getByAccount(account.id)
                    .first()
                    .any { it.attributeType.name == "account-external-id" && it.value == externalId }
            }.id

    private suspend fun importWiseStatement() {
        val columns = WISE_STATEMENT_COLUMNS.split(",")
        val row =
            mapOf(
                "TransferWise ID" to "TRANSFER-2544971222",
                "Date" to "08-12-2026",
                "Date Time" to "08-12-2026 12:17:35",
                "Amount" to "-2000",
                "Currency" to "EUR",
                "Description" to "Sent money to Alice Example",
                "Running Balance" to "0",
                "Payee Name" to "Alice Example",
                "Payee Account Number" to MONZO_IBAN,
                "Total fees" to "0",
                "Transaction Type" to "DEBIT",
                "Transaction Details Type" to "TRANSFER",
            )
        val id =
            repositories.importEngine.createCsvImport(
                fileName = "statement_1_EUR.csv",
                headers = columns,
                rows = listOf(columns.map { row[it].orEmpty() }),
                fileChecksum = "statement-checksum",
                fileLastModified = Clock.System.now(),
            )
        val result =
            bulkApplyCsv(
                imports = listOf(repositories.csvImportRepository.getImport(id).first()!!),
                sourceAccountOverride = null,
                strategies = repositories.csvImportStrategyRepository.getAllStrategies().first(),
                currencies = repositories.currencyRepository.getAllCurrencies().first(),
                accountMappingRepository = repositories.accountMappingRepository,
                accountRepository = repositories.accountRepository,
                csvImportRepository = repositories.csvImportRepository,
                maintenance = maintenance,
                importEngine = repositories.importEngine,
                onProgress = { },
            )
        assertEquals(1, result.filesImported, result.files.toString())
    }

    private suspend fun importMonzo(vararg deposits: String = arrayOf(deposit("tx_00009TESTdeposit", WISE_IBAN))) {
        val strategy =
            repositories.apiImportStrategyRepository
                .getAllStrategies()
                .first()
                .single { it.name == "Monzo" }
        val deviceId = repositories.deviceRepository.getOrCreateDevice(DeviceInfo.Jvm("test-machine", "Test OS"))
        val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)
        // The session belongs to a Monzo connection, which is how the matcher knows whose records they are.
        val credentialId = repositories.importEngine.ensureApiCredential(strategy.id, now)
        val sessionId = repositories.apiSessionRepository.createSession(deviceId, now, null, credentialId)
        val mockEngine =
            MockEngine { request ->
                val url = request.url.toString()
                val json =
                    when {
                        url.contains("/accounts") -> """{"accounts": [$EURO_ACCOUNT_JSON]}"""
                        url.contains("before=") -> EMPTY_TRANSACTIONS_JSON
                        url.contains(EURO_ID) -> """{"transactions": [${deposits.joinToString()}]}"""
                        else -> error("Unexpected request: $url")
                    }
                respond(json, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        val apiClient =
            createApiClient(
                trafficRecorder = ApiSessionTrafficRecorder(sessionId, repositories.importEngine),
                engine = mockEngine,
            )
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
    }

    private companion object {
        const val EURO_ID = "acc_00009TEST000000000EURO"
        const val MONZO_IBAN = "NL41CCBV1000512215"
        const val WISE_IBAN = "BE17905627930921"
        const val OTHER_IBAN = "DE89370400440532013000"

        const val WISE_STATEMENT_COLUMNS =
            "TransferWise ID,Date,Date Time,Amount,Currency,Description,Payment Reference,Running Balance,Exchange From," +
                "Exchange To,Exchange Rate,Payer Name,Payee Name,Payee Account Number,Merchant,Card Last Four Digits," +
                "Card Holder Full Name,Attachment,Note,Total fees,Exchange To Amount,Transaction Type,Transaction Details Type"

        const val EURO_ACCOUNT_JSON =
            """{ "id": "$EURO_ID", "closed": false, "created": "2026-12-08T12:03:01.965Z", "description": "",
                 "type": "uk_multi_currency_personal_eur", "currency": "EUR",
                 "owners": [{ "user_id": "user_00009TESTowner", "preferred_name": "Alice Example" }] }"""

        /** A €2,000 deposit into the euro account from Alice Example, known by [iban]. */
        fun deposit(
            id: String,
            iban: String,
        ) = """{ "id": "$id", "account_id": "$EURO_ID", "created": "2026-12-08T12:17:50.744Z",
                 "amount": 200000, "currency": "EUR", "local_amount": 200000, "local_currency": "EUR",
                 "description": "Alice Example", "category": "transfers", "scheme": "multi_currency_account_local_receive",
                 "counterparty": { "account_number": "$iban", "bank_code": "TRWIBEB1", "bank_name": "WISE EUROPE S.A",
                                   "name": "Alice Example", "user_id": "anonuser_00009TESTc" } }"""
    }
}
