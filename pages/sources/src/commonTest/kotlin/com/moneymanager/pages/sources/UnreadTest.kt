package com.moneymanager.pages.sources

import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.queries.SourceState
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.StrategyFiles
import com.moneymanager.pages.strategy.EditorPages
import com.moneymanager.test.core.db.TEST_DEVICE
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

private const val NEW_LINE = "\n"
private const val SHOP_HEADING = "Day,What,Money"

/** A file that no strategy of the app knows, though its columns say what they hold. */
private val SHOP = SourceFile("shop.csv", "$SHOP_HEADING\n01/05/2026,Corner Shop,-12.50\n".encodeToByteArray())

private const val SHOP_STRATEGY =
    """
    { "name": "Shop", "recognise": { "kind": "csv", "columns": ["Day", "What", "Money"] },
      "rules": [{ "then": { "time": { "read": "{Day}", "formats": ["dd/MM/yyyy"] }, "description": "{What}",
        "lines": { "own": { "is": "own", "account": { "name": "Example current" }, "asset": { "currency": "GBP" },
                            "amount": "{Money}" },
                   "other": { "is": "claimed", "account": { "name": "{What}" } } } } }] }
    """.trimIndent()

/** A strategy whose own account is the one that the file names. */
private val HOLDER_STRATEGY =
    SHOP_STRATEGY
        .replace(""""name": "Shop"""", """"name": "Holder"""")
        .replace(""""Money"]""", """"Money", "Holder"]""")
        .replace(""""name": "Example current"""", """"name": "{Holder}"""")

private fun holder(
    name: String,
    held: String,
) = SourceFile(name, "Day,What,Money,Holder\n01/05/2026,$held shop,-1.00,$held\n".encodeToByteArray())

private const val CARD_STRATEGY =
    """
    { "name": "Card statement", "recognise": { "kind": "pdf", "columns": ["description"] },
      "text": [
        { "then": { "capture": "^(?<day>\\d\\d/\\d\\d/\\d{4}) +(?<description>.+?) +(?<amount>[\\d.]+)$", "row": "new" } }
      ],
      "rules": [{ "then": { "time": { "read": "{day}", "formats": ["dd/MM/yyyy"] }, "description": "{description}",
        "lines": { "own": { "is": "own", "account": { "name": "Example card" }, "asset": { "currency": "GBP" },
                            "amount": "-{amount}" },
                   "other": { "is": "claimed", "account": { "name": "Example shop" } } } } }] }
    """.trimIndent()

/** A one page PDF that says [lines]. */
private fun letterPdf(): ByteArray {
    val content =
        listOf("Dear customer")
            .mapIndexed { index, line -> "BT /F1 12 Tf 72 ${760 - index * 20} Td ($line) Tj ET" }
            .joinToString(NEW_LINE)
    val objects =
        listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>",
            listOf("<< /Length ${content.length} >>", "stream", content, "endstream").joinToString(NEW_LINE),
            "<< /Type /Font /Subtype /Type1 /BaseFont /Courier >>",
        )
    val out = StringBuilder()

    fun add(vararg added: String) = added.forEach { out.append(it).append(NEW_LINE) }
    add("%PDF-1.4")
    val offsets =
        objects.mapIndexed { index, body ->
            out.length.also { add("${index + 1} 0 obj", body, "endobj") }
        }
    val table = out.length
    add("xref", "0 ${objects.size + 1}", "0000000000 65535 f ")
    for (offset in offsets) add("${offset.toString().padStart(10, '0')} 00000 n ")
    add("trailer", "<< /Size ${objects.size + 1} /Root 1 0 R >>", "startxref", "$table", "%%EOF")
    return out.toString().encodeToByteArray()
}

private suspend fun Sources.kept(file: SourceFile): Long {
    report { runs.addFiles(listOf(file)) }.dismiss.run()
    return pages
        .list()
        .sources
        .single { it.name == file.name }
        .id
}

private suspend fun Sources.unread(source: Long): UnreadFile = assertNotNull(assertNotNull(pages.source(source)).unread)

class UnreadTest {
    @Test
    fun `a file that nothing reads says how near it is to a strategy and shows its rows`() =
        sources {
            val short = statement("short.csv", "20260901,Opening deposit,1000.00,Saver,10000001")
            val source =
                kept(
                    SourceFile(
                        "short.csv",
                        short.bytes
                            .decodeToString()
                            .replace("AccountBalance,", "")
                            .encodeToByteArray(),
                    ),
                )

            val unread = unread(source)

            assertEquals("Nothing recognises this file.", unread.says)
            assertTrue(unread.near.isNotEmpty(), "No strategy is near")
            assertTrue("\"AccountBalance\"" in unread.near.first().says, unread.near.toString())
            assertEquals("short", unread.newName)
            val rows = pages.rows(source, 10)
            assertEquals(2, rows.size)
            assertTrue(rows.last().values.any { it.second == "Opening deposit" }, rows.toString())
        }

    @Test
    fun `a file is read as the strategy a person chooses and says why where it cannot be`() =
        sources {
            val source = kept(SHOP)
            StrategyFiles(ledger.database).add(SHOP_STRATEGY.replace(""""name": "Shop"""", """"name": "Other shop""""))
            val strategy = unread(source).readAs.first { it != "Other shop" }

            val refused = report { runs.readAs(source, strategy) }
            val question = refused.questions.single()
            assertTrue("hasn't its columns" in question.about, question.about)
            assertEquals(source, question.source)
            runs.dismiss()

            val view = report { runs.readAs(source, "Other shop") }
            report { view.confirm.press() }
            assertEquals(
                SourceState.IN_USE,
                pages
                    .list()
                    .sources
                    .single()
                    .state,
            )
        }

    @Test
    fun `a strategy that is added later is said to read what waits`() =
        sources {
            kept(SHOP)
            assertTrue(pages.nowRead(pages.list()).isEmpty())

            StrategyFiles(ledger.database).add(SHOP_STRATEGY)

            val now = pages.nowRead(pages.list()).single()
            assertEquals("Shop can read 1 file that isn't added", now.says)
            val view = report { runs.readAgain(now.sources) }
            assertEquals("What this will do", view.title)
            assertTrue(view.questions.isEmpty(), view.toString())
        }

    @Test
    fun `a strategy made from a file starts with its columns and reads it once saved`() =
        sources {
            generateSampleData(ledger.database, SampleSize(0), seed = 1, now = Instant.parse("2026-12-01T00:00:00Z"))
            val source = kept(SHOP)
            val editor = EditorPages(ledger, { ChangeStamp(Clock.System.now(), TEST_DEVICE) })

            val opened = assertNotNull(editor.open("shop", source))

            assertTrue(opened.new)
            val strategy = assertNotNull(opened.strategy)
            assertEquals(listOf("Day", "What", "Money"), strategy.recognise?.columns)
            editor.save(strategy)
            // Its strategy fits it now: how near others are says nothing, and it only lacks an account.
            assertTrue(unread(source).fits)
            assertTrue(unread(source).near.isEmpty())
            val asked = report { runs.readAs(source, "shop") }
            // The file says nothing about the account, so it is asked for.
            val view =
                report {
                    asked.questions
                        .single()
                        .answers
                        .first()
                        .run()
                }
            report { view.confirm.press() }
            assertEquals(1, pages.rows(source, 10).count { it.transaction != null })
        }

    @Test
    fun `a file that is left out is removed and waits no longer`() =
        sources {
            val source = kept(SHOP)
            val key = assertNotNull(pages.source(source)).overview.source.key

            runs.leaveOutFile(key)
            val said = settled()

            assertTrue(said is RunState.Message, said.toString())
            assertEquals(0, waitingCount(pages.list()))
            assertEquals(listOf("Removed"), sourceGroups(pages.list()).map { it.title })
        }

    @Test
    fun `what a PDF says is typed line by line and read as if it had been printed`() =
        sources {
            StrategyFiles(ledger.database).add(CARD_STRATEGY)
            val source = kept(SourceFile("letter.pdf", letterPdf()))
            val typing = assertNotNull(pages.typing(source))
            assertEquals(listOf(listOf("Dear customer")), typing.pages)
            assertTrue(typing.typed.isEmpty())
            assertTrue(assertNotNull(pages.source(source)).pdf)

            val view = report { runs.type(source, mapOf(0 to listOf("01/05/2026    Corner Shop    12.50"))) }
            assertTrue(view.questions.isEmpty(), view.toString())
            report { view.confirm.press() }
            runs.dismiss()

            val page = assertNotNull(pages.source(source))
            assertTrue("Typed by hand: page 1" in page.facts, page.facts.toString())
            assertEquals(setOf(0), assertNotNull(pages.typing(source)).typed)

            val again = report { runs.type(source, emptyMap()) }
            // By itself it says nothing that the strategy reads, so it is left as it is.
            assertEquals("1 thing left out", again.sections.single().title, again.toString())
        }

    @Test
    fun `a new account can be said to be any of ones own`() =
        sources {
            StrategyFiles(ledger.database).add(HOLDER_STRATEGY)
            val first = report { runs.addFiles(listOf(holder("one.csv", "Saver"))) }
            report { first.confirm.press() }
            runs.dismiss()

            val view = report { runs.addFiles(listOf(holder("two.csv", "Spare"))) }

            val row = assertNotNull(view.sections.firstOrNull { it.key == "accounts" }, view.toString()).rows.single()
            assertTrue(row.actions.isEmpty())
            assertEquals(listOf("Saver"), row.choices.map { it.label.substringBefore(' ') })
            val merged = report { row.choices.single().run() }
            assertNull(merged.sections.firstOrNull { it.key == "accounts" })
        }
}

private suspend fun Sources.settled(): RunState = runs.state.first { it !is RunState.Working && it != RunState.Idle }
