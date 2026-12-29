package com.moneymanager.presenter.transactions

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.Ledger
import com.moneymanager.database.integrityProblems
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.query.TransactionQueries
import com.moneymanager.test.database.PAID_TIME
import com.moneymanager.test.database.PaidFile
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val BANK = "Everyday"
private const val CARD = "Card"

class JoiningTest {
    private class World(
        ledger: Ledger,
    ) {
        val database = ledger.database
        private var later = PAID_TIME.time.toEpochMilliseconds()
        val joining = Joining(ledger, { Instant.fromEpochMilliseconds(++later).onTestDevice() }, Dispatchers.Unconfined)

        suspend fun import(vararg files: PaidFile) {
            val report = database.applyRequest(ImportRequest(files.map { it.batch() }, PAID_TIME))
            assertEquals(RequestStatus.SAVED, report.status, report.problems.joinToString())
        }

        /** The transaction that is described so. */
        suspend fun of(description: String): Long =
            TransactionQueries(database)
                .page(limit = 10)
                .rows
                .single { it.description == description }
                .id

        suspend fun legs(): Set<Pair<String, String>> =
            database.testReads.ledgerReadsQueries
                .allLegs()
                .awaitAsList()
                .map { it.account to BigDecimal(it.amount).toString() }
                .toSet()

        suspend fun transactions(): Int =
            database.read.ledgerQueries
                .matchedRecords()
                .awaitAsList()
                .map { it.transaction_id }
                .distinct()
                .size

        suspend fun join(
            first: Long,
            second: Long,
            answer: (JoinComparison) -> Difference?,
        ): List<String> {
            val comparison = assertNotNull(joining.compare(first, second))
            val outcome = joining.ask(first, second, answer(comparison))
            val asked = assertIs<SaveOutcome.Asks<Preview>>(outcome, outcome.toString())
            assertIs<SaveOutcome.Saved<Preview>>(asked.confirm())
            assertEquals(emptyList(), database.integrityProblems())
            return asked.preview.lines
        }
    }

    private fun joiningWorld(block: suspend World.() -> Unit) =
        runTest {
            withTestLedger { World(it).block() }
        }

    /** The bank says it sent 650.00 to the card, and the card says that 640.00 arrived, three days earlier. */
    private suspend fun World.cardBill() {
        import(
            PaidFile(BANK, "-650", "CARD PAYMENT", other = CARD, date = LocalDate(2026, 12, 5)),
            PaidFile(CARD, "640", "PAYMENT RECEIVED", date = LocalDate(2026, 12, 2)),
        )
        assertEquals(2, transactions())
    }

    @Test
    fun `the card bill is offered and compared and joined with a fee`() =
        joiningWorld {
            cardBill()
            val bank = of("CARD PAYMENT")
            val card = of("PAYMENT RECEIVED")

            val choice = joining.choices(bank).single { it.side.transaction == card }
            assertEquals("3 days earlier, 10 less, looks like the same payment", choice.note)

            val comparison = assertNotNull(joining.compare(bank, card))
            assertEquals("3 days apart", comparison.datesApart)
            assertEquals("10 apart", comparison.amountsApart)
            assertEquals("The amounts have to agree. What happened to the 10?", comparison.question)
            assertEquals("nothing said", comparison.second.otherSide)
            assertEquals(
                listOf("It was a fee, paid by $BANK", "$BANK.csv is wrong: it was 640", "$CARD.csv is wrong: it was 650"),
                comparison.answers.map { it.words },
            )
            assertTrue(!comparison.ready(null))

            val said = join(bank, card) { it.answers[0] }
            assertEquals("These will be one payment.", said.first())
            assertEquals(1, transactions())
            assertEquals(setOf(BANK to "-650", CARD to "640", "$BANK Fees" to "10"), legs())
        }

    @Test
    fun `either statement can be called wrong`() =
        joiningWorld {
            cardBill()
            join(of("CARD PAYMENT"), of("PAYMENT RECEIVED")) { it.answers[1] }
            assertEquals(setOf(BANK to "-640", CARD to "640"), legs())
        }

    @Test
    fun `the card statement can be called wrong`() =
        joiningWorld {
            cardBill()
            join(of("CARD PAYMENT"), of("PAYMENT RECEIVED")) { it.answers[2] }
            assertEquals(setOf(BANK to "-650", CARD to "650"), legs())
        }

    @Test
    fun `payments that agree are joined without a question`() =
        joiningWorld {
            import(PaidFile(BANK, "-50", "TESCO", other = "Tesco"), PaidFile(CARD, "50", "REFUND", other = "Shop"))
            val bank = of("TESCO")
            val card = of("REFUND")
            assertEquals("Same day, same amount", joining.choices(bank).single { it.side.transaction == card }.note)
            val comparison = assertNotNull(joining.compare(bank, card))
            assertNull(comparison.question)
            assertTrue(comparison.ready(null))
            join(bank, card) { null }
            assertEquals(1, transactions())
        }

    @Test
    fun `two currencies are joined as an exchange`() =
        joiningWorld {
            import(PaidFile(BANK, "-80", "To dollars", other = CARD), PaidFile(CARD, "100", "From pounds", other = BANK, code = "USD"))
            val bank = of("To dollars")
            val card = of("From pounds")
            val comparison = assertNotNull(joining.compare(bank, card))
            assertEquals("Was 80 GBP changed into 100 USD?", comparison.question)
            join(bank, card) { it.answers.single() }
            assertEquals(1, transactions())
            assertEquals(setOf(BANK to "-80", CARD to "100"), legs())
        }

    @Test
    fun `saying again that two are one takes back that they were not`() =
        joiningWorld {
            import(PaidFile(BANK, "-50", "TESCO", other = "Tesco"), PaidFile(CARD, "50", "REFUND", other = "Shop"))
            val bank = of("TESCO")
            val card = of("REFUND")
            val records = listOf(assertNotNull(joining.recordOf(bank)), assertNotNull(joining.recordOf(card)))
            database.applyRequest(
                ImportRequest(time = PAID_TIME, decisions = listOf(RequestDecision.SameEvent(records[0], records[1], false))),
            )
            val comparison = assertNotNull(joining.compare(bank, card))
            assertEquals(listOf("You said before that they aren't one payment. That is taken back."), comparison.remarks)
            join(bank, card) { null }
            assertEquals(1, transactions())
        }

    @Test
    fun `a payment that did not happen is not joined`() =
        joiningWorld {
            cardBill()
            val bank = of("CARD PAYMENT")
            val card = of("PAYMENT RECEIVED")
            val record = assertNotNull(joining.recordOf(card))
            database.applyRequest(ImportRequest(time = PAID_TIME, decisions = listOf(RequestDecision.Void(record, "Twice"))))
            val comparison = assertNotNull(joining.compare(bank, of("PAYMENT RECEIVED")))
            assertEquals("A payment that didn't happen can't be joined", comparison.cannot)
            assertNull(comparison.question)
            assertIs<SaveOutcome.Refused>(joining.ask(bank, card, null))
        }
}
