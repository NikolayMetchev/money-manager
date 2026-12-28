package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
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
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.observationmatcher.plain
import com.moneymanager.reconciliation.ComparedLeg
import com.moneymanager.reconciliation.PairedBy
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class ComparisonsTest {
    @Test
    fun `a comparison makes no transactions and is compared with ours through accounts of the same name`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, CAFE)), TIME)).requireSaved()
            assertEquals(2, database.transactionCount())
            assertEquals(BigDecimal("-107"), database.monzoBalance())

            val report = database.compare(KOINLY)
            assertEquals(listOf("External"), report.unlinked)
            val pair = report.compared.pairs.single()
            assertTrue(pair.agrees)
            assertEquals(BigDecimal("-100"), pair.theirs.single().amount)
            assertEquals(listOf(BigDecimal("-40")), report.compared.onlyTheirs.map { it.amount })
            assertEquals(listOf(BigDecimal("-7")), report.compared.onlyOurs.map { it.amount })
        }

    @Test
    fun `the newest source decides each moment it covers and the report says what stops counting`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, SPAM, CAFE)), TIME)).requireSaved()
            assertEquals(
                listOf(BigDecimal("-5"), BigDecimal("-40")),
                database
                    .compare(KOINLY)
                    .compared.onlyTheirs
                    .map { it.amount },
            )

            val spam = database.oldRecord(SPAM)
            val report = database.applyRequest(ImportRequest(listOf(koinly("new", PRODUCED + 1.hours, CARD, CAFE)), TIME)).requireSaved()
            assertEquals(listOf(spam), report.comparisonRecordsHidden)
            assertEquals(
                listOf(BigDecimal("-40")),
                database
                    .compare(KOINLY)
                    .compared.onlyTheirs
                    .map { it.amount },
            )

            // Removing the newer source brings the older one back.
            database.applyRequest(ImportRequest(time = TIME, sourceChanges = mapOf(SourceKey("new") to SourceChange.REMOVE))).requireSaved()
            assertEquals(
                2,
                database
                    .compare(KOINLY)
                    .compared.onlyTheirs.size,
            )
        }

    @Test
    fun `an adopted event counts as claims and a newer export of it keeps the adoption`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, CAFE)), TIME)).requireSaved()
            val cafe = database.oldRecord(CAFE)
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(RequestDecision.Adopt(cafe)))).requireSaved()
            assertEquals(3, database.transactionCount())
            assertEquals(BigDecimal("-147"), database.monzoBalance())
            assertTrue(
                database
                    .compare(KOINLY)
                    .compared.onlyTheirs
                    .isEmpty(),
            )

            database.applyRequest(ImportRequest(listOf(koinly("new", PRODUCED + 1.hours, CARD, CAFE)), TIME)).requireSaved()
            assertEquals(3, database.transactionCount())
            assertEquals(BigDecimal("-147"), database.monzoBalance())

            // A newer export without it takes it away.
            database.applyRequest(ImportRequest(listOf(koinly("newest", PRODUCED + 2.hours, CARD, LATE)), TIME)).requireSaved()
            assertEquals(2, database.transactionCount())
            assertEquals(BigDecimal("-107"), database.monzoBalance())
        }

    @Test
    fun `carried decisions use the first eligible visible record whether by identifier or by movement`() {
        val identifier = TransactionIdentifier("Reference", "one")
        val older = ComparisonRecord(1, 1, PRODUCED, CARD.time - 1.days, setOf(identifier), emptyList())
        val hidden = ComparisonRecord(2, 2, PRODUCED + 1.hours, CARD.time, setOf(identifier), emptyList())
        val sameMovement = ComparisonRecord(3, 3, PRODUCED + 2.hours, CARD.time, emptySet(), emptyList())
        val sameIdentifier = ComparisonRecord(4, 4, PRODUCED + 3.hours, CARD.time + 1.days, setOf(identifier), emptyList())

        val byMovement = newestWins(listOf(older, hidden, sameMovement, sameIdentifier))
        assertEquals(listOf(older, sameMovement, sameIdentifier), byMovement.first)
        assertEquals(mapOf(3L to listOf(2L)), byMovement.second)
        val byIdentifier = newestWins(listOf(older, hidden, sameIdentifier, sameMovement))
        assertEquals(listOf(older, sameIdentifier, sameMovement), byIdentifier.first)
        assertEquals(mapOf(4L to listOf(2L)), byIdentifier.second)
    }

    @Test
    fun `a trade inside one account is compared on every line`() =
        ledger { database ->
            val ours = trades("binance", null, trade(START, "Both"), trade(START + 2.days, "Ours", bought = "300"))
            val theirs =
                trades("old", KOINLY, trade(START, "Both"), trade(START + 1.days, "Theirs", sold = "-3"), trade(START + 4.days, "Last"))
            database.applyRequest(ImportRequest(listOf(ours, theirs), TIME)).requireSaved()

            val compared = database.compare(KOINLY).compared
            assertEquals(listOf(listOf("-2"), listOf("100")), compared.pairs.map { pair -> pair.theirs.amounts() })
            assertTrue(compared.pairs.all { it.agrees })
            assertEquals(listOf("-3", "100", "-2", "100"), compared.onlyTheirs.amounts())
            assertEquals(listOf("-2", "300"), compared.onlyOurs.amounts())
        }

    @Test
    fun `a trade keeps its lines when its fee is in an asset it gives or receives`() =
        ledger { database ->
            // Ours states what left and arrived after the fee, and theirs the fee by itself: against the credit it has the other sign.
            val ours =
                trades(
                    "binance",
                    null,
                    trade(START, "Fee in the asset given", sold = "-2.01"),
                    trade(START + 2.days, "Fee in the asset received", bought = "299"),
                )
            val theirs =
                trades(
                    "old",
                    KOINLY,
                    trade(START, "Fee in the asset given") + fee(BTC, "0.01"),
                    trade(START + 2.days, "Fee in the asset received", bought = "300") + fee(GBP, "1"),
                    trade(START + 4.days, "Only theirs", bought = "50") + fee(GBP, "3"),
                )
            database.applyRequest(ImportRequest(listOf(ours, theirs), TIME)).requireSaved()

            val compared = database.compare(KOINLY).compared
            assertEquals(
                setOf(
                    listOf("-2", "-0.01") to listOf("-2.01"),
                    listOf("100") to listOf("100"),
                    listOf("-2") to listOf("-2"),
                    listOf("300", "-1") to listOf("299"),
                ),
                compared.pairs.mapTo(mutableSetOf()) { it.theirs.amounts() to it.ours.amounts() },
            )
            assertEquals(listOf("-2", "50", "-3"), compared.onlyTheirs.amounts())
            assertEquals(emptyList(), compared.onlyOurs)
        }

    @Test
    fun `a transfer within one group is left out and its fee in another asset is not`() =
        ledger { database ->
            val moved = Movements(START + 1.days, "To Earn", listOf(Side("Binance", BTC, "-1"), Side("Binance Earn", BTC, "1")))
            val ours = trades("binance", null, trade(START, "First"), moved, trade(START + 2.days, "Last"))
            val theirs = trades("old", KOINLY, trade(START, "First"), moved + fee(GBP, "4"), trade(START + 2.days, "Last"))
            database.applyRequest(ImportRequest(listOf(ours, theirs), TIME)).requireSaved()
            val links =
                listOf("Binance", "Binance Earn").map {
                    RequestDecision.LinkComparisonAccount(KOINLY, "Binance", AnswerAccount.Known(database.account(it)))
                }
            database.applyRequest(ImportRequest(time = TIME, decisions = links)).requireSaved()

            val compared = database.compare(KOINLY).compared
            assertEquals(4, compared.pairs.size)
            assertEquals(listOf("-4"), compared.onlyTheirs.amounts())
            assertEquals(emptyList(), compared.onlyOurs)
        }

    @Test
    fun `an adopted trade counts with its fee and then agrees with itself`() =
        ledger { database ->
            val missing = trade(START + 1.days, "Theirs", sold = "-3") + fee(BTC, "0.01")
            val ours = trades("binance", null, trade(START, "Both"))
            val theirs = trades("old", KOINLY, trade(START, "Both"), missing)
            database.applyRequest(ImportRequest(listOf(ours, theirs), TIME)).requireSaved()
            assertEquals(
                listOf("-3", "100", "-0.01"),
                database
                    .compare(KOINLY)
                    .compared.onlyTheirs
                    .amounts(),
            )

            val adopt = RequestDecision.Adopt(database.recordOf("old", "Theirs"))
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(adopt))).requireSaved()
            assertEquals(2, database.transactionCount())
            assertEquals(BigDecimal("-5.01"), database.balance("Binance", "BTC"))
            assertEquals(BigDecimal("200"), database.balance("Binance", "GBP"))
            val compared = database.compare(KOINLY).compared
            assertEquals(emptyList(), compared.onlyTheirs)
            assertEquals(emptyList(), compared.onlyOurs)
            assertTrue(compared.pairs.all { it.agrees })
        }

    @Test
    fun `a person links accounts or says they are none of ours`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, CAFE)), TIME)).requireSaved()
            val shop = database.shop()
            val link = RequestDecision.LinkComparisonAccount(KOINLY, "External", AnswerAccount.Known(shop))
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(link))).requireSaved()
            val linked = database.compare(KOINLY)
            assertEquals(emptyList(), linked.unlinked)
            assertEquals(2, linked.compared.pairs.size)

            val none = RequestDecision.NoComparisonAccount(KOINLY, "Monzo")
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(none))).requireSaved()
            val refused = database.compare(KOINLY)
            assertEquals(emptyList(), refused.unlinked)
            assertEquals(1, refused.compared.pairs.size)
            assertEquals(listOf(BigDecimal("40")), refused.compared.onlyTheirs.map { it.amount })
        }

    @Test
    fun `a person ignores one of theirs or says it agrees with one of ours`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, CAFE)), TIME)).requireSaved()
            val cafe = database.oldRecord(CAFE)
            val agree = RequestDecision.SameEvent(cafe, database.bankRecord(SNACK), same = true)
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(agree))).requireSaved()
            assertEquals(2, database.transactionCount())
            val agreed = database.compare(KOINLY).compared
            assertEquals(2, agreed.pairs.count { it.agrees })
            assertEquals(emptyList(), agreed.onlyTheirs)

            val void = RequestDecision.Void(cafe, "Not ours")
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(void))).requireSaved()
            val ignored = database.compare(KOINLY)
            assertEquals(listOf(cafe), ignored.ignored.map { it.record })
            // Ours is compared only within the moments their counted records cover, so the snack is no longer listed.
            assertEquals(1, ignored.compared.pairs.size)
            assertEquals(emptyList(), ignored.compared.onlyOurs)
        }

    @Test
    fun `a comparison names nothing of ours and is told apart from our own files`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(koinly("old", PRODUCED, CAFE)), TIME)).requireSaved()
            assertEquals(
                emptyList(),
                database.read.entitiesQueries
                    .entitiesOfKind("ACCOUNT")
                    .awaitAsList(),
            )
            val blank =
                koinly("blank", PRODUCED, CAFE).let { FileBatch(it.fileName, it.rows, it.batch.copy(comparison = " "), it.original) }
            assertEquals(listOf("A comparison needs a name"), database.applyRequest(ImportRequest(listOf(blank), TIME)).problems)
            assertEquals(
                listOf("No comparison Accointing"),
                runCatching { database.compare("Accointing") }.exceptionOrNull()?.message.let(::listOf),
            )
        }

    @Test
    fun `one event of theirs that agrees with several of ours is one pair`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, CAFE)), TIME)).requireSaved()
            val cafe = database.oldRecord(CAFE)
            val both = listOf(CARD, SNACK).map { RequestDecision.SameEvent(cafe, database.bankRecord(it), same = true) }
            database.applyRequest(ImportRequest(time = TIME, decisions = both)).requireSaved()

            val compared = database.compare(KOINLY).compared
            val pair = compared.pairs.single()
            assertEquals(listOf("-40"), pair.theirs.amounts())
            assertEquals(listOf("-100", "-7"), pair.ours.amounts().sorted())
            val by = pair.by
            assertTrue(by is PairedBy.Person && by.decisions.size == 2)
            assertEquals(emptyList(), compared.onlyOurs)

            // Withdrawing all of them takes the pair apart again.
            val withdrawn = by.decisions.map { RequestDecision.Withdraw(it) }
            database.applyRequest(ImportRequest(time = TIME, decisions = withdrawn)).requireSaved()
            assertEquals(
                listOf("-40"),
                database
                    .compare(KOINLY)
                    .compared.onlyTheirs
                    .amounts(),
            )
        }

    @Test
    fun `several events of theirs that agree with one of ours are one pair also through an older copy`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CAFE, SPAM, LATE)), TIME)).requireSaved()
            val shop = database.bankRecord(CARD)
            val agreed = listOf(CAFE, SPAM).map { RequestDecision.SameEvent(database.oldRecord(it), shop, same = true) }
            database.applyRequest(ImportRequest(time = TIME, decisions = agreed)).requireSaved()
            database.applyRequest(ImportRequest(listOf(koinly("new", PRODUCED + 1.hours, CAFE, SPAM, LATE)), TIME)).requireSaved()

            val pair =
                database
                    .compare(KOINLY)
                    .compared.pairs
                    .single { it.by is PairedBy.Person }
            assertEquals(listOf("-40", "-5"), pair.theirs.amounts().sorted())
            assertEquals(listOf("-100"), pair.ours.amounts())
            assertEquals(
                setOf(database.recordOf("new", "Spam"), database.recordOf("new", "Cafe")),
                pair.theirs.mapTo(mutableSetOf()) { it.movement },
            )
        }

    @Test
    fun `the report says how each pair was found and what was not compared`() =
        ledger { database ->
            val rounded = Event(START + 1.days + 2.hours, "Rounded", "Monzo", "-40.0001", "External")
            val near = Event(START + 2.hours + 1.hours, "Snack", "Monzo", "-7", "External")
            val precise = Event(START + 1.days, "Cafe", "Monzo", "-40.00012", "External")
            val ours = file("bank", null, PRODUCED, listOf(CARD.paidToShop(), SNACK, precise.paidToShop()))
            database.applyRequest(ImportRequest(listOf(ours, koinly("old", PRODUCED, CARD, near, rounded)), TIME)).requireSaved()

            val report = database.compare(KOINLY)
            assertEquals(
                setOf(PairedBy.SameSecond, PairedBy.OtherTime, PairedBy.FewerDecimals(4)),
                report.compared.pairs.mapTo(mutableSetOf()) { it.by },
            )
            assertEquals(listOf(true, false, false), report.compared.pairs.map { it.agrees })
            assertTrue(report.compared.pairs.none { it.countedFromTheirs })
            assertEquals(listOf<String?>("External"), report.notCompared.map { it.account }.distinct())
            assertTrue(report.notCompared.all { it.reason == NotComparedReason.NOT_LINKED })
            assertEquals(START..rounded.time, report.covered)
            assertEquals(1, report.sources.size)
            assertEquals(listOf(ComparisonLink("Monzo", database.account("Monzo"), emptySet())), report.links)
        }

    @Test
    fun `the report gives every decision with what it is about`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, SPAM, CAFE)), TIME)).requireSaved()
            val cafe = database.oldRecord(CAFE)
            val spam = database.oldRecord(SPAM)
            val decisions =
                listOf(
                    RequestDecision.NoComparisonAccount(KOINLY, "External"),
                    RequestDecision.LinkComparisonAccount(KOINLY, "Monzo", AnswerAccount.Known(database.account("Monzo"))),
                    RequestDecision.Void(spam, "Ignored"),
                    RequestDecision.SameEvent(cafe, database.bankRecord(SNACK), same = false),
                    RequestDecision.Adopt(cafe),
                )
            database.applyRequest(ImportRequest(time = TIME, decisions = decisions)).requireSaved()

            val report = database.compare(KOINLY)
            assertEquals(
                1,
                report.links
                    .single()
                    .decisions.size,
            )
            assertEquals("External", report.noneOfOurs.single().name)
            assertEquals(spam, report.ignored.single().record)
            assertEquals(
                1,
                report.ignored
                    .single()
                    .decisions.size,
            )
            assertEquals(null, report.ignored.single().sourceReason)
            assertEquals(cafe, report.notTheSame.single().record)
            assertEquals(cafe, report.adopted.single().record)
            assertTrue(report.notCompared.all { it.reason == NotComparedReason.NONE_OF_OURS })
            assertEquals(
                listOf("-40"),
                report.compared.pairs
                    .single { it.countedFromTheirs }
                    .theirs
                    .amounts(),
            )
        }

    @Test
    fun `what only compares matches nothing again unless something was counted`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, SPAM, CAFE)), TIME)).requireSaved()
            val cafe = database.oldRecord(CAFE)
            val spam = database.oldRecord(SPAM)
            val snack = database.bankRecord(SNACK)
            val monzo = AnswerAccount.Known(database.account("Monzo"))
            val onlyCompares =
                listOf(
                    RequestDecision.Void(spam, "Ignored"),
                    RequestDecision.SameEvent(cafe, snack, same = false),
                    RequestDecision.LinkComparisonAccount(KOINLY, "External", monzo),
                    RequestDecision.NoComparisonAccount(KOINLY, "External"),
                )
            assertEquals(onlyCompares.map { false }, onlyCompares.map { database.canChangeMatches(it) })
            assertTrue(database.canChangeMatches(RequestDecision.Void(snack, "Not ours")))
            assertTrue(database.canChangeMatches(RequestDecision.Adopt(cafe)))
            val new = RequestDecision.LinkComparisonAccount(KOINLY, "External", AnswerAccount.New("External"))
            assertTrue(database.canChangeMatches(new))

            database.applyRequest(ImportRequest(time = TIME, decisions = onlyCompares)).requireSaved()
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(RequestDecision.Adopt(cafe)))).requireSaved()
            // Something is counted now, so what is said about it, and about the accounts, can move a transaction.
            assertTrue(database.canChangeMatches(RequestDecision.Void(cafe, "Ignored")))
            assertTrue(database.canChangeMatches(RequestDecision.NoComparisonAccount(KOINLY, "Monzo")))
            assertTrue(!database.canChangeMatches(RequestDecision.Void(spam, "Ignored")))

            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(RequestDecision.Void(cafe, "Ignored")))).requireSaved()
            assertEquals("Ignored", database.whyNotCounted(cafe))
        }

    @Test
    fun `ignoring and counting in one request are both worked out`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, SPAM, CAFE)), TIME)).requireSaved()
            val decisions =
                listOf(
                    RequestDecision.Adopt(database.oldRecord(CAFE)),
                    RequestDecision.Void(database.oldRecord(SPAM), "Ignored"),
                    RequestDecision.Adopt(database.oldRecord(CARD)),
                    RequestDecision.Void(database.oldRecord(CAFE), "Ignored"),
                )
            val before = database.changes().size
            database.applyRequest(ImportRequest(time = TIME, decisions = decisions)).requireSaved()
            assertEquals(before + 1, database.changes().size)
            assertEquals("Ignored", database.whyNotCounted(database.oldRecord(CAFE)))
        }

    @Test
    fun `an account that is named to link theirs goes again with the undo`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, CAFE)), TIME)).requireSaved()
            val link = RequestDecision.LinkComparisonAccount(KOINLY, "External", AnswerAccount.New("External"))
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(link))).requireSaved()
            assertEquals(
                database.account("External"),
                database
                    .compare(KOINLY)
                    .links
                    .single { it.name == "External" }
                    .account,
            )

            val change = database.changes().last()
            database.applyRequest(database.undoRequest(change, TIME)).requireSaved()
            assertEquals(
                listOf(database.account("External")),
                database.read.entitiesQueries
                    .removedOnlyAccounts()
                    .awaitAsList(),
            )
            assertEquals(listOf("External"), database.compare(KOINLY).unlinked)

            val undo = assertIs<UndoPlan.Possible>(database.planUndo(database.changes().last(), TIME))
            assertEquals(emptyList(), undo.left)
            database.applyRequest(undo.request).requireSaved()
            assertEquals(emptyList(), database.compare(KOINLY).unlinked)
        }

    @Test
    fun `what only compares is planned and undone and done again like any decision`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, SPAM, CAFE)), TIME)).requireSaved()
            val monzo = database.account("Monzo")
            val spam = database.oldRecord(SPAM)
            val decisions =
                listOf(
                    RequestDecision.Void(spam, "Ignored"),
                    RequestDecision.SameEvent(database.oldRecord(CAFE), database.bankRecord(SNACK), same = false),
                    RequestDecision.LinkComparisonAccount(KOINLY, "External", AnswerAccount.Known(monzo)),
                )
            database.applyRequest(ImportRequest(time = TIME, decisions = decisions)).requireSaved()
            val decided = database.compare(KOINLY)

            val undo = assertIs<UndoPlan.Possible>(database.planUndo(database.changes().last(), TIME))
            assertEquals(emptyList(), undo.left)
            database.applyRequest(undo.request).requireSaved()
            assertEquals(emptyList(), database.compare(KOINLY).ignored)
            assertEquals(listOf("External"), database.compare(KOINLY).unlinked)

            val redo = database.undoRequest(database.changes().last(), TIME)
            assertEquals(redo.decisions.map { false }, redo.decisions.map { database.canChangeMatches(it) })
            database.applyRequest(redo).requireSaved()
            val again = database.compare(KOINLY)
            assertEquals(decided.ignored.map { it.record }, again.ignored.map { it.record })
            assertEquals(decided.notTheSame.map { it.record }, again.notTheSame.map { it.record })
            assertEquals(emptyList(), again.unlinked)
        }

    @Test
    fun `a link and saying none of ours replace each other and two links do not`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(bank(), koinly("old", PRODUCED, CARD, CAFE)), TIME)).requireSaved()

            suspend fun decide(decision: RequestDecision): Long {
                database.applyRequest(ImportRequest(time = TIME, decisions = listOf(decision))).requireSaved()
                return database.changes().last()
            }
            val other = database.createEntity(EntityKind.ACCOUNT, "Cash", TIME)
            val monzo = AnswerAccount.Known(database.account("Monzo"))
            val first = decide(RequestDecision.LinkComparisonAccount(KOINLY, "External", monzo))
            val second = decide(RequestDecision.LinkComparisonAccount(KOINLY, "External", AnswerAccount.Known(other)))
            assertIs<UndoPlan.Possible>(database.planUndo(first, TIME))
            val none = decide(RequestDecision.NoComparisonAccount(KOINLY, "External"))
            assertEquals(UndoRefusal.NOTHING_LEFT, assertIs<UndoPlan.Refused>(database.planUndo(second, TIME)).reason)
            decide(RequestDecision.LinkComparisonAccount(KOINLY, "External", monzo))
            assertEquals(UndoRefusal.NOTHING_LEFT, assertIs<UndoPlan.Refused>(database.planUndo(none, TIME)).reason)
        }

    private class Event(
        val time: Instant,
        val description: String,
        val account: String,
        val amount: String,
        val other: String,
    )

    private class Side(
        val account: String,
        val asset: AssetRecord,
        val amount: String,
        val exchanged: Boolean = false,
    )

    private class Movements(
        val time: Instant,
        val description: String,
        val sides: List<Side>,
    ) {
        operator fun plus(more: List<Side>) = Movements(time, description, sides + more)
    }

    private fun trade(
        time: Instant,
        description: String,
        sold: String = "-2",
        bought: String = "100",
    ) = Movements(time, description, listOf(Side("Binance", BTC, sold, exchanged = true), Side("Binance", GBP, bought, exchanged = true)))

    private fun fee(
        asset: AssetRecord,
        amount: String,
    ) = listOf(Side("Binance", asset, "-$amount"), Side("Fees", asset, amount))

    private fun trades(
        name: String,
        comparison: String?,
        vararg movements: Movements,
    ): FileBatch {
        val records =
            movements.mapIndexed { index, movement ->
                ImportRecord(
                    EventTime.Exact(movement.time),
                    movement.description,
                    lines =
                        movement.sides.mapIndexed { position, side ->
                            // A trade's sides are both its own account's, and a transfer's other end is only claimed.
                            val standing = if (comparison == null && (side.exchanged || position == 0)) Standing.Own else Standing.Claimed
                            line(standing, side.account, BigDecimal(side.amount), index + 1)
                                .copy(asset = side.asset, exchanged = side.exchanged)
                        },
                )
            }
        return FileBatch(
            "$name.csv",
            records.indices.associate { SourceRow(0, it + 1) to listOf(movements[it].description) },
            ImportBatch(SourceKey(name), comparison, PRODUCED, Reading(name), records = records),
            name.encodeToByteArray(),
        )
    }

    private fun List<ComparedLeg>.amounts() = map { it.amount.plain() }

    private fun bank() = file("bank", null, PRODUCED, listOf(CARD.paidToShop(), SNACK))

    private fun koinly(
        name: String,
        producedAt: Instant,
        vararg events: Event,
    ) = file(name, KOINLY, producedAt, events.toList())

    private fun Event.paidToShop() = Event(time, description, account, amount, "Shop")

    private fun file(
        name: String,
        comparison: String?,
        producedAt: Instant,
        events: List<Event>,
    ): FileBatch {
        val records =
            events.mapIndexed { index, event ->
                val row = index + 1
                ImportRecord(
                    EventTime.Exact(event.time),
                    event.description,
                    lines =
                        listOf(
                            line(Standing.Own, event.account, BigDecimal(event.amount), row),
                            line(Standing.Claimed, event.other, -BigDecimal(event.amount), row),
                        ),
                )
            }
        return FileBatch(
            "$name.csv",
            records.indices.associate { SourceRow(0, it + 1) to listOf(events[it].description) },
            ImportBatch(SourceKey(name), comparison, producedAt, Reading(name), records = records),
            name.encodeToByteArray(),
        )
    }

    private fun line(
        standing: Standing,
        account: String,
        amount: BigDecimal,
        row: Int,
    ) = ImportLine(
        standing,
        LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
        GBP,
        amount,
        setOf(SourceRow(0, row)),
        listOf(Place.Cell(0, row, 0)),
    )

    private fun ledger(test: suspend (LedgerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database)
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private suspend fun LedgerDatabase.whyNotCounted(record: Long): String? {
        val transaction =
            this.read.ledgerQueries
                .recordTransaction(record)
                .awaitAsOne()
        return this.read.ledgerQueries
            .transaction(transaction)
            .awaitAsOne()
            .void_reason
    }

    private suspend fun LedgerDatabase.recordOf(
        file: String,
        description: String,
    ): Long {
        val source =
            read.reportQueries
                .reportSources()
                .awaitAsList()
                .single { it.name == "$file.csv" }
                .source_id
        return read.reportQueries
            .reportRecords()
            .awaitAsList()
            .single { it.source_id == source && it.description == description }
            .id
    }

    private suspend fun LedgerDatabase.oldRecord(event: Event) = this.recordOf("old", event.description)

    private suspend fun LedgerDatabase.bankRecord(event: Event) = this.recordOf("bank", event.description)

    private suspend fun LedgerDatabase.shop(): Long = this.account("Shop")

    private suspend fun LedgerDatabase.account(name: String): Long =
        this.read.entitiesQueries
            .entitiesOfKind("ACCOUNT")
            .awaitAsList()
            .single { it.name == name }
            .id

    private suspend fun LedgerDatabase.monzoBalance(): BigDecimal = this.balance("Monzo", "GBP")

    private suspend fun LedgerDatabase.balance(
        account: String,
        asset: String,
    ): BigDecimal =
        this.testReads.ledgerReadsQueries
            .allLegs()
            .awaitAsList()
            .groupBy { it.account to it.asset }[account to asset]
            .orEmpty()
            .fold(BigDecimal.ZERO) { sum, leg -> sum + BigDecimal(leg.amount) }

    private suspend fun LedgerDatabase.transactionCount(): Int =
        this.read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()
            .size

    private companion object {
        const val KOINLY = "Koinly"
        val TIME = Instant.parse("2026-12-10T00:00:00Z").onTestDevice()
        val PRODUCED = Instant.parse("2026-12-05T00:00:00Z")
        val START = Instant.parse("2026-12-01T09:00:00Z")
        val CARD = Event(START, "Card", "Monzo", "-100", "External")
        val SNACK = Event(START + 2.hours, "Snack", "Monzo", "-7", "Cafe")
        val SPAM = Event(START + 12.hours, "Spam", "Monzo", "-5", "External")
        val CAFE = Event(START + 1.days, "Cafe", "Monzo", "-40", "External")
        val LATE = Event(START + 2.days, "Late", "Monzo", "-1", "External")
        val GBP = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))
        val BTC = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.Ticker("BTC"))))
    }
}
