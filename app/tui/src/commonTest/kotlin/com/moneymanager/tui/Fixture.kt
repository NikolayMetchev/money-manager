package com.moneymanager.tui

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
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
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountRef
import com.moneymanager.domain.model.accounts.NameMatch
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.addEntityFacts
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.requireSaved
import com.moneymanager.test.database.TestLedgers
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.testLedgers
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
internal suspend fun LedgerDatabase.addStatement(payments: List<Paid>) {
    applyRequest(ImportRequest(listOf(statement(payments)), AT.onTestDevice())).requireSaved()
}

internal suspend fun LedgerDatabase.accountId(name: String): Long {
    val entry =
        this.repositories.accounts
            .snapshot()
            .resolveAccount(AccountRef.Name(NameMatch.Substring(name)))
    return (entry.account.key as AccountKey.Linked).id
}

internal suspend fun LedgerDatabase.addOwner(
    person: String,
    vararg accounts: String,
) {
    val owner = createEntity(EntityKind.PERSON, person, AT.onTestDevice())
    accounts.forEach { addEntityFacts(accountId(it), listOf(TypedFact.Owner(owner)), AT.onTestDevice()) }
}

/** A database that [seed] filled, for a test, which deletes it afterwards. */
internal fun withLedger(
    seed: suspend (LedgerDatabase) -> Unit = {},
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
