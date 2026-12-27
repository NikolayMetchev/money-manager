package com.moneymanager.csvimporter

import com.moneymanager.domain.model.rules.FileKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SheetsTest {
    private fun ofx(text: String) = sheetsOf(FileKind.OFX, "a.ofx", text.encodeToByteArray()).single().rows

    private fun qif(text: String) = sheetsOf(FileKind.QIF, "a.qif", text.encodeToByteArray()).single().rows

    private fun column(
        columns: List<String>,
        name: String,
    ) = columns.indexOf(name)

    @Test
    fun aTransactionIsOneRowOverTheOfxColumns() {
        val rows =
            ofx(
                """
                OFXHEADER:100
                DATA:OFXSGML

                <OFX><SIGNONMSGSRSV1><SONRS><FI><ORG>BANK</ORG></FI></SONRS></SIGNONMSGSRSV1>
                <BANKMSGSRSV1><STMTTRNRS><STMTRS><CURDEF>GBP
                <BANKACCTFROM><BANKID>123456<ACCTID>12345678<ACCTTYPE>CHECKING</BANKACCTFROM>
                <BANKTRANLIST>
                <STMTTRN><TRNTYPE>POS<DTPOSTED>20240402134501.000[-7:MST]<DTUSER>20240401<TRNAMT>-12.34
                <FITID>F1<REFNUM>R1<CHECKNUM>7<NAME>SHOP<MEMO>LUNCH
                <ORIGCURRENCY><CURRATE>1.25<CURSYM>USD</ORIGCURRENCY></STMTTRN>
                </BANKTRANLIST></STMTRS></STMTTRNRS></BANKMSGSRSV1></OFX>
                """.trimIndent(),
            )
        val row =
            listOf(
                "2024-04-02",
                "13:45:01",
                "-07:00",
                "2024-04-01",
                "-12.34",
                "POS",
                "F1",
                "R1",
                "7",
                "SHOP",
                "LUNCH",
                "GBP",
                "USD",
                "1.25",
                "12345678",
                "123456",
                "CHECKING",
                "BANK",
            )
        assertEquals(listOf(OFX_COLUMNS, row), rows)
    }

    @Test
    fun everyStatementOfTheFileIsStaged() {
        val rows =
            ofx(
                "<OFX><CREDITCARDMSGSRSV1>" +
                    "<CCSTMTTRNRS><CCSTMTRS><CURDEF>GBP</CURDEF><CCACCTFROM><ACCTID>1111</ACCTID></CCACCTFROM><BANKTRANLIST>" +
                    "<STMTTRN><DTPOSTED>20190722000000</DTPOSTED><TRNAMT>-1.00</TRNAMT><NAME>A</NAME></STMTTRN>" +
                    "</BANKTRANLIST></CCSTMTRS></CCSTMTTRNRS>" +
                    "<CCSTMTTRNRS><CCSTMTRS><CURDEF>EUR</CURDEF><CCACCTFROM><ACCTID>2222</ACCTID></CCACCTFROM><BANKTRANLIST>" +
                    "<STMTTRN><DTPOSTED>20190723</DTPOSTED><TRNAMT>-2.00</TRNAMT><NAME>B</NAME></STMTTRN>" +
                    "</BANKTRANLIST></CCSTMTRS></CCSTMTTRNRS>" +
                    "</CREDITCARDMSGSRSV1></OFX>",
            ).drop(1)

        fun values(name: String) = rows.map { it[column(OFX_COLUMNS, name)] }
        assertEquals(listOf("1111", "2222"), values("Account ID"))
        assertEquals(listOf("GBP", "EUR"), values("Currency"))
        assertEquals(listOf("00:00:00", ""), values("Time"))
        assertEquals(listOf("CREDITCARD", "CREDITCARD"), values("Account Type"))
    }

    @Test
    fun onlyDocumentFormatsParseAsDocuments() {
        assertEquals(listOf(OFX_COLUMNS), ofx("<OFX></OFX>"))
        assertEquals(listOf(listOf("a", "b")), sheetsOf(FileKind.CSV, "a.csv", "a,b".encodeToByteArray()).single().rows)
        assertFailsWith<IllegalArgumentException> { sheetsOf(FileKind.PDF, "a.pdf", ByteArray(0)) }
    }

    @Test
    fun aTransactionIsOneRowOverTheQifColumns() {
        val rows =
            qif(
                """
                |!Type:Bank
                |D01/01/2022
                |T-10.00
                |PTesco
                |MWeekly shop
                |LFood
                |N42
                |CX
                |^
                |
                """.trimMargin(),
            )
        assertEquals(listOf(QIF_COLUMNS, listOf("01/01/2022", "-10.00", "Tesco", "Weekly shop", "Food", "", "42", "X", "")), rows)
    }

    @Test
    fun aSplitTransactionIsOneRowPerSplit() {
        val rows =
            qif(
                """
                |!Type:Bank
                |D01/01/2022
                |T-90.00
                |PShop
                |MWhole
                |SGroceries
                |EFood
                |$-60.00
                |S[Cash]
                |$-30.00
                |^
                |
                """.trimMargin(),
            ).drop(1)

        fun values(name: String) = rows.map { it[column(QIF_COLUMNS, name)] }
        assertEquals(listOf("-60.00", "-30.00"), values("Amount"))
        assertEquals(listOf("Groceries", ""), values("Category"))
        assertEquals(listOf("", "Cash"), values("Transfer Account"))
        // A split without its own memo keeps the transaction's.
        assertEquals(listOf("Food", "Whole"), values("Memo"))
    }

    @Test
    fun recordsThatAreNotTransactionsAreLeftOut() {
        val rows =
            qif(
                """
                |!Type:Bank
                |D01/01/2022
                |T-1.00
                |PA
                |^
                |!Type:Invst
                |D02/01/2022
                |NBuy
                |YACME
                |T100.00
                |^
                |
                """.trimMargin(),
            ).drop(1)
        assertEquals(listOf("-1.00"), rows.map { it[column(QIF_COLUMNS, "Amount")] })
    }

    @Test
    fun `a file is known by its extension`() {
        assertEquals(
            listOf(FileKind.CSV, FileKind.EXCEL, FileKind.QIF, FileKind.OFX, FileKind.PDF, null),
            listOf("a.CSV", "b.xlsx", "c.qif", "d.QFX", "e.pdf", "f.doc").map { fileKindOf(it) },
        )
    }

    @Test
    fun `text rules read the lines above a heading for every row`() {
        val strategy =
            StrategyJson.read(
                """{ "name": "Statement", "recognise": { "kind": "csv", "columns": ["Date", "Amount"] },
                     "text": [{ "then": { "capture": "^Account,(?<number>\\d+)$", "row": "every" } }],
                     "rules": [{ "then": { "time": { "read": "{Date}", "formats": ["yyyy-MM-dd"] },
                                           "lines": { "own": { "is": "own", "account": { "name": "Bank", "ids": { "Account number": "{number}" } },
                                                               "asset": { "currency": "GBP" }, "amount": "{Amount}" },
                                                      "other": { "is": "claimed" } } } }] }""",
            )
        val table =
            sheetsOf(
                FileKind.CSV,
                "a.csv",
                listOf("Account,12345678", "", "Date,Amount", "2026-01-02,-5").joinToString("\n").encodeToByteArray(),
            ).single()
        val heading = checkNotNull(strategy.heading(table))
        assertEquals(listOf("12345678"), strategy.tableRows(table, heading).map { row -> row.read("number").single().value })
    }
}
