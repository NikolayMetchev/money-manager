package com.moneymanager.presenter.strategy

import com.moneymanager.csvimporter.DifferenceKind
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.csvimporter.readFile
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-10T12:00:00Z")

private const val STRATEGY =
    """
    {
      "name": "Example Bank CSV",
      "recognise": { "kind": "csv", "columns": ["Date", "Name", "Amount"] },
      "rules": [
        { "name": "Not settled", "if": [{ "value": "{Name}", "is": "Pending" }], "then": { "skip": "Not settled yet" } },
        { "name": "Everything", "then": {
            "time": { "read": "{Date}", "formats": ["dd/MM/yyyy"] },
            "description": "CARD {Name}",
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
    29/06/2026,Pending,-2.00
    28/06/2026,Baker,-3.10
    """.trimIndent()

private const val NAME = "Example Bank CSV"

private suspend fun EditorSession.settled(wanted: (EditorState) -> Boolean): EditorState =
    withTimeout(30.seconds) { state.first { it.loaded && it.readingRows == null && wanted(it) } }

private fun editor(test: suspend (EditorSession, EditorPages) -> Unit) =
    runBlocking {
        withTestLedger { ledger ->
            val database = ledger.database
            StrategyFiles(database).add(STRATEGY)
            val account = AccountRecord(listOf(Fact("Example Bank")), emptyList())
            val file = SourceFile("example-june.csv", FILE.encodeToByteArray(), account)
            val read = readFile(file, NOW, listOf(StrategyJson.read(STRATEGY))) as FileReading.Read
            database.applyRequest(ImportRequest(listOf(read.file), NOW.onTestDevice())).requireSaved()
            val pages = EditorPages(ledger, TEST_STAMP)
            val session = EditorSession(pages, NAME, null, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined)
            session.settled { it.reading != null }
            test(session, pages)
        }
    }

class EditorSessionTest {
    @Test
    fun `it is tried on the file that it read and says what each row becomes`() =
        editor { session, _ ->
            val state = session.settled { it.reading != null }
            val reading = assertNotNull(state.reading)
            assertEquals("example-june.csv", state.sample)
            assertEquals("3 rows: 2 records, 1 left out. Every row is read.", reading.verdict)
            assertEquals(true, state.fits)
            val detail = assertNotNull(reading.detail(reading.rows.first().row))
            assertEquals(
                listOf("30 June 2026", "\"CARD Corner Shop\"", "−8.40 GBP", "+8.40 GBP"),
                detail.parts.map { it.value },
            )
            assertEquals(listOf(1, 1, 1, 1), detail.parts.map { it.rule })
            assertEquals(setOf(2), detail.used)
            assertEquals(mapOf(0 to RuleUse(1, false), 1 to RuleUse(2, false)), reading.ruleUse(textRules = false))
            val left = assertNotNull(reading.detail(reading.rows[1].row))
            assertEquals("Not settled yet", left.parts.single().value)
            assertEquals(0, left.parts.single().rule)
        }

    @Test
    fun `a change shows which records differ and can be undone`() =
        editor { session, _ ->
            session.change { strategy ->
                val rule = strategy.rules[1]
                strategy
                    .changed(RuleList.Records, RuleChange.Replace(1, rule.copy(then = rule.then.copy(description = Value.Text("{Name}")))))
            }
            val changed = session.settled { it.changes?.differences?.isNotEmpty() == true }
            val difference = assertNotNull(changed.changes).differences.single()
            assertEquals(DifferenceKind.CHANGED, difference.kind)
            assertEquals("description", difference.part)
            assertEquals("CARD Corner Shop", difference.before)
            assertEquals(2, difference.rows.size)
            assertTrue(changed.canSave)

            session.undo()
            val undone = session.settled { it.changes?.differences?.isEmpty() == true }
            assertFalse(undone.changed)
            assertTrue(undone.canRedo)
        }

    @Test
    fun `losing a record comes first`() =
        editor { session, _ ->
            session.change { strategy ->
                val rule = strategy.rules[0]
                val condition = rule.conditions.single().copy(isAny = listOf(Value.Text("Baker")))
                strategy.changed(RuleList.Records, RuleChange.Replace(0, rule.copy(conditions = listOf(condition))))
            }
            val state = session.settled { it.changes?.differences?.isNotEmpty() == true }
            assertEquals(
                listOf(DifferenceKind.DISAPPEARED, DifferenceKind.APPEARED),
                assertNotNull(state.changes).differences.map { it.kind },
            )
            session.filter(RowFilter.CHANGED)
            assertEquals(2, session.state.value.rows.size)
        }

    @Test
    fun `saving keeps the draft as the strategy`() =
        editor { session, pages ->
            session.change { it.copy(institution = "Example Bank") }
            session.save()
            val saved = session.settled { it.notice == "Saved" }
            assertFalse(saved.changed)
            assertEquals("Example Bank", pages.open(NAME)?.strategy?.institution)
        }

    @Test
    fun `text that is not a strategy stays and the form waits`() =
        editor { session, _ ->
            session.asText(true)
            val text = assertNotNull(session.state.value.text)
            session.typeText(text.dropLast(1))
            assertTrue(
                session.state.value.textProblems
                    .isNotEmpty(),
            )
            assertFalse(session.state.value.canSave)
            session.asText(false)
            assertNotNull(session.state.value.text)
            session.typeText(text.replace("CARD {Name}", "{Name}"))
            val fixed = session.settled { it.changes?.differences?.isNotEmpty() == true }
            assertTrue(fixed.canSave)
            session.asText(false)
            assertNull(session.state.value.text)
        }

    @Test
    fun `something half typed keeps the last reading and is counted on Save`() =
        editor { session, _ ->
            session.change { strategy ->
                val rule = strategy.rules[1]
                strategy
                    .changed(RuleList.Records, RuleChange.Replace(1, rule.copy(then = rule.then.copy(description = Value.Text("{Gone}")))))
            }
            val broken = session.state.value
            assertTrue(broken.stale)
            assertFalse(broken.canSave)
            assertTrue(broken.saveLabel.startsWith("Save ("))
        }

    @Test
    fun `a copy is saved under its own name`() =
        editor { session, pages ->
            var saved = ""
            session.saveCopy("Another Bank") { saved = it }
            withTimeout(30.seconds) {
                while (pages.open("Another Bank") == null) delay(10.milliseconds)
            }
            assertEquals("Another Bank", saved)
        }
}
