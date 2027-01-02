package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportSubLine
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.observationmatcher.Line
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.UNIDENTIFIED
import com.moneymanager.observationmatcher.Via
import com.moneymanager.observationmatcher.match
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class LegsTest {
    @Test
    fun `the newest record decides an account and the older one is kept on its leg`() {
        val hold = record("3 May", 1, "Card" to "-50.00", "Hotel" to "50.00", produced = "2026-05-03T00:00:00Z")
        val settled = record("8 May", 2, "Card" to "-47.30", "Hotel" to "47.30", produced = "2026-05-08T00:00:00Z")
        for (input in listOf(listOf(hold, settled), listOf(settled, hold))) {
            val conclusion = conclude(input)
            assertEquals(setOf("Card" to "-47.3", "Hotel" to "47.3"), amounts(conclusion))
            val card = conclusion.legs.single { it.movement.account == "Card" }
            assertEquals(setOf(hold.own.id, settled.own.id), card.lines.map { it.id }.toSet())
        }
    }

    @Test
    fun `records produced at the same moment that disagree are set aside`() {
        val first = record("first", 1, "Card" to "-50.00", "Hotel" to "50.00", produced = "2026-05-08T00:00:00Z")
        val second = record("second", 2, "Card" to "-47.30", "Hotel" to "47.30", produced = "2026-05-08T00:00:00Z")
        assertEquals(RECORDS_DISAGREE, conclude(listOf(first, second)).setAside)
    }

    @Test
    fun `sources that differ only in how they round a fee agree on what is left of the trade`() {
        // 0.0007123 was received before the fee.
        val rounded = charged("rounded", 1, "0.00071057", "0.00000173")
        val exact = charged("exact", 2, "0.00071057266075", "0.00000172733925")
        for (input in listOf(listOf(rounded, exact), listOf(exact, rounded))) {
            val conclusion = conclude(input)
            assertNull(conclusion.setAside)
            assertEquals(
                setOf("Exchange" to "0.00071057266075", "Exchange Fees" to "0.00000172733925", "Exchange" to "-1000"),
                amounts(conclusion),
            )
        }
        val whole = charged("silent", 5, "0.0007123", "0")
        val silent = whole.copy(lines = whole.lines.filter { it.feeOf == null })
        for (input in listOf(listOf(silent, exact), listOf(exact, silent), listOf(silent, rounded, exact))) {
            assertEquals(
                setOf("Exchange" to "0.00071057266075", "Exchange Fees" to "0.00000172733925", "Exchange" to "-1000"),
                amounts(conclude(input)),
                "the stated fee is all that is between them",
            )
        }
        val finer = charged("finer", 3, "0.000710561111", "0.00000173")
        assertEquals(RECORDS_DISAGREE, conclude(listOf(finer, exact)).setAside, "not the same before the fee")
        val dearer = charged("dearer", 4, "0.00071047", "0.00000183")
        assertEquals(RECORDS_DISAGREE, conclude(listOf(dearer, exact)).setAside, "another fee")
    }

    @Test
    fun `two own statements that disagree are set aside whatever their age`() {
        val card = record("card", 1, "Card" to "640.00", "Bank" to "-640.00", produced = "2026-05-01T00:00:00Z")
        val bank = record("bank", 2, "Bank" to "-650.00", "Card" to "650.00", produced = "2026-05-09T00:00:00Z")
        assertEquals(SIDES_DISAGREE, conclude(listOf(card, bank)).setAside)
    }

    @Test
    fun `less arriving than was sent under one identifier is a fee on the sender fee account`() {
        val id = setOf(TransactionIdentifier("Transaction hash", "0xabc"))
        val sent = record("exchange", 1, "Binance" to "-1", "Wallet" to "1", asset = "BTC", identifiers = id)
        val arrived = record("wallet", 2, "Wallet" to "0.9995", "Binance" to "-0.9995", asset = "BTC", identifiers = id)
        val conclusion = conclude(listOf(sent, arrived))
        assertEquals(setOf("Binance" to "-1", "Wallet" to "0.9995", "Binance Fees" to "0.0005"), amounts(conclusion))
        val fee = conclusion.legs.single { it.movement.account == "Binance Fees" }
        assertTrue(fee.lines.isEmpty())
        assertEquals("Worked out: 1 was sent, and 0.9995 arrived", fee.workedOut)
        val chosen =
            conclude(
                listOf(sent.withBinanceKnown(), arrived.withBinanceKnown()),
                mapOf(7L to FeeAccount(9, "Exchange costs")),
            )
        assertEquals(
            9L,
            chosen.legs
                .single { it.workedOut != null }
                .movement.accountId,
        )
    }

    @Test
    fun `more arriving than was sent or no identifier in common assumes nothing`() {
        val id = setOf(TransactionIdentifier("Transaction hash", "0xabc"))
        val sent = record("exchange", 1, "Binance" to "-1", "Wallet" to "1", asset = "BTC", identifiers = id)
        val more = record("wallet", 2, "Wallet" to "1.5", "Binance" to "-1.5", asset = "BTC", identifiers = id)
        assertEquals(SIDES_DISAGREE, conclude(listOf(sent, more)).setAside)
        val unrelated = record("wallet", 2, "Wallet" to "0.9995", "Binance" to "-0.9995", asset = "BTC")
        assertEquals(SIDES_DISAGREE, conclude(listOf(sent.copy(identifiers = emptySet()), unrelated)).setAside)
    }

    @Test
    fun `a payer named in other words is the account whose record names the receiver`() {
        val sent = record("exchange", 1, "Exchange" to "-1010", "Current" to "1000")
        val fee = Line(Standing.Claimed, Movement("Exchange Fees", "GBP", BigDecimal("10")), feeOf = 0, id = 12)
        val bank = record("bank", 2, "Current" to "1000", "Payments Ltd" to "-1000")
        for (exchange in listOf(sent.copy(lines = sent.lines + fee), record("exchange", 1, "Exchange" to "-1000", "Current" to "1000"))) {
            for (input in listOf(listOf(exchange, bank), listOf(bank, exchange))) {
                val conclusion = conclude(input)
                assertEquals(null, conclusion.setAside)
                val left =
                    exchange.own.movement.amount
                        .toString()
                assertEquals(
                    setOf("Current" to "1000", "Exchange" to left, "Exchange Fees" to "10")
                        .filter { left == "-1010" || it.second != "10" }
                        .toSet(),
                    amounts(conclusion),
                )
            }
        }
    }

    @Test
    fun `overlapping files that name an account with no statement all mean the one that received it`() {
        val bank = record("bank", 1, "Current" to "100", UNIDENTIFIED to "-100")
        val exports = (2L..4L).map { record("export $it", it, "Saver" to "-100", "An old number" to "100") }
        for (input in listOf(listOf(bank) + exports, exports.reversed() + bank)) {
            assertEquals(setOf("Current" to "100", "Saver" to "-100"), amounts(conclude(input)))
        }
    }

    @Test
    fun `a claim through other accounts is believed until one speaks for itself`() {
        val card = record("card", 1, "Card" to "-10", "Uber" to "10").throughPayPal()
        assertEquals(
            listOf("Card" to "-10", "PayPal" to "10", "PayPal" to "-10", "Uber" to "10"),
            conclude(listOf(card)).legs.map { it.movement.account to it.movement.amount.toString() },
        )
        val funding = record("paypal", 2, "PayPal" to "10", "Card" to "-10")
        val groups = match(listOf(funding, card))
        assertEquals(1, groups.size)
        val conclusion = conclude(groups.single())
        assertEquals(setOf("Card" to "-10", "PayPal" to "10"), amounts(conclusion))
        val paypal = conclusion.legs.single { it.movement.account == "PayPal" }
        assertEquals(setOf(funding.own.id, card.claim.id), paypal.lines.map { it.id }.toSet())
    }

    @Test
    fun `own lines that add up to another become the line they add up to`() {
        val first = record("api", 1, "Exchange" to "0.1234", "Market" to "-0.1234", asset = "BTC")
        val second = record("api", 2, "Exchange" to "0.2", "Market" to "-0.2", asset = "BTC")
        val exact = record("csv", 3, "Exchange" to "0.3234", "Market" to "-0.3234", asset = "BTC")
        val legs = conclude(listOf(first, second, exact)).legs.filter { it.movement.account == "Exchange" }
        assertEquals(listOf("0.3234"), legs.map { it.movement.amount.toString() })
        assertEquals(3, legs.single().lines.count { it.standing == Standing.Own })
        val rounded = record("csv", 3, "Exchange" to "0.32", "Market" to "-0.32", asset = "BTC")
        val sum = conclude(listOf(first, second, rounded)).legs.single { it.movement.account == "Exchange" }
        assertEquals(0, sum.movement.amount.compareTo(BigDecimal("0.3234")))
    }

    @Test
    fun `half of an exchange waits on Unidentified`() {
        val half =
            Record(
                SourceKey("gbp"),
                "2026-12-07",
                "Exchanged",
                listOf(
                    Line(Standing.Own, Movement("Current", "GBP", BigDecimal("-10")), id = 1, exchanged = true),
                    Line(Standing.Claimed, Movement(UNIDENTIFIED, "GBP", BigDecimal("10")), id = 2, exchanged = true),
                ),
                id = 1,
            )
        val conclusion = conclude(listOf(half))
        assertNull(conclusion.setAside)
        assertEquals(setOf("Current" to "-10", UNIDENTIFIED to "10"), amounts(conclusion))
    }

    @Test
    fun `sub-lines become sub-legs of the leg`() =
        runTest {
            withInMemoryLedger { database ->
                val payslip = file("Payroll", "Bank", "-1000")
                val record = payslip.batch.records.single()
                val parts = listOf(ImportSubLine("Gross pay", BigDecimal("-1200")), ImportSubLine("Income tax", BigDecimal("200")))
                val lines = record.lines.mapIndexed { index, line -> if (index == 0) line.copy(subLines = parts) else line }
                val batch = payslip.batch.copy(records = listOf(record.copy(lines = lines)))
                assertTrue(database.applyRequest(ImportRequest(listOf(payslip.copyWith(batch)), TIME)).changed)
                val transaction =
                    database.read.ledgerQueries
                        .matchedRecords()
                        .awaitAsList()
                        .single()
                        .transaction_id
                val subLegs =
                    database.read.ledgerQueries
                        .subLegs(transaction)
                        .awaitAsList()
                assertEquals(
                    listOf("Gross pay" to "-1200000000000000000000", "Income tax" to "200000000000000000000"),
                    subLegs.map { it.description to it.amount },
                )
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `disagreeing downloads are set aside until a newer one settles them`() =
        runTest {
            withInMemoryLedger { database ->
                val first = download("Card A", "-50.00", TIME.time)
                val second = download("Card B", "-47.30", TIME.time)
                assertTrue(database.applyRequest(ImportRequest(listOf(first, second), TIME)).changed)
                val ledger = database.read.ledgerQueries
                val testLedger = database.testReads.ledgerReadsQueries
                assertEquals(listOf(RECORDS_DISAGREE, RECORDS_DISAGREE), ledger.setAsideRecords().awaitAsList().map { it.reason })
                assertTrue(ledger.matchedRecords().awaitAsList().isEmpty())
                assertTrue(database.integrityProblems().isEmpty())
                val later = download("Card C", "-47.30", Instant.parse("2026-12-02T00:00:00Z"))
                assertTrue(database.applyRequest(ImportRequest(listOf(later), TIME)).changed)
                assertTrue(ledger.setAsideRecords().awaitAsList().isEmpty())
                assertEquals(
                    setOf("Card" to "-47.3", "Hotel" to "47.3"),
                    testLedger
                        .allLegs()
                        .awaitAsList()
                        .map { it.account to it.amount }
                        .toSet(),
                )
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `two rows of one account that cancel out are no transaction`() {
        fun row(
            id: Long,
            amount: String,
        ) = record("savings", id, own = "Savings" to amount, claim = UNIDENTIFIED to "0").let { it.copy(lines = it.lines.take(1)) }

        val conclusion = conclude(listOf(row(1, "-50"), row(2, "50")))

        assertEquals(SIDES_DISAGREE, conclusion.setAside)
        assertEquals(emptyList(), conclusion.legs)
        assertEquals(emptyList(), conclusion.unbalanced)
    }

    private fun download(
        source: String,
        amount: String,
        produced: Instant,
    ): FileBatch {
        val input = file("Card", "Hotel", amount)
        val record =
            input.batch.records
                .single()
                .copy(identifiers = setOf(TransactionIdentifier("Bank id", "hold-1")))
        return input.copyWith(input.batch.copy(source = SourceKey(source), producedAt = produced, records = listOf(record)), source)
    }

    private fun FileBatch.copyWith(
        batch: ImportBatch,
        name: String = fileName,
    ): FileBatch = FileBatch("$name.csv", rows, batch, original + name.encodeToByteArray())

    private fun amounts(conclusion: Conclusion): Set<Pair<String, String>> =
        conclusion.legs.map { it.movement.account to it.movement.amount.toString() }.toSet()

    private fun Record.throughPayPal(): Record =
        copy(lines = lines.map { if (it.standing == Standing.Claimed) it.copy(through = listOf(Via(null, "PayPal"))) else it })

    /** Both records recognised Binance as the same account. */
    private fun Record.withBinanceKnown(): Record =
        copy(lines = lines.map { if (it.movement.account == "Binance") it.copy(movement = it.movement.copy(accountId = 7)) else it })

    /** A sale whose fee was taken from what it gave. */
    private fun charged(
        source: String,
        id: Long,
        left: String,
        fee: String,
    ): Record {
        val whole = record(source, id, "Exchange" to left, "Exchange Fees" to fee, asset = "BTC")
        return whole.copy(
            lines =
                whole.lines.map { line ->
                    if (line.standing == Standing.Own) {
                        line.copy(exchanged = true)
                    } else {
                        line.copy(feeOf = 0)
                    }
                } + Line(Standing.Own, Movement("Exchange", "CRO", BigDecimal("-1000")), id = id * 10 + 2, exchanged = true),
        )
    }

    private fun record(
        source: String,
        id: Long,
        own: Pair<String, String>,
        claim: Pair<String, String>,
        asset: String = "GBP",
        produced: String = "2026-12-07T00:00:00Z",
        identifiers: Set<TransactionIdentifier> = emptySet(),
    ): Record =
        Record(
            SourceKey(source),
            "2026-12-07",
            "Payment",
            listOf(
                Line(Standing.Own, Movement(own.first, asset, BigDecimal(own.second)), id = id * 10),
                Line(Standing.Claimed, Movement(claim.first, asset, BigDecimal(claim.second)), id = id * 10 + 1),
            ),
            id = id,
            identifiers = identifiers,
            producedAt = Instant.parse(produced),
        )
}
