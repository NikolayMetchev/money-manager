package com.moneymanager.csvimporter

import com.moneymanager.builtin.BuiltInCsvStrategies
import com.moneymanager.builtin.FreetradeStrategies
import com.moneymanager.builtin.WiseStrategies
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvColumnId
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csvstrategy.AmountMode
import com.moneymanager.domain.model.csvstrategy.AmountParsingMapping
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig
import com.moneymanager.domain.model.csvstrategy.DateTimeParsingMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedAccountMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedCurrencyMapping
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.uuid.Uuid

class StrategySelectorTest {
    private val columns =
        listOf(
            CsvColumn(CsvColumnId(Uuid.random()), 0, "Date"),
            CsvColumn(CsvColumnId(Uuid.random()), 1, "Amount"),
            CsvColumn(CsvColumnId(Uuid.random()), 2, "Kind"),
        )
    private val headings = setOf("Date", "Amount", "Kind")

    private fun strategy(
        name: String,
        identificationColumns: Set<String> = headings,
        contentMatchRules: List<Condition> = emptyList(),
        fileNamePattern: String? = null,
    ): CsvImportStrategy {
        val now = Clock.System.now()
        return CsvImportStrategy(
            id = CsvImportStrategyId(Uuid.random()),
            name = name,
            config =
                CsvStrategyConfig(
                    identificationColumns = identificationColumns,
                    fieldMappings =
                        mapOf(
                            TransferField.SOURCE_ACCOUNT to
                                HardCodedAccountMapping(TransferField.SOURCE_ACCOUNT, AccountId(1)),
                            TransferField.TARGET_ACCOUNT to
                                HardCodedAccountMapping(TransferField.TARGET_ACCOUNT, AccountId(2)),
                            TransferField.TIMESTAMP to
                                DateTimeParsingMapping(
                                    fieldType = TransferField.TIMESTAMP,
                                    dateColumnName = "Date",
                                    dateFormat = "dd/MM/yyyy",
                                ),
                            TransferField.AMOUNT to
                                AmountParsingMapping(
                                    fieldType = TransferField.AMOUNT,
                                    mode = AmountMode.SINGLE_COLUMN,
                                    amountColumnName = "Amount",
                                ),
                            TransferField.CURRENCY to
                                HardCodedCurrencyMapping(TransferField.CURRENCY, CurrencyId(1L)),
                        ),
                    contentMatchRules = contentMatchRules,
                    fileNamePattern = fileNamePattern,
                ),
            createdAt = now,
            updatedAt = now,
        )
    }

    private fun rows(vararg kinds: String): List<CsvRow> =
        kinds.mapIndexed { index, kind -> CsvRow(rowIndex = index + 1L, values = listOf("01/01/2026", "1.00", kind)) }

    private val kindRule = Condition("Kind", ConditionOp.MATCHES, "^viban_")
    private val blankKindRule = Condition("Kind", ConditionOp.MATCHES, "^$")

    @Test
    fun `column mismatch returns null even with matching filename`() {
        val s = strategy("A", identificationColumns = setOf("Other"), fileNamePattern = "^fiat_")
        assertNull(listOf(s).selectForCsv("fiat_transactions.csv", columns, rows("viban_deposit")))
    }

    @Test
    fun `a file missing an optional column still matches by filename when nothing matches exactly`() {
        // The strategy knows an extra "Transaction Hash" column a later export added; this older file
        // has one fewer. No strategy matches the columns exactly, so the tolerant fallback + filename win.
        val fiat = strategy("Fiat", identificationColumns = headings + "Transaction Hash", fileNamePattern = "^fiat_")
        val selected = listOf(fiat).selectForCsv("fiat_transactions_record_2021.csv", columns, rows("viban_deposit"))
        assertEquals("Fiat", selected?.name)
    }

    @Test
    fun `an exact column match still wins over a tolerant candidate`() {
        val exact = strategy("Exact", fileNamePattern = "^fiat_")
        val superset = strategy("Superset", identificationColumns = headings + "Extra", fileNamePattern = "^fiat_")
        val selected = listOf(superset, exact).selectForCsv("fiat_x.csv", columns, rows(""))
        assertEquals("Exact", selected?.name)
    }

    @Test
    fun `a file with an unknown extra column is not misrouted by the tolerant fallback`() {
        // The strategy's identification columns are a strict subset of the file's, so the file carries a
        // column the strategy doesn't know — it must not tolerantly match.
        val s = strategy("A", identificationColumns = setOf("Date", "Amount"), fileNamePattern = "^fiat_")
        assertNull(listOf(s).selectForCsv("fiat_transactions.csv", columns, rows("viban_deposit")))
    }

    @Test
    fun `filename match beats higher content score`() {
        val byName = strategy("Card", fileNamePattern = "^card_")
        val byContent = strategy("Fiat", contentMatchRules = listOf(kindRule))
        val selected =
            listOf(byContent, byName).selectForCsv("card_transactions_record_1.csv", columns, rows("viban_deposit", "viban_deposit"))
        assertEquals("Card", selected?.name)
    }

    @Test
    fun `filename matching is case-insensitive and partial`() {
        val s = strategy("Card", fileNamePattern = "card_transactions")
        val selected = listOf(s).selectForCsv("CARD_TRANSACTIONS_RECORD_2026.CSV", columns, rows(""))
        assertEquals("Card", selected?.name)
    }

    @Test
    fun `content ties between filename matches break by score`() {
        val fiat = strategy("Fiat", contentMatchRules = listOf(kindRule), fileNamePattern = "transactions_record")
        val card = strategy("Card", contentMatchRules = listOf(blankKindRule), fileNamePattern = "transactions_record")
        val selected =
            listOf(card, fiat)
                .selectForCsv("fiat_transactions_record_1.csv", columns, rows("viban_deposit", "viban_card_top_up"))
        assertEquals("Fiat", selected?.name)
    }

    @Test
    fun `content match above threshold selects strategy when filename does not match`() {
        val fiat = strategy("Fiat", contentMatchRules = listOf(kindRule), fileNamePattern = "^fiat_")
        val selected = listOf(fiat).selectForCsv("renamed.csv", columns, rows("viban_deposit", "viban_card_top_up", "viban_withdrawal"))
        assertEquals("Fiat", selected?.name)
    }

    @Test
    fun `content match below half the sample is rejected`() {
        // A crypto_ file containing one viban row out of four must not route to the Fiat strategy.
        val fiat = strategy("Fiat", contentMatchRules = listOf(kindRule), fileNamePattern = "^fiat_")
        val selected =
            listOf(fiat).selectForCsv(
                "crypto_transactions_record_1.csv",
                columns,
                rows("referral_card_cashback", "reimbursement", "viban_purchase", "crypto_to_exchange_transfer"),
            )
        assertNull(selected)
    }

    @Test
    fun `blank kind content rule matches empty values`() {
        val card = strategy("Card", contentMatchRules = listOf(blankKindRule))
        val selected = listOf(card).selectForCsv("renamed.csv", columns, rows("", "", ""))
        assertEquals("Card", selected?.name)
    }

    @Test
    fun `signal-less strategy is the fallback when no signals match`() {
        val monzoLike = strategy("Monzo")
        val fiat = strategy("Fiat", contentMatchRules = listOf(kindRule), fileNamePattern = "^fiat_")
        val selected = listOf(fiat, monzoLike).selectForCsv("export.csv", columns, rows("payment", "payment"))
        assertEquals("Monzo", selected?.name)
    }

    @Test
    fun `null when only signal-bearing candidates exist and none match`() {
        val fiat = strategy("Fiat", contentMatchRules = listOf(kindRule), fileNamePattern = "^fiat_")
        val card = strategy("Card", contentMatchRules = listOf(blankKindRule), fileNamePattern = "^card_")
        assertNull(listOf(fiat, card).selectForCsv("crypto_x.csv", columns, rows("referral_card_cashback")))
    }

    @Test
    fun `empty rows fall through to fallback tier`() {
        val fallback = strategy("Fallback")
        val fiat = strategy("Fiat", contentMatchRules = listOf(kindRule))
        val selected = listOf(fiat, fallback).selectForCsv("empty.csv", columns, emptyList())
        assertEquals("Fallback", selected?.name)
    }

    @Test
    fun `malformed filename regex is ignored rather than failing selection`() {
        val broken = strategy("Broken", fileNamePattern = "([")
        val fallback = strategy("Fallback")
        val selected = listOf(broken, fallback).selectForCsv("anything.csv", columns, rows(""))
        assertEquals("Fallback", selected?.name)
    }

    @Test
    fun `fallback ties break deterministically by name`() {
        val b = strategy("B")
        val a = strategy("A")
        val selected = listOf(b, a).selectForCsv("x.csv", columns, rows(""))
        assertEquals("A", selected?.name)
    }

    @Test
    fun `a Curve export selects the Curve CSV strategy`() {
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        val curveColumns =
            listOf(
                CsvColumn(CsvColumnId(Uuid.random()), 0, ""),
                CsvColumn(CsvColumnId(Uuid.random()), 1, "Created Date"),
                CsvColumn(CsvColumnId(Uuid.random()), 2, "Merchant Name"),
                CsvColumn(CsvColumnId(Uuid.random()), 3, "Funding Card Last 4 Digits"),
                CsvColumn(CsvColumnId(Uuid.random()), 4, "Merchant MCC Code"),
                CsvColumn(CsvColumnId(Uuid.random()), 5, "Txn Currency"),
                CsvColumn(CsvColumnId(Uuid.random()), 6, "Txn Amount"),
            )
        val curveRows =
            listOf(
                CsvRow(rowIndex = 1L, values = listOf("1", "2026-06-16", "TFL", "7721", "4111", "GBP", "1.75")),
                CsvRow(rowIndex = 2L, values = listOf("2", "2026-06-15", "AMAZON", "1142", "5999", "GBP", "62.24")),
            )
        val selected = builtIns.selectForCsv("Transaction History 2026-06-16.csv", curveColumns, curveRows)
        assertEquals("Curve CSV", selected?.name)
    }

    @Test
    fun `the newer Curve export selects the same Curve CSV strategy`() {
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        val headings = listOf("Export Format", "Date (YYYY-MM-DD as UTC)", "Time (HH:MM:SS as UTC)", "Merchant", "Card Last 4 Digits")
        val columns = headings.mapIndexed { index, name -> CsvColumn(CsvColumnId(Uuid.random()), index, name) }
        val rows = listOf(CsvRow(rowIndex = 1L, values = listOf("v2", "2026-06-16", "10:00:00", "TFL", "7721")))

        assertEquals("Curve CSV", builtIns.selectForCsv("Transactions 2026-06-16.csv", columns, rows)?.name)
    }

    @Test
    fun `a Wise balance statement matches with and without its investment columns`() {
        val statement = WiseStrategies.buildWiseStatementCsvStrategy(Clock.System.now())
        val strategies = listOf(WiseStrategies.buildWiseCsvStrategy(Clock.System.now()), statement)

        listOf(emptySet(), statement.config.optionalColumns).forEach { investments ->
            val headings = statement.config.identificationColumns + investments
            val columns = headings.mapIndexed { index, name -> CsvColumn(CsvColumnId(Uuid.random()), index, name) }
            val selected = strategies.selectForCsv("statement_1_EUR.csv", columns, emptyList())
            assertEquals("Wise Statement CSV", selected?.name)
        }
    }

    @Test
    fun `a Wise export still selects the Wise CSV strategy alongside Curve`() {
        // Both Curve and Wise name their export "transaction-history"-ish, so this guards against the
        // Curve fileNamePattern hijacking a Wise file — the disjoint column sets must keep them apart.
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        val wiseHeaders =
            listOf(
                "ID",
                "Status",
                "Direction",
                "Created on",
                "Finished on",
                "Source fee amount",
                "Source fee currency",
                "Target fee amount",
                "Target fee currency",
                "Source name",
                "Source amount (after fees)",
                "Source currency",
                "Target name",
                "Target amount (after fees)",
                "Target currency",
                "Exchange rate",
                "Reference",
                "Batch",
                "Created by",
                "Category",
                "Note",
            )
        val wiseColumns = wiseHeaders.mapIndexed { i, name -> CsvColumn(CsvColumnId(Uuid.random()), i, name) }
        val wiseRow =
            CsvRow(
                rowIndex = 1L,
                values =
                    listOf(
                        "TRANSFER-1",
                        "COMPLETED",
                        "OUT",
                        "2026-05-30 08:01:36",
                        "2026-05-30 08:01:50",
                        "0.00",
                        "EUR",
                        "",
                        "",
                        "Nikolay",
                        "150.0",
                        "EUR",
                        "Teodora",
                        "150.0",
                        "EUR",
                        "1.0",
                        "gift",
                        "",
                        "Nikolay",
                        "General",
                        "",
                    ),
            )
        val selected = builtIns.selectForCsv("transaction-history.csv", wiseColumns, listOf(wiseRow))
        assertEquals("Wise CSV", selected?.name)
    }

    private val binanceHeaders = listOf("User_ID", "UTC_Time", "Account", "Operation", "Coin", "Change", "Remark")

    private fun binanceColumns(headers: List<String>) = headers.mapIndexed { i, name -> CsvColumn(CsvColumnId(Uuid.random()), i, name) }

    private fun binanceRow(
        index: Long,
        values: List<String>,
    ) = CsvRow(rowIndex = index, values = values)

    @Test
    fun `a modern Binance export selects the Binance CSV strategy`() {
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        val rows =
            List(4) { i ->
                binanceRow(
                    i.toLong(),
                    listOf("53064551", "2021-01-01 00:58:16", "Spot", "BNB Vault Rewards", "ASR", "0.00294372", ""),
                )
            }
        // Binance names its exports with bare UUIDs, so only the columns + content can identify one.
        val selected = builtIns.selectForCsv("bc9a136a-8713-11ee-8edb-06655da838d5-1.csv", binanceColumns(binanceHeaders), rows)
        assertEquals("Binance CSV", selected?.name)
    }

    @Test
    fun `a legacy Binance export without User_ID selects no strategy`() {
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        val legacyHeaders = binanceHeaders.drop(1)
        val rows =
            List(4) { i ->
                binanceRow(i.toLong(), listOf("2020-10-11 09:31:32", "Spot", "Savings purchase", "BNB", "-4.82096423", ""))
            }
        // The legacy columns are a strict subset of the modern ones, so the tolerant fallback does make
        // the Binance strategy a candidate - the content rule on User_ID is what rejects it. Legacy
        // exports use a different Operation vocabulary and would double-book every event.
        assertNull(builtIns.selectForCsv("20210424.csv", binanceColumns(legacyHeaders), rows))
    }

    private val bybitSpotHeaders = listOf("Uid", "Type", "Coin", "Amount", "Wallet Balance", "Time(UTC)")

    @Test
    fun `each Bybit wallet ledger selects its own strategy`() {
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        val spot = listOf(binanceRow(0, listOf("12345678", "trade", "USDT", "-15.42", "685.10", "2022-01-05 13:18:18")))
        assertEquals(
            "Bybit Spot CSV",
            builtIns.selectForCsv("AssetChangeDetails_spot_12345678_20220101_20221231_0.csv", binanceColumns(bybitSpotHeaders), spot)?.name,
        )
        val fundHeaders = listOf("Uid", "Date & Time(UTC)", "Coin", "QTY", "Type", "Account Balance", "Description")
        val fund = listOf(binanceRow(0, listOf("12345678", "2023-11-13 09:18:18", "BTC", "-0.00039664", "Withdraw", "0", "Withdrawal")))
        assertEquals(
            "Bybit Funding CSV",
            builtIns.selectForCsv("AssetChangeDetails_fund_12345678_20230101_20231231_0.csv", binanceColumns(fundHeaders), fund)?.name,
        )
    }

    @Test
    fun `an older Bybit export without Uid selects no strategy`() {
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        // The 2023-era spot_part export holds the same rows as the newer one, minus the Uid column.
        val rows = listOf(binanceRow(0, listOf("trade", "USDT", "-15.42", "685.10", "2022-01-05 13:18:18")))
        assertNull(
            builtIns.selectForCsv("spot_part-00000-177102ab-c000.csv", binanceColumns(bybitSpotHeaders.drop(1)), rows),
        )
    }

    @Test
    fun `one Koinly strategy selects both export formats`() {
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        val koinly = builtIns.single { it.name == "Koinly" }
        assertEquals(setOf("Parent ID (read-only)", "Method Name (read-only)"), koinly.config.optionalColumns)

        fun select(headings: Set<String>): String? {
            val names = headings.toList()
            val csvColumns = names.mapIndexed { i, name -> CsvColumn(CsvColumnId(Uuid.random()), i, name) }
            val row = CsvRow(rowIndex = 1L, values = names.map { "" })
            return builtIns.selectForCsv("transactions.csv", csvColumns, listOf(row))?.name
        }
        val required = koinly.config.identificationColumns
        // The older export, the newer one, and one with only one of the added columns.
        assertEquals("Koinly", select(required))
        assertEquals("Koinly", select(required + koinly.config.optionalColumns))
        assertEquals("Koinly", select(required + "Method Name (read-only)"))
        // A column the strategy knows nothing of makes it a different export.
        assertNull(select(required + "Something Else"))
    }

    @Test
    fun `one Accointing strategy selects both export formats`() {
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        val accointing = builtIns.single { it.name == "Accointing" }

        fun select(headings: Set<String>): String? {
            val names = headings.toList()
            val csvColumns = names.mapIndexed { i, name -> CsvColumn(CsvColumnId(Uuid.random()), i, name) }
            val row = CsvRow(rowIndex = 1L, values = names.map { "" })
            return builtIns.selectForCsv("history.xlsx", csvColumns, listOf(row))?.name
        }
        val required = accointing.config.identificationColumns
        assertEquals("Accointing", select(required))
        assertEquals("Accointing", select(required + "providerId"))
        // The upload template names no wallet, and its rows come back in the export: it stays unselected.
        assertNull(select(setOf("transactionType", "date", "inBuyAmount", "inBuyAsset", "outSellAmount", "outSellAsset")))
    }

    @Test
    fun `a Freetrade export selects the Freetrade strategy when its file name says the account type`() {
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        val names =
            FreetradeStrategies
                .buildFreetradeCsvStrategy(Clock.System.now())
                .config.identificationColumns
                .toList()
        val csvColumns = names.mapIndexed { i, name -> CsvColumn(CsvColumnId(Uuid.random()), i, name) }
        val row = CsvRow(rowIndex = 1L, values = names.map { "" })

        fun select(fileName: String) = builtIns.selectForCsv(fileName, csvColumns, listOf(row))?.name

        assertEquals("Freetrade", select("freetrade_ISA_all_activity_max_07-11-2026.csv"))
        assertEquals("Freetrade", select("freetrade_GIA_all_activity_max_07-11-2026.csv"))
        assertEquals("Freetrade", select("ISA.csv"))
        assertNull(select("freetrade_SIPP_all_activity_max_07-11-2026.csv"))
        // Part of a longer word isn't the account type.
        assertNull(select("visa.csv"))
    }

    @Test
    fun `a Marcus export selects the Marcus strategy by its columns`() {
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        val names = listOf("TransactionDate", "Description", "Value", "AccountBalance", "AccountName", "AccountNumber")
        val csvColumns = names.mapIndexed { i, name -> CsvColumn(CsvColumnId(Uuid.random()), i, name) }
        val row = CsvRow(rowIndex = 1L, values = listOf("20200505", "Transfer from 40005678", "22.50", "122.50", "Main", "40001234"))

        assertEquals("Marcus CSV", builtIns.selectForCsv("Transactions 40001234 2020-05-10 11_04.csv", csvColumns, listOf(row))?.name)
    }

    @Test
    fun `a Revolut statement selects the Revolut strategy by its columns`() {
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        val names =
            listOf("Type", "Product", "Started Date", "Completed Date", "Description", "Amount", "Fee", "Currency", "State", "Balance")
        val csvColumns = names.mapIndexed { i, name -> CsvColumn(CsvColumnId(Uuid.random()), i, name) }
        val row =
            CsvRow(
                rowIndex = 1L,
                values =
                    listOf(
                        "Card Payment",
                        "Current",
                        "2018-05-30 15:23:24",
                        "2018-05-30 15:23:24",
                        "Deichmann",
                        "-22.35",
                        "0.00",
                        "GBP",
                        "COMPLETED",
                        "348.12",
                    ),
            )

        assertEquals(
            "Revolut CSV",
            builtIns.selectForCsv("account-statement_2018-05-01_2026-11-08_en-gb_3e1b0f.csv", csvColumns, listOf(row))?.name,
        )
    }

    @Test
    fun `a Celsius export selects the Celsius strategy by its spaced headers`() {
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        val names =
            listOf(
                "Internal id",
                " Date and time",
                " Transaction type",
                " Coin type",
                " Coin amount",
                " USD Value",
                " Original Reward Coin",
                " Reward Amount In Original Coin",
                " Confirmed",
            )
        val csvColumns = names.mapIndexed { i, name -> CsvColumn(CsvColumnId(Uuid.random()), i, name) }
        val row = CsvRow(rowIndex = 1L, values = names.map { "" })

        assertEquals("Celsius CSV", builtIns.selectForCsv("transactions-export-1.csv", csvColumns, listOf(row))?.name)
    }

    @Test
    fun `a Monzo export still selects the Monzo CSV strategy alongside Binance`() {
        val builtIns = BuiltInCsvStrategies.all(Clock.System.now(), CurrencyId(1))
        val monzo = builtIns.single { it.name == "Monzo CSV" }
        val monzoColumns =
            monzo.config.identificationColumns
                .toList()
                .mapIndexed { i, name -> CsvColumn(CsvColumnId(Uuid.random()), i, name) }
        val monzoRow = CsvRow(rowIndex = 1L, values = monzo.config.identificationColumns.map { "" })
        assertEquals("Monzo CSV", builtIns.selectForCsv("monzo.csv", monzoColumns, listOf(monzoRow))?.name)
    }
}
