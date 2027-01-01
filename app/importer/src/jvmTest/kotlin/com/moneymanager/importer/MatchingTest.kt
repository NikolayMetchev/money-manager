package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.MatchingWindow
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.observationmatcher.Line
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.UNIDENTIFIED
import com.moneymanager.observationmatcher.businessDaysApart
import com.moneymanager.observationmatcher.match
import com.moneymanager.observationmatcher.matchingWindow
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek.SATURDAY
import kotlinx.datetime.DayOfWeek.SUNDAY
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class MatchingTest {
    @Test
    fun `a payslip itemises a bank receipt and its deductions are counted once`() {
        val payslip =
            Record(
                SourceKey("payslip"),
                "2026-01-30",
                "Pay",
                listOf(
                    Line(Standing.Claimed, Movement("Employer", "GBP", BigDecimal("-3000")), id = 1),
                    Line(Standing.Claimed, Movement("HMRC", "GBP", BigDecimal("500")), id = 2),
                    Line(Standing.Claimed, Movement(UNIDENTIFIED, "GBP", BigDecimal("2500")), id = 3),
                ),
                id = 1,
            )
        val bank = payment("statement", "Bank", "Employer", "2026-01-30", "2500").copy(id = 2)
        val group = match(listOf(payslip, bank)).single()
        val conclusion = conclude(group)
        assertEquals(null, conclusion.setAside)
        assertEquals(
            mapOf("Employer" to "-3000", "HMRC" to "500", "Bank" to "2500"),
            conclusion.legs.associate { it.movement.account to it.movement.amount.toString() },
        )
        val unrelated = payment("statement", "Bank", "Other", "2026-01-30", "2500").copy(id = 2)
        val others = payment("other statement", "Other", "Shop", "2026-01-02", "-1").copy(id = 3)
        assertEquals(3, match(listOf(payslip, unrelated, others)).size)

        // A payment reference for a name says nothing about who paid: we have no statement of it.
        val reference = payment("statement", "Bank", "104066401EMPL", "2026-01-30", "2500").copy(id = 4)
        // The payslip says who paid, so the reference adds no second payer.
        assertEquals(
            mapOf("Employer" to "-3000", "HMRC" to "500", "Bank" to "2500"),
            conclude(match(listOf(payslip, reference)).single()).legs.associate { it.movement.account to it.movement.amount.toString() },
        )
        assertEquals(1, match(listOf(payslip, reference)).size)
        // Nor does it matter that the bank takes the name for a person's.
        val person = reference.copy(lines = reference.lines.map { it.copy(namesOwner = it.standing == Standing.Claimed) })
        assertEquals(1, match(listOf(payslip, person)).size)
        // A payer the payslip names comes first, and two it knows nothing of leave the payslip on its own.
        val second = payment("savings", "Savings", "PAYER REF", "2026-01-30", "2500").copy(id = 5)
        assertEquals(
            listOf(listOf(1L, 2L), listOf(4L)),
            grouped(payslip, bank, reference.copy(source = SourceKey("third"), lines = second.lines)),
        )
        assertEquals(3, match(listOf(payslip, reference, second)).size)
    }

    private fun grouped(vararg records: Record) =
        match(records.toList()).map { group -> group.map { it.id }.sorted() }.sortedBy { it.first() }

    @Test
    fun `a sweep whose fee and received amount were rounded separately matches its statement`() {
        val time = Instant.parse("2026-12-01T10:00:00Z")
        val source =
            Record(
                SourceKey("csv"),
                "2026-12-01",
                "Sweep",
                listOf(
                    Line(Standing.Own, Movement("Exchange", "ABC", BigDecimal("-1")), exchanged = true),
                    Line(Standing.Own, Movement("Exchange", "XYZ", BigDecimal("-2")), exchanged = true),
                    Line(Standing.Own, Movement("Exchange", "BTC", BigDecimal("0.00012345")), exchanged = true),
                ),
                id = 1,
                instant = time,
                strategy = "CSV",
            )
        val api =
            source.copy(
                source = SourceKey("api"),
                id = 2,
                strategy = "API",
                lines =
                    source.lines.take(2) +
                        listOf(
                            source.lines.last().copy(movement = Movement("Exchange", "BTC", BigDecimal("0.00012348"))),
                            Line(Standing.Claimed, Movement("Exchange Fees", "BTC", BigDecimal("0.00000250")), feeOf = 2),
                        ),
            )
        assertEquals(1, match(listOf(source, api)).size)
        // The statement says what arrived. The newer download worked it out from figures that were each rounded.
        val older = source.copy(producedAt = time)
        val newer = api.copy(producedAt = time + 1.seconds)
        val conclusion = conclude(match(listOf(older, newer)).single())
        assertEquals(null, conclusion.setAside)
        assertEquals(
            "0.00012345",
            conclusion.movements
                .single { it.account == "Exchange" && it.asset == "BTC" }
                .amount
                .toString(),
        )
        // A statement that drops a zero from its end looks less precise than the figure worked out, and still counts.
        val short =
            older
                .copy(
                    lines = older.lines.take(2) + older.lines.last().copy(movement = Movement("Exchange", "BTC", BigDecimal("0.0001235"))),
                )
        assertEquals(
            "0.0001235",
            conclude(match(listOf(short, newer)).single())
                .movements
                .single { it.account == "Exchange" && it.asset == "BTC" }
                .amount
                .toString(),
        )
        val another =
            api.copy(
                lines =
                    api.lines.map { line ->
                        if (line.standing == Standing.Own && line.movement.asset == "XYZ") {
                            line.copy(movement = line.movement.copy(amount = BigDecimal("-3")))
                        } else {
                            line
                        }
                    },
            )
        assertEquals(2, match(listOf(source, another)).size)
    }

    @Test
    fun `a partial sweep with its fee matches the complete statement and retains the complete credit`() {
        val time = Instant.parse("2026-12-01T10:00:00Z")
        val complete =
            Record(
                SourceKey("csv"),
                "2026-12-01",
                "Sweep",
                listOf(
                    Line(Standing.Own, Movement("Exchange", "ABC", BigDecimal("-10")), exchanged = true, id = 1),
                    Line(Standing.Own, Movement("Exchange", "XYZ", BigDecimal("-2")), exchanged = true, id = 2),
                    Line(Standing.Own, Movement("Exchange", "BTC", BigDecimal("0.003")), exchanged = true, id = 3),
                ),
                id = 1,
                instant = time,
                producedAt = time,
                strategy = "CSV",
            )
        val partial =
            complete.copy(
                source = SourceKey("api"),
                id = 2,
                strategy = "API",
                producedAt = time + 1.seconds,
                lines =
                    listOf(
                        complete.lines[1].copy(id = 4),
                        complete.lines[2].copy(id = 5, movement = Movement("Exchange", "BTC", BigDecimal("0.001"))),
                        Line(Standing.Claimed, Movement("Exchange Fees", "BTC", BigDecimal("0.0001")), feeOf = 1, id = 6),
                    ),
            )
        val conclusion = conclude(match(listOf(complete, partial)).single())
        assertEquals(null, conclusion.setAside)
        assertEquals(
            "0.003",
            conclusion.movements
                .single { it.account == "Exchange" && it.asset == "BTC" }
                .amount
                .toString(),
        )
        assertEquals(2, match(listOf(complete, partial.copy(instant = time + 3.seconds))).size)
        assertEquals(2, match(listOf(complete, partial.copy(lines = partial.lines.dropLast(1)))).size)
    }

    @Test
    fun `a deposit with only request bounds joins the uniquely dated statement record`() {
        val statement = payment("statement", "Exchange", "Unidentified", "2026-01-20", "25").copy(strategy = "CSV")
        val api =
            statement.copy(
                source = SourceKey("api"),
                date = "2026-01-01",
                strategy = "API",
                attributes =
                    mapOf(
                        "Event time range start" to "1767225600000",
                        "Event time range end" to "1769817600000",
                    ),
            )
        val group = match(listOf(statement, api)).single()
        assertEquals("2026-01-20", Conclusion(group, emptyList()).date)
        assertEquals(2, match(listOf(statement.copy(date = "2026-02-01"), api)).size)
        assertEquals(3, match(listOf(statement, statement.copy(date = "2026-01-21", id = 3), api)).size)
    }

    @Test
    fun `explicit windows override defaults and combine in either direction`() {
        assertEquals(1, matchingWindow(null, 1))
        assertEquals(1, matchingWindow(1, null))
        assertEquals(3, matchingWindow(3, 1))
        assertEquals(3, matchingWindow(1, 3))
        assertEquals(1, businessDaysApart(LocalDate.parse("2026-12-04"), LocalDate.parse("2026-12-07"), 3))
        val debit = payment("bank", "Current", "Savings", "2026-12-07", "-25")
        val credit = payment("savings", "Savings", "Current", "2026-12-09", "25").copy(window = 1)
        for ([a, b] in listOf(debit to credit, credit to debit)) assertEquals(2, match(listOf(a, b)).size)
        val wide = debit.copy(window = 3)
        for ([a, b] in listOf(wide to credit, credit to wide)) assertEquals(1, match(listOf(a, b)).size)
    }

    @Test
    fun `a holiday of either account is excluded from the window`() {
        val debit = payment("bank", "Current", "Savings", "2026-12-07", "-25").copy(window = 1)
        val credit = payment("savings", "Savings", "Current", "2026-12-09", "25").copy(holidays = setOf(LocalDate.parse("2026-12-08")))
        assertEquals(1, match(listOf(debit, credit)).size)
        assertEquals(1, match(listOf(credit, debit)).size)
    }

    @Test
    fun `three business days span Easter in London in either order`() {
        val easter = setOf(LocalDate.parse("2026-04-03"), LocalDate.parse("2026-04-06"))
        assertEquals(3, businessDaysApart(LocalDate.parse("2026-04-02"), LocalDate.parse("2026-04-09"), 3, easter))
        assertEquals(3, businessDaysApart(LocalDate.parse("2026-04-09"), LocalDate.parse("2026-04-02"), 3, easter))
    }

    @Test
    fun `three business days reject the same movement a week later`() {
        val easter = setOf(LocalDate.parse("2026-04-03"), LocalDate.parse("2026-04-06"))
        assertTrue(businessDaysApart(LocalDate.parse("2026-04-02"), LocalDate.parse("2026-04-16"), 3, easter) > 3)
    }

    @Test
    fun `a zero-day window reaches back from a weekend to the Friday before it`() {
        assertEquals(0, businessDaysApart(LocalDate.parse("2026-12-04"), LocalDate.parse("2026-12-06"), 0))
        assertEquals(1, businessDaysApart(LocalDate.parse("2026-12-04"), LocalDate.parse("2026-12-07"), 0))
    }

    @Test
    fun `import uses the saved default holiday calendar`() =
        runTest {
            withInMemoryLedger { database ->
                val calendar =
                    database
                        .saveHolidayCalendar("London", TimeZoneContext.System.get("Europe/London"), setOf(LocalDate.parse("2026-12-08")))
                database.setLedgerDefaultLocation(calendar)

                val debit = dated(file("Current", "Savings", "-25"), "2026-12-07")
                val credit = dated(file("Savings", "Current", "25"), "2026-12-09")
                assertTrue(database.applyRequest(ImportRequest(listOf(debit, credit), TIME)).changed)
                assertEquals(
                    1,
                    database.read.ledgerQueries
                        .matchedRecords()
                        .awaitAsList()
                        .map { it.transaction_id }
                        .distinct()
                        .size,
                )
            }
        }

    @Test
    fun `changing the days of a location matches everything again and an undo of nothing stays`() =
        runTest {
            withInMemoryLedger { database ->
                val london = TimeZoneContext.System.get("Europe/London")

                fun location(vararg holidays: String): Edit =
                    Edit.SaveLocation("London", london, holidays.map(LocalDate::parse).toSet(), setOf(SATURDAY, SUNDAY))
                val calendar = database.saveHolidayCalendar("London", london, emptySet())
                database.setLedgerDefaultLocation(calendar)
                val debit = dated(file("Current", "Savings", "-25"), "2026-12-07")
                val credit = dated(file("Savings", "Current", "25"), "2026-12-09")
                database.applyRequest(ImportRequest(listOf(debit, credit), TIME)).requireSaved()
                assertEquals(2, database.matchedTransactions())

                val changed = database.applyRequest(ImportRequest(time = TIME, edits = listOf(location("2026-12-08"))))
                assertEquals(RequestStatus.SAVED, changed.status)
                assertEquals(1, database.matchedTransactions())

                val changes = database.changes().size
                database.applyRequest(ImportRequest(time = TIME, edits = listOf(location("2026-12-08")))).requireSaved()
                assertEquals(changes, database.changes().size)

                val refused = database.applyRequest(ImportRequest(time = TIME, edits = listOf(Edit.RemoveLocation(calendar))))
                assertEquals(RequestStatus.REFUSED, refused.status)
            }
        }

    private suspend fun LedgerDatabase.matchedTransactions(): Int =
        read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()
            .size

    private fun dated(
        file: FileBatch,
        date: String,
    ): FileBatch =
        FileBatch(
            file.fileName,
            file.rows,
            file.batch.copy(
                matchingWindow = MatchingWindow(1),
                records = file.batch.records.map { it.copy(time = EventTime.DateOnly(LocalDate.parse(date))) },
            ),
            file.original,
        )

    @Test
    fun `maximum number of pairs takes precedence over the nearest date`() {
        val debit1 = payment("bank", "Current", "Savings", "2026-12-07", "-25").copy(id = 1, window = 1)
        val debit2 = payment("bank", "Current", "Savings", "2026-12-08", "-25").copy(id = 2, window = 1)
        val credit1 = payment("savings", "Savings", "Current", "2026-12-08", "25").copy(id = 3, window = 1)
        val credit2 = payment("savings", "Savings", "Current", "2026-12-09", "25").copy(id = 4, window = 1)
        val expected = setOf(setOf(1L, 3L), setOf(2L, 4L))
        val input = listOf(debit1, debit2, credit1, credit2)
        assertEquals(expected, match(input).map { group -> group.map { it.id }.toSet() }.toSet())
        assertEquals(expected, match(input.reversed()).map { group -> group.map { it.id }.toSet() }.toSet())
    }

    @Test
    fun `exact times distinguish two equal amounts on the same date`() {
        val debit1 =
            payment("bank", "Current", "Savings", "2026-12-07", "-25").copy(id = 1, instant = Instant.parse("2026-12-07T10:00:00Z"))
        val debit2 = debit1.copy(id = 2, instant = Instant.parse("2026-12-07T14:00:00Z"))
        val credit1 =
            payment("savings", "Savings", "Current", "2026-12-07", "25").copy(id = 3, instant = Instant.parse("2026-12-07T14:00:01Z"))
        val credit2 = credit1.copy(id = 4, instant = Instant.parse("2026-12-07T10:00:01Z"))
        val expected = setOf(setOf(1L, 4L), setOf(2L, 3L))
        assertEquals(expected, match(listOf(debit1, debit2, credit1, credit2)).map { group -> group.map { it.id }.toSet() }.toSet())
    }

    @Test
    fun `shared identifiers connect more than two reports outside the window`() {
        val first = payment("first", "Current", "Shop", "2026-12-01", "-25").copy(identifiers = setOf(TransactionIdentifier("Bank", "1")))
        val second =
            first
                .copy(
                    source = SourceKey("second"),
                    date = "2026-12-09",
                    identifiers = first.identifiers + TransactionIdentifier("Card", "2"),
                )
        val third = first.copy(source = SourceKey("third"), date = "2026-12-15", identifiers = setOf(TransactionIdentifier("Card", "2")))
        assertEquals(setOf(first, second, third), match(listOf(third, first, second)).single().toSet())
    }

    @Test
    fun `different dates match only within both sources coverage`() {
        val a = payment("first", "Current", "Shop", "2026-12-04", "-3")
        val b = payment("second", "Current", "Shop", "2026-12-05", "-3")
        assertEquals(2, match(listOf(a, b)).size)
        val later = payment("first", "Current", "Shop", "2026-12-06", "-8")
        val earlier = payment("second", "Current", "Shop", "2026-12-03", "-4")
        assertEquals(3, match(listOf(a, b, later, earlier)).size)
    }

    @Test
    fun `two files of one strategy read one payment the same way`() {
        val records =
            listOf(
                payment("october", "Card", "Shop", "2008-10-01", "-5"),
                payment("october", "Card", "Tesco", "2008-10-08", "-2.35"),
                payment("november", "Card", "Tesco", "2008-10-06", "-2.35"),
                payment("november", "Card", "Shop", "2008-10-20", "-5"),
            )
        assertEquals(3, match(records).size)
        assertEquals(4, match(records.map { it.copy(strategy = "Card statement") }).size)
        val sameDay =
            listOf(
                payment("october", "Card", "Underground", "2012-08-19", "-20"),
                payment("november", "Card", "Ticket machine", "2012-08-19", "-20"),
                payment("november", "Card", "Underground", "2012-08-19", "-20"),
            )
        assertEquals(2, match(sameDay.map { it.copy(strategy = "Card statement") }).size)
    }

    @Test
    fun `two files of a strategy that set a window list one payment on different days`() {
        val records =
            listOf(
                payment("soon", "Card", "Hotel", "2024-02-23", "-120.00"),
                payment("soon", "Card", "Shop", "2024-03-04", "-5"),
                payment("later", "Card", "Shop", "2024-02-21", "-5"),
                payment("later", "Card", "Hotel", "2024-02-26", "-120.00"),
                payment("later", "Card", "Cafe", "2024-03-05", "-5"),
            ).map { it.copy(strategy = "Card statement", window = 3) }
        assertEquals(4, match(records).size, "only the hotel is one payment, dated again when it was charged")
        assertEquals(5, match(records.map { it.copy(window = null) }).size)
    }

    @Test
    fun `one days repeated authorisations pair between two exports that word them differently`() {
        fun row(
            source: String,
            id: Long,
            time: String,
            amount: String,
            key: String? = null,
        ) = payment(source, "Card", "Shop", "2026-03-02", amount).copy(
            id = id,
            strategy = source,
            description = if (source == "csv" && id in 20L..22L) "Refund reversal" else "Shop",
            instant = Instant.parse("2026-03-02T${time}Z"),
            identifiers = setOfNotNull(key?.let { TransactionIdentifier("Row", it) }),
        )
        val workbook =
            listOf("10:00:00", "10:05:00", "10:10:00").flatMapIndexed { index, time ->
                listOf(
                    row("workbook", index * 2L + 1, time, "40.00", "$time +"),
                    row("workbook", index * 2L + 2, time, "-40.00", "$time -"),
                )
            } + (7L..10L).map { row("workbook", it, "18:00:00", "-40.00", "a") } +
                listOf(row("workbook", 11, "18:00:01", "-40.00", "b"), row("workbook", 12, "18:00:01", "-40.00", "c"))
        val csv =
            (20L..22L).map { row("csv", it, "18:00:01", "-40.00") } + (23L..25L).map { row("csv", it, "18:00:00", "-40.00") } +
                listOf("10:00:00", "10:05:00", "10:10:00").mapIndexed { index, time -> row("csv", 30L + index, time, "40.00") }
        assertEquals(9, match(workbook + csv).size)
    }

    @Test
    fun `two files of one strategy pair before a third source joins them`() {
        fun statement(
            source: String,
            strategy: String,
            shop: String,
        ) = listOf("-30", "-50", "-50", "-30").map { payment(source, "Card", shop, "2020-05-02", it).copy(strategy = strategy) }
        val records =
            statement("first", "Card QIF", "Shop") + statement("second", "Card QIF", "Shop") + statement("pdf", "Card PDF", "Shop ")
        for (input in listOf(records, records.reversed())) {
            val groups = match(input)
            assertEquals(listOf(3, 3, 3, 3), groups.map { it.size })
        }
    }

    @Test
    fun `two reports with conflicting identifiers stay apart`() {
        val a = payment("first", "Current", "Shop", "2026-12-04", "-3").copy(identifiers = setOf(TransactionIdentifier("Bank", "1")))
        val b = a.copy(source = SourceKey("second"), identifiers = setOf(TransactionIdentifier("Bank", "2")))
        assertEquals(2, match(listOf(a, b)).size)
    }

    @Test
    fun `a claim that names a different known account cannot match`() {
        val debit = payment("bank", "Current", "Savings", "2026-12-04", "-25")
        val credit = payment("savings", "Savings", "Other bank", "2026-12-04", "25")
        val other = payment("other", "Other bank", "Shop", "2026-12-04", "-30")
        assertEquals(3, match(listOf(debit, credit, other)).size)
    }

    @Test
    fun `overlapping reports and the receiving account join one event`() {
        val debit = payment("bank", "Current", "Savings", "2026-12-04", "-25")
        val overlap = debit.copy(source = SourceKey("yearly"))
        val credit = payment("savings", "Savings", "Current", "2026-12-04", "25")
        assertEquals(setOf(debit, overlap, credit), match(listOf(credit, debit, overlap)).single().toSet())
    }

    @Test
    fun `three overlapping statements that each list the same two payments give two events`() {
        val statements =
            listOf("first", "second", "third").flatMap { source ->
                (1..2).map { row ->
                    payment(source, "Current", "Shop", "2026-12-04", "-25").let { record ->
                        record.copy(lines = record.lines.map { it.copy(rows = setOf(SourceRow(0, row))) })
                    }
                }
            }
        for (input in listOf(statements, statements.reversed())) {
            val groups = match(input)
            assertEquals(listOf(3, 3), groups.map { it.size })
            assertTrue(groups.all { group -> group.map { it.source }.distinct().size == 3 })
        }
    }

    @Test
    fun `overlapping statements with differently spaced descriptions pair their copies in order`() {
        val statements =
            listOf("first", "second", "third").flatMap { source ->
                (1..2).map { row ->
                    payment(source, "Current", "Shop", "2026-12-04", "-25").let { record ->
                        record.copy(
                            description = if (source == "third") "SHOP  PAYMENT" else "SHOP PAYMENT",
                            lines = record.lines.map { it.copy(rows = setOf(SourceRow(0, row))) },
                        )
                    }
                }
            }
        assertEquals(listOf(3, 3), match(statements).map { it.size })
        assertEquals(listOf(3, 3), match(statements.reversed()).map { it.size })
    }

    @Test
    fun `three overlapping statements that each list two payments of one amount to one account pair each with itself`() {
        val statements =
            listOf("first", "second", "third").flatMap { source ->
                listOf("Cash in", "Cash in at a machine").mapIndexed { row, description ->
                    payment(source, "Current", "Cash", "2026-12-04", "350").let { record ->
                        record.copy(description = description, lines = record.lines.map { it.copy(rows = setOf(SourceRow(0, row))) })
                    }
                }
            }
        for (input in listOf(statements, statements.reversed())) {
            val groups = match(input)
            assertEquals(
                setOf(setOf("Cash in"), setOf("Cash in at a machine")),
                groups.map { group -> group.map { it.description }.toSet() }.toSet(),
            )
            assertEquals(listOf(3, 3), groups.map { it.size })
        }
    }

    @Test
    fun `two overlapping statements pair each of several payments of one amount with the same payer`() {
        val payers = listOf("Ann", "Bob", "Cat")
        val statements =
            listOf("first" to payers, "second" to payers.reversed()).flatMap { [source, order] ->
                order.mapIndexed { row, payer ->
                    payment(source, "Current", payer, "2026-12-04", "7").let { record ->
                        record.copy(lines = record.lines.map { it.copy(rows = setOf(SourceRow(0, row))) })
                    }
                }
            }
        val groups = match(statements)
        assertEquals(payers.map { setOf(it) }.toSet(), groups.map { group -> group.map { it.claim.movement.account }.toSet() }.toSet())
    }

    @Test
    fun `a match uses up both sides`() {
        val first = payment("bank", "Current", "Savings", "2026-12-07", "-25").copy(id = 1)
        val second = payment("bank", "Current", "Savings", "2026-12-08", "-25").copy(id = 2)
        val received =
            Record(
                SourceKey("savings"),
                "2026-12-08",
                "Received",
                listOf(
                    Line(Standing.Own, Movement("Savings", "GBP", BigDecimal("25"))),
                    Line(Standing.Claimed, Movement(UNIDENTIFIED, "GBP", BigDecimal("-25"))),
                ),
                id = 3,
            )
        for (input in listOf(listOf(first, second, received), listOf(received, second, first))) {
            val groups = match(input).map { group -> group.map { it.id }.toSet() }.toSet()
            assertEquals(setOf(setOf(1L), setOf(2L, 3L)), groups)
        }
    }

    @Test
    fun `a card payment claimed in the shop currency matches the shop own line`() {
        val card =
            Record(
                SourceKey("card"),
                "2026-12-07",
                "SHOP USD",
                listOf(
                    Line(Standing.Own, Movement("Card", "GBP", BigDecimal("-80"))),
                    Line(Standing.Claimed, Movement("Shop", "USD", BigDecimal("100"))),
                ),
            )
        val shop =
            Record(
                SourceKey("shop"),
                "2026-12-08",
                "Sale",
                listOf(
                    Line(Standing.Own, Movement("Shop", "USD", BigDecimal("100"))),
                    Line(Standing.Claimed, Movement(UNIDENTIFIED, "USD", BigDecimal("-100"))),
                ),
            )
        assertEquals(1, match(listOf(card, shop)).size)
        assertEquals(1, match(listOf(shop, card)).size)
    }

    private fun payment(
        source: String,
        own: String,
        claim: String,
        date: String,
        amount: String,
    ): Record =
        Record(
            SourceKey(source),
            date,
            "Transfer",
            listOf(
                Line(Standing.Own, Movement(own, "GBP", BigDecimal(amount))),
                Line(Standing.Claimed, Movement(claim, "GBP", -BigDecimal(amount))),
            ),
        )
}
