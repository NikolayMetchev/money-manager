@file:Suppress("MagicNumber") // Made-up amounts and days are the data itself.

package com.moneymanager.sampledata

import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.SourceChange

internal const val MONZO_FILE = "monzo-statement.csv"
internal const val SANTANDER_FILE = "santander.qif"
internal const val CURVE_FILE = "curve-history.csv"
internal const val MARCUS_FILE = "marcus.csv"
internal const val DUPLICATE_FILE = "monzo-copy.csv"
internal const val CARD_FILE = "barclaycard.ofx"

internal const val EMPLOYER = "Example Widgets Limited"
internal const val NET_PAY = "2300.00"

private const val MONZO_HEADER = "Transaction ID,Date,Time,Type,Name,Amount,Currency,Local amount,Local currency,Description"

internal class MonzoRow(
    val id: String,
    val date: String,
    val type: String,
    val name: String,
    val amount: String,
    val description: String,
    val local: Pair<String, String> = amount to "GBP",
) {
    fun csv(): String = "$id,$date,12:00:00,$type,$name,$amount,GBP,${local.first},${local.second},$description"
}

internal fun monzoCsv(rows: List<MonzoRow>): ByteArray =
    (listOf(MONZO_HEADER) + rows.map { it.csv() }).joinToString("\n").encodeToByteArray()

internal fun qif(rows: List<Triple<String, String, String>>): ByteArray =
    buildString {
        appendLine("!Type:Bank")
        for ([date, amount, payee] in rows) appendLine("D$date").appendLine("T$amount").appendLine("P$payee").appendLine("^")
    }.encodeToByteArray()

/** Two banks, a card that pays through Curve, and savings with their balances, read by their own strategies. */
internal suspend fun SampleContext.addStatements() {
    val day = { ago: Int -> dates.daysAgo(ago).slashed() }
    val card = "Card payment"
    val monzo =
        (0 until PAY_SLIPS_OF_A_YEAR).map { month ->
            val date = dates.payDay(month).slashed()
            MonzoRow("tx_pay_$month", date, "Faster payment", EMPLOYER, NET_PAY, "Salary $month")
        } +
            listOf(
                MonzoRow("tx_shop", day(60), card, "Tesco", "-42.50", "Weekly shop"),
                MonzoRow("tx_coffee", day(58), card, "Corner Coffee", "-3.80", "Morning coffee"),
                MonzoRow("tx_friend", day(55), "Monzo-to-Monzo", "Sam Rivers", "-20.00", "Cinema tickets"),
                MonzoRow("tx_move", day(50), "Faster payment", "Santander", "-500.00", "Move to Santander"),
                MonzoRow("tx_paris", day(45), card, "Cafe de Flore", "-10.40", "Coffee in Paris", "-12.00" to "EUR"),
                MonzoRow("tx_tokyo", day(43), card, "Ramen Bar", "-6.20", "Lunch in Tokyo", "-1200" to "JPY"),
                MonzoRow("tx_curve", day(40), card, "CRV*Amazon", "-12.99", "Book through Curve"),
                MonzoRow("tx_refund_buy", day(35), card, "Home Store", "-30.00", "Kettle"),
                MonzoRow("tx_refund", day(28), card, "Home Store", "30.00", "Kettle refund"),
                MonzoRow("tx_mistake", day(25), card, "Corner Coffee", "-3.80", "Coffee charged twice"),
                MonzoRow("tx_typo", day(20), card, "Garden Centre", "-18.00", "Plants and pots"),
            )
    val santander =
        listOf(
            Triple(day(50), "500.00", "FASTER PAYMENTS RECEIPT  FROM ALEX MORGAN, 500.00"),
            Triple(day(48), "-5.00", "MAINTAINING THE ACCOUNT - MONTHLY FEE, 5.00"),
            Triple(day(47), "-27.00", "CARD PAYMENT TO TESCO STORES,27.00 GBP, RATE 1.00/GBP, 27.00"),
        )
    val curve =
        listOf(
            ",Created Date,Merchant Name,Funding Card Last 4 Digits,Merchant MCC Code,Txn Currency,Txn Amount",
            "1,${dates.daysAgo(40)},AMZN Mktp UK,4321,5411,GBP,12.99",
            "2,${dates.daysAgo(38)},Mavroni,7721,5411,EUR,50.00",
        ).joinToString("\n").encodeToByteArray()
    apply(
        ImportRequest(
            listOf(
                read(MONZO_FILE, monzoCsv(monzo), "Monzo"),
                read(SANTANDER_FILE, qif(santander), "Santander"),
                read(CURVE_FILE, curve),
                read(MARCUS_FILE, marcusCsv()),
                read(CARD_FILE, cardOfx(dates.daysAgo(33).compact()), "Barclaycard"),
            ),
            now,
        ),
    )
    // Added by mistake and removed again, which leaves it in History.
    val mistake = read(DUPLICATE_FILE, monzoCsv(listOf(monzo.last())), "Monzo")
    apply(ImportRequest(listOf(mistake), now))
    apply(ImportRequest(time = now, sourceChanges = mapOf(mistake.batch.source to SourceChange.REMOVE)))
}

/** The last balance leaves out 20.00 that the running balance shows, so it does not agree. */
internal fun SampleContext.marcusCsv(): ByteArray =
    listOf(
        "TransactionDate,Description,Value,AccountBalance,AccountName,AccountNumber",
        "${dates.daysAgo(90).compact()},Opening deposit,1000.00,1000.00,Saver,10000001",
        "${dates.daysAgo(60).compact()},Interest,3.00,1003.00,Saver,10000001",
        "${dates.daysAgo(30).compact()},Interest,3.00,1026.00,Saver,10000001",
    ).joinToString("\n").encodeToByteArray()

internal const val PAY_SLIPS_OF_A_YEAR = 12

/** The month of the tax year with no payslip, August. */
internal const val MISSING_PAYSLIP = 4

private fun cardOfx(date: String): ByteArray =
    """
    OFXHEADER:100
    DATA:OFXSGML
    VERSION:102
    SECURITY:NONE
    ENCODING:UTF-8
    CHARSET:NONE
    COMPRESSION:NONE
    OLDFILEUID:NONE
    NEWFILEUID:NONE

    <OFX><CREDITCARDMSGSRSV1><CCSTMTTRNRS><CCSTMTRS>
    <CURDEF>GBP
    <CCACCTFROM><ACCTID>1234</CCACCTFROM>
    <BANKTRANLIST><STMTTRN><TRNTYPE>DEBIT<DTPOSTED>${date}000000<TRNAMT>-24.00<FITID>00000000000000001<NAME>Bookshop<MEMO>Books</STMTTRN></BANKTRANLIST>
    </CCSTMTRS></CCSTMTTRNRS></CREDITCARDMSGSRSV1></OFX>
    """.trimIndent().encodeToByteArray()
