package com.moneymanager.presenter.imports

import com.moneymanager.apiimporter.Connections
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.EventTime
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.TypedLine
import com.moneymanager.importengineapi.TypedRecord
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.presenter.parts.momentText
import com.moneymanager.query.CoveredAccount
import com.moneymanager.query.CoveringSource
import com.moneymanager.query.SourceCoverage
import com.moneymanager.query.SourceKind
import com.moneymanager.query.StatementDays
import com.moneymanager.test.database.onTestDevice
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val TODAY = LocalDate(2026, 3, 31)

private fun date(text: String) = LocalDate.parse(text)

private fun span(
    from: String,
    to: String,
    source: Long = 1,
) = CoveredSpan(source, "file $source", date(from), date(to))

private fun stretch(
    from: String,
    to: String,
    depth: Int = 1,
) = CoveredStretch(date(from), date(to), depth)

private fun source(
    id: Long,
    from: String,
    to: String,
    strategy: String? = "Bank A",
    kind: SourceKind = SourceKind.FILE,
    name: String = "file-$id.csv",
    reaches: String? = null,
) = CoveringSource(id, kind, name, strategy, date(from), date(to), reaches?.let(::date))

private fun account(
    id: Long,
    name: String,
    vararg statements: CoveringSource,
    owners: Set<Long> = emptySet(),
) = CoveredAccount(id, name, owners, statements.map { StatementDays(it.id, it.first!!, it.last!!) })

private fun data(
    sources: List<CoveringSource>,
    accounts: List<CoveredAccount> = emptyList(),
) = CoverageData(SourceCoverage(sources, accounts), emptyList(), emptyMap())

private fun rows(
    data: CoverageData,
    mode: CoverageMode = CoverageMode.STRATEGY,
    today: LocalDate = TODAY,
) = coverageView(data, today, mode).rows

class CoverageTest {
    @Test
    fun `nothing added has no rows`() {
        assertEquals(emptyList(), rows(data(emptyList())))
        assertEquals(emptyList(), rows(data(emptyList()), CoverageMode.ACCOUNT))
    }

    @Test
    fun `separate days stay separate`() {
        assertEquals(
            listOf(stretch("2024-01-01", "2024-01-10"), stretch("2024-02-01", "2024-02-10")),
            coveredStretches(listOf(span("2024-01-01", "2024-01-10"), span("2024-02-01", "2024-02-10", 2))),
        )
    }

    @Test
    fun `days that follow each other have no gap`() {
        val stretches = coveredStretches(listOf(span("2024-01-01", "2024-01-10"), span("2024-01-11", "2024-01-20", 2)))

        assertEquals(listOf(stretch("2024-01-01", "2024-01-10"), stretch("2024-01-11", "2024-01-20")), stretches)
        assertEquals(emptyList(), coverageGaps(stretches, date("2024-01-20")))
    }

    @Test
    fun `an overlap is covered twice`() {
        assertEquals(
            listOf(
                stretch("2024-01-01", "2024-01-09"),
                stretch("2024-01-10", "2024-01-15", 2),
                stretch("2024-01-16", "2024-01-20"),
            ),
            coveredStretches(listOf(span("2024-01-01", "2024-01-15"), span("2024-01-10", "2024-01-20", 2))),
        )
    }

    @Test
    fun `days inside others split into three`() {
        assertEquals(
            listOf(
                stretch("2024-01-01", "2024-01-09"),
                stretch("2024-01-10", "2024-01-20", 2),
                stretch("2024-01-21", "2024-01-31"),
            ),
            coveredStretches(listOf(span("2024-01-01", "2024-01-31"), span("2024-01-10", "2024-01-20", 2))),
        )
    }

    @Test
    fun `the same days twice are covered twice`() {
        assertEquals(
            listOf(stretch("2024-01-01", "2024-01-10", 2)),
            coveredStretches(listOf(span("2024-01-01", "2024-01-10"), span("2024-01-01", "2024-01-10", 2))),
        )
    }

    @Test
    fun `one day is a stretch of its own`() {
        assertEquals(listOf(stretch("2024-01-05", "2024-01-05")), coveredStretches(listOf(span("2024-01-05", "2024-01-05"))))
    }

    @Test
    fun `files of one strategy share a row`() {
        val rows =
            rows(
                data(
                    listOf(
                        source(1, "2026-01-01", "2026-01-31", "Monzo"),
                        source(2, "2026-02-01", "2026-02-28", "Monzo", name = "monzo.qif"),
                        source(3, "2026-01-01", "2026-03-31", "Barclays"),
                    ),
                ),
            )

        assertEquals(listOf("Barclays", "Monzo"), rows.map { it.name })
        assertEquals(2, rows.last().spans.size)
        val view = coverageView(data(listOf(source(1, "2026-01-01", "2026-01-31"))), TODAY, CoverageMode.STRATEGY)
        assertEquals(date("2026-01-01") to TODAY, view.from to view.to)
    }

    @Test
    fun `a source without a strategy has the row of the unknown ones`() {
        val rows =
            rows(
                data(
                    listOf(
                        source(1, "2026-01-01", "2026-01-31", "Kraken", SourceKind.DOWNLOAD, "My Kraken"),
                        source(2, "2026-01-01", "2026-01-31", null, SourceKind.DOWNLOAD, "Old"),
                    ),
                ),
            )

        assertEquals(listOf("Kraken", "Unknown strategy"), rows.map { it.name })
    }

    @Test
    fun `what was typed is the last row`() {
        val rows =
            rows(
                data(
                    listOf(
                        source(1, "2026-01-01", "2026-01-31", null, SourceKind.TYPED),
                        source(2, "2026-01-01", "2026-01-31", "Zebra Bank"),
                    ),
                ),
            )

        assertEquals(listOf("Zebra Bank", "Typed by you"), rows.map { it.name })
    }

    private val first = source(1, "2026-01-01", "2026-01-31")
    private val second = source(2, "2026-01-01", "2026-01-31")
    private val two =
        data(
            listOf(first, second),
            listOf(account(1, "Checking", first), account(2, "Savings", second, owners = setOf(42))),
        )

    @Test
    fun `accounts are found by name whatever the case`() {
        val view = coverageView(two, TODAY, query = "CHECK")

        assertEquals(listOf("Checking"), view.rows.map { it.name })
    }

    @Test
    fun `the person filter shows their accounts and says what it left out`() {
        val view = coverageView(two, TODAY, people = setOf(42))

        assertEquals(listOf("Savings"), view.rows.map { it.name })
        assertEquals(listOf("1 account has no owner"), view.leftOut)
    }

    @Test
    fun `without a search or a person every account is shown`() {
        val view = coverageView(two, TODAY)

        assertEquals(listOf("Checking", "Savings"), view.rows.map { it.name })
        assertEquals(emptyList(), view.leftOut)
    }

    @Test
    fun `a file of two accounts is in both rows`() {
        val both = source(1, "2026-01-01", "2026-01-31")
        val other = source(2, "2026-02-01", "2026-02-28")
        val rows =
            rows(
                data(listOf(both, other), listOf(account(1, "Checking", both, other), account(2, "Savings", both))),
                CoverageMode.ACCOUNT,
            )

        assertEquals(listOf("Checking" to 2, "Savings" to 1), rows.map { it.name to it.spans.size })
    }

    @Test
    fun `an account with no statement says so`() {
        val row = rows(data(emptyList(), listOf(CoveredAccount(1, "Cash", emptySet(), emptyList()))), CoverageMode.ACCOUNT).single()

        assertEquals("No statement or download yet", row.until)
        assertEquals(emptyList(), row.gaps)
    }

    @Test
    fun `the gaps are the days between and after what is covered`() {
        val stretches =
            listOf(
                stretch("2024-01-01", "2024-01-10"),
                stretch("2024-02-01", "2024-02-10"),
                stretch("2024-02-11", "2024-02-20", 2),
            )

        assertEquals(
            listOf(CoverageGap(date("2024-01-11"), date("2024-01-31"))),
            coverageGaps(stretches, date("2024-02-20")),
        )
    }

    @Test
    fun `a whole month without a source is said for an account without balances`() {
        val january = source(1, "2026-01-01", "2026-01-10")
        val march = source(2, "2026-03-01", "2026-03-10")
        val row =
            rows(data(listOf(january, march), listOf(account(1, "Current", january, march))), CoverageMode.ACCOUNT, date("2026-03-10"))
                .single()

        assertEquals(listOf(CoverageGap(date("2026-01-11"), date("2026-02-28"))), row.gaps)
        assertEquals(listOf("Nothing for 11 January to 28 February 2026"), row.holes.map { it.says })
    }

    @Test
    fun `a whole month is named`() {
        val january = source(1, "2026-01-01", "2026-01-31")
        val march = source(2, "2026-03-01", "2026-03-10")
        val row =
            rows(data(listOf(january, march), listOf(account(1, "Current", january, march))), CoverageMode.ACCOUNT, date("2026-03-10"))
                .single()

        assertEquals("Nothing for February 2026", row.holes.single().says)
    }

    @Test
    fun `a statement that is months late is said since its last day`() {
        val old = source(1, "2024-07-01", "2024-07-05")
        val row = rows(data(listOf(old), listOf(account(1, "Savings", old))), CoverageMode.ACCOUNT).single()

        assertEquals("Nothing since 5 July 2024", row.holes.single().says)
        assertEquals("to 5 July 2024", row.until)
    }

    @Test
    fun `an account starts at its first source and ends today`() {
        val alpha = source(1, "2024-01-01", "2024-01-31", "Alpha")
        val beta = source(2, "2024-02-01", "2024-02-29", "Beta")
        val view = coverageView(data(listOf(alpha, beta)), date("2024-03-15"), CoverageMode.STRATEGY)

        assertEquals(date("2024-01-01") to date("2024-03-15"), view.from to view.to)
        assertEquals(listOf(CoverageGap(date("2024-02-01"), date("2024-03-15"))), view.rows.first().gaps)
        assertEquals(listOf(CoverageGap(date("2024-03-01"), date("2024-03-15"))), view.rows.last().gaps)
    }

    @Test
    fun `a row covered all the way has no gaps`() {
        val whole = source(1, "2024-01-01", "2024-03-15")

        assertEquals(emptyList(), rows(data(listOf(whole)), today = date("2024-03-15")).single().gaps)
    }

    @Test
    fun `choosing a day lists the sources that cover it`() {
        val a = source(1, "2024-01-01", "2024-01-10")
        val b = source(2, "2024-01-05", "2024-01-20")
        val row = rows(data(listOf(a, b)), today = date("2024-02-01")).single()

        assertEquals(1, row.covering(date("2024-01-02")).size)
        assertEquals(2, row.covering(date("2024-01-07")).size)
        assertEquals(1, row.covering(date("2024-01-15")).size)
        assertEquals(0, row.covering(date("2024-02-01")).size)
        assertEquals(2, row.covering(null).size)
    }

    @Test
    fun `an account opens a line for each kind of source`() {
        val pdf = source(1, "2026-01-01", "2026-01-31", "PDF statements")
        val csv = source(2, "2025-01-01", "2025-12-31", "Yearly CSV files")
        val row = rows(data(listOf(pdf, csv), listOf(account(1, "Credit card", pdf, csv))), CoverageMode.ACCOUNT).single()

        assertEquals(listOf("PDF statements", "Yearly CSV files"), row.kinds.map { it.name })
        assertNull(row.download)
    }

    @Test
    fun `downloads follow on from each other and ask for what is missing from the connection`() {
        val one = source(1, "2026-01-05", "2026-01-20", "Monzo", SourceKind.DOWNLOAD, "Monzo", reaches = "2026-02-01")
        val quiet = CoveringSource(2, SourceKind.DOWNLOAD, "Monzo", "Monzo", null, null, date("2026-03-20"))
        val row = rows(data(listOf(one, quiet), listOf(account(1, "Current", one))), CoverageMode.ACCOUNT).single()

        assertEquals(listOf(stretch("2026-01-05", "2026-02-01"), stretch("2026-02-02", "2026-03-20")), row.stretches)
        assertEquals("to 20 March", row.until)
        assertEquals("Monzo", row.download)
    }

    @Test
    fun `a long time is marked in years`() {
        val ticks = axisTicks(date("2018-06-15"), date("2024-03-01"))

        assertEquals(listOf("2019", "2020", "2021", "2022", "2023", "2024"), ticks.map { it.label })
        assertEquals(date("2019-01-01"), ticks.first().day)
    }

    @Test
    fun `a year or more is marked in quarters`() {
        assertEquals(listOf("Apr", "Jul", "Oct", "2024"), axisTicks(date("2023-01-15"), date("2024-02-15")).map { it.label })
    }

    @Test
    fun `less than a year is marked in months`() {
        assertEquals(listOf("Feb", "Mar", "Apr"), axisTicks(date("2024-01-10"), date("2024-04-20")).map { it.label })
    }
}

/** What is covered as the database has it, for files and typed records that go through the engine. */
class CoverageOfDatabaseTest {
    private val now = Instant.parse("2026-12-01T00:00:00Z")

    private suspend fun Sources.add(vararg files: SourceFile) {
        val view = report { runs.addFiles(files.toList()) }
        report { view.confirm.press() }
        runs.dismiss()
    }

    private fun view(
        data: CoverageData,
        mode: CoverageMode = CoverageMode.ACCOUNT,
    ) = coverageView(data, date("2026-10-01"), mode)

    @Test
    fun `a statement covers its first day to its last and is read with its strategy`() =
        sources {
            add(SAVINGS)

            val row = view(pages.coverage()).rows.single()
            assertEquals("Marcus", row.name)
            assertEquals(listOf(stretch("2026-09-01", "2026-10-01")), row.stretches)
            val kind = row.kinds.single()
            assertEquals(1, kind.spans.size)
        }

    @Test
    fun `reading a file again does not count it twice`() =
        sources {
            add(SAVINGS)
            val key =
                pages
                    .list()
                    .sources
                    .single()
                    .key
            val view = report { runs.readAgain(setOf(key)) }
            view.confirm?.let { confirm -> report { confirm.run() } }

            assertEquals(
                1,
                pages
                    .coverage()
                    .coverage.accounts
                    .single()
                    .statements.size,
            )
        }

    @Test
    fun `a file that was never added is not covered`() =
        sources {
            report { runs.addFiles(listOf(SAVINGS)) }.dismiss.run()

            val coverage = pages.coverage().coverage
            assertTrue(coverage.sources.isEmpty())
            assertTrue(coverage.accounts.isEmpty())
        }

    @Test
    fun `a removed file is not covered`() =
        sources {
            add(SAVINGS)
            val key =
                pages
                    .list()
                    .sources
                    .single()
                    .key
            report { runs.remove(setOf(key)) }.let { view -> report { view.confirm.press() } }

            assertTrue(
                pages
                    .coverage()
                    .coverage.sources
                    .isEmpty(),
            )
        }

    @Test
    fun `typed payments are by the person and never cover a statement of an account`() =
        sources {
            add(SAVINGS)
            val pound =
                ledger.database.repositories.assets
                    .assets()
                    .single { it.symbol == "GBP" }
                    .id
            val typed =
                listOf("2026-02-03", "2026-05-07").map { day ->
                    TypedRecord(
                        EventTime.DateOnly(date(day)),
                        "Typed",
                        listOf(
                            TypedLine(AnswerAccount.New("Wallet"), pound, BigDecimal("-5")),
                            TypedLine(AnswerAccount.New("Cafe"), pound, BigDecimal("5")),
                        ),
                    )
                }
            ledger.database.applyRequest(ImportRequest(time = now.onTestDevice(), typed = typed)).requireSaved()

            val data = pages.coverage()
            assertTrue(view(data).rows.filter { it.name == "Wallet" }.all { it.spans.isEmpty() })
            val strategies = view(data, CoverageMode.STRATEGY).rows
            assertEquals("Typed by you", strategies.last().name)
            assertEquals(
                listOf("2026-02-03", "2026-05-07"),
                strategies
                    .last()
                    .spans
                    .map { it.from.toString() }
                    .sorted(),
            )
            assertTrue(strategies.size > 1, strategies.toString())
        }

    private val definition =
        """
        {
          "api": {"url":"https://bank.example"},
          "requests":[{"name":"payments","path":"/payments","items":"payments",
            "window":{"from":"start","to":"end","days":30,"goBack":60},
            "rules":[{"then":{
              "time":{"read":"{date}","formats":["yyyy-MM-dd"]},
              "description":"{id}",
              "lines":{"own":{"is":"own","account":{"name":"{account}"},"asset":{"currency":"GBP"},"amount":"{amount}"},
                      "other":{"is":"claimed","account":{"name":"Shop"}}}
            }}]}]
        }
        """.trimIndent()

    private val server =
        HttpTransport {
            HttpReply(200, """{"payments":[{"id":"p","date":"2026-05-02","amount":"-5","account":"Bank"}]}""", emptyMap())
        }

    @Test
    fun `a download covers up to when it was made and names its connection`() =
        sources(server) {
            ledger.database.saveImportStrategy("Bank", definition)
            Connections(ledger.database, vault).register("Alice", "Bank")

            val view = report { runs.download() }
            report { view.confirm.press() }

            val data = pages.coverage()
            val download = data.coverage.sources.single()
            assertEquals(SourceKind.DOWNLOAD, download.kind)
            assertEquals("Alice", download.name)
            assertNotNull(download.reaches)
            val row = coverageView(data, checkNotNull(download.reaches), CoverageMode.ACCOUNT).rows.single()
            assertEquals(date("2026-05-02"), row.stretches.single().from)
            assertEquals(download.reaches, row.stretches.single().to)
            assertEquals("Bank", row.download)

            val listed = pages.list()
            val started = assertNotNull(listed.sources.single().startedAt)
            val line = sourceGroups(listed).single().lines.single()
            assertTrue(line.about.startsWith("Downloaded ${momentText(started)}  ·  "), line.about)
        }

    @Test
    fun a_gap_across_years_includes_both_years() {
        assertEquals("December 2025 to February 2026", periodText(CoverageGap(date("2025-12-01"), date("2026-02-28"))))
    }
}
