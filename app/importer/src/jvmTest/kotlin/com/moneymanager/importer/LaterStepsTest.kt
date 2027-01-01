package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.OrderNumber
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.observationmatcher.Decided
import com.moneymanager.observationmatcher.Line
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Named
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.SuggestionKind
import com.moneymanager.observationmatcher.UNIDENTIFIED
import com.moneymanager.observationmatcher.Word
import com.moneymanager.observationmatcher.aloneFits
import com.moneymanager.observationmatcher.match
import com.moneymanager.observationmatcher.matchAll
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class LaterStepsTest {
    @Test
    fun `two claims of one source that add up to the other own line are one payment`() {
        val trip = record("card", 1, own = "Card" to "-21.58", claim = "Uber" to "21.58")
        val topUp = record("card", 2, own = "Card" to "-0.27", claim = "Uber" to "0.27")
        val uber = record("uber", 3, own = "Uber" to "21.85", claim = UNIDENTIFIED to "-21.85")
        for (input in listOf(listOf(trip, topUp, uber), listOf(uber, topUp, trip))) {
            assertEquals(setOf(setOf(1L, 2L, 3L)), ids(match(input)))
        }
    }

    @Test
    fun `more than one set that adds up is a suggestion`() {
        val first = record("card", 1, own = "Card" to "-5", claim = "Shop" to "5")
        val second = record("card", 2, own = "Card" to "-5", claim = "Shop" to "5")
        val third = record("card", 3, own = "Card" to "-5", claim = "Shop" to "5")
        val shop = record("shop", 4, own = "Shop" to "10", claim = UNIDENTIFIED to "-10")
        val matched = matchAll(listOf(first, second, third, shop))
        assertEquals(4, matched.groups.size)
        assertEquals(3, matched.suggestions.count { it.kind == SuggestionKind.LINES_ADD_UP })
    }

    @Test
    fun `fills add up to one trade at the decimals both give`() {
        val fill1 = record("api", 1, own = "Exchange" to "0.123456", claim = "Market" to "-0.123456")
        val fill2 = record("api", 2, own = "Exchange" to "0.2", claim = "Market" to "-0.2")
        val trade = record("csv", 3, own = "Exchange" to "0.3235", claim = "Market" to "-0.3235")
        assertEquals(setOf(setOf(1L, 2L, 3L)), ids(match(listOf(trade, fill2, fill1))))
    }

    @Test
    fun `repeated fills of an order meet the aggregate in a statement without an order id`() {
        val instant = Instant.parse("2026-12-07T10:00:00Z")

        fun trade(
            source: String,
            id: Long,
            sent: String,
            received: String,
        ) = Record(
            SourceKey(source),
            "2026-12-07",
            "Trade",
            listOf(
                Line(Standing.Own, Movement("Exchange", "GBP", BigDecimal(sent)), exchanged = true),
                Line(Standing.Own, Movement("Exchange", "BTC", BigDecimal(received)), exchanged = true),
            ),
            id = id,
            instant = instant,
            strategy = if (source == "csv") "CSV" else "API",
        )
        val fills =
            (1L..7L).flatMap { index ->
                listOf("api-first", "api-second").mapIndexed { copy, source ->
                    trade(source, index + 7L * copy, "-10", "0.01").copy(
                        identifiers = setOf(TransactionIdentifier("fill", index.toString())),
                        fillOf = OrderNumber("order", "one"),
                    )
                }
            }
        val aggregate = trade("csv", 15L, "-70", "0.07")
        assertEquals(setOf((1L..15L).toSet()), ids(match(fills + aggregate)))
    }

    @Test
    fun `records of one strategy never add up to each other`() {
        val first = record("october", 1, own = "Card" to "-1.45", claim = UNIDENTIFIED to "1.45", strategy = "Card statement")
        val second = record("october", 2, own = "Card" to "-0.5", claim = UNIDENTIFIED to "0.5", strategy = "Card statement")
        val target = record("november", 3, own = "Card" to "-1.95", claim = UNIDENTIFIED to "1.95", strategy = "Card statement")
        assertEquals(setOf(setOf(1L), setOf(2L), setOf(3L)), ids(match(listOf(first, second, target))))
        val bank = record("bank", 4, own = "Card" to "-1.95", claim = UNIDENTIFIED to "1.95", strategy = "Bank")
        assertEquals(setOf(setOf(1L, 2L, 4L)), ids(match(listOf(first, second, bank))))
    }

    @Test
    fun `a record two sources list does not add up to another record of one of them`() {
        fun move(
            source: String,
            id: Long,
            amount: String,
        ) = record(source, id, own = "Spot" to "-$amount", claim = "Earn" to amount, asset = "BTC", strategy = source)
        val both = move("export", 1, "0.0005")
        val listed = listOf(move("export", 2, "0.00025"), move("export", 3, "0.00025"))
        val downloaded = listOf(move("api", 4, "0.00025"), move("api", 5, "0.00025"))
        val groups = ids(match(listOf(both) + listed + downloaded))
        assertEquals(3, groups.size)
        assertTrue(setOf(1L) in groups)
    }

    @Test
    fun `amount and time alone join when only one account fits`() {
        val bank = record("bank", 1, own = "Current" to "-1000", claim = "Jo Bloggs" to "1000")
        val savings = record("savings", 2, own = "Savings" to "1000", claim = UNIDENTIFIED to "-1000")
        assertEquals(setOf(setOf(1L, 2L)), ids(match(listOf(savings, bank))))
        val isa = record("isa", 3, own = "ISA" to "1000", claim = UNIDENTIFIED to "-1000")
        val matched = matchAll(listOf(bank, savings, isa))
        assertEquals(setOf(setOf(1L), setOf(2L), setOf(3L)), ids(matched.groups))
        assertEquals(
            setOf(setOf(1L, 2L), setOf(1L, 3L)),
            matched.suggestions
                .filter { it.kind == SuggestionKind.ONE_EVENT }
                .map { suggestion -> suggestion.records.map { it.id }.toSet() }
                .toSet(),
        )
    }

    @Test
    fun `a line that names the account beats one that only has the amount`() {
        val bank = record("bank", 1, own = "Current" to "-5000", claim = "Saver" to "5000")
        val saver = record("saver", 2, own = "Saver" to "5000", claim = "Account 123" to "-5000").claimingOwnAccount()
        val wallet = record("wallet", 3, own = "Wallet" to "-5000", claim = UNIDENTIFIED to "5000")
        for (input in listOf(listOf(bank, saver, wallet), listOf(wallet, saver, bank))) {
            val matched = matchAll(input)
            assertEquals(setOf(setOf(1L, 2L), setOf(3L)), ids(matched.groups))
            assertTrue(matched.suggestions.isEmpty())
        }
    }

    @Test
    fun `a payment that names somebody else is not taken by a line that names its account`() {
        val bank = record("bank", 1, own = "Current" to "-1000", claim = "Exchange" to "1000")
        val saver = record("saver", 2, own = "Saver" to "1000", claim = "Current" to "-1000")
        val wallet = record("wallet", 3, own = "Wallet" to "1000", claim = UNIDENTIFIED to "-1000")
        val matched = matchAll(listOf(bank, saver, wallet))
        assertEquals(setOf(setOf(1L), setOf(2L), setOf(3L)), ids(matched.groups))
        assertTrue(matched.suggestions.all { it.kind == SuggestionKind.ONE_EVENT })
    }

    @Test
    fun `a claim naming another account with a statement refuses amount and time alone`() {
        val bank = record("bank", 1, own = "Current" to "-1000", claim = UNIDENTIFIED to "1000")
        val savings = record("savings", 2, own = "Savings" to "1000", claim = "Other bank" to "-1000")
        val other = record("other", 3, own = "Other bank" to "-7", claim = "Shop" to "7")
        assertEquals(3, match(listOf(bank, savings, other)).size)
    }

    @Test
    fun `amount and time alone prefer the row that names the account at the same time`() {
        val toSomewhere = record("bank", 1, own = "Current" to "-5000", claim = UNIDENTIFIED to "5000")
        val toSaver = record("bank", 2, own = "Current" to "-5000", claim = "Saver" to "5000")
        val saver = record("saver", 3, own = "Saver" to "5000", claim = "An old number" to "-5000")
        for (input in listOf(listOf(toSomewhere, toSaver, saver), listOf(saver, toSaver, toSomewhere))) {
            assertEquals(setOf(setOf(1L), setOf(2L, 3L)), ids(match(input)))
        }
    }

    @Test
    fun `a payment two statements repeat can still be met by amount and time alone`() {
        val bank = record("bank", 1, own = "Current" to "-1000", claim = "Savings Ltd" to "1000")
        val again = record("later bank", 2, own = "Current" to "-1000", claim = "Savings Ltd" to "1000")
        val savings = record("savings", 3, own = "Savings" to "1000", claim = UNIDENTIFIED to "-1000")
        val savingsAgain = record("later savings", 4, own = "Savings" to "1000", claim = UNIDENTIFIED to "-1000")
        val all = listOf(bank, again, savings, savingsAgain)
        for (input in listOf(all, all.reversed())) assertEquals(setOf(setOf(1L, 2L, 3L, 4L)), ids(match(input)))
    }

    @Test
    fun `a fee that came off on the way does not keep amount and time alone from joining`() {
        val sent = record("exchange", 1, own = "Exchange" to "-700", claim = "Current" to "697.50")
        val fee = Line(Standing.Claimed, Movement("Exchange Fees", "GBP", BigDecimal("2.50")), feeOf = 0)
        val withFee = sent.copy(lines = sent.lines + fee)
        val bank = record("bank", 2, own = "Current" to "697.50", claim = "Payments Ltd" to "-697.50")
        assertEquals(setOf(setOf(1L, 2L)), ids(match(listOf(withFee, bank))))
        val nameless =
            withFee
                .copy(
                    lines =
                        withFee.lines.map {
                            if (it.movement.account == "Current") it.copy(movement = it.movement.copy(account = UNIDENTIFIED)) else it
                        },
                )
        assertEquals(setOf(setOf(1L, 2L)), ids(match(listOf(bank, nameless))))
    }

    @Test
    fun `payments to one account do not add up to a payment to another`() {
        for ([account, events] in listOf("Staking" to 3, UNIDENTIFIED to 1)) {
            val parts =
                listOf(
                    record("api", 1, own = "Exchange" to "-10", claim = "Savings" to "10"),
                    record("api", 2, own = "Exchange" to "-20", claim = "Savings" to "20"),
                )
            val sum = record("export", 3, own = "Exchange" to "-30", claim = account to "30")
            assertEquals(events, match(parts + sum).size, account)
        }
    }

    @Test
    fun `an account whose statement never lists an asset says nothing about it`() {
        val bank = record("bank", 1, own = "Current" to "-200", claim = "Wallet" to "200")
        val cash = record("cash", 2, own = "Wallet Cash" to "200", claim = UNIDENTIFIED to "-200")
        val coin = record("wallet", 3, own = "Wallet" to "5", claim = "Rewards" to "-5")
        val coins = coin.copy(lines = coin.lines.map { it.copy(movement = it.movement.copy(asset = "BTC")) })
        assertEquals(setOf(setOf(1L, 2L), setOf(3L)), ids(match(listOf(bank, cash, coins))))
        assertEquals(setOf(setOf(1L), setOf(2L), setOf(3L)), ids(match(listOf(bank, cash, coin))))
        // A bank that calls the wallet's company a person says no more than one that doesn't, as the wallet is ours.
        val named = bank.copy(lines = bank.lines.map { it.copy(namesOwner = it.standing == Standing.Claimed) })
        assertEquals(setOf(setOf(1L, 2L), setOf(3L)), ids(match(listOf(named, cash, coins))))
        assertEquals(setOf(setOf(1L), setOf(2L)), ids(match(listOf(named, cash))))
    }

    @Test
    fun `a person saying where the money went outweighs a payer by the holder's own name`() {
        val bank = record("bank", 1, own = "Saver" to "-200", claim = UNIDENTIFIED to "200")
        val stranger = record("current", 2, own = "Current" to "200", claim = "Jo Bloggs" to "-200").claimingAPerson()
        val current = stranger.claimingOwnAccount()
        val answered = bank.claimSaidToBeCurrent()
        assertEquals(setOf(setOf(1L, 2L)), ids(match(listOf(answered, current))))
        // Before the person said so, nothing tells the two apart from two payments.
        assertEquals(setOf(setOf(1L), setOf(2L)), ids(match(listOf(bank, current))))
        // Nor does it hold for a payer that isn't the holder's, or whose statement we have.
        assertEquals(setOf(setOf(1L), setOf(2L)), ids(match(listOf(answered, stranger))))
        val statement = record("other", 3, own = "Jo Bloggs" to "-5", claim = "Shop" to "5")
        assertEquals(setOf(setOf(1L), setOf(2L), setOf(3L)), ids(match(listOf(answered, current, statement))))
    }

    @Test
    fun `a claim answered with the account a person gave the other side meets it`() {
        val bank = record("bank", 1, own = "Saver" to "-200", claim = "Shop" to "200").claimSaidToBeCurrent()
        val receipt = record("old", 2, own = "Old" to "200", claim = UNIDENTIFIED to "-200").ownSaidToBeCurrent()
        assertTrue(aloneFits(bank, receipt) { _, _ -> true })
    }

    @Test
    fun `an account answer on a later copy matches an existing receipt once`() {
        val bank = record("bank-a", 1, own = "Saver" to "-200", claim = "Holder" to "200")
        val copy = bank.copy(source = SourceKey("bank-b"), id = 2).claimSaidToBeCurrent()
        val receipt =
            record("current", 3, own = "Current" to "200", claim = "Holder" to "-200")
                .claimingAPerson()
                .claimingOwnAccount()
        val unrelated = record("other", 4, own = "Other" to "200", claim = UNIDENTIFIED to "-200")
        assertEquals(setOf(setOf(1L, 2L, 3L), setOf(4L)), ids(match(listOf(bank, copy, receipt, unrelated))))
    }

    @Test
    fun `two halves of an exchange in two files are joined`() {
        val pounds = half("gbp", 1, "GBP", "-10", "2026-12-07T10:00:00Z")
        val euros = half("eur", 2, "EUR", "11.50", "2026-12-07T10:00:02Z")
        val groups = match(listOf(euros, pounds))
        assertEquals(setOf(setOf(1L, 2L)), ids(groups))
        val conclusion = checkTransactions(groups.map(::conclude)).single()
        assertEquals(
            setOf("GBP" to BigDecimal("-10"), "EUR" to BigDecimal("11.50")),
            conclusion.movements.map { it.asset to it.amount }.toSet(),
        )
    }

    @Test
    fun `halves that are too far apart or from another institution stay on Unidentified`() {
        val pounds = half("gbp", 1, "GBP", "-10", "2026-12-07T10:00:00Z")
        assertEquals(2, match(listOf(pounds, half("eur", 2, "EUR", "11.50", "2026-12-07T10:00:06Z"))).size)
        assertEquals(2, match(listOf(pounds, half("eur", 2, "EUR", "11.50", "2026-12-07T10:00:01Z", "Wise"))).size)
    }

    @Test
    fun `several halves that fit are a suggestion`() {
        val pounds = half("gbp", 1, "GBP", "-10", "2026-12-07T10:00:00Z")
        val euros = half("eur", 2, "EUR", "11.50", "2026-12-07T10:00:01Z")
        val dollars = half("usd", 3, "USD", "12.40", "2026-12-07T10:00:02Z")
        val matched = matchAll(listOf(pounds, euros, dollars))
        assertEquals(3, matched.groups.size)
        assertEquals(2, matched.suggestions.count { it.kind == SuggestionKind.EXCHANGE_HALVES })
    }

    @Test
    fun `close amounts and different currencies are suggestions`() {
        val bank = record("bank", 1, own = "Current" to "-101", claim = "Savings" to "101")
        val savings = record("savings", 2, own = "Savings" to "100", claim = UNIDENTIFIED to "-100")
        val fee = matchAll(listOf(bank, savings)).suggestions.single()
        assertEquals(SuggestionKind.ONE_EVENT_WITH_FEE, fee.kind)
        assertEquals(0, BigDecimal("1").compareTo(fee.difference!!))
        val card = record("card", 3, own = "Card" to "-80", claim = "Shop" to "80")
        val shop = record("shop", 4, own = "Shop" to "100", claim = UNIDENTIFIED to "-100", asset = "USD")
        assertEquals(SuggestionKind.TWO_CURRENCIES, matchAll(listOf(card, shop)).suggestions.single().kind)
    }

    @Test
    fun `importing two halves of an exchange gives one transaction`() =
        runTest {
            withInMemoryLedger { database ->
                assertTrue(
                    database
                        .applyRequest(
                            ImportRequest(
                                listOf(halfFile("GBP", "-10", "2026-12-07T10:00:00Z"), halfFile("EUR", "11.50", "2026-12-07T10:00:03Z")),
                                TIME,
                            ),
                        ).changed,
                )
                assertEquals(
                    1,
                    database.read.ledgerQueries
                        .matchedRecords()
                        .awaitAsList()
                        .map { it.transaction_id }
                        .distinct()
                        .size,
                )
                val legs =
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                assertEquals(setOf("GBP" to "-10", "EUR" to "11.5"), legs.map { it.asset to it.amount }.toSet())
                assertTrue(database.suggestions().matches.isEmpty())
            }
        }

    private fun Record.claimingOwnAccount() =
        copy(lines = lines.map { if (it.standing == Standing.Claimed) it.copy(namesOwnAccount = true) else it })

    private fun Record.claimingAPerson() =
        copy(lines = lines.map { if (it.standing == Standing.Claimed) it.copy(namesOwner = true) else it })

    private fun Record.ownSaidToBeCurrent() =
        copy(
            lines =
                lines.map {
                    if (it.standing == Standing.Own) it.copy(accountCorrection = Decided(Named(9, "Current"), Word(1, 1))) else it
                },
        )

    private fun Record.claimSaidToBeCurrent() =
        copy(
            lines =
                lines.map {
                    if (it.standing == Standing.Claimed) it.copy(accountCorrection = Decided(Named(9, "Current"), Word(1, 1))) else it
                },
        )

    private fun ids(groups: List<List<Record>>) = groups.map { group -> group.map { it.id }.toSet() }.toSet()

    private fun record(
        source: String,
        id: Long,
        own: Pair<String, String>,
        claim: Pair<String, String>,
        asset: String = "GBP",
        date: String = "2026-12-07",
        strategy: String? = null,
    ): Record =
        Record(
            SourceKey(source),
            date,
            "Payment",
            listOf(
                Line(Standing.Own, Movement(own.first, asset, BigDecimal(own.second))),
                Line(Standing.Claimed, Movement(claim.first, asset, BigDecimal(claim.second))),
            ),
            id = id,
            strategy = strategy,
        )

    private fun half(
        source: String,
        id: Long,
        asset: String,
        amount: String,
        at: String,
        institution: String = "Revolut",
    ): Record =
        Record(
            SourceKey(source),
            "2026-12-07",
            "Exchanged",
            listOf(
                Line(Standing.Own, Movement("Current", asset, BigDecimal(amount)), exchanged = true),
                Line(Standing.Claimed, Movement(UNIDENTIFIED, asset, -BigDecimal(amount)), exchanged = true),
            ),
            id = id,
            instant = Instant.parse(at),
            institution = institution,
        )

    private fun halfFile(
        currency: String,
        amount: String,
        at: String,
    ): FileBatch {
        val row = SourceRow(0, 1)
        val line =
            ImportLine(
                Standing.Own,
                LineAccount.Reported(AccountRecord(listOf(Fact("Current")), emptyList())),
                AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode(currency)))),
                BigDecimal(amount),
                setOf(row),
                listOf(Place.Cell(0, 1, 0)),
                exchanged = true,
            )
        val record = ImportRecord(EventTime.Exact(Instant.parse(at)), "Exchanged", lines = listOf(line))
        return FileBatch(
            "$currency.csv",
            mapOf(row to listOf(amount)),
            ImportBatch(
                SourceKey(currency),
                producedAt = TIME.time,
                reading = Reading("Revolut", institution = "Revolut"),
                records = listOf(record),
            ),
            amount.encodeToByteArray(),
        )
    }
}
