package com.moneymanager.presenter.todo

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.apiimporter.Connections
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ACCOUNT_NOT_CHOSEN
import com.moneymanager.importer.addLocalFolder
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.presenter.transactions.OpenForm
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.database.TEST_DEVICE
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val API =
    """
    {"api":{"url":"https://bank.example"},
     "requests":[{"name":"payments","path":"/payments","items":"payments","rules":[{"then":{
       "time":{"read":"{date}","formats":["yyyy-MM-dd"]},
       "description":"Bought",
       "lines":{"own":{"is":"own","account":{"name":"Bank"},"asset":{"currency":"GBP"},"amount":"{amount}"},
                "other":{"is":"claimed","account":{"name":"Shop"}}}
     }}]}]}
    """.trimIndent()

/** Pairs, putting off, connections and files that wait, and the form. */
class ToDoRestTest : ToDoWorld() {
    private fun twoCurrencyPairs() =
        arrayOf(
            statement(
                "Current",
                listOf(
                    own("Current", "-100") + claimed("Savings", "100"),
                    own("Current", "-50") + claimed("Savings", "50"),
                ),
                days = listOf(1, 9),
            ),
            statement("Savings", listOf(own("Savings", "115", "EUR"), own("Savings", "57", "EUR")), days = listOf(1, 9)),
        )

    @Test
    fun `payments between the same two accounts are one question with ticks`() =
        ledger { database, pages ->
            database.import(*twoCurrencyPairs())
            val page = pages.only()
            assertEquals("Are these 2 payments from Current what Savings received?", page.title)
            assertEquals(2, page.pairs.size)
            assertNull(pages.pairsAnswer(page.pairs, emptySet()))
            val one = assertNotNull(pages.pairsAnswer(page.pairs, setOf(0)))
            assertEquals("Yes to 1", one.label)
            pages.save(one, page)
            val rest = pages.only()
            assertTrue(rest.pairs.isEmpty())
            pages.save(rest.answers.first(), rest)
            assertTrue(pages.lines().isEmpty())
        }

    @Test
    fun `no to pairs keeps them all apart`() =
        ledger { database, pages ->
            database.import(*twoCurrencyPairs())
            val page = pages.only()
            pages.save(pages.noPairs(page.pairs), page)
            assertTrue(pages.lines().isEmpty())
        }

    @Test
    fun `a question is put off until a date after today`() =
        ledger { database, pages ->
            database.import(statement("Exchange", listOf(own("Exchange", "-100")), gap("Withdrawal fee")))
            val ref =
                pages
                    .lines()
                    .single()
                    .ref.question
            assertNull(pages.putOffDay("2026-12-20"))
            assertNull(pages.putOffDay("soon"))
            val day = assertNotNull(pages.putOffDay("2027-03-01"))
            pages.putOffUntil(ref, day)
            assertEquals(day, assertNotNull(pages.question(ref)).putOffUntil)
            assertEquals(0, pages.number(emptySet()))
        }

    @Test
    fun `something else is typed into the form and counts instead of what the sources say`() =
        runTest {
            withTestLedger { ledger ->
                val database = ledger.database
                val pages = ToDoPages(ledger, { TODAY }) { time() }
                database.import(
                    statement("Card", listOf(own("Card", "-50") + claimed("Hotel", "50")), reference = "R1"),
                    statement("Hotel", listOf(own("Hotel", "51") + claimed("Card", "-51")), reference = "R1"),
                )
                val page = pages.only()
                val offered = assertNotNull(page.form)
                val saving = CoroutineScope(currentCoroutineContext() + Job())
                val transactions = TransactionPages(ledger, { time() }, SaveQueues(saving, TaskManager(saving)), TimeZone.UTC)
                val typed =
                    offered.form.copy(
                        gave =
                            offered.form.gave
                                .map { it.copy(amount = "52") },
                        received =
                            offered.form.received
                                .map { it.copy(amount = "52") },
                    )
                transactions.save(OpenForm(null, typed, joins = offered.joins), typed, TODAY)
                var state = transactions.saves.state.first { !it.busy || it.asking != null }
                while (state.asking != null) {
                    transactions.saves.answer(true)
                    state = transactions.saves.state.first { !it.busy }
                }
                assertEquals(emptyMap(), state.refused)
                assertTrue(pages.lines().isEmpty(), pages.lines().joinToString { it.title })
                assertEquals(
                    listOf("-52", "52"),
                    database.read.reportQueries
                        .reportLegs()
                        .awaitAsList()
                        .map { it.amount }
                        .sorted(),
                )
                assertEquals(emptyList(), database.integrityProblems())
                saving.coroutineContext[Job]?.cancel()
            }
        }

    @Test
    fun `a connection that failed is asked about with its reason and can be tried again`() =
        ledger { database, pages ->
            database.saveImportStrategy("Bank", API)
            val connection = Connections(database, unlockedCredentialVault()).register("Alice", "Bank").id
            database.write.strategiesQueries.saveConnectionProblem(connection, "2026-12-19T10:00:00Z", "The bank answered 500")
            val group = pages.list(emptySet()).groups.single()
            assertEquals(ToDoPart.NOT_ADDED, group.part)
            assertEquals("Alice couldn't be downloaded", group.lines.single().title)
            val page = pages.only()
            assertEquals("Alice, with Bank: The bank answered 500", page.intro)
            assertEquals("Bank", page.retry)
            database.write.strategiesQueries.clearConnectionProblem(connection)
            assertTrue(pages.lines().isEmpty())
        }

    @Test
    fun `a file that says no account asks which one and goes once it is read`() =
        ledger { database, pages ->
            database.addLocalFolder("Statements", "/statements", TEST_DEVICE)
            val folder =
                database.read.queriesQueries
                    .folderList()
                    .awaitAsList()
                    .single()
                    .id
            for (name in listOf("2026/a.csv", "2026/b.csv")) {
                database.write.importFoldersQueries
                    .rememberNotAdded(folder, name, name, "1", "c".repeat(64), "r".repeat(64), ACCOUNT_NOT_CHOSEN)
            }
            val line = pages.lines().single()
            assertEquals("Which account are 2 files for?", line.title)
            val files = assertNotNull(pages.only().files)
            assertEquals("2026", files.directory)
            assertEquals(listOf("2026/a.csv", "2026/b.csv"), files.files)
        }

    @Test
    fun `what answered a question since it was opened is said`() =
        ledger { database, pages ->
            database.import(statement("Exchange", listOf(own("Exchange", "-100")), gap("Withdrawal fee")))
            val since = pages.latestChange()
            assertNull(pages.answeredBy(since))
            database.import(statement("Card", listOf(own("Card", "-5"))))
            assertEquals("adding Card.csv", pages.answeredBy(since))
        }
}
