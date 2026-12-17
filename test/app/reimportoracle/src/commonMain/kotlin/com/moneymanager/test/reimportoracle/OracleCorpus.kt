package com.moneymanager.test.reimportoracle

import com.moneymanager.domain.model.WellKnownIds

/**
 * The corpus: real-shaped rows from the importers' own end-to-end tests, grouped into scenarios whose sources record
 * the same money. Every scenario uses built-in strategies only.
 */
object OracleCorpus {
    val MONZO_MARCUS =
        OracleScenario(
            name = "Monzo + Marcus transfer",
            sources =
                listOf(
                    OracleSource(
                        monzoFile(
                            "MonzoDataExport.csv",
                            monzoRow("tx_marcus_1", "01/12/2026", "09:00:00", "Marcus", "-25.00", "To Marcus"),
                        ),
                        account = "Account 40005678",
                    ),
                    OracleSource(
                        OracleFile.Csv(
                            "Transactions 40001234 2026-12-01.csv",
                            listOf("TransactionDate", "Description", "Value", "AccountBalance", "AccountName", "AccountNumber"),
                            listOf(listOf("20261201", "Transfer from 40005678", "25.00", "25.00", "Savings", "40001234")),
                        ),
                    ),
                ),
            changedStrategy = "Marcus CSV",
        )

    val MONZO_JOINT =
        OracleScenario(
            name = "Monzo personal + joint",
            sources =
                listOf(
                    OracleSource(
                        monzoFile(
                            "MonzoDataExport_personal.csv",
                            monzoRow("tx_personal_1", "19/11/2023", "21:15:00", "Monzo Joint", "-1000.00", "To joint"),
                            monzoRow("tx_personal_2", "20/11/2023", "08:01:00", "Tesco", "-12.40", "TESCO STORES"),
                        ),
                        account = "Monzo",
                    ),
                    OracleSource(
                        monzoFile(
                            "MonzoDataExport_joint.csv",
                            monzoRow("tx_joint_1", "19/11/2023", "21:15:00", "Monzo", "1000.00", "From personal"),
                            monzoRow("tx_joint_2", "21/11/2023", "18:30:00", "Landlord", "-900.00", "RENT"),
                        ),
                        account = "Monzo Joint",
                    ),
                ),
            changedStrategy = "Monzo CSV",
        )

    val FREETRADE_MONZO =
        OracleScenario(
            name = "Freetrade ISA + Monzo (placeholder other side)",
            sources =
                listOf(
                    OracleSource(
                        OracleFile.Csv(
                            "freetrade_ISA_all_activity_max_07-11-2026.csv",
                            FREETRADE_HEADERS,
                            listOf(
                                freetradeCash("Interest", "INTEREST_FROM_CASH", "2026-02-16T00:00:00.000Z", "0.02"),
                                freetradeCash("Top up", "TOP_UP", "2026-03-01T10:28:23.178Z", "1000.00"),
                                freetradeBuy(),
                            ),
                        ),
                    ),
                    OracleSource(
                        monzoFile(
                            "MonzoDataExport.csv",
                            monzoRow("tx_ft_1", "01/03/2026", "09:00:00", "Freetrade Limited", "-1000.00", "FREETRADE"),
                            monzoRow("tx_ft_2", "28/02/2026", "09:00:00", "Landlord", "-1000.00", "RENT"),
                        ),
                        account = "Monzo",
                    ),
                ),
            changedStrategy = "Freetrade",
        )

    val AMEX_SANTANDER =
        OracleScenario(
            name = "American Express QIF + Santander QIF",
            sources =
                listOf(
                    OracleSource(
                        OracleFile.Qif(
                            "amex.qif",
                            qif(
                                AMEX_PAYMENTS.mapIndexed { i, [date, _, amount] ->
                                    qifRecord(date, amount, "PAYMENT RECEIVED - THANK YOU", "  Process Date $date", "993618$i")
                                } + qifRecord("19/03/2020", "-16.10", "SAINSBURY'S", " GOODS Process Date 19/03/2020", "9936189"),
                            ),
                        ),
                        account = "AMERICAN EXPRESS",
                    ),
                    OracleSource(
                        OracleFile.Qif(
                            "santander.qif",
                            qif(
                                AMEX_PAYMENTS.map { [_, date, amount] ->
                                    qifRecord(
                                        date,
                                        "-$amount",
                                        "DIRECT DEBIT PAYMENT TO AMERICAN EXPRESS REF 3746-935125-04002, MANDATE NO 0013, $amount",
                                    )
                                },
                            ),
                        ),
                        account = "Santander",
                    ),
                ),
            changedStrategy = "American Express (QIF)",
        )

    val REVOLUT =
        OracleScenario(
            name = "Revolut EUR + USD statements (acrossFiles)",
            sources =
                listOf(
                    OracleSource(
                        OracleFile.Csv(
                            "account-statement_eur.csv",
                            REVOLUT_HEADERS,
                            listOf(
                                revolutRow("Card Payment", "2020-05-30 15:23:24", "Deichmann", "-22.35", "EUR", "977.65"),
                                revolutRow("Exchange", "2020-06-01 09:07:19", "Exchanged to USD", "-200.00", "EUR", "777.65"),
                            ),
                        ),
                    ),
                    OracleSource(
                        OracleFile.Csv(
                            "account-statement_usd.csv",
                            REVOLUT_HEADERS,
                            listOf(
                                revolutRow("Exchange", "2020-06-01 09:07:19", "Exchanged to USD", "230.00", "USD", "230.00"),
                                revolutRow("ATM", "2020-06-02 10:00:00", "Cash withdrawal at Atm", "-50.00", "USD", "180.00", fee = "1.50"),
                            ),
                        ),
                    ),
                ),
            changedStrategy = "Revolut CSV",
        )

    val PAYPAL_CARD =
        OracleScenario(
            name = "Crypto.com card + PayPal CSV (conduit)",
            sources =
                listOf(
                    OracleSource(
                        OracleFile.Csv(
                            "card_transactions_record_20251116_103317.csv",
                            CARD_HEADERS,
                            listOf(
                                cardRow("2025-11-02 11:02:33", "Crv*Paypal *Ubertrip 3", "-21.92"),
                                cardRow("2025-10-20 20:15:04", "Crv*Paypal *Uber 40293", "-3.14"),
                                cardRow("2025-10-17 08:57:28", "Paypal *Pretportrai", "-17.39"),
                            ),
                        ),
                    ),
                    OracleSource(
                        OracleFile.Csv(
                            "2025-05-04-2026-05-03.CSV",
                            PAYPAL_HEADERS,
                            listOf(
                                payPalRow(
                                    "02/11/2025",
                                    "11:55:15",
                                    "UBER PAYMENTS UK LIMITED",
                                    "Pre-approved Payment Bill User Payment",
                                    "GBP",
                                    "-21.92",
                                    "1",
                                ),
                                payPalRow("02/11/2025", "11:55:15", "", "General Credit Card Deposit", "GBP", "21.92", "2"),
                                payPalRow(
                                    "20/10/2025",
                                    "21:15:01",
                                    "Uber Technologies, Inc",
                                    "Pre-approved Payment Bill User Payment",
                                    "USD",
                                    "-4.04",
                                    "3",
                                    "BST",
                                ),
                                payPalRow("20/10/2025", "21:15:01", "", "General Credit Card Deposit", "GBP", "3.14", "4", "BST"),
                                payPalRow("20/10/2025", "21:15:01", "", "General Currency Conversion", "GBP", "-3.14", "5", "BST"),
                                payPalRow("20/10/2025", "21:15:01", "", "General Currency Conversion", "USD", "4.04", "6", "BST"),
                                payPalRow(
                                    "17/10/2025",
                                    "09:57:32",
                                    "Pret-a-Portrait Ltd",
                                    "Express Checkout Payment",
                                    "GBP",
                                    "-17.39",
                                    "7",
                                    "BST",
                                ),
                                payPalRow("17/10/2025", "09:57:32", "", "General Credit Card Deposit", "GBP", "17.39", "8", "BST"),
                                payPalRow("10/10/2025", "07:34:03", "Frank Frumento", "Mobile Payment", "GBP", "8.00", "9", "BST"),
                                payPalRow(
                                    "10/10/2025",
                                    "08:32:34",
                                    "",
                                    "General Withdrawal",
                                    "GBP",
                                    "-8.00",
                                    "10",
                                    "BST",
                                    status = "Processing",
                                ),
                            ),
                        ),
                    ),
                ),
            changedStrategy = "PayPal CSV",
        )

    /**
     * The conduit statement against a card chain it splits (`PayPalCsvE2ETest`'s split payments): Uber authorises £21.58
     * on the card then tops up £0.27 against PayPal's one £21.85 (paid on in USD), and £107.84 less a £0.03 refund
     * against PayPal's £107.81.
     */
    val PAYPAL_SPLIT =
        OracleScenario(
            name = "Crypto.com card + PayPal CSV (split conduit)",
            sources =
                listOf(
                    OracleSource(
                        OracleFile.Csv(
                            "card_transactions_record_20251116_103317.csv",
                            CARD_HEADERS,
                            listOf(
                                cardRow("2025-10-20 19:14:56", "Crv*Paypal *Uber 40293", "-21.58"),
                                cardRow("2025-10-21 10:02:38", "Crv*Paypal *Uber 40293", "-0.27"),
                                cardRow("2025-04-08 21:32:48", "Crv*Paypal *Uber 40293", "-107.84"),
                                cardRow("2025-04-08 21:40:54", "Refund: Crv*Paypal *Uber 40293", "0.03"),
                            ),
                        ),
                    ),
                    OracleSource(
                        OracleFile.Csv(
                            "2025-05-04-2026-05-03.CSV",
                            PAYPAL_HEADERS,
                            listOf(
                                payPalRow(
                                    "20/10/2025",
                                    "20:53:44",
                                    "Uber Technologies, Inc",
                                    "Pre-approved Payment Bill User Payment",
                                    "USD",
                                    "-28.08",
                                    "s1",
                                    "BST",
                                ),
                                payPalRow("20/10/2025", "20:53:44", "", "General Credit Card Deposit", "GBP", "21.85", "s2", "BST"),
                                payPalRow("20/10/2025", "20:53:44", "", "General Currency Conversion", "GBP", "-21.85", "s3", "BST"),
                                payPalRow("20/10/2025", "20:53:44", "", "General Currency Conversion", "USD", "28.08", "s4", "BST"),
                                payPalRow(
                                    "08/04/2025",
                                    "22:39:52",
                                    "UBER PAYMENTS UK LIMITED",
                                    "Pre-approved Payment Bill User Payment",
                                    "GBP",
                                    "-107.81",
                                    "s5",
                                    "BST",
                                ),
                                payPalRow("08/04/2025", "22:39:52", "", "General Credit Card Deposit", "GBP", "107.81", "s6", "BST"),
                            ),
                        ),
                    ),
                ),
            changedStrategy = "PayPal CSV",
        )

    /**
     * PayPal's activity export and one PayPal API session of the same movements, as `PayPalImportE2ETest` stages the
     * API: a payment received with PayPal's fee on top, a payment sent, a GBP to USD conversion and a declined payment.
     * The export books into one "PayPal" account and the API into one account per balance currency, so today the two
     * record these movements on different accounts.
     */
    val PAYPAL_CSV_API =
        OracleScenario(
            name = "PayPal CSV + API session",
            sources =
                listOf(
                    OracleSource(
                        OracleFile.Csv(
                            "2025-11-01-2025-11-30.CSV",
                            PAYPAL_HEADERS,
                            listOf(
                                payPalRow(
                                    "03/11/2025",
                                    "09:00:00",
                                    "Alice Buyer",
                                    "Express Checkout Payment",
                                    "GBP",
                                    "50.00",
                                    "PAY1",
                                    fee = "-1.59",
                                    total = "48.41",
                                ),
                                payPalRow("04/11/2025", "09:00:00", "Coffee Roasters", "Mobile Payment", "GBP", "-8.00", "PAY2"),
                                payPalRow("05/11/2025", "09:00:00", "", "General Currency Conversion", "GBP", "-10.00", "CNV1"),
                                payPalRow("05/11/2025", "09:00:00", "", "General Currency Conversion", "USD", "12.50", "CNV2"),
                            ),
                        ),
                    ),
                    OracleSource(OracleFile.Api("paypal-session", "PayPal API", PAYPAL_RESPONSES)),
                ),
            changedStrategy = "PayPal CSV",
        )

    val CURVE =
        OracleScenario(
            name = "Crypto.com card + Curve export",
            sources =
                listOf(
                    OracleSource(
                        OracleFile.Csv(
                            "card_transactions_record_20231120_210200.csv",
                            CARD_HEADERS,
                            listOf(cardRow("2023-11-19 21:15:00", "Crv*Amazon", "-12.99")),
                        ),
                    ),
                    OracleSource(
                        OracleFile.Csv(
                            "Transaction History 2023-11-19.csv",
                            CURVE_HEADERS,
                            listOf(
                                listOf("1", "2023-11-19", "AMZN Mktp UK", "7721", "5999", "GBP", "12.99"),
                                listOf("2", "2023-11-18", "Mavroni", "7721", "5999", "EUR", "50.00"),
                            ),
                        ),
                    ),
                ),
            changedStrategy = "Curve CSV",
            accounts = listOf("Crypto.com Card"),
            cardLast4 = mapOf("Crypto.com Card" to "7721"),
        )

    val BINANCE_KOINLY =
        OracleScenario(
            name = "Binance CSV + Koinly (reconciliation source)",
            sources =
                listOf(
                    OracleSource(
                        OracleFile.Csv(
                            "binance.csv",
                            BINANCE_HEADERS,
                            listOf(
                                listOf("53064551", "2021-05-20 10:00:00", "Spot", "Deposit", "BTC", "0.5", ""),
                                listOf(
                                    "53064551",
                                    "2021-05-26 19:49:05",
                                    "Spot",
                                    "Withdraw",
                                    "BTC",
                                    "-0.27986608",
                                    "Withdraw fee is included",
                                ),
                            ),
                        ),
                    ),
                    OracleSource(
                        OracleFile.Csv(
                            "koinly.csv",
                            KOINLY_HEADERS,
                            listOf(
                                koinlyRow(
                                    "K0",
                                    "2021-05-20 10:00:00",
                                    "deposit",
                                    to = Triple("Binance;binance", "0.5", "BTC;1"),
                                ),
                                koinlyRow(
                                    "K2",
                                    "2021-05-22 12:00:00",
                                    "trade",
                                    from = Triple("Binance;binance", "0.1", "BTC;1"),
                                    to = Triple("Binance;binance", "4000", "USDT;2"),
                                ),
                                koinlyRow(
                                    "K1",
                                    "2021-05-26 19:48:36",
                                    "transfer",
                                    from = Triple("Binance;binance", "0.27931608", "BTC;1"),
                                    to = Triple("Nexo;nexo", "0.27931608", "BTC;1"),
                                    fee = "0.00055",
                                ),
                            ),
                        ),
                    ),
                ),
            changedStrategy = "Binance CSV",
            manualEntries =
                listOf(
                    OracleManualEntry(
                        name = "Withdrawal fee",
                        description = "Withdrawal fee",
                        relationshipType = WellKnownIds.FEE_RELATIONSHIP_TYPE_NAME,
                        amount = "0.00055",
                    ),
                ),
            copiedRow = OracleCopiedRow("Koinly", "ID (read-only)", "K2", "To Amount", "4100"),
        )

    /**
     * Bybit's ledger exports and two downloads of its API: the first holds the deposit and the withdrawal, the second
     * (an incremental download overlapping it) the withdrawal again. Each movement is one transaction, whatever records it.
     */
    val BYBIT_CSV_API =
        OracleScenario(
            name = "Bybit CSV + overlapping API sessions",
            sources =
                listOf(
                    OracleSource(
                        OracleFile.Csv(
                            "AssetChangeDetails_spot_${BYBIT_UID}_20220101_20221231_0.csv",
                            listOf("Uid", "Type", "Coin", "Amount", "Wallet Balance", "Time(UTC)"),
                            listOf(
                                listOf(BYBIT_UID, "trade", "USDT", "-684.982144", "0.119229", "2022-01-05 13:18:18"),
                                listOf(BYBIT_UID, "trade", "KASTA", "492.8", "967.9244", "2022-01-05 13:18:18"),
                                listOf(BYBIT_UID, "tradingFee", "KASTA", "-0.4928", "967.4316", "2022-01-05 13:18:18"),
                                listOf(BYBIT_UID, "userDeposit", "USDT", "1346", "1346", "2022-01-02 14:36:12"),
                            ),
                        ),
                    ),
                    OracleSource(
                        OracleFile.Csv(
                            "AssetChangeDetails_fund_${BYBIT_UID}_20230101_20231231_0.csv",
                            listOf("Uid", "Date & Time(UTC)", "Coin", "QTY", "Type", "Account Balance", "Description"),
                            listOf(
                                listOf(BYBIT_UID, "2023-11-13 09:18:18", "BTC", "-0.00039664", "Withdraw", "0", "Withdrawal"),
                            ),
                        ),
                    ),
                    OracleSource(OracleFile.Api("bybit-session-1", "Bybit", listOf(BYBIT_DEPOSIT, BYBIT_WITHDRAWAL))),
                    OracleSource(OracleFile.Api("bybit-session-2", "Bybit", listOf(BYBIT_WITHDRAWAL))),
                ),
            changedStrategy = "Bybit Funding CSV",
        )

    /**
     * Binance's statement export and one API session of the same movements, as `BinanceCsvThenApiE2ETest` stages them:
     * a deposit the export can only give a placeholder for, a two-fill order the export folds into one trade, a Simple
     * Earn subscription, and two withdrawals the API reports net of their fee.
     */
    val BINANCE_CSV_API =
        OracleScenario(
            name = "Binance CSV + API session",
            sources =
                listOf(
                    OracleSource(
                        OracleFile.Csv(
                            "0452506e-8714-11ee-9934-06655da838d5-1.csv",
                            BINANCE_HEADERS,
                            listOf(
                                binanceRow("2023-11-14 22:13:21", "Deposit", "BTC", "0.01"),
                                binanceRow("2023-11-14 22:13:25", "Transaction Spend", "USDT", "-12000"),
                                binanceRow("2023-11-14 22:13:25", "Transaction Buy", "BTC", "0.3"),
                                binanceRow("2023-11-14 22:13:25", "Transaction Fee", "USDT", "-4"),
                                binanceRow("2023-11-14 22:13:25", "Transaction Fee", "USDT", "-8"),
                                binanceRow("2023-11-14 22:13:26", "Simple Earn Flexible Subscription", "XMR", "-5.81", "Binance Earn"),
                                binanceRow("2023-11-14 22:19:00", "Withdraw", "LINK", "-82.358", "Withdraw fee is included"),
                                binanceRow("2023-11-14 22:20:00", "Fiat Withdrawal", "GBP", "-1134.83"),
                            ),
                        ),
                    ),
                    OracleSource(OracleFile.Api("binance-session", "Binance", BINANCE_RESPONSES)),
                ),
            changedStrategy = "Binance CSV",
        )

    /**
     * Two Kraken downloads, as `KrakenExchangeApiE2ETest` stages them: the first holds two trades and a deposit, the
     * second (overlapping it) the same trades again and a withdrawal. Kraken has no CSV strategy, so (c) changes the API
     * strategy itself.
     */
    val KRAKEN_API =
        OracleScenario(
            name = "Kraken overlapping API sessions",
            sources =
                listOf(
                    OracleSource(
                        OracleFile.Api("kraken-session-1", "Kraken", listOf(KRAKEN_TRADES, KRAKEN_DEPOSITS, KRAKEN_DEPOSIT_STATUS)),
                    ),
                    OracleSource(OracleFile.Api("kraken-session-2", "Kraken", listOf(KRAKEN_TRADES, KRAKEN_WITHDRAWALS))),
                ),
            changedStrategy = "Kraken",
        )

    /**
     * Monzo's data export and two downloads of its API, all of one account: the export holds two payments, the first
     * download those two, the second (an incremental download overlapping it) the second payment again and a third.
     */
    val MONZO_CSV_API =
        OracleScenario(
            name = "Monzo CSV + overlapping API sessions",
            sources =
                listOf(
                    OracleSource(
                        monzoFile(
                            "MonzoDataExport_api.csv",
                            monzoRow("tx_api_1", "20/11/2023", "08:01:00", "Tesco", "-12.40", "TESCO STORES"),
                            monzoRow("tx_api_2", "21/11/2023", "18:30:00", "Landlord", "-900.00", "RENT"),
                        ),
                        account = "Monzo",
                    ),
                    OracleSource(
                        OracleFile.Api("monzo-session-1", "Monzo", listOf(MONZO_ACCOUNTS, monzoTransactions(MONZO_TX_1, MONZO_TX_2))),
                    ),
                    OracleSource(
                        OracleFile.Api("monzo-session-2", "Monzo", listOf(MONZO_ACCOUNTS, monzoTransactions(MONZO_TX_2, MONZO_TX_3))),
                    ),
                ),
            changedStrategy = "Monzo CSV",
        )

    /**
     * Two statements of the card that each record every payment (its QIF's and its PDF's, say): the second's
     * placeholders reconcile against the first's, which lost to the bank's records, so re-running the first alone
     * must leave the second's excluded as before.
     */
    val AMEX_TWO_STATEMENTS =
        OracleScenario(
            name = "Santander QIF + two American Express statements",
            sources =
                listOf(
                    OracleSource(OracleFile.Qif("santander.qif", santanderAmexPayments()), account = "Santander"),
                    OracleSource(OracleFile.Qif("amex.qif", amexStatement("9936181")), account = "AMERICAN EXPRESS"),
                    OracleSource(OracleFile.Qif("amex-pdf.qif", amexStatement("8836181")), account = "AMERICAN EXPRESS"),
                ),
            changedStrategy = "American Express (QIF)",
        )

    /**
     * A card movement into Curve, then two of Curve's own exports that repeat the same rows: the later export's rows
     * match the first's records, and the card's movement reconciles the per-card placeholder.
     */
    val CURVE_OVERLAP =
        OracleScenario(
            name = "Crypto.com card + two overlapping Curve exports",
            sources =
                listOf(
                    OracleSource(
                        OracleFile.Csv(
                            "card_transactions_record_20260510_100000.csv",
                            CARD_HEADERS,
                            listOf(cardRow("2026-05-02 11:05:08", "Crv*Lastpasscom London", "-32.31")),
                        ),
                    ),
                    OracleSource(OracleFile.Csv("Transactions 20260101-20260505.csv", CURVE_TRANSACTIONS_HEADERS, CURVE_TRANSACTIONS)),
                    OracleSource(
                        OracleFile.Csv("Transactions 20260101-20260601.csv", CURVE_TRANSACTIONS_HEADERS, CURVE_TRANSACTIONS.reversed()),
                    ),
                ),
            changedStrategy = "Curve CSV",
            accounts = listOf("Crypto.com Card"),
            cardLast4 = mapOf("Crypto.com Card" to "7721"),
        )

    /**
     * Two like top-ups a day apart, only the first of which the bank's payment to Freetrade explains: re-running the
     * bank's statement alone must not let the first top-up claim its twin as a duplicate of itself.
     */
    val FREETRADE_TWO_TOP_UPS =
        OracleScenario(
            name = "Monzo + Freetrade ISA with two like top-ups",
            sources =
                listOf(
                    OracleSource(
                        monzoFile(
                            "MonzoDataExport.csv",
                            monzoRow("tx_ft_1", "01/03/2026", "09:00:00", "Freetrade Limited", "-1000.00", "FREETRADE"),
                        ),
                        account = "Monzo",
                    ),
                    OracleSource(
                        OracleFile.Csv(
                            "freetrade_ISA_all_activity_max_07-11-2026.csv",
                            FREETRADE_HEADERS,
                            listOf(
                                freetradeCash("Top up", "TOP_UP", "2026-03-01T10:28:23.178Z", "1000.00"),
                                freetradeCash("Top up", "TOP_UP", "2026-03-02T10:28:23.178Z", "1000.00"),
                            ),
                        ),
                    ),
                ),
            changedStrategy = "Freetrade",
        )

    /** Two overlapping statements of one account: the later one's rows are all duplicates of the earlier one's records. */
    val SANTANDER_OVERLAP =
        OracleScenario(
            name = "Two overlapping Santander QIF statements",
            sources =
                listOf(
                    OracleSource(
                        OracleFile.Qif(
                            "santander.qif",
                            qif(listOf(SANTANDER_VANGUARD_1, SANTANDER_VANGUARD_2, SANTANDER_AMEX_DEBIT)),
                        ),
                        account = "Santander",
                    ),
                    OracleSource(
                        OracleFile.Qif("santander-later.qif", qif(listOf(SANTANDER_VANGUARD_1, SANTANDER_AMEX_DEBIT))),
                        account = "Santander",
                    ),
                ),
            changedStrategy = "Santander (QIF)",
        )

    val ALL: List<OracleScenario> =
        listOf(
            AMEX_TWO_STATEMENTS,
            CURVE_OVERLAP,
            FREETRADE_TWO_TOP_UPS,
            SANTANDER_OVERLAP,
            MONZO_JOINT,
            FREETRADE_MONZO,
            AMEX_SANTANDER,
            REVOLUT,
            PAYPAL_CARD,
            PAYPAL_SPLIT,
            PAYPAL_CSV_API,
            CURVE,
            BINANCE_KOINLY,
            BYBIT_CSV_API,
            BINANCE_CSV_API,
            KRAKEN_API,
            MONZO_CSV_API,
        )
}
