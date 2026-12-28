package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.saveHolidayCalendar
import com.moneymanager.database.setLedgerDefaultLocation
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importer.applyRequest
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * A payment into the card that the card's statement and the paying bank's both record is counted once. American Express writes
 * "PAYMENT RECEIVED - THANK YOU", which doesn't say who paid; Santander writes its direct debit to the card, naming both ends. The
 * engine finds the bank's record for the card's within three business days, in either order, and the bank names the payer.
 */
class AmericanExpressSantanderTest {
    /** The 2020 payments: the card's date, the bank's date and the amount. The last two are three days apart. */
    private val payments2020 =
        listOf(
            Payment("02/02/2020", "04/02/2020", "1239.68"),
            Payment("04/03/2020", "04/03/2020", "738.42"),
            Payment("02/04/2020", "02/04/2020", "1574.62"),
            Payment("03/05/2020", "06/05/2020", "1801.13"),
        )

    @Test
    fun `the bank and then the card counts each payment once from the bank`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(santander(payments2020))
                database.import(amexQif(payments2020))
                database.assertEachPaymentCountedOnceFromTheBank(payments2020)
            }
        }

    @Test
    fun `the card and then the bank counts each payment once from the bank`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(amexQif(payments2020))
                database.import(santander(payments2020))
                database.assertEachPaymentCountedOnceFromTheBank(payments2020)
            }
        }

    @Test
    fun `equal purchases on two statements are both counted`() =
        runTest {
            withInMemoryLedger { database ->
                // Two equal purchases at one shop two days apart, the earlier posted onto the next month's statement. The two
                // statements cover each other's day, but one strategy dates a purchase the same way on every statement, so these
                // are two purchases.
                val row = { date: String, payee: String, reference: String ->
                    QifRow(date, "-2.35", payee, " GOODS Process Date $date", reference)
                }
                val october = listOf(row("01/10/2008", "PRET A MANGER", "1000"), row("08/10/2008", "TESCO STORES", "1001"))
                val november = listOf(row("06/10/2008", "TESCO STORES", "2001"), row("20/10/2008", "PRET A MANGER", "2002"))
                database.import(qifFile("amex-october.qif", october))
                database.import(qifFile("amex-november.qif", november))
                val tesco =
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .filter { it.account == "TESCO STORES" }
                assertEquals(listOf("2.35", "2.35"), tesco.map { it.amount })
            }
        }

    @Test
    fun `removing and restoring the first card statement matches the second again`() =
        runTest {
            withInMemoryLedger { database ->
                val [first, _] = database.importBankAndBothCardStatements()
                database.reimport(first)
                database.assertEachPaymentCountedOnceFromTheBank(payments2020, cardRecords = 2)
            }
        }

    @Test
    fun `removing and restoring the second card statement matches it again`() =
        runTest {
            withInMemoryLedger { database ->
                val [_, second] = database.importBankAndBothCardStatements()
                database.reimport(second)
                database.assertEachPaymentCountedOnceFromTheBank(payments2020, cardRecords = 2)
            }
        }

    @Test
    fun `removing and restoring the first card statement keeps what a person corrected on the second`() =
        runTest {
            withInMemoryLedger { database ->
                val [first, second] = database.importBankAndBothCardStatements()
                val record = database.recordsOf(second).first()
                val decision = RequestDecision.CorrectDescription(record, "Paid from Santander")
                assertEquals(
                    RequestStatus.SAVED,
                    database.applyRequest(ImportRequest(time = AT.onTestDevice(), decisions = listOf(decision))).status,
                )
                database.reimport(first)
                assertEquals(
                    listOf(record to "Paid from Santander"),
                    database.read.decisionsQueries
                        .descriptionsInForce()
                        .awaitAsList()
                        .map { it.record_id to it.description },
                )
                database.assertEachPaymentCountedOnceFromTheBank(payments2020, cardRecords = 2)
            }
        }

    @Test
    fun `the bank and then the card matches a payment across the Easter weekend`() =
        runTest {
            withInMemoryLedger { database ->
                database.atLondon()
                database.import(santander(EASTER_2021))
                database.import(amexQif(EASTER_2021))
                database.assertEachPaymentCountedOnceFromTheBank(EASTER_2021)
            }
        }

    @Test
    fun `the card and then the bank matches a payment across the Easter weekend`() =
        runTest {
            withInMemoryLedger { database ->
                database.atLondon()
                database.import(amexQif(EASTER_2021))
                database.import(santander(EASTER_2021))
                database.assertEachPaymentCountedOnceFromTheBank(EASTER_2021)
            }
        }

    @Test
    fun `the same amount a week apart is two payments`() =
        runTest {
            withInMemoryLedger { database ->
                database.atLondon()
                val weekApart = listOf(Payment("22/04/2021", "15/04/2021", "2087.67"))
                database.import(santander(weekApart))
                database.import(amexQif(weekApart))
                val intoCard =
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .filter { it.account == database.card() && it.amount == "2087.67" }
                assertEquals(2, intoCard.size)
            }
        }

    private data class Payment(
        val cardDate: String,
        val bankDate: String,
        val amount: String,
    )

    private data class QifRow(
        val date: String,
        val amount: String,
        val payee: String,
        val memo: String? = null,
        val reference: String? = null,
    )

    private suspend fun LedgerDatabase.importBankAndBothCardStatements(): Pair<SourceKey, SourceKey> {
        import(santander(payments2020))
        val first = import(amexQif(payments2020))
        val second = import(amexPdf(payments2020))
        assertEachPaymentCountedOnceFromTheBank(payments2020, cardRecords = 2)
        return first to second
    }

    private suspend fun LedgerDatabase.import(file: FileBatch): SourceKey {
        val result = applyRequest(ImportRequest(listOf(file), AT.onTestDevice()))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
        return file.batch.source
    }

    /** What re-importing a file is: removing it, and reading it again. */
    private suspend fun LedgerDatabase.reimport(source: SourceKey) {
        for (change in listOf(SourceChange.REMOVE, SourceChange.RESTORE)) {
            assertEquals(
                RequestStatus.SAVED,
                applyRequest(ImportRequest(time = AT.onTestDevice(), sourceChanges = mapOf(source to change))).status,
            )
        }
    }

    private suspend fun LedgerDatabase.atLondon() {
        val holidays = listOf("2021-04-02", "2021-04-05").map(LocalDate::parse).toSet()
        setLedgerDefaultLocation(saveHolidayCalendar("London", TimeZoneContext.System.get("Europe/London"), holidays))
    }

    /** The card's account: Santander calls it "AMERICAN EXPRESS", and its own statements "American Express". */
    private suspend fun LedgerDatabase.card(): String =
        testReads.ledgerReadsQueries
            .allLegs()
            .awaitAsList()
            .map { it.account }
            .distinct()
            .single { it.equals("American Express", ignoreCase = true) }

    private suspend fun LedgerDatabase.recordsOf(source: SourceKey): List<Long> =
        testReads.ledgerReadsQueries
            .transactionsForAccount(card())
            .awaitAsList()
            .flatMap { read.ledgerQueries.transactionRecords(it.id).awaitAsList() }
            .filter { record ->
                record.source_id ==
                    read.filesQueries
                        .fileByChecksum(source.value)
                        .awaitAsList()
                        .single()
            }.map { it.id }
            .distinct()

    private suspend fun LedgerDatabase.assertEachPaymentCountedOnceFromTheBank(
        payments: List<Payment>,
        cardRecords: Int = 1,
    ) {
        val card = card()
        val transactions =
            testReads.ledgerReadsQueries
                .transactionsForAccount(card)
                .awaitAsList()
                .map { it.id }
                .distinct()
        for (payment in payments) {
            val paying =
                transactions.filter { id ->
                    read.ledgerQueries
                        .transactionLegs(id)
                        .awaitAsList()
                        .any { it.account == card && it.amount == payment.amount }
                }
            assertEquals(1, paying.size, "£${payment.amount} counts once")
            val legs =
                read.ledgerQueries
                    .transactionLegs(paying.single())
                    .awaitAsList()
                    .map { it.account to it.amount }
                    .toSet()
            assertEquals(setOf("Santander" to "-${payment.amount}", card to payment.amount), legs, "£${payment.amount} is from the bank")
            assertEquals(
                1 + cardRecords,
                read.ledgerQueries
                    .transactionRecords(paying.single())
                    .awaitAsList()
                    .size,
                "every statement's record is kept",
            )
        }
    }

    private suspend fun santander(payments: List<Payment>): FileBatch =
        read(
            SourceFile(
                "santander.qif",
                santanderQif(
                    payments.map {
                        Triple(
                            it.bankDate,
                            "-${it.amount}",
                            "DIRECT DEBIT PAYMENT TO AMERICAN EXPRESS REF 3746-935125-04002, MANDATE NO 0013, ${it.amount}",
                        )
                    },
                ),
                SANTANDER,
            ),
        )

    private suspend fun amexQif(payments: List<Payment>): FileBatch =
        qifFile(
            "amex.qif",
            payments.mapIndexed { index, payment ->
                QifRow(
                    payment.cardDate,
                    payment.amount,
                    "PAYMENT RECEIVED - THANK YOU",
                    "  Process Date ${payment.cardDate}",
                    "9936181$index",
                )
            } + QifRow("19/03/2020", "-16.10", "SAINSBURY'S", " GOODS Process Date 19/03/2020", "99361819"),
        )

    /** The same months in the card's PDF statement. */
    private suspend fun amexPdf(payments: List<Payment>): FileBatch {
        val lines =
            listOf("americanexpress.co.uk", "EXAMPLE CARDHOLDER            xxxx-xxxxxx-01234            19/05/20") +
                payments.flatMap { payment ->
                    val [day, month] =
                        LocalDate
                            .parse(
                                payment.cardDate
                                    .split("/")
                                    .reversed()
                                    .joinToString("-"),
                            ).let { it.day to it.month }
                    val name =
                        month.name
                            .take(3)
                            .lowercase()
                            .replaceFirstChar { it.uppercase() }
                    listOf("$name $day  $name $day  PAYMENT RECEIVED - THANK YOU                ${payment.amount}", "CR")
                } + "Mar 19  Mar 19  SAINSBURY'S                16.10"
        return read(SourceFile("amex.pdf", ByteArray(0), typed = mapOf(0 to lines)))
    }

    private suspend fun qifFile(
        name: String,
        rows: List<QifRow>,
    ): FileBatch {
        val text =
            buildString {
                appendLine("!Type:Bank")
                for (row in rows) {
                    appendLine("D${row.date}")
                    appendLine("T${row.amount}")
                    appendLine("P${row.payee}")
                    row.memo?.let { appendLine("M$it") }
                    row.reference?.let { appendLine("N$it") }
                    appendLine("^")
                }
            }
        return read(SourceFile(name, text.encodeToByteArray()))
    }

    private suspend fun read(file: SourceFile): FileBatch = (readFile(file, AT) as FileReading.Read).file

    private companion object {
        val AT = Instant.parse("2026-12-19T00:00:00Z")
        val SANTANDER = AccountRecord(listOf(Fact("Santander")), emptyList())

        // Santander pays the card the Thursday before Easter, and the card books it on Easter Monday: four days, and one
        // business day in London, where Good Friday and Easter Monday are holidays.
        val EASTER_2021 = listOf(Payment("05/04/2021", "01/04/2021", "2087.67"))
    }
}
