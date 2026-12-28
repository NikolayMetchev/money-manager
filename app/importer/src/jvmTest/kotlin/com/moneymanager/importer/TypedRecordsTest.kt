package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SavedIdentifier
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedLine
import com.moneymanager.importengineapi.TypedPart
import com.moneymanager.importengineapi.TypedRecord
import com.moneymanager.importengineapi.typedRecordId
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class TypedRecordsTest {
    private val day = EventTime.DateOnly(LocalDate(2026, 12, 1))

    @Test
    fun `a typed payment is saved with its category and detail as one change that undo takes back`() =
        changes { database ->
            val pound = database.newPound()
            val food = database.createCategory("Food", null, TIME)
            val before = database.changes().size

            val report =
                database.save(
                    ImportRequest(
                        time = TIME,
                        typed = listOf(payment(pound, "5")),
                        decisions =
                            listOf(
                                RequestDecision.Categorise(listOf(typedRecordId(0)), food),
                                RequestDecision.SetAttribute(listOf(typedRecordId(0)), "Note", "Coffee"),
                            ),
                    ),
                )

            assertEquals(before + 1, database.changes().size)
            assertEquals(setOf("Cash" to "-5", "Cafe" to "5"), database.legs())
            assertEquals(1, report.typedSources.size)
            assertEquals(listOf(food), database.categoriesOfAll())
            database.undo()
            assertEquals(emptySet(), database.legs())
        }

    @Test
    fun `a typed payment that the bank reports later is the same payment`() =
        changes { database ->
            val pound = database.newPound()
            database.save(ImportRequest(time = TIME, typed = listOf(payment(pound, "5", from = "Everyday"))))
            val typed = database.transactions().single()

            database.save(ImportRequest(listOf(file("Everyday", "Cafe", "-5")), TIME))

            assertEquals(listOf(typed), database.transactions())
            assertEquals(setOf("Everyday" to "-5", "Cafe" to "5"), database.legs())
            assertEquals(2, database.records().size)
        }

    @Test
    fun `changing a typed record keeps its ids and decisions and is undone by changing it back`() =
        changes { database ->
            val pound = database.newPound()
            val key = database.save(ImportRequest(time = TIME, typed = listOf(payment(pound, "5")))).typedSources.single()
            val record = database.records().single()
            val transaction = database.transactions().single()
            val lines = database.lineIds(record)
            val food = database.createCategory("Food", null, TIME)
            database.save(ImportRequest(time = TIME, decisions = listOf(RequestDecision.Categorise(listOf(record), food))))

            val changed = payment(pound, "6").copy(key = key)
            database.save(ImportRequest(time = TIME, typed = listOf(changed)))

            assertEquals(listOf(record), database.records())
            assertEquals(listOf(transaction), database.transactions())
            assertEquals(lines, database.lineIds(record))
            assertEquals(listOf(food), database.categoriesOfAll())
            assertEquals(setOf("Cash" to "-6", "Cafe" to "6"), database.legs())
            val saved = database.changes().size
            database.save(ImportRequest(time = TIME, typed = listOf(changed)))
            assertEquals(saved, database.changes().size)

            database.undo()
            assertEquals(setOf("Cash" to "-5", "Cafe" to "5"), database.legs())
            assertEquals(listOf(record), database.records())
        }

    @Test
    fun `a change that renames an account is undone too`() =
        changes { database ->
            val pound = database.newPound()
            val key = database.save(ImportRequest(time = TIME, typed = listOf(payment(pound, "5")))).typedSources.single()
            val bakery =
                payment(pound, "5").let { it.copy(lines = listOf(it.lines[0], it.lines[1].copy(account = AnswerAccount.New("Bakery")))) }

            database.save(ImportRequest(time = TIME, typed = listOf(bakery.copy(key = key))))
            assertEquals(setOf("Cash" to "-5", "Bakery" to "5"), database.legs())

            database.undo()
            assertEquals(setOf("Cash" to "-5", "Cafe" to "5"), database.legs())
        }

    @Test
    fun `a typed record is removed and restored and erased by its key`() =
        changes { database ->
            val pound = database.newPound()
            val key = database.save(ImportRequest(time = TIME, typed = listOf(payment(pound, "5")))).typedSources.single()

            database.change(key, SourceChange.REMOVE)
            assertEquals(emptySet(), database.legs())
            database.change(key, SourceChange.RESTORE)
            assertEquals(setOf("Cash" to "-5", "Cafe" to "5"), database.legs())
            database.change(key, SourceChange.ERASE)
            assertEquals(emptySet(), database.legs())
        }

    @Test
    fun `parts are shown on the amount that the bank says and never change it`() =
        changes { database ->
            val pound = database.newPound()
            database.save(ImportRequest(listOf(file("Everyday", "Tesco", "-47.30")), TIME))
            val bank = database.records().single()
            val receipt =
                TypedRecord(
                    day,
                    "Receipt",
                    listOf(
                        TypedLine(
                            AnswerAccount.Known(database.account("Tesco")),
                            pound,
                            BigDecimal("50"),
                            parts = listOf(TypedPart("Bread", BigDecimal("2")), TypedPart("Wine", BigDecimal("48"))),
                        ),
                    ),
                    onlyItemises = true,
                )
            val joined = RequestDecision.SameEvent(typedRecordId(0), bank, true)
            val before =
                database.read.ledgerQueries
                    .transaction(database.transactions().single())
                    .awaitAsOne()

            val key =
                database
                    .save(ImportRequest(time = TIME, typed = listOf(receipt), decisions = listOf(joined)))
                    .typedSources
                    .single()

            assertEquals(setOf("Everyday" to "-47.3", "Tesco" to "47.3"), database.legs())
            val after =
                database.read.ledgerQueries
                    .transaction(database.transactions().single())
                    .awaitAsOne()
            assertEquals(before.event_date to before.description, after.event_date to after.description)
            assertEquals(listOf("Bread", "Wine"), database.parts())

            val fewer =
                receipt.copy(
                    lines = listOf(receipt.lines.single().copy(parts = listOf(TypedPart("Bread", BigDecimal("3"))))),
                    key = key,
                )
            database.save(ImportRequest(time = TIME, typed = listOf(fewer)))
            assertEquals(listOf("Bread"), database.parts())
            database.change(key, SourceChange.REMOVE)
            assertEquals(emptyList(), database.parts())
            assertEquals(setOf("Everyday" to "-47.3", "Tesco" to "47.3"), database.legs())
        }

    @Test
    fun `parts that belong to no payment are refused`() =
        changes { database ->
            val pound = database.newPound()
            val line = TypedLine(AnswerAccount.New("Tesco"), pound, BigDecimal("5"), parts = listOf(TypedPart("Bread", BigDecimal("5"))))
            val alone = TypedRecord(day, "Receipt", listOf(line), onlyItemises = true)
            val changes = database.changes().size

            val report = database.applyRequest(ImportRequest(time = TIME, typed = listOf(alone)))

            assertEquals(RequestStatus.REFUSED, report.status)
            assertEquals(changes, database.changes().size)
        }

    @Test
    fun `two payments that differ are joined by a typed fee`() =
        changes { database ->
            database.save(ImportRequest(listOf(file("Everyday", "Card", "-650"), file("Card", "Everyday", "640")), TIME))
            assertEquals(2, database.transactions().size)
            val pound = database.pound()
            val bank = database.recordFrom("Everyday")
            val card = database.recordFrom("Card")
            val everyday = database.account("Everyday")
            val join = RequestDecision.SameEvent(bank, card, true)

            val refused = database.applyRequest(ImportRequest(time = TIME, decisions = listOf(join)))
            assertEquals(RequestStatus.REFUSED, refused.status)

            val fee =
                TypedRecord(
                    day,
                    "",
                    listOf(
                        TypedLine(AnswerAccount.Known(everyday), pound, BigDecimal("-10")),
                        TypedLine(AnswerAccount.Fees(everyday), pound, BigDecimal("10"), feeOf = 0),
                    ),
                )
            database.save(
                ImportRequest(
                    time = TIME,
                    typed = listOf(fee),
                    decisions = listOf(join, RequestDecision.SameEvent(typedRecordId(0), bank, true)),
                ),
            )

            assertEquals(1, database.transactions().size)
            assertEquals(setOf("Everyday" to "-650", "Card" to "640", "Everyday Fees" to "10"), database.legs())
            database.undo()
            assertEquals(2, database.transactions().size)
        }

    @Test
    fun `a fee typed for a typed payment is another amount beside it`() =
        changes { database ->
            val pound = database.newPound()
            database.save(ImportRequest(time = TIME, typed = listOf(payment(pound, "5"))))
            val paid = database.records().single()
            val cash = database.account("Cash")
            val fee =
                TypedRecord(
                    day,
                    "",
                    listOf(
                        TypedLine(AnswerAccount.Known(cash), pound, BigDecimal("-1")),
                        TypedLine(AnswerAccount.Fees(cash), pound, BigDecimal("1"), feeOf = 0),
                    ),
                )

            database.save(
                ImportRequest(
                    time = TIME,
                    typed = listOf(fee),
                    decisions = listOf(RequestDecision.SameEvent(typedRecordId(0), paid, true)),
                ),
            )

            assertEquals(setOf("Cash" to "-5", "Cash" to "-1", "Cafe" to "5", "Cash Fees" to "1"), database.legs())
        }

    @Test
    fun `two payments in two currencies are joined as an exchange`() =
        changes { database ->
            val sterling = file("Sterling", "Dollars", "-80")
            val dollars = file("Dollars", "Sterling", "100").inDollars()
            database.save(ImportRequest(listOf(sterling, dollars), TIME))
            val gave = database.recordFrom("Sterling")
            val got = database.recordFrom("Dollars")
            val join = RequestDecision.SameEvent(gave, got, true)
            val both = listOf(gave, got).map { RequestDecision.Exchanged(database.lineIds(it).first()) }

            assertEquals(RequestStatus.REFUSED, database.applyRequest(ImportRequest(time = TIME, decisions = listOf(join))).status)
            assertEquals(
                RequestStatus.REFUSED,
                database.applyRequest(ImportRequest(time = TIME, decisions = listOf(join, both.first()))).status,
            )
            database.save(ImportRequest(time = TIME, decisions = listOf(join) + both))

            assertEquals(1, database.transactions().size)
            assertEquals(setOf("Sterling" to "-80", "Dollars" to "100"), database.legs())
            database.undo()
            assertEquals(2, database.transactions().size)
        }

    @Test
    fun `an exchange leaves out the accounts that each side claimed for the other`() =
        changes { database ->
            val sterling = file("Sterling", "FX Desk", "-80")
            val dollars = file("Dollars", "Monzo", "100").inDollars()
            database.save(ImportRequest(listOf(sterling, dollars), TIME))
            val gave = database.recordFrom("Sterling")
            val got = database.recordFrom("Dollars")
            val both = listOf(gave, got).map { RequestDecision.Exchanged(database.lineIds(it).first()) }

            database.save(ImportRequest(time = TIME, decisions = listOf(RequestDecision.SameEvent(gave, got, true)) + both))

            assertEquals(setOf("Sterling" to "-80", "Dollars" to "100"), database.legs())
        }

    private fun payment(
        asset: Long,
        amount: String,
        from: String = "Cash",
    ) = TypedRecord(
        day,
        "Coffee",
        listOf(
            TypedLine(AnswerAccount.New(from), asset, BigDecimal("-$amount")),
            TypedLine(AnswerAccount.New("Cafe"), asset, BigDecimal(amount)),
        ),
    )

    private fun FileBatch.inDollars(): FileBatch {
        val dollar = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("USD"))))
        val records = batch.records.map { record -> record.copy(lines = record.lines.map { it.copy(asset = dollar) }) }
        return FileBatch(fileName, rows, batch.copy(records = records), original)
    }

    private suspend fun LedgerDatabase.newPound(): Long {
        write.entitiesQueries.insertIdentifierType("ASSET", "Currency code", 0)
        val code =
            read.entitiesQueries
                .identifierType("ASSET", "Currency code")
                .awaitAsOne()
                .id
        return createEntity(EntityKind.ASSET, "GBP", TIME, listOf(SavedIdentifier(code, "GBP")))
    }

    private suspend fun LedgerDatabase.pound(): Long =
        read.entitiesQueries
            .entitiesOfKind("ASSET")
            .awaitAsList()
            .single()
            .id

    private suspend fun LedgerDatabase.change(
        key: SourceKey,
        change: SourceChange,
    ) {
        assertNotEquals(false, changeFileSource(key, change, TIME))
    }

    private suspend fun LedgerDatabase.undo() {
        val report = applyRequest(undoRequest(changes().max(), TIME))
        assertEquals(emptyList(), report.problems)
    }

    private suspend fun LedgerDatabase.recordFrom(file: String): Long {
        val source = read.filesQueries.fileByChecksum(file).awaitAsOne()
        return read.ledgerQueries
            .sourceRecords(source)
            .awaitAsList()
            .single()
            .id
    }

    private suspend fun LedgerDatabase.categoriesOfAll(): List<Long> =
        transactions().flatMap { read.categoriesQueries.categoryOfTransaction(it).awaitAsList() }

    private suspend fun LedgerDatabase.parts(): List<String> =
        transactions().flatMap { transaction ->
            read.ledgerQueries
                .subLegs(transaction)
                .awaitAsList()
                .map { it.description }
        }
}
