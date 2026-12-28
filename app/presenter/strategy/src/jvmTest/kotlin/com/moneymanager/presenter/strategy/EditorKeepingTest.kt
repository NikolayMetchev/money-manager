package com.moneymanager.presenter.strategy

import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.testing.InMemoryLocalSettings
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.Marked
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.csvimporter.readFile
import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.rules.TextRow
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.query.SourceQueries
import com.moneymanager.strategycatalog.StoredStrategy
import com.moneymanager.strategycatalog.StrategyFiles
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val NAME = "Example Bank CSV"

private const val STRATEGY =
    """
    {
      "name": "Example Bank CSV",
      "recognise": { "kind": "csv", "columns": ["Date", "Name", "Amount"] },
      "rules": [
        { "then": {
            "time": { "read": "{Date}", "formats": ["dd/MM/yyyy"] },
            "description": "{Name}",
            "lines": {
              "own": { "is": "own", "account": "chosen", "asset": { "currency": "GBP" }, "amount": "{Amount}" },
              "other": { "is": "claimed", "account": { "name": "{Name}" }, "amount": "-{Amount}" }
            }
        } }
      ]
    }
    """.trimIndent()

private const val FILE =
    """
    Date,Name,Amount
    30/06/2026,Corner Shop,-8.40
    """.trimIndent()

private class Editing(
    val ledger: Ledger,
    vault: CredentialVault,
) {
    val memory = DeviceMemory(InMemoryLocalSettings()).database("example")
    val pages = EditorPages(ledger, TEST_STAMP, vault, memory)

    fun session(name: String = NAME) = EditorSession(pages, name, null, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined)
}

private suspend fun EditorSession.settled(until: (EditorState) -> Boolean = { true }): EditorState =
    withTimeout(30.seconds) { state.first { it.loaded && it.readingRows == null && until(it) } }

private fun editing(test: suspend Editing.() -> Unit) =
    runBlocking {
        withTestLedger { ledger ->
            StrategyFiles(ledger.database).add(STRATEGY)
            Editing(ledger, unlockedCredentialVault()).test()
        }
    }

private fun EditorSession.rename(institution: String) = change { it.copy(institution = institution) }

class EditorKeepingTest {
    @Test
    fun `a draft that was not saved is offered when the strategy is next opened`() =
        editing {
            val first = session()
            first.settled()
            first.rename("Example Bank")

            val next = session()
            val offered = next.settled()
            assertNull(offered.draft?.institution)
            assertEquals("Example Bank", offered.kept?.institution)

            next.useKept()
            assertEquals("Example Bank", next.settled().draft?.institution)
        }

    @Test
    fun `saving or throwing away leaves no draft behind`() =
        editing {
            val first = session()
            first.settled()
            first.rename("Example Bank")
            first.save()
            first.settled { !it.changed }

            assertNull(session().settled().kept)

            first.rename("Other")
            session().settled().also { assertNotNull(it.kept) }
            val next = session()
            next.settled()
            next.throwAwayKept()
            assertNull(session().settled().kept)
        }

    @Test
    fun `a strategy that someone else saved meanwhile is asked about before it is saved over`() =
        editing {
            val session = session()
            session.settled()
            session.rename("Mine")
            StrategyFiles(ledger.database).add(STRATEGY.replace("""["Date",""", """["Date", "Balance","""))

            session.save()
            val asked = session.settled { it.elsewhere != null }
            assertTrue(assertNotNull(asked.elsewhere).differences.isNotEmpty())

            session.takeTheirs()
            val taken = session.settled { it.elsewhere == null }
            assertEquals(listOf("Date", "Balance", "Name", "Amount"), taken.draft?.recognise?.columns)
            assertEquals(false, taken.changed)
        }

    @Test
    fun `every file that was read with it is compared with what the draft reads`() =
        editing {
            val account = AccountRecord(listOf(Fact("Example Bank")), emptyList())
            val file = SourceFile("example.csv", FILE.encodeToByteArray(), account)
            val at = Instant.parse("2026-12-01T00:00:00Z")
            val read = readFile(file, at, listOf(StrategyJson.read(STRATEGY))) as FileReading.Read
            ledger.database.applyRequest(ImportRequest(listOf(read.file), at.onTestDevice())).requireSaved()
            val session = session()
            session.settled { it.reading != null }
            session.change { strategy -> strategy.changed(RuleList.Records, RuleChange.Remove(0)) }

            session.checking.checkAll()
            val checked = session.settled { it.allFiles?.running == false }

            assertEquals("1 file: 1 differs", checked.allFiles?.summary)
            assertEquals(
                "example.csv",
                checked.allFiles
                    ?.files
                    ?.single()
                    ?.name,
            )
        }

    @Test
    fun `what the draft would add is shown as a report and nothing is saved`() =
        editing {
            val session = session()
            session.settled()
            session.chooseFile("example.csv", FILE.encodeToByteArray())
            session.settled { it.reading != null }

            session.checking.wouldAdd(assertNotNull(session.added))
            val shown = session.settled { !it.workingOut }

            assertEquals("The file doesn't say which account it is for, so one has to be chosen", shown.notice)
            assertEquals(emptyList(), SourceQueries(ledger.database).listing().sources)
        }

    @Test
    fun `a saved strategy is renamed and the old name is gone`() =
        editing {
            val session = session()
            session.settled()
            var renamed = ""

            session.rename("Example Bank") { renamed = it }
            withTimeout(30.seconds) { while (renamed.isEmpty()) delay(10.milliseconds) }

            assertEquals(listOf("Example Bank"), StrategyFiles(ledger.database).stored().map { it.name })
        }

    @Test
    fun `a changed built-in strategy goes back to the one that came with the app`() =
        editing {
            val builtIn = builtInStrategies.first { it.recognise != null }
            StrategyFiles(ledger.database).add(StrategyJson.write(builtIn.copy(institution = "Mine")))
            val session = session(builtIn.name)
            assertEquals(true, session.settled().changedBuiltIn)

            session.backToBuiltIn()
            val back = session.settled { it.loaded && !it.changedBuiltIn }

            assertEquals(builtIn.institution, back.draft?.institution)
        }

    @Test
    fun `a rule is made from the marked parts of a line and its names are columns`() =
        editing {
            StrategyFiles(ledger.database).add(
                """
                { "name": "Example PDF",
                  "recognise": { "kind": "pdf", "columns": ["Total"] },
                  "text": [{ "then": { "capture": "^(?<Total>Total)$", "row": "new" } }] }
                """.trimIndent(),
            )
            val session = session("Example PDF")
            session.settled()
            val line = "30/06/2026 Corner Shop 8.40"

            val refused = session.ruleFromLine(line, listOf(Marked("Date", 0..9), Marked("Amount", 23..26)), TextRow.NEW)

            assertNull(refused)
            val draft = assertNotNull(session.state.value.draft)
            assertEquals(listOf("Total", "Date", "Amount"), draft.recognise?.columns)
            assertTrue(
                Regex(
                    assertNotNull(
                        draft.text
                            .last()
                            .then.capture,
                    ),
                ).containsMatchIn("01/07/2026 Corner Shop 12.00"),
            )

            session.save()
            session.settled { !it.changed }
            val stored = StrategyFiles(ledger.database).stored().single { it.name == "Example PDF" }
            assertEquals(2, (stored as StoredStrategy.Readable).strategy.text.size)
        }
}
