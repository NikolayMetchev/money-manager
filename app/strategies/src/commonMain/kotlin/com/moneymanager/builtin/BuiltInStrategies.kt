package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.BankPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.text

/** The strategies the app knows before a catalogue is installed: as data, which `StrategyJson` writes to a file. */
val builtInStrategies: List<Strategy> by lazy {
    listOf(
        MONZO_CSV,
        MONZO_API,
        MARCUS_CSV,
        STARLING_API,
        WISE_CSV,
        WISE_STATEMENT_CSV,
        WISE_API,
        REVOLUT_CSV,
        PAYPAL_CSV,
        PAYPAL_API,
        CURVE_CSV,
        CURVE_HISTORY_CSV,
        FREETRADE_CSV,
        CELSIUS_CSV,
        CRYPTO_COM_CARD_CSV,
        CRYPTO_COM_CARD_EXCEL,
        CRYPTO_COM_CASH_CSV,
        CRYPTO_COM_CRYPTO_CSV,
        CRYPTO_COM_EXCHANGE_API,
        CRYPTO_COM_EXCHANGE_TRADES_CSV,
        CRYPTO_COM_EXCHANGE_ORDERS_CSV,
        CRYPTO_COM_EXCHANGE_TRANSACTIONS_CSV,
        BINANCE_CSV,
        BINANCE_API,
        BYBIT_SPOT_CSV,
        BYBIT_FUNDING_CSV,
        BYBIT_UNIFIED_CSV,
        BYBIT_API,
        KRAKEN_API,
        COINBASE_API,
        REVOLUT_X_API,
        UK_PAYSLIP_PDF,
        UK_P60_PDF,
        TYPED_PAY,
        KOINLY_CSV,
        ACCOINTING_EXCEL,
        GNUCASH_SQLITE,
        MONEY_MANAGER_SQLITE,
        SANTANDER_QIF,
        AMERICAN_EXPRESS_QIF,
        AMERICAN_EXPRESS_PDF,
        BARCLAYCARD_CSV,
        BARCLAYCARD_OFX,
    )
}

/**
 * Marcus by Goldman Sachs savings exports: one signed GBP row per movement, dated without a time. Marcus names both ends only by
 * account number, without a sort code: its own in `AccountNumber`, the other in the description ("Transfer from 40005678"). So a
 * transfer a bank feed records, naming the accounts by sort code and number, lands on the same two accounts. The export has no
 * transaction id, but its running balance makes each row unique, and overlapping exports repeat a row exactly, so the account,
 * date, amount and balance identify a row.
 */
private val MARCUS_CSV: Strategy
    get() =
        Strategy(
            name = "Marcus CSV",
            institution = "Marcus",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns = listOf("TransactionDate", "Description", "Value", "AccountBalance", "AccountName", "AccountNumber"),
                ),
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                time = Value.Time(read = text("{TransactionDate}"), formats = listOf("yyyyMMdd")),
                                description = text("{Description}"),
                                identifiers = mapOf("Marcus row" to text("{AccountNumber} {TransactionDate} {Value} {AccountBalance}")),
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account =
                                                    described(
                                                        AccountPart(
                                                            name = text("Marcus"),
                                                            bank = BankPart(country = text("GB"), number = text("{AccountNumber}")),
                                                        ),
                                                    ),
                                                asset = AssetPart(currency = text("GBP")),
                                                amount = text("{Value}"),
                                            ),
                                        "balance" to
                                            LinePart(
                                                standing = LineIs.BALANCE,
                                                account =
                                                    described(
                                                        AccountPart(
                                                            name = text("Marcus"),
                                                            bank = BankPart(country = text("GB"), number = text("{AccountNumber}")),
                                                        ),
                                                    ),
                                                asset = AssetPart(currency = text("GBP")),
                                                amount = text("{AccountBalance}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A transfer to or from another account",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Description}"),
                                    matches = """^(?:Transfer from|Withdrawal to)\s+\d+$""",
                                ),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "other" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account =
                                                    described(
                                                        AccountPart(
                                                            name =
                                                                Value.Cases(
                                                                    read = text("{Description}"),
                                                                    cases =
                                                                        listOf(
                                                                            Case(matches = """(\d+)$""", gives = text("Account $1")),
                                                                        ),
                                                                ),
                                                            bank =
                                                                BankPart(
                                                                    country = text("GB"),
                                                                    number =
                                                                        Value.Cases(
                                                                            read = text("{Description}"),
                                                                            cases =
                                                                                listOf(
                                                                                    Case(matches = """(\d+)$""", gives = text("$1")),
                                                                                ),
                                                                        ),
                                                                ),
                                                        ),
                                                    ),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Interest",
                        conditions = listOf(Condition(value = text("{Description}"), matches = """^Interest\b""")),
                        then =
                            Then(
                                lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("Marcus Interest"))),
                            ),
                    ),
                    Rule(
                        name = "Anything else",
                        then =
                            Then(
                                lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("{Description}"))),
                            ),
                    ),
                ),
        )
