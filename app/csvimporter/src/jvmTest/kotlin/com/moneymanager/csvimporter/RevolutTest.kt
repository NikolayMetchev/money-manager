package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.REVOLUT_CSV
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.AnswerLine
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.MergeOutcome
import com.moneymanager.importer.addEntityFacts
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.mergeEntity
import com.moneymanager.importer.openGaps
import com.moneymanager.importer.withdrawDecision
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Revolut's account statements, a file for each currency, through the built-in Revolut CSV strategy. */
class RevolutTest {
    @Test
    fun `a Revolut statement selects the Revolut strategy by its columns`() =
        runTest {
            assertEquals("Revolut CSV", statement(EUR_FILE).batch.reading.strategy)
        }

    @Test
    fun `an exchange waits for its other currency then books one trade on the Revolut account`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(EUR_FILE))
                assertEquals(
                    mapOf("Revolut EUR" to "-222.35", "Deichmann EUR" to "22.35", "$UNIDENTIFIED EUR" to "200"),
                    database.balances(),
                    "a lone half waits on Unidentified",
                )
                database.import(statement(USD_FILE, USD_NAME))
                assertEquals(BOTH_FILES, database.balances())
                assertEquals(1, database.exchanges())
            }
        }

    @Test
    fun `applying the second statement first and then the first still books exactly one trade`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(USD_FILE, USD_NAME))
                database.import(statement(EUR_FILE))
                assertEquals(BOTH_FILES, database.balances())
                // Reading either file again changes nothing.
                database.import(statement(USD_FILE, USD_NAME))
                database.import(statement(EUR_FILE))
                assertEquals(BOTH_FILES, database.balances())
                assertEquals(1, database.exchanges())
            }
        }

    @Test
    fun `two exports of the same period are one exchange not two`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(EUR_FILE))
                database.import(statement(EUR_FILE + listOf(EXTRA_EUR_ROW), "account-statement_eur_again.csv"))
                database.import(statement(USD_FILE, USD_NAME))
                assertEquals(BOTH_FILES + ("Revolut EUR" to "-232.35") + ("A Shop EUR" to "10"), database.balances())
                assertEquals(1, database.exchanges())
            }
        }

    @Test
    fun `two exchanges a second apart in opposite directions each pair with their own other side`() =
        runTest {
            withInMemoryLedger { database ->
                val eur = EUR_FILE + listOf(row("Exchange", "2020-06-01 09:07:20", "Exchanged to EUR", "50.00", "EUR", "827.65"))
                val usd = USD_FILE + listOf(row("Exchange", "2020-06-01 09:07:20", "Exchanged to EUR", "-57.00", "USD", "123.00"))
                database.import(statement(usd, USD_NAME))
                database.import(statement(eur))
                assertEquals(2, database.exchanges())
                assertTrue(database.balances().keys.none { it.startsWith(UNIDENTIFIED) }, "${database.balances()}")
            }
        }

    @Test
    fun `an exchange that did not complete is neither a trade nor an error`() =
        runTest {
            val reverted = { currency: String, amount: String ->
                listOf("Exchange", "Current", EXCHANGE_TIME, EXCHANGE_TIME, "Exchanged to USD", amount, "0.00", currency, "REVERTED", "")
            }
            val eur = statement(listOf(reverted("EUR", "-200.00")))
            assertEquals(emptyList<Any>(), eur.batch.records)
            withInMemoryLedger { database ->
                database.import(eur)
                database.import(statement(listOf(reverted("USD", "230.00")), USD_NAME))
                assertEquals(emptyMap(), database.balances())
            }
        }

    @Test
    fun `a row that moves nothing is left out`() =
        runTest {
            val closing = row("Transfer", "2020-05-03 08:00:00", "Closing transaction", "0.00", "BGN", "0.00")
            assertEquals(emptyList(), statement(listOf(closing)).batch.records)
        }

    @Test
    fun `an exchange row that names no currency waits on Unidentified for its other half`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(listOf(UNNAMED_OUT)))
                assertEquals(mapOf("Revolut EUR" to "-300", "$UNIDENTIFIED EUR" to "300"), database.balances())
                assertEquals(listOf("The other half of the exchange"), database.openGaps().map { it.name })
            }
        }

    @Test
    fun `the other side of an unnamed exchange replaces Unidentified and closes the gap`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(listOf(UNNAMED_OUT)))
                database.import(statement(listOf(UNNAMED_IN), USD_NAME))
                assertEquals(mapOf("Revolut EUR" to "-300", "Revolut USD" to "350"), database.balances())
                assertEquals(emptyList(), database.openGaps())
            }
        }

    @Test
    fun `a person naming the currency and amount fills in the other half`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(listOf(UNNAMED_OUT)))
                database.answerOtherHalf("350")
                assertEquals(emptyList(), database.openGaps())
                assertEquals(mapOf("Revolut EUR" to "-300", "Revolut USD" to "350"), database.balances())
            }
        }

    @Test
    fun `an answer that names no account leaves the other half on Unidentified`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(listOf(UNNAMED_OUT)))
                database.answerOtherHalf("350", unknown = true)
                assertEquals(mapOf("Revolut EUR" to "-300", "$UNIDENTIFIED USD" to "350"), database.balances())
            }
        }

    @Test
    fun `a statement half takes over from what a person entered`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(listOf(UNNAMED_OUT)))
                database.answerOtherHalf("345")
                database.import(statement(listOf(UNNAMED_IN), USD_NAME))
                assertEquals(mapOf("Revolut EUR" to "-300", "Revolut USD" to "350"), database.balances())
                assertEquals(emptyList(), database.openGaps())
            }
        }

    @Test
    fun `the fee on an unnamed exchange row is still booked`() =
        runTest {
            withInMemoryLedger { database ->
                val row = row("Exchange", "2020-07-01 10:00:00", "Transfer to Revolut Ltd", "-300.00", "EUR", "476.15", fee = "1.50")
                database.import(statement(listOf(row)))
                assertEquals(
                    mapOf("Revolut EUR" to "-301.5", "Revolut Fees EUR" to "1.5", "$UNIDENTIFIED EUR" to "300"),
                    database.balances(),
                )
            }
        }

    @Test
    fun `a fee beside a cash withdrawal is paid to the fee account`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(USD_FILE, USD_NAME))
                assertEquals("1.5", database.balances()["Revolut Fees USD"])
                assertEquals("50", database.balances()["ATM USD"])
            }
        }

    @Test
    fun `a row charged by Revolut is all fee`() =
        runTest {
            withInMemoryLedger { database ->
                database
                    .import(statement(listOf(row("Fee", "2020-05-01 08:00:00", "Card Design Customisation Fee", "-5.00", "EUR", "995.00"))))
                assertEquals(mapOf("Revolut EUR" to "-5", "Revolut Fees EUR" to "5"), database.balances())
            }
        }

    @Test
    fun `a top-up leaves its payer unnamed and a transfer names the person`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(
                    statement(
                        listOf(
                            row("Topup", "2020-05-01 08:00:00", "Top-up by *1234", "100.00", "EUR", "100.00"),
                            row("Topup", "2020-05-02 08:00:00", "Payment from A Payer", "20.00", "EUR", "120.00"),
                            row("Transfer", "2020-05-03 08:00:00", "SWIFT Transfer to Sam Jones", "-30.00", "EUR", "90.00"),
                            row("REVX_TRANSFER", "2020-05-04 08:00:00", "To Alex Smith", "-40.00", "EUR", "50.00"),
                        ),
                    ),
                )
                assertEquals(
                    mapOf(
                        "Revolut EUR" to "50",
                        "$UNIDENTIFIED EUR" to "-100",
                        "A Payer EUR" to "-20",
                        "Sam Jones EUR" to "30",
                        "Revolut X EUR" to "40",
                    ),
                    database.balances(),
                )
            }
        }

    @Test
    fun `a payment to the holder of the account went to another of their accounts`() =
        runTest {
            withInMemoryLedger { database ->
                database.revolutHeldBy()
                database.import(statement(listOf(row("Transfer", "2022-05-12 11:11:23", "To Alex Smith", "-3000.00", "GBP", "10.00"))))
                assertEquals(mapOf("Revolut GBP" to "-3000", "$UNIDENTIFIED GBP" to "3000"), database.balances())
            }
        }

    @Test
    fun `a payment to someone else is to their account`() =
        runTest {
            withInMemoryLedger { database ->
                database.revolutHeldBy()
                database.import(statement(listOf(row("Transfer", "2022-05-12 11:11:23", "To Sam Jones", "-3000.00", "GBP", "10.00"))))
                assertEquals(mapOf("Revolut GBP" to "-3000", "Sam Jones GBP" to "3000"), database.balances())
            }
        }

    @Test
    fun `a pending row is left for a later export and a reverted one did not happen`() =
        runTest {
            val pending = row("Card Payment", "2020-05-01 08:00:00", "A Shop", "-5.00", "EUR", "").dropLast(2) + listOf("PENDING", "")
            val reverted = row("Card Payment", "2020-05-02 08:00:00", "A Shop", "-6.00", "EUR", "").dropLast(2) + listOf("REVERTED", "")
            val file = statement(listOf(pending, reverted))
            assertEquals(1, file.batch.records.size)
            withInMemoryLedger { database ->
                database.import(file)
                assertEquals(emptyMap(), database.balances())
            }
        }

    @Test
    fun `the balance of every row is kept against the Revolut account at the time the row completed`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(COMPLETED_LATE))
                val balances =
                    database.testReads.decisionReadsQueries
                        .statedBalances("Revolut")
                        .awaitAsList()
                assertEquals(
                    listOf("1000", "977.65"),
                    balances.map {
                        it.amount
                            .toBigDecimal()
                            .stripTrailingZeros()
                            .toPlainString()
                    },
                )
                assertEquals(
                    listOf(Instant.parse("2020-05-27T10:00:00Z"), Instant.parse("2020-05-28T09:00:00Z")),
                    balances.map { Instant.fromEpochSeconds(it.timestamp) },
                )
            }
        }

    @Test
    fun `reading a statement again keeps unchanged balances and revises changed ones`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(EUR_FILE))
                database.import(statement(USD_FILE, USD_NAME))
                val before =
                    database.testReads.decisionReadsQueries
                        .statedBalances("Revolut")
                        .awaitAsList()
                assertEquals(4, before.size)
                database.import(statement(EUR_FILE))
                assertEquals(
                    before,
                    database.testReads.decisionReadsQueries
                        .statedBalances("Revolut")
                        .awaitAsList(),
                )
                // A strategy whose balance reads another column changes every balance the file states.
                val readsAmount =
                    StrategyJson.read(StrategyJson.write(REVOLUT_CSV).replace(""""amount": "{Balance}"""", """"amount": "{Amount}""""))
                val csv = (listOf(COLUMNS) + EUR_FILE).joinToString("\n") { row -> row.joinToString(",") }
                val reread =
                    assertIs<FileReading.Read>(readFile(SourceFile(EUR_NAME, csv.encodeToByteArray()), AT, listOf(readsAmount))).file
                database.import(reread)
                val after =
                    database.testReads.decisionReadsQueries
                        .statedBalances("Revolut")
                        .awaitAsList()
                assertEquals(
                    EUR_FILE.map { BigDecimal(it[5]) }.sorted(),
                    after.filter { it.asset == "EUR" }.map { BigDecimal(it.amount) }.sorted(),
                )
                assertEquals(before.filter { it.asset == "USD" }, after.filter { it.asset == "USD" })
            }
        }

    @Test
    fun `a payment counts at the time its balance says and leaves no break`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(COMPLETED_LATE))
                val check = database.checkBalances("Revolut").single()
                assertEquals(emptyList(), check.breaks)
                assertEquals(0, check.opening?.compareTo(BigDecimal.ZERO))
            }
        }

    @Test
    fun `merging the Revolut account moves its balances and undoing the merge moves them back`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(EUR_FILE))
                val revolut =
                    database.read.entitiesQueries
                        .entitiesOfKind("ACCOUNT")
                        .awaitAsList()
                        .single { it.name == "Revolut" }
                        .id
                val mine = database.createEntity(EntityKind.ACCOUNT, "My Revolut", AT.onTestDevice())
                val merge = assertIs<MergeOutcome.Merged>(database.mergeEntity(revolut, mine, AT.onTestDevice()))
                assertEquals(
                    2,
                    database
                        .checkBalances("My Revolut")
                        .single()
                        .points.size,
                )
                assertEquals(emptyList(), database.checkBalances("Revolut"))
                database.withdrawDecision(merge.decision, AT.onTestDevice())
                assertEquals(
                    2,
                    database
                        .checkBalances("Revolut")
                        .single()
                        .points.size,
                )
                assertEquals(emptyList(), database.checkBalances("My Revolut"))
            }
        }

    private suspend fun LedgerDatabase.answerOtherHalf(
        dollars: String,
        unknown: Boolean = false,
    ) {
        val record =
            read.reportQueries
                .reportRecords()
                .awaitAsList()
                .single()
                .id
        // The person picks US dollars, which this database has no statement in yet.
        val usd =
            createEntity(EntityKind.ASSET, "US Dollar", AT.onTestDevice()).also {
                addEntityFacts(it, listOf(TypedFact.AssetId(AssetIdentifier.CurrencyCode("USD"))), AT.onTestDevice())
            }
        val revolut =
            read.entitiesQueries
                .entitiesOfKind("ACCOUNT")
                .awaitAsList()
                .single { it.name == "Revolut" }
                .id
        val answer =
            RequestDecision.AnswerGap(
                record,
                "The other half of the exchange",
                listOf(AnswerLine(if (unknown) AnswerAccount.Unknown else AnswerAccount.Known(revolut), usd, BigDecimal(dollars))),
            )
        val result = applyRequest(ImportRequest(time = AT.onTestDevice(), decisions = listOf(answer)))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    private suspend fun LedgerDatabase.revolutHeldBy() {
        val revolut = createEntity(EntityKind.ACCOUNT, "Revolut", AT.onTestDevice())
        addEntityFacts(
            revolut,
            listOf(TypedFact.Owner(createEntity(EntityKind.PERSON, "Alex Smith", AT.onTestDevice()))),
            AT.onTestDevice(),
        )
    }

    private suspend fun LedgerDatabase.import(file: FileBatch) {
        val result = applyRequest(ImportRequest(listOf(file), AT.onTestDevice()))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    /** Every counted balance that isn't zero, by account and asset: `"Revolut EUR"`. */
    private suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .groupBy { "${it.account} ${it.asset}" }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    /** The transactions with legs in two assets on the Revolut account. */
    private suspend fun LedgerDatabase.exchanges(): Int =
        testReads.ledgerReadsQueries
            .transactionsForAccount("Revolut")
            .awaitAsList()
            .count { transaction ->
                read.ledgerQueries
                    .transactionLegsWithAccounts(transaction.id)
                    .awaitAsList()
                    .filter { it.account == "Revolut" }
                    .map { it.asset }
                    .distinct()
                    .size == 2
            }

    private suspend fun statement(
        rows: List<List<String>>,
        name: String = EUR_NAME,
    ): FileBatch {
        val csv = (listOf(COLUMNS) + rows).joinToString("\n") { row -> row.joinToString(",") }
        return assertIs<FileReading.Read>(readFile(SourceFile(name, csv.encodeToByteArray()), AT)).file
    }

    private companion object {
        val AT: Instant = Instant.parse("2026-12-19T00:00:00Z")
        const val UNIDENTIFIED = "Unidentified"
        const val EUR_NAME = "account-statement_eur.csv"
        const val USD_NAME = "account-statement_usd.csv"
        const val EXCHANGE_TIME = "2020-06-01 09:07:19"
        val COLUMNS =
            listOf("Type", "Product", "Started Date", "Completed Date", "Description", "Amount", "Fee", "Currency", "State", "Balance")

        @Suppress("LongParameterList")
        fun row(
            type: String,
            time: String,
            description: String,
            amount: String,
            currency: String,
            balance: String,
            fee: String = "0.00",
            completed: String = time,
        ): List<String> = listOf(type, "Current", time, completed, description, amount, fee, currency, "COMPLETED", balance)

        // The card payment started first but completed after the top-up, and the balances run in completion order.
        val COMPLETED_LATE =
            listOf(
                row("Card Payment", "2020-05-26 15:23:24", "Deichmann", "-22.35", "EUR", "977.65", completed = "2020-05-28 09:00:00"),
                row("Topup", "2020-05-27 10:00:00", "Top-up by *1234", "1000.00", "EUR", "1000.00"),
            )
        val EUR_FILE =
            listOf(
                row("Card Payment", "2020-05-30 15:23:24", "Deichmann", "-22.35", "EUR", "977.65"),
                row("Exchange", EXCHANGE_TIME, "Exchanged to USD", "-200.00", "EUR", "777.65"),
            )
        val USD_FILE =
            listOf(
                row("Exchange", EXCHANGE_TIME, "Exchanged to USD", "230.00", "USD", "230.00"),
                row("ATM", "2020-06-02 10:00:00", "Cash withdrawal at Atm", "-50.00", "USD", "178.50", fee = "1.50"),
            )
        val EXTRA_EUR_ROW = row("Card Payment", "2020-06-03 12:00:00", "A Shop", "-10.00", "EUR", "767.65")
        val BOTH_FILES =
            mapOf(
                "Revolut EUR" to "-222.35",
                "Deichmann EUR" to "22.35",
                "Revolut USD" to "178.5",
                "ATM USD" to "50",
                "Revolut Fees USD" to "1.5",
            )
        val UNNAMED_OUT = row("Exchange", "2020-07-01 10:00:00", "Transfer to Revolut Ltd", "-300.00", "EUR", "477.65")
        val UNNAMED_IN = row("Exchange", "2020-07-01 10:00:00", "Transfer from Revolut Ltd", "350.00", "USD", "530.00")
    }
}
