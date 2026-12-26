package com.moneymanager.screens.cli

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
import com.moneymanager.core.strategy.StrategyFiles
import com.moneymanager.core.strategy.StrategyJson
import com.moneymanager.core.strategy.builtInStrategies
import com.moneymanager.test.core.db.onTestDevice
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

private val AT = Instant.parse("2026-12-01T00:00:00Z")

internal class Payment(
    val date: String,
    val description: String,
    val from: String,
    val to: String,
    val amount: String,
    val asset: String = "GBP",
)

internal val payments =
    listOf(
        Payment("2024-02-28", "Salary", "Employer", "Current", "1000"),
        Payment("2024-03-01", "To wallet", "Current", "Wallet", "100"),
        Payment("2024-03-02", "Milk", "Current", "Corner Shop", "25.50"),
        Payment("2024-03-03", "Save", "Current", "Current Saver", "10"),
        Payment("2024-03-04", "Unsave", "Current Saver", "Current", "10"),
        Payment("2024-03-05", "Buy BTC", "Employer", "Wallet", "0.00012345", "BTC"),
    )

/**
 * A small database for the commands that show something: owners (and two people of one name), an account that a
 * comparison keeps, amounts in GBP and BTC, and import folders. Made through the engine, from one statement of Current.
 */
internal suspend fun seedQueryFixture(
    database: MoneyManagerDatabase,
    installStrategies: Boolean = false,
) {
    database.applyRequest(ImportRequest(listOf(statement(payments)), AT.onTestDevice())).requireSaved()

    suspend fun account(name: String): Long {
        val entry = AccountQueries(database).snapshot().resolveAccount(AccountRef.Name(NameMatch.Substring(name)))
        return (entry.account.key as AccountKey.Linked).id
    }
    val alice = database.createEntity(EntityKind.PERSON, "Alice Smith", AT.onTestDevice())
    val bob = database.createEntity(EntityKind.PERSON, "Bob", AT.onTestDevice())
    database.createEntity(EntityKind.PERSON, "Sam Lee", AT.onTestDevice())
    database.createEntity(EntityKind.PERSON, "Sam Lee", AT.onTestDevice())
    for (name in listOf("Current", "Current Saver", "Wallet")) {
        database.addEntityFacts(account(name), listOf(TypedFact.Owner(alice)), AT.onTestDevice())
    }
    database.addEntityFacts(account("Wallet"), listOf(TypedFact.Owner(bob)), AT.onTestDevice())

    database.reconciliationQueries.insertComparison("Koinly")
    database.reconciliationQueries.addComparisonAccount(1, "Koinly Wallet")

    val folders = database.importFoldersQueries
    folders.insertFolder("Statements")
    folders.saveDriveFolder(1, "drive-folder-id")

    if (installStrategies) {
        builtInStrategies.forEach { StrategyFiles(database).add(StrategyJson.write(it)) }
    }
}

internal fun statement(payments: List<Payment>): FileBatch {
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

/** Amounts at both ends of what a column of decimals has to keep. */
internal suspend fun seedExtremeAmounts(database: MoneyManagerDatabase) {
    val payments =
        listOf(
            Payment("2024-01-01", "Much", "Employer", "Wallet", "123456789012.123456789", "BTC"),
            Payment("2024-01-02", "Little", "Employer", "Wallet", "0.000000000000000001", "ETH"),
            Payment("2024-01-03", "Trailing", "Employer", "Wallet", "12.50"),
        )
    database.applyRequest(ImportRequest(listOf(statement(payments)), AT.onTestDevice())).requireSaved()
}
