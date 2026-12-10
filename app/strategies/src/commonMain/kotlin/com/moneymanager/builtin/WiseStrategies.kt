package com.moneymanager.builtin

import com.moneymanager.builtin.StatementDefaults.QIF_STATEMENT_RECONCILE_WINDOW_SECONDS
import com.moneymanager.builtin.StatementDefaults.STATEMENT_PLACEHOLDER_WINDOW
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.csvstrategy.AmountMode
import com.moneymanager.domain.model.csvstrategy.AmountParsingMapping
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig
import com.moneymanager.domain.model.csvstrategy.CurrencyLookupMapping
import com.moneymanager.domain.model.csvstrategy.DateTimeParsingMapping
import com.moneymanager.domain.model.csvstrategy.DirectColumnMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedTimezoneMapping
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.AccountIdentifier
import com.moneymanager.domain.model.rules.AccountNaming
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import com.moneymanager.domain.model.rules.Extraction
import com.moneymanager.domain.model.rules.FeeRule
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.RuleValue
import com.moneymanager.domain.model.rules.SettlementWindow
import com.moneymanager.domain.model.rules.ValueExpr
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** Built-in Wise CSV strategy. */
object WiseStrategies {
    private val wiseCsvStrategyId: Uuid = Uuid.parse("00000000-0000-0000-0000-000000000003")
    private val wiseStatementCsvStrategyId: Uuid = Uuid.parse("00000000-0000-0000-0000-000000000040")

    /** The one account every Wise currency balance lives in (an account holds one balance per currency). */
    private const val WISE_ACCOUNT = "Wise"

    /**
     * Wise itself paying interest. Its charges are fees like any other, booked to the Wise account's fee account, so
     * interest keeps an account of its own rather than netting against them.
     */
    private const val WISE_INTEREST_ACCOUNT = "Wise Interest"

    /** Columns the Wise strategy's rules write: a balance-to-balance conversion's credited currency and amount. */
    private const val WISE_TO_CURRENCY_COLUMN = "Conversion currency"
    private const val WISE_TO_AMOUNT_COLUMN = "Conversion amount"

    /**
     * Builds the built-in Wise CSV import strategy for Wise's transaction-history.csv export.
     *
     * Each row carries both sides of the transaction (Source and Target columns) and a Direction
     * column saying which side is the user's Wise balance. A row preprocessing rule swaps the
     * Source/Target values for IN rows so all field mappings can read the Source-side columns,
     * then flips the resolved accounts. Every row books to the one account "Wise", which holds a
     * balance per currency, as Revolut's does. A balance-to-balance conversion (same name on both
     * sides, different currencies) is a trade inside that account: the source currency out, the
     * target currency in. Wise's own charges (paid to "TransferWise": the monthly "Assets fee", a card order) are
     * fees, booked to the Wise account's fee account, and Wise itself as the counterparty ("Wise", paying interest) is
     * "Wise Interest", so it never collides with the own account.
     *
     * Wise's export omits interest-earned rows, but each monthly "Assets fee" (wise-id like
     * `ACCRUAL_CHARGE-…`) implies one, so a manual-entry rule asks for the interest, paid by
     * "Wise Interest".
     */
    fun buildWiseCsvStrategy(now: Instant): CsvImportStrategy {
        val fieldMappings =
            mapOf(
                accountFromRules(TransferField.SOURCE_ACCOUNT),
                accountFromRules(TransferField.TARGET_ACCOUNT),
                TransferField.TIMESTAMP to
                    DateTimeParsingMapping(
                        fieldType = TransferField.TIMESTAMP,
                        dateColumnName = "Created on",
                        dateFormat = "yyyy-MM-dd",
                        dateTimeFormat = "yyyy-MM-dd HH:mm:ss",
                    ),
                TransferField.DESCRIPTION to
                    DirectColumnMapping(
                        fieldType = TransferField.DESCRIPTION,
                        value = ValueExpr(listOf("Reference", "Note", "Category", "Target name")),
                    ),
                TransferField.AMOUNT to
                    AmountParsingMapping(
                        fieldType = TransferField.AMOUNT,
                        mode = AmountMode.SINGLE_COLUMN,
                        amountColumnName = "Source amount (after fees)",
                    ),
                TransferField.CURRENCY to
                    CurrencyLookupMapping(fieldType = TransferField.CURRENCY, value = ValueExpr(listOf("Source currency"))),
                TransferField.TIMEZONE to
                    HardCodedTimezoneMapping(
                        fieldType = TransferField.TIMEZONE,
                        timezoneId = "UTC",
                    ),
                // Blank except on a conversion, whose rule fills them in: only that row is a trade.
                TransferField.TO_AMOUNT to
                    AmountParsingMapping(
                        fieldType = TransferField.TO_AMOUNT,
                        mode = AmountMode.SINGLE_COLUMN,
                        amountColumnName = WISE_TO_AMOUNT_COLUMN,
                    ),
                TransferField.TO_CURRENCY to
                    CurrencyLookupMapping(fieldType = TransferField.TO_CURRENCY, value = ValueExpr(listOf(WISE_TO_CURRENCY_COLUMN))),
            )
        val conversion =
            listOf(
                Condition("Source name", ConditionOp.EQUALS_PATH, otherPath = "Target name"),
                Condition("Source name", ConditionOp.NOT_BLANK),
                Condition("Source currency", ConditionOp.NOT_EQUALS_PATH, otherPath = "Target currency"),
            )
        val rules =
            listOf(
                // The history calls a card payment CARD_TRANSACTION-n where the balance statement (and the API) say
                // CARD-n: one id, so the two exports of a payment are one transaction.
                rule(
                    RuleAction.SetValue(
                        "ID",
                        RuleValue.read("ID", extraction = Extraction("^CARD_TRANSACTION-(\\d+)$", "CARD-$1")),
                    ),
                    name = "Card payments take the balance statement's id",
                ),
                attribute("ID", "wise-id", unique = true),
                attribute("Status", "wise-status"),
                attribute("Direction", "wise-direction"),
                attribute("Exchange rate", "wise-exchange-rate"),
                attribute("Category", "wise-category"),
                attribute("Note", "note"),
                attribute("Created by", "wise-created-by"),
                // An IN row's Wise balance is its Target: swap the sides so every mapping reads the Source
                // columns, then flip the resolved accounts back.
                rule(
                    RuleAction.SwapValues("Source name", "Target name"),
                    RuleAction.SwapValues("Source amount (after fees)", "Target amount (after fees)"),
                    RuleAction.SwapValues("Source currency", "Target currency"),
                    RuleAction.Flip,
                    conditions = listOf(Condition("Direction", ConditionOp.EQUALS, value = "IN")),
                ),
                accounts(AccountSide.SOURCE, fixedNaming("Source currency", WISE_ACCOUNT)),
                rule(
                    RuleAction.SetValue(WISE_TO_CURRENCY_COLUMN, RuleValue.read("Target currency")),
                    RuleAction.SetValue(WISE_TO_AMOUNT_COLUMN, RuleValue.read("Target amount (after fees)")),
                    conditions = conversion,
                    name = "A balance-to-balance conversion is a trade: the target currency comes in",
                ),
                accounts(AccountSide.TARGET, fixedNaming("Target currency", WISE_ACCOUNT), conditions = conversion),
                accounts(
                    AccountSide.TARGET,
                    fixedNaming("Target name", WISE_INTEREST_ACCOUNT),
                    conditions = listOf(Condition("Target name", ConditionOp.EQUALS, value = WISE_ACCOUNT)),
                ),
                accounts(AccountSide.TARGET, AccountNaming(value = ValueExpr.of("Target name", "Source name"))),
                fee(
                    FeeRule(amount = ValueExpr(listOf("Source fee amount"))),
                    conditions = listOf(Condition("Direction", ConditionOp.EQUALS, value = "OUT")),
                ),
                // The history names Wise itself "TransferWise" on what it charges: the monthly assets fee, a card order. After
                // the source fee, so a charge that carried a fee of its own keeps both amounts (a row books one fee).
                wholeFeeWhen("Source amount (after fees)", "Target name", "^TransferWise$"),
                rule(
                    RuleAction.ManualEntry(
                        name = "Interest earned",
                        description = "Interest earned",
                        relationshipType = "interest",
                        counterparty = WISE_INTEREST_ACCOUNT,
                    ),
                    conditions = listOf(Condition("ID", ConditionOp.STARTS_WITH, value = "ACCRUAL_CHARGE-")),
                ),
            )
        val identificationColumns =
            setOf(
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
        return CsvImportStrategy(
            id = CsvImportStrategyId(wiseCsvStrategyId),
            name = "Wise CSV",
            config =
                CsvStrategyConfig(
                    identificationColumns = identificationColumns,
                    fieldMappings = fieldMappings,
                    rules = rules,
                ),
            createdAt = now,
            updatedAt = now,
        )
    }

    /**
     * Builds the strategy for Wise's balance statement export (`statement_<balance>_<currency>_<from>_<to>.csv`), one
     * file per currency, with a signed `Amount` that is what the balance moved by (any fee included) and the
     * `Running Balance` after it. Rows book to the same "Wise" account as [buildWiseCsvStrategy], under the same
     * `wise-id`s. Times are the account's own, UK time. A balance that holds investments adds the columns ending `-0`.
     *
     * A conversion is a row in each currency's statement: the debit books the trade, naming what it bought, and the
     * credit is skipped. The statement lists interest itself, so unlike the history nothing is left to enter by hand.
     */
    fun buildWiseStatementCsvStrategy(now: Instant): CsvImportStrategy {
        val fieldMappings =
            mapOf(
                accountFromRules(TransferField.SOURCE_ACCOUNT),
                accountFromRules(TransferField.TARGET_ACCOUNT),
                TransferField.TIMESTAMP to
                    DateTimeParsingMapping(
                        fieldType = TransferField.TIMESTAMP,
                        dateColumnName = "Date Time",
                        dateFormat = "dd-MM-yyyy",
                        dateTimeFormat = "dd-MM-yyyy HH:mm:ss.SSS|dd-MM-yyyy HH:mm:ss|dd-MM-yyyy H:mm:ss",
                    ),
                TransferField.DESCRIPTION to
                    DirectColumnMapping(
                        fieldType = TransferField.DESCRIPTION,
                        value = ValueExpr(listOf("Payment Reference", "Note", "Description")),
                    ),
                TransferField.AMOUNT to
                    AmountParsingMapping(
                        fieldType = TransferField.AMOUNT,
                        mode = AmountMode.SINGLE_COLUMN,
                        amountColumnName = "Amount",
                    ),
                TransferField.CURRENCY to
                    CurrencyLookupMapping(fieldType = TransferField.CURRENCY, value = ValueExpr(listOf("Currency"))),
                TransferField.TIMEZONE to
                    HardCodedTimezoneMapping(fieldType = TransferField.TIMEZONE, timezoneId = "Europe/London"),
                TransferField.TO_AMOUNT to
                    AmountParsingMapping(
                        fieldType = TransferField.TO_AMOUNT,
                        mode = AmountMode.SINGLE_COLUMN,
                        amountColumnName = WISE_TO_AMOUNT_COLUMN,
                    ),
                TransferField.TO_CURRENCY to
                    CurrencyLookupMapping(fieldType = TransferField.TO_CURRENCY, value = ValueExpr(listOf(WISE_TO_CURRENCY_COLUMN))),
            )
        val conversion = Condition("Transaction Details Type", ConditionOp.EQUALS, value = "CONVERSION")
        val conversionDebit = listOf(conversion, Condition("Amount", ConditionOp.NEGATIVE))
        val rules =
            listOf(
                rule(
                    RuleAction.Skip,
                    conditions = listOf(conversion, Condition("Amount", ConditionOp.POSITIVE)),
                    name = "A conversion's credit is booked by its debit, in the other currency's statement",
                ),
                attribute("TransferWise ID", "wise-id", unique = true),
                attribute("Transaction Details Type", "wise-type"),
                attribute("Exchange Rate", "wise-exchange-rate"),
                attribute("Note", "note"),
                attribute("Card Last Four Digits", "wise-card-last4"),
                balance("Running Balance"),
                incomingWhenPositive("Amount"),
                accounts(AccountSide.SOURCE, fixedNaming("Currency", WISE_ACCOUNT)),
                rule(
                    RuleAction.SetValue(WISE_TO_CURRENCY_COLUMN, RuleValue.read("Exchange To")),
                    RuleAction.SetValue(WISE_TO_AMOUNT_COLUMN, RuleValue.read("Exchange To Amount")),
                    conditions = conversionDebit,
                    name = "A balance-to-balance conversion is a trade: the target currency comes in",
                ),
                accounts(AccountSide.TARGET, fixedNaming("Currency", WISE_ACCOUNT), conditions = conversionDebit),
                // Wise's own charges and interest name no counterparty: a charge is a fee, interest comes from Wise.
                wholeFeeWhen("Amount", "Transaction Details Type", "^ACCRUAL_CHARGE$"),
                accounts(
                    AccountSide.TARGET,
                    fixedNaming("Currency", WISE_INTEREST_ACCOUNT),
                    conditions = listOf(Condition("Transaction Details Type", ConditionOp.EQUALS, value = "ASSETS_DISTRIBUTION")),
                ),
                // A payee's IBAN or account number identifies who was paid whatever the payee is called: the
                // account holding it takes the payment, and one that doesn't exist yet is created holding it. A row naming no
                // one falls back to its description.
                accounts(
                    AccountSide.TARGET,
                    naming(
                        "Merchant",
                        "Payee Name",
                        "Payer Name",
                        "Description",
                        identifiedBy =
                            AccountIdentifier(
                                WellKnownIds.ACCOUNT_EXTERNAL_ID_ATTR_TYPE_NAME,
                                ValueExpr.of("Payee Account Number"),
                            ),
                    ),
                ),
            )
        return CsvImportStrategy(
            id = CsvImportStrategyId(wiseStatementCsvStrategyId),
            name = "Wise Statement CSV",
            config =
                CsvStrategyConfig(
                    identificationColumns =
                        setOf(
                            "TransferWise ID",
                            "Date",
                            "Date Time",
                            "Amount",
                            "Currency",
                            "Description",
                            "Payment Reference",
                            "Running Balance",
                            "Exchange From",
                            "Exchange To",
                            "Exchange Rate",
                            "Payer Name",
                            "Payee Name",
                            "Payee Account Number",
                            "Merchant",
                            "Card Last Four Digits",
                            "Card Holder Full Name",
                            "Attachment",
                            "Note",
                            "Total fees",
                            "Exchange To Amount",
                            "Transaction Type",
                            "Transaction Details Type",
                        ),
                    optionalColumns =
                        setOf(
                            "Asset Base Currency Unit Price Amount-0",
                            "Asset Base Currency Unit Price Currency-0",
                            "Effective trade rate-0",
                            "Settlement Currency Unit Price Amount-0",
                            "Settlement Currency Unit Price Currency-0",
                            "Trade Side-0",
                            "Traded Asset Id Type-0",
                            "Traded Asset Id Value-0",
                            "Traded Units-0",
                        ),
                    fieldMappings = fieldMappings,
                    rules = rules,
                    crossSourceReconcileWindow = SettlementWindow.Elapsed(QIF_STATEMENT_RECONCILE_WINDOW_SECONDS),
                    placeholderReconcileWindow = STATEMENT_PLACEHOLDER_WINDOW,
                ),
            createdAt = now,
            updatedAt = now,
        )
    }
}
