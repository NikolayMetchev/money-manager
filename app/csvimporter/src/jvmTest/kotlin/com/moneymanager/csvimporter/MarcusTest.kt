package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.addEntityFacts
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createEntity
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

/**
 * Marcus's savings export names both ends by account number only, without a sort code. An account carrying that number with its
 * sort code, as a bank feed names the accounts it pays, is the account a row books against.
 */
class MarcusTest {
    private fun row(
        date: String,
        description: String,
        value: String,
        balance: String,
    ) = "$date,$description,$value,$balance, Main Account,$MARCUS_NUMBER"

    private val deposit = row("20200505", "Transfer from $BANK_NUMBER", "22.50", "122.50")
    private val withdrawal = row("20200506", "Withdrawal to $BANK_NUMBER", "-20.00", "102.50")
    private val interest = row("20200502", "Interest applied", "33.12", "100.00")

    @Test
    fun `a Marcus export selects the Marcus strategy by its columns`() =
        runTest {
            assertEquals("Marcus CSV", marcus(listOf(deposit)).batch.reading.strategy)
        }

    @Test
    fun `an export naming numbers no account carries books against accounts of its own`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(marcus(listOf(withdrawal, deposit, interest)))
                assertEquals(
                    mapOf("Marcus" to "35.62", "Account $BANK_NUMBER" to "-2.5", "Marcus Interest" to "-33.12"),
                    database.balances(),
                )
            }
        }

    @Test
    fun `both ends resolve to the accounts carrying their numbers`() =
        runTest {
            withInMemoryLedger { database ->
                database.numberedAccount("Alex Smith (1234)", MARCUS_SORT_CODE, MARCUS_NUMBER)
                database.numberedAccount("Santander (5678)", BANK_SORT_CODE, BANK_NUMBER)
                database.import(marcus(listOf(withdrawal, deposit)))
                assertEquals(mapOf("Alex Smith (1234)" to "2.5", "Santander (5678)" to "-2.5"), database.balances())
            }
        }

    @Test
    fun `a transfer the bank feed already records counts once`() =
        runTest {
            withInMemoryLedger { database ->
                database.numberedAccounts()
                database.import(bankFeed())
                database.import(marcus(listOf(deposit)))
                assertEquals(mapOf("Alex Smith (1234)" to "22.5", "Monzo" to "-22.5"), database.balances())
            }
        }

    @Test
    fun `a transfer the bank feed records later counts once`() =
        runTest {
            withInMemoryLedger { database ->
                database.numberedAccounts()
                database.import(marcus(listOf(deposit)))
                database.import(bankFeed())
                assertEquals(mapOf("Alex Smith (1234)" to "22.5", "Monzo" to "-22.5"), database.balances())
            }
        }

    @Test
    fun `equal transfers on one day are both kept`() =
        runTest {
            withInMemoryLedger { database ->
                val second = row("20200505", "Transfer from $BANK_NUMBER", "22.50", "145.00")
                database.import(marcus(listOf(second, deposit)))
                assertEquals(mapOf("Marcus" to "45", "Account $BANK_NUMBER" to "-45"), database.balances())
            }
        }

    @Test
    fun `a later export overlapping an earlier one adds only what is new`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(marcus(listOf(deposit, interest), name = "20190202-20200505.csv"))
                database.import(marcus(listOf(withdrawal, deposit, interest)))
                assertEquals(
                    mapOf("Marcus" to "35.62", "Account $BANK_NUMBER" to "-2.5", "Marcus Interest" to "-33.12"),
                    database.balances(),
                )
            }
        }

    @Test
    fun `re-importing changes nothing`() =
        runTest {
            withInMemoryLedger { database ->
                database.numberedAccounts()
                database.import(bankFeed())
                val export = marcus(listOf(withdrawal, deposit, interest))
                database.import(export)
                val before = database.balances()
                for (change in listOf(SourceChange.REMOVE, SourceChange.RESTORE)) {
                    val request = ImportRequest(time = AT.onTestDevice(), sourceChanges = mapOf(export.batch.source to change))
                    assertEquals(RequestStatus.SAVED, database.applyRequest(request).status)
                }
                assertEquals(before, database.balances())
            }
        }

    private val marcusWithdrawal = row("20200506", "Withdrawal to $BANK_NUMBER", "-20.00", "80.00")

    @Test
    fun `a receipt from the account holder is the other side of a Marcus withdrawal`() =
        runTest {
            withInMemoryLedger { database ->
                database.santanderHeldByItsHolder()
                database.numberedAccount("Marcus (1234)", MARCUS_SORT_CODE, MARCUS_NUMBER)
                database.import(santanderReceipt("ALEX SMITH"))
                database.import(marcus(listOf(marcusWithdrawal)))
                assertEquals(mapOf("Santander" to "20", "Marcus (1234)" to "-20"), database.balances())
            }
        }

    @Test
    fun `a Marcus withdrawal is the other side of a later receipt from the account holder`() =
        runTest {
            withInMemoryLedger { database ->
                database.santanderHeldByItsHolder()
                database.numberedAccount("Marcus (1234)", MARCUS_SORT_CODE, MARCUS_NUMBER)
                database.import(marcus(listOf(marcusWithdrawal)))
                database.import(santanderReceipt("Alex  Smith"))
                assertEquals(mapOf("Santander" to "20", "Marcus (1234)" to "-20"), database.balances())
            }
        }

    @Test
    fun `a receipt from someone else is not a Marcus withdrawal`() =
        runTest {
            withInMemoryLedger { database ->
                database.santanderHeldByItsHolder()
                database.numberedAccount("Marcus (1234)", MARCUS_SORT_CODE, MARCUS_NUMBER)
                database.import(santanderReceipt("JANE DOE"))
                database.import(marcus(listOf(marcusWithdrawal)))
                assertEquals(mapOf("Santander" to "40", "Marcus (1234)" to "-20", "JANE DOE" to "-20"), database.balances())
            }
        }

    private suspend fun LedgerDatabase.import(file: FileBatch) {
        val result = applyRequest(ImportRequest(listOf(file), AT.onTestDevice()))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    /** Every balance that isn't zero, by account. */
    private suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allLegs()
            .awaitAsList()
            .groupBy { it.account }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    /** An account a person made, carrying a sort code and account number. */
    private suspend fun LedgerDatabase.numberedAccount(
        name: String,
        sortCode: String,
        number: String,
    ): Long =
        createEntity(EntityKind.ACCOUNT, name, AT.onTestDevice()).also {
            addEntityFacts(it, listOf(TypedFact.AccountId(AccountIdentifier.BankAccount("GB", sortCode, number))), AT.onTestDevice())
        }

    private suspend fun LedgerDatabase.numberedAccounts() {
        numberedAccount("Alex Smith (1234)", MARCUS_SORT_CODE, MARCUS_NUMBER)
        numberedAccount("Monzo", BANK_SORT_CODE, BANK_NUMBER)
    }

    /** Santander's account, carrying its number, held by Alex Smith. */
    private suspend fun LedgerDatabase.santanderHeldByItsHolder() {
        val santander = numberedAccount("Santander", BANK_SORT_CODE, BANK_NUMBER)
        addEntityFacts(
            santander,
            listOf(TypedFact.Owner(createEntity(EntityKind.PERSON, "ALEX SMITH", AT.onTestDevice()))),
            AT.onTestDevice(),
        )
    }

    private suspend fun marcus(
        rows: List<String>,
        name: String = "Transactions $MARCUS_NUMBER 2020-05-10 11_04.csv",
    ): FileBatch {
        val csv = (listOf("TransactionDate,Description,Value,AccountBalance,AccountName,AccountNumber") + rows).joinToString("\n")
        return read(SourceFile(name, csv.encodeToByteArray()))
    }

    /** A bank feed's £22.50 payment from Monzo to Marcus on 4 May 2020, naming both by sort code and number. */
    private suspend fun bankFeed(): FileBatch {
        val csv = listOf("Date,Amount,Payee", "2020-05-04,-22.50,Alex Smith").joinToString("\n")
        val monzo = AccountRecord(listOf(Fact("Monzo")), listOf(Fact(AccountIdentifier.BankAccount("GB", BANK_SORT_CODE, BANK_NUMBER))))
        return assertIs<FileReading.Read>(readFile(SourceFile("bank-feed.csv", csv.encodeToByteArray(), monzo), AT, listOf(FEED))).file
    }

    /**
     * The Santander statement's receipt "FROM <payer>". A receipt from the account's holder names the payer only by the holder's
     * own name, so it doesn't say which of their accounts the money came from.
     */
    private suspend fun santanderReceipt(payer: String): FileBatch {
        val qif =
            """
            !Type:Bank
            D06/05/2020
            T20.00
            PFASTER PAYMENTS RECEIPT  FROM $payer, 20.00
            ^
            """.trimIndent()
        return read(SourceFile("santander-$payer.qif", qif.encodeToByteArray(), AccountRecord(listOf(Fact("Santander")), emptyList())))
    }

    private suspend fun read(file: SourceFile): FileBatch = assertIs<FileReading.Read>(readFile(file, AT)).file

    private companion object {
        val AT = Instant.parse("2026-12-19T00:00:00Z")
        const val MARCUS_NUMBER = "40001234"
        const val MARCUS_SORT_CODE = "500000"
        const val BANK_NUMBER = "40005678"
        const val BANK_SORT_CODE = "090128"

        val FEED =
            StrategyJson.read(
                """
                {
                  "name": "Bank feed",
                  "recognise": { "kind": "csv", "columns": ["Date", "Amount", "Payee"] },
                  "rules": [
                    {
                      "then": {
                        "time": { "read": "{Date}", "formats": ["yyyy-MM-dd"] },
                        "description": "{Payee}",
                        "lines": {
                          "own": { "is": "own", "account": "chosen", "asset": { "currency": "GBP" }, "amount": "{Amount}" },
                          "other": {
                            "is": "claimed",
                            "account": { "name": "{Payee}", "bank": { "country": "GB", "code": "$MARCUS_SORT_CODE", "number": "$MARCUS_NUMBER" } }
                          }
                        }
                      }
                    }
                  ]
                }
                """.trimIndent(),
            )
    }
}
