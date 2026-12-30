package com.moneymanager.presenter.why

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.apiimporter.Connection
import com.moneymanager.apiimporter.read
import com.moneymanager.apiimporter.replay
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.csvimporter.readFile
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.Join
import com.moneymanager.importer.JoinedBy
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.registerConnection
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.query.RowPosition
import com.moneymanager.query.SourceQueries
import com.moneymanager.query.SourceSpot
import com.moneymanager.strategycatalog.StoredStrategy
import com.moneymanager.strategycatalog.StrategyFiles
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private const val STRATEGY =
    """
    {"name":"Bank file","recognise":{"kind":"csv","columns":["Id","Date","Amount","Note"]},"rules":[
      {"if":[{"value":"{Note}","is":"fee"}],"then":{"skip":"Fees are listed elsewhere"}},
      {"then":{
        "time":{"read":"{Date}","formats":["yyyy-MM-dd"]},
        "description":"{Note}",
        "identifiers":{"Bank id":"{Id}"},
        "lines":{"own":{"is":"own","account":{"name":"Current"},"asset":{"currency":"GBP"},"amount":"{Amount}"},
                 "other":{"is":"claimed","account":{"name":"Shop"}}}
      }}]}
    """.trimIndent()

private const val ACCOUNTS =
    """{"accounts":[{"id":"acc_1","type":"uk_retail","description":"Current",""" +
        """"sort_code":"040004","account_number":"11223344","owners":[{"user_id":"u","preferred_name":"Alex Morgan"}]}]}"""

private const val TRANSACTIONS =
    """{"transactions":[""" +
        """{"id":"tx_1","created":"2026-05-02T10:00:00Z","amount":-1000,"currency":"GBP","description":"Rent",""" +
        """"counterparty":{"name":"Landlord"}},""" +
        """{"id":"tx_2","created":"2026-05-03T10:00:00Z","amount":-500,"currency":"GBP","description":"Food",""" +
        """"counterparty":{"name":"Grocer"}}]}"""

/** The pages of a source over a small file, which has a row of each kind, and over the sample data's download. */
class SourcePagesTest {
    private var later = NOW.toEpochMilliseconds()

    private fun files(test: suspend (LedgerDatabase, WhyPages) -> Unit) =
        runTest {
            withTestLedger { ledger ->
                val database = ledger.database
                database.saveImportStrategy("Bank file", STRATEGY)
                test(database, WhyPages(ledger) { Instant.fromEpochMilliseconds(++later).onTestDevice() })
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private suspend fun LedgerDatabase.add(
        name: String,
        vararg rows: String,
        producedAt: Instant = Instant.fromEpochMilliseconds(++later),
    ): Long {
        val text = (listOf("Id,Date,Amount,Note") + rows).joinToString("\n")
        val strategy =
            StrategyFiles(this)
                .stored()
                .filterIsInstance<StoredStrategy.Readable>()
                .single { it.name == "Bank file" }
                .strategy
        val reading = readFile(SourceFile(name, text.encodeToByteArray()), producedAt, listOf(strategy))
        assertIs<FileReading.Read>(reading)
        applyRequest(ImportRequest(listOf(reading.file), time = Instant.fromEpochMilliseconds(++later).onTestDevice()))
        return read.filesQueries
            .filesToReadAgain(with_kept = 1L)
            .awaitAsList()
            .single { it.name == name }
            .source_id
    }

    @Test
    fun `each row says what became of it and which rule left it out`() =
        files { database, pages ->
            val source =
                database.add(
                    "may.csv",
                    "1,2026-05-01,-5,Bread",
                    "2,2026-05-02,-1,fee",
                    "3,nonsense,-2,Milk",
                )

            val made = assertNotNull(pages.row(source, RowPosition(0, 1)))
            val payment = made.fate.payments.single()
            assertEquals("Bread", payment.description)
            val transaction = assertNotNull(pages.transaction(payment.transaction))
            val origin = transaction.sources.single()
            assertEquals(source, origin.source)
            assertEquals(SourceSpot.Row(RowPosition(0, 1)), origin.spot)
            assertEquals(listOf(RowPosition(0, 1)), assertNotNull(pages.fileRow(FileRowRef(source, RowPosition(0, 1)))).rows)
            val left = assertNotNull(pages.row(source, RowPosition(0, 2)))
            assertTrue(left.fate.nothing, left.fate.toString())
            val why = assertNotNull(pages.leftOut(source)).rows.values.single()
            assertEquals("Fees are listed elsewhere", why.reason)
            assertEquals(1, why.rule)
            val unread = assertNotNull(pages.row(source, RowPosition(0, 3)))
            assertTrue(unread.fate.unread.isNotEmpty(), unread.fate.toString())
            // The heading is a row of the sheet too.
            assertEquals(listOf(0L, 1L, 2L, 3L), pages.around(source, RowPosition(0, 2), 5, 5).map { it.row })
            assertEquals(listOf(2L, 3L), pages.around(source, RowPosition(0, 3), 1, 5).map { it.row })
        }

    @Test
    fun `a payment whose records disagree is gone and says what is in the way`() =
        files { database, pages ->
            database.add("may.csv", "1,2026-05-01,-47.30,Hotel", producedAt = NOW)
            val id =
                database.read.ledgerQueries
                    .matchedRecords()
                    .awaitAsList()
                    .single()
                    .transaction_id
            val source = database.add("june.csv", "1,2026-05-01,-50,Hotel", producedAt = NOW)

            assertNull(pages.transaction(id))
            val gone = assertNotNull(pages.gone(id))
            assertEquals("Hotel", gone.title)
            assertEquals(
                2,
                gone.waiting
                    .single()
                    .records.size,
            )
            val fate = assertNotNull(pages.row(source, RowPosition(0, 1))).fate
            assertEquals(gone.waiting, fate.waiting)
        }

    @Test
    fun `an item is read among the others of its answer`() =
        runTest {
            withTestLedger { ledger ->
                val database = ledger.database
                val strategy = builtInStrategies.single { it.name == "Monzo" }
                val saved = StrategyFiles(database).add(StrategyJson.write(strategy))
                val connection = database.registerConnection("Monzo", saved)
                val download =
                    strategy.replay(
                        listOf(
                            "https://api.monzo.com/accounts" to ACCOUNTS,
                            "https://api.monzo.com/transactions?account_id=acc_1&limit=100" to TRANSACTIONS,
                        ),
                        NOW,
                    )
                val batch = Connection(connection, "Monzo", strategy).read(download, NOW)
                database.applyRequest(ImportRequest(time = NOW.onTestDevice(), downloads = listOf(batch)))
                val pages = WhyPages(ledger) { NOW.onTestDevice() }
                val id =
                    database.read.ledgerQueries
                        .matchedRecords()
                        .awaitAsList()
                        .first()
                        .transaction_id
                val transaction = assertNotNull(pages.transaction(id))
                val origin = transaction.sources.single()
                val spot = assertIs<SourceSpot.Item>(origin.spot)
                assertEquals("$.transactions[0]", spot.path)
                val request = assertNotNull(SourceQueries(database).request(origin.source, spot.request))
                assertEquals("https://api.monzo.com/transactions?account_id=acc_1&limit=100", request.url)
                assertEquals(TRANSACTIONS, request.response)
                val amount = transaction.amounts.first()
                val line =
                    assertNotNull(
                        amount.fact.supports
                            .first()
                            .records
                            .first()
                            .line,
                    )
                val item = assertNotNull(pages.place(amount.leg, line)).items.single()

                assertEquals(2, item.count)
                assertTrue(item.fields.any { it.used })
                assertTrue(!item.fate.nothing)
                val other = assertNotNull(pages.item(item.request, assertNotNull(item.next ?: item.previous)))
                assertEquals(2, other.count)
                assertTrue(other.number != item.number)
                assertTrue(!other.fate.nothing)
            }
        }

    @Test
    fun `days apart are counted as matching counts them and name the holidays`() {
        fun sentence(
            days: Int,
            working: Int,
            vararg holidays: LocalDate,
        ) = joinedSentence(Join(2, 1, JoinedBy.AMOUNT_AND_TIME, "$days", workingDays = working, holidays = holidays.toList()))

        assertEquals("The same amount, the same day, and nothing else fits", sentence(0, 0))
        assertEquals("The same amount, 2 days apart, and nothing else fits", sentence(2, 2))
        assertEquals("The same amount, one working day apart, and nothing else fits", sentence(3, 1))
        assertEquals(
            "The same amount, one working day apart, 1 January 2026 being a holiday, and nothing else fits",
            sentence(2, 1, LocalDate(2026, 1, 1)),
        )
    }
}
