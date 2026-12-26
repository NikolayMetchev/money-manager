package com.moneymanager.screens.terminal

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.EntityKind
import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.TypedFact
import com.moneymanager.core.engine.addEntityFacts
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.engine.createEntity
import com.moneymanager.core.engine.requireSaved
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.ImportLine
import com.moneymanager.core.model.ImportRecord
import com.moneymanager.core.model.LineAccount
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.Reading
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.AccountQueries
import com.moneymanager.core.queries.AccountRef
import com.moneymanager.core.queries.NameMatch
import com.moneymanager.test.core.db.TestLedgers
import com.moneymanager.test.core.db.onTestDevice
import com.moneymanager.test.core.db.testLedgers
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

private val AT = Instant.parse("2026-12-01T00:00:00Z")

internal class Paid(
    val date: String,
    val description: String,
    val from: String,
    val to: String,
    val amount: String,
    val asset: String = "GBP",
)

/** One statement of [payments], saved through the engine. */
internal suspend fun MoneyManagerDatabase.addStatement(payments: List<Paid>) {
    applyRequest(ImportRequest(listOf(statement(payments)), AT.onTestDevice())).requireSaved()
}

internal suspend fun MoneyManagerDatabase.accountId(name: String): Long {
    val entry = AccountQueries(this).snapshot().resolveAccount(AccountRef.Name(NameMatch.Substring(name)))
    return (entry.account.key as AccountKey.Linked).id
}

internal suspend fun MoneyManagerDatabase.addOwner(
    person: String,
    vararg accounts: String,
) {
    val owner = createEntity(EntityKind.PERSON, person, AT.onTestDevice())
    accounts.forEach { addEntityFacts(accountId(it), listOf(TypedFact.Owner(owner)), AT.onTestDevice()) }
}

/** A database that [seed] filled, for a test, which deletes it afterwards. */
internal fun withLedger(
    seed: suspend (MoneyManagerDatabase) -> Unit = {},
    block: (TestLedgers) -> Unit,
) {
    val ledgers = testLedgers()
    try {
        runBlocking { ledgers.store.open(ledgers.location).use { seed(it.database) } }
        block(ledgers)
    } finally {
        runBlocking { ledgers.delete() }
    }
}

internal fun statement(payments: List<Paid>): FileBatch {
    fun line(
        standing: Standing,
        account: String,
        amount: String,
        code: String,
        row: Int,
    ): ImportLine {
        val identifier = if (code == "GBP") AssetIdentifier.CurrencyCode(code) else AssetIdentifier.Ticker(code)
        return ImportLine(
            standing,
            LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
            AssetRecord(identifiers = listOf(Fact(identifier))),
            BigDecimal(amount),
            setOf(SourceRow(0, row)),
            listOf(Place.Cell(0, row, 0)),
        )
    }
    val records =
        payments.mapIndexed { index, payment ->
            ImportRecord(
                EventTime.DateOnly(LocalDate.parse(payment.date)),
                payment.description,
                lines =
                    listOf(
                        line(Standing.Claimed, payment.from, "-${payment.amount}", payment.asset, index + 1),
                        line(Standing.Claimed, payment.to, payment.amount, payment.asset, index + 1),
                    ),
            )
        }
    return FileBatch(
        "statement.csv",
        payments.indices.associate { SourceRow(0, it + 1) to listOf(payments[it].description) },
        ImportBatch(SourceKey("statement"), producedAt = AT, reading = Reading("Bank"), records = records),
        "statement".encodeToByteArray(),
    )
}
