package com.moneymanager.presenter.pay

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.readFile
import com.moneymanager.database.Ledger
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
import com.moneymanager.domain.model.rules.TypedPay
import com.moneymanager.domain.model.rules.TypedPayKind
import com.moneymanager.domain.model.rules.TypedPayLine
import com.moneymanager.domain.model.rules.TypedPayTotal
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.assertIs
import kotlin.time.Instant

// Invented pay: a job at Example Limited, paid monthly into an account called Current.

internal const val EMPLOYER = "Example Limited"
internal const val SUBJECT = "Example Limited #7"
internal val TODAY = LocalDate(2026, 12, 1)
private val NOW = Instant.parse("2026-12-01T00:00:00Z")

/** The pay day of the month [number] of the year that starts on 6 April 2025: April is month 1. */
internal fun payDay(number: Int): LocalDate = if (number <= 9) LocalDate(2025, number + 3, 28) else LocalDate(2026, number - 9, 28)

/** A payslip of 1,000 pay, 100 of tax and 900 net, with its totals so far unless [totals] says otherwise. */
internal fun payslip(
    month: Int,
    gross: Int = 1_000,
    tax: Int = 100,
    totals: Boolean = false,
    taxSoFar: Int = tax * month,
    refund: Int = 0,
    onTop: Int = 0,
): TypedPay {
    val day = payDay(month)

    fun line(
        amount: Int,
        account: String,
        figure: String,
        description: String,
    ) = TypedPayLine(BigDecimal(amount.toString()), "GBP", account, figure, description)

    fun total(
        amount: Int,
        account: String,
        figure: String,
    ) = TypedPayTotal(BigDecimal(amount.toString()), "GBP", account, figure, LocalDate(2025, 4, 6), day)
    val extra =
        listOfNotNull(
            line(-refund, "HMRC", "Income tax", "Tax refund").takeIf { refund != 0 },
        ) +
            if (onTop ==
                0
            ) {
                emptyList()
            } else {
                listOf(line(-onTop, EMPLOYER, "", "Employer NI"), line(onTop, "HMRC", "Employer NI", "Employer NI"))
            }
    return TypedPay(
        TypedPayKind.PAYSLIP,
        EMPLOYER,
        "7",
        day,
        lines =
            listOf(
                line(-gross, EMPLOYER, "Gross pay", "Salary"),
                line(tax, "HMRC", "Income tax", "Tax"),
                line(gross - tax + refund, "", "", ""),
            ) + extra,
        totals =
            if (totals) {
                listOf(total(-gross * month, EMPLOYER, "Gross pay"), total(taxSoFar, "HMRC", "Income tax"))
            } else {
                emptyList()
            },
        month = month,
    )
}

internal fun p60(
    pay: Int,
    tax: Int,
): TypedPay {
    fun total(
        amount: Int,
        account: String,
        figure: String,
    ) = TypedPayTotal(BigDecimal(amount.toString()), "GBP", account, figure, LocalDate(2025, 4, 6), LocalDate(2026, 4, 5))
    return TypedPay(
        TypedPayKind.P60,
        EMPLOYER,
        "7",
        LocalDate(2026, 4, 5),
        totals = listOf(total(-pay, EMPLOYER, "Taxable pay"), total(tax, "HMRC", "Income tax")),
        details = mapOf("Tax code" to "1257L"),
    )
}

private suspend fun TypedPay.file(): FileBatch {
    val name = "${kind.name.lowercase()}-$date-${lines.sumOf { it.amount.toString().length }}.pdf"
    val reading = readFile(SourceFile(name, ByteArray(0), typed = mapOf(0 to page())), NOW)
    return assertIs<FileReading.Read>(reading).file
}

/** A payment of the employer into [account], as that account's own statement says it. */
internal fun received(
    date: LocalDate,
    amount: Int,
    account: String = "Current",
    currency: String = "GBP",
): FileBatch {
    val row = SourceRow(0, 1)

    fun line(
        name: String,
        value: Int,
        standing: Standing,
    ) = ImportLine(
        standing,
        LineAccount.Reported(AccountRecord(listOf(Fact(name)), emptyList())),
        AssetRecord(identifiers = listOf(Fact<AssetIdentifier>(AssetIdentifier.CurrencyCode(currency)))),
        BigDecimal(value.toString()),
        setOf(row),
        listOf(Place.Cell(0, 1, 0)),
    )
    val key = "bank-$date-$amount-$account"
    val record =
        ImportRecord(
            EventTime.DateOnly(date),
            "Salary",
            lines = listOf(line(account, amount, Standing.Own), line(EMPLOYER, -amount, Standing.Claimed)),
        )
    val batch = ImportBatch(SourceKey(key), producedAt = NOW, reading = Reading(key), records = listOf(record))
    return FileBatch("$key.csv", mapOf(row to listOf(key)), batch, key.encodeToByteArray())
}

internal class PayLedger(
    val ledger: Ledger,
) {
    val database = ledger.database
    private var later = 0L
    val pages =
        PayPages(ledger, { TODAY }) { Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice() }

    suspend fun add(vararg typed: TypedPay) = add(typed.map { it.file() })

    suspend fun add(files: List<FileBatch>) {
        database.applyRequest(ImportRequest(files, NOW.onTestDevice())).requireSaved()
    }

    /** The months given, each paid into Current on its pay day. */
    suspend fun paid(vararg months: Int) {
        add(months.map { payslip(it).file() })
        for (month in months) add(listOf(received(payDay(month), 900)))
    }

    suspend fun save(outcome: SaveOutcome<Preview>) {
        val asked = assertIs<SaveOutcome.Asks<Preview>>(outcome)
        assertIs<SaveOutcome.Saved<Preview>>(asked.confirm())
    }
}

internal fun payLedger(test: suspend PayLedger.() -> Unit) = runTest { withTestLedger { PayLedger(it).test() } }
