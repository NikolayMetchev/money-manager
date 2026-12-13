package com.moneymanager.test.reimportoracle

private val MONZO_HEADERS =
    listOf(
        "Transaction ID",
        "Date",
        "Time",
        "Type",
        "Name",
        "Emoji",
        "Category",
        "Amount",
        "Currency",
        "Local amount",
        "Local currency",
        "Notes and #tags",
        "Address",
        "Receipt",
        "Description",
        "Category split",
        "Money Out",
        "Money In",
    )

internal fun monzoFile(
    fileName: String,
    vararg rows: List<String>,
) = OracleFile.Csv(fileName, MONZO_HEADERS, rows.toList())

internal fun monzoRow(
    id: String,
    date: String,
    time: String,
    name: String,
    amount: String,
    description: String,
): List<String> =
    listOf(id, date, time, "Faster payment", name, "", "Transfers", amount, "GBP", amount, "GBP", "", "", "", description, "", "", "")

internal val FREETRADE_HEADERS =
    (
        "Title,Type,Timestamp,Account Currency,Total Amount in Account Currency,Buy / Sell,Ticker,ISIN," +
            "Price per Share in Account Currency,Stamp Duty,Quantity,Venue,Order ID,Order Type,Instrument Currency," +
            "Total Amount in Instrument Currency,Price per Share,FX Rate,Base FX Rate,FX Fee (BPS),FX Fee Amount," +
            "Dividend Ex Date,Dividend Pay Date,Dividend Eligible Quantity,Dividend Amount Per Share," +
            "Dividend Gross Distribution Amount,Dividend Net Distribution Amount,Dividend Withheld Tax Percentage," +
            "Dividend Withheld Tax Amount,Stock Split Ex Date,Stock Split Pay Date,Stock Split New ISIN," +
            "Stock Split Rate of Share Outturn From,Stock Split Rate of Share Outturn To," +
            "Stock Split Maintain Holding of Initial ISIN,Stock Split New Share Quantity," +
            "Stock Split Rate of Cash Outturn Amount,Stock Split Rate of Cash Outturn Currency," +
            "Stock Split Cash Outturn Received Amount,Stock Split Has Fractional Payout," +
            "Stock Split Rate of Fractional Payout Amount,Stock Split Rate of Fractional Payout Currency," +
            "Stock Split Fractional Payout Cash Received Amount,Stock Split Fractional Payout Cash Received Currency"
    ).split(",")

private fun freetradeRow(vararg cells: Pair<String, String>): List<String> {
    val byColumn = cells.toMap()
    return FREETRADE_HEADERS.map { byColumn[it].orEmpty() }
}

internal fun freetradeCash(
    title: String,
    type: String,
    time: String,
    total: String,
) = freetradeRow(
    "Title" to title,
    "Type" to type,
    "Timestamp" to time,
    "Account Currency" to "GBP",
    "Total Amount in Account Currency" to total,
)

/** The ISA's one order: the top-up buying 202 units of a fund. */
internal fun freetradeBuy() =
    freetradeRow(
        "Title" to "Example Fund",
        "Type" to "ORDER",
        "Timestamp" to "2026-03-02T08:49:09.042Z",
        "Account Currency" to "GBP",
        "Total Amount in Account Currency" to "998.64",
        "Buy / Sell" to "BUY",
        "Ticker" to "EXFD",
        "ISIN" to "GB0000000001",
        "Stamp Duty" to "0.00",
        "Quantity" to "202.00000000",
        "Venue" to "London Stock Exchange",
        "Order ID" to "ORDER2026-03-02T08:49:09.042Z",
    )

/** (Amex's date, Santander's date, amount) of each card payment. */
internal val AMEX_PAYMENTS =
    listOf(
        Triple("02/02/2020", "04/02/2020", "1239.68"),
        Triple("04/03/2020", "04/03/2020", "738.42"),
        Triple("02/04/2020", "02/04/2020", "1574.62"),
        Triple("03/05/2020", "06/05/2020", "1801.13"),
    )

internal fun qif(records: List<String>): String = "!Type:Bank\n" + records.joinToString("")

/** One statement of the card: every [AMEX_PAYMENTS] payment and a purchase, its references starting [referencePrefix]. */
internal fun amexStatement(referencePrefix: String): String =
    qif(
        AMEX_PAYMENTS.mapIndexed { i, [date, _, amount] ->
            qifRecord(date, amount, "PAYMENT RECEIVED - THANK YOU", "  Process Date $date", "$referencePrefix$i")
        } + qifRecord("19/03/2020", "-16.10", "SAINSBURY'S", " GOODS Process Date 19/03/2020", "${referencePrefix}9"),
    )

/** The bank's direct debits paying each of [AMEX_PAYMENTS]. */
internal fun santanderAmexPayments(): String =
    qif(
        AMEX_PAYMENTS.map { [_, date, amount] ->
            qifRecord(date, "-$amount", "DIRECT DEBIT PAYMENT TO AMERICAN EXPRESS REF 3746-935125-04002, MANDATE NO 0013, $amount")
        },
    )

internal val SANTANDER_VANGUARD_1 =
    qifRecord("27/03/2021", "-7.32", "CARD PAYMENT TO VANGUARD,7.32 GBP, RATE 1.00/GBP ON 27-03-2021, 7.32")
internal val SANTANDER_VANGUARD_2 =
    qifRecord("28/03/2021", "-10.00", "CARD PAYMENT TO VANGUARD,10.00 GBP, RATE 1.00/GBP ON 28-03-2021, 10.00")
internal val SANTANDER_AMEX_DEBIT =
    qifRecord("01/03/2021", "-1352.23", "DIRECT DEBIT PAYMENT TO AMERICAN EXPRESS REF 374693512504002, MANDATE NO 0013, 1352.23")

/** The columns of Curve's newer "Transactions" export. */
internal val CURVE_TRANSACTIONS_HEADERS =
    listOf(
        "Export Format",
        "Date (YYYY-MM-DD as UTC)",
        "Time (HH:MM:SS as UTC)",
        "Merchant",
        "Txn Amount (Funding Card)",
        "Txn Currency (Funding Card)",
        "Txn Amount (Foreign Spend)",
        "Txn Currency (Foreign Spend)",
        "Card Name",
        "Card Last 4 Digits",
        "Type",
        "Category",
        "Notes",
        "Fees",
    )

/** A foreign card spend funded by card 7721, Curve Cash earned, and Curve Cash spent. */
internal val CURVE_TRANSACTIONS =
    listOf(
        listOf(
            "CSV",
            "2026-05-02",
            "11:05:01",
            "Lastpass.com",
            "32.31",
            "GBP",
            "43.2",
            "USD",
            "Visa Debit",
            "7721",
            "Personal",
            "General",
            "",
            "Weekend Currency Conversion Fee: £0.48",
        ),
        listOf("CSV", "2026-05-03", "09:00:00", "Curve Cash: Deliveroo", "25", "CPT", "", "", "Curve Cash", "", "", "General", "", ""),
        listOf("CSV", "2026-05-04", "09:00:00", "Amazon", "208", "CPT", "2.08", "GBP", "Curve Cash", "", "Personal", "General", "", ""),
    )

internal fun qifRecord(
    date: String,
    amount: String,
    payee: String,
    memo: String? = null,
    checkNumber: String? = null,
) = buildString {
    append("""D$date${'\n'}T$amount${'\n'}P$payee${'\n'}""")
    memo?.let { append("M$it\n") }
    checkNumber?.let { append("N$it\n") }
    append("^\n")
}

internal val REVOLUT_HEADERS =
    listOf("Type", "Product", "Started Date", "Completed Date", "Description", "Amount", "Fee", "Currency", "State", "Balance")

internal fun revolutRow(
    type: String,
    time: String,
    description: String,
    amount: String,
    currency: String,
    balance: String,
    fee: String = "0.00",
): List<String> = listOf(type, "Current", time, time, description, amount, fee, currency, "COMPLETED", balance)

internal val CARD_HEADERS =
    listOf(
        "Timestamp (UTC)",
        "Transaction Description",
        "Currency",
        "Amount",
        "To Currency",
        "To Amount",
        "Native Currency",
        "Native Amount",
        "Native Amount (in USD)",
        "Transaction Kind",
        "Transaction Hash",
    )

internal fun cardRow(
    timestamp: String,
    description: String,
    nativeAmount: String,
): List<String> = listOf(timestamp, description, "GBP", nativeAmount, "", "", "GBP", nativeAmount, "0.0", "", "")

internal val PAYPAL_HEADERS =
    listOf(
        "Date",
        "Time",
        "Time zone",
        "Name",
        "Type",
        "Status",
        "Currency",
        "Amount",
        "Fees",
        "Total",
        "Exchange Rate",
        "Receipt ID",
        "Balance",
        "Transaction ID",
        "Item Title",
    )

internal fun payPalRow(
    date: String,
    time: String,
    name: String,
    type: String,
    currency: String,
    amount: String,
    id: String,
    zone: String = "GMT",
    status: String = "Completed",
    fee: String = "0.00",
    total: String = amount,
): List<String> = listOf(date, time, zone, name, type, status, currency, amount, fee, total, "", "", "0.00", id, "")

internal val CURVE_HEADERS =
    listOf("", "Created Date", "Merchant Name", "Funding Card Last 4 Digits", "Merchant MCC Code", "Txn Currency", "Txn Amount")

internal val BINANCE_HEADERS = listOf("User_ID", "UTC_Time", "Account", "Operation", "Coin", "Change", "Remark")

internal val KOINLY_HEADERS =
    listOf(
        "ID (read-only)",
        "Date (UTC)",
        "Type",
        "Tag",
        "From Wallet (read-only)",
        "From Wallet ID",
        "From Amount",
        "From Currency",
        "To Wallet (read-only)",
        "To Wallet ID",
        "To Amount",
        "To Currency",
        "Fee Amount",
        "Fee Currency",
        "Net Worth Amount",
        "Net Worth Currency",
        "Fee Worth Amount",
        "Fee Worth Currency",
        "Net Value (read-only)",
        "Fee Value (read-only)",
        "Value Currency (read-only)",
        "Deleted",
        "From Source (read-only)",
        "To Source (read-only)",
        "Negative Balances (read-only)",
        "Missing Rates (read-only)",
        "Missing Cost Basis (read-only)",
        "Synced To Accounting At (UTC read-only)",
        "TxSrc",
        "TxDest",
        "TxHash",
        "Description",
    )

/** A Koinly row; [from] and [to] are (wallet, amount, currency). */
internal fun koinlyRow(
    id: String,
    date: String,
    type: String,
    from: Triple<String, String, String>? = null,
    to: Triple<String, String, String>? = null,
    fee: String? = null,
): List<String> {
    val cells =
        buildMap {
            put("ID (read-only)", id)
            put("Date (UTC)", date)
            put("Type", type)
            put("Deleted", "false")
            from?.let { [wallet, amount, currency] ->
                put("From Wallet (read-only)", wallet)
                put("From Amount", amount)
                put("From Currency", currency)
            }
            to?.let { [wallet, amount, currency] ->
                put("To Wallet (read-only)", wallet)
                put("To Amount", amount)
                put("To Currency", currency)
            }
            fee?.let {
                put("Fee Amount", it)
                put("Fee Currency", (from ?: to)?.third.orEmpty())
            }
        }
    return KOINLY_HEADERS.map { cells[it].orEmpty() }
}

internal fun binanceRow(
    time: String,
    operation: String,
    coin: String,
    change: String,
    remark: String = "",
): List<String> = listOf("53064551", time, "Spot", operation, coin, change, remark)
