package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Sign
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.text

/** How card statements write a payment through Curve: `CRV*Sainsburys`, `Refund: CRV*NATIONAL LOTTERY   London   GBR`. */
private const val CURVE_THROUGH =
    "(?i)^(?:Refund: |Refund reversal: |Cancellation: " +
""")?CRV\*\s*(.+?)(?:\s{2,}.*)?$"""

/**
 * Curve's transaction export (`Transactions <dates>.csv`). Curve is a card that passes each payment on to another card, so a
 * row is money passing through the account "Curve": the card it names by its last four digits pays Curve, and Curve pays the
 * merchant, in what the card was charged (`Txn Amount (Funding Card)`, a Curve fee included). Those are the record's four
 * lines, in the order the money moved: the card, Curve in, Curve out, the merchant. The card's own statement writes the same
 * payment `CRV*<merchant>`, which Curve's account gives as its way of writing money through it, so the card's claim is met
 * by Curve's record, and Curve names the merchant. Four digits don't name an account: until a person says whose card it is,
 * or the card's statement meets the record, the card's side waits on Unidentified.
 *
 * Curve Cash, Curve's rewards, is a balance of points (`CPT`, Curve's own code) on the account "Curve Cash", and never passes
 * through Curve: a row with no `Type` earns points from Curve Cashback, and one paid with the Curve Cash card spends them on
 * the merchant. What was spent abroad, in what currency, and Curve's fee are kept as details. Times are UTC. The export has no
 * transaction id, and overlapping exports repeat a row exactly, so its time, card, amount, merchant and type identify it:
 * Curve Cash spent and given back in the same second differ only by type. A row of nothing, a card checked for £0, moves
 * nothing.
 */
internal val CURVE_CSV: Strategy
    get() =
        Strategy(
            name = "Curve CSV",
            institution = "Curve",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns =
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
                        ),
                ),
            rules =
                listOf(
                    Rule(
                        name = "Nothing moved",
                        conditions =
                            listOf(
                                Condition(value = text("{Txn Amount (Funding Card)}"), sign = Sign.POSITIVE, not = true),
                                Condition(value = text("{Txn Amount (Funding Card)}"), sign = Sign.NEGATIVE, not = true),
                            ),
                        then = Then(skip = text("Moves nothing")),
                    ),
                    Rule(
                        then =
                            Then(
                                time =
                                    Value.Time(
                                        read = text("{Date (YYYY-MM-DD as UTC)} {Time (HH:MM:SS as UTC)}"),
                                        formats = listOf("yyyy-MM-dd HH:mm:ss"),
                                        zone = text("UTC"),
                                    ),
                                description = text("{Merchant}"),
                                identifiers =
                                    mapOf(
                                        "Curve row" to
                                            text(
                                                "{Date (YYYY-MM-DD as UTC)} {Time (HH:MM:SS as UTC)} {Card Last " +
                                                    "4 Digits} {Txn Amount (Funding Card)} {Merchant} {Type}",
                                            ),
                                    ),
                                attributes =
                                    mapOf(
                                        "Curve card" to text("{Card Name}"),
                                        "Bank's category" to text("{Category}"),
                                        "Notes" to text("{Notes}"),
                                        "Curve fee" to text("{Fees}"),
                                        "Foreign amount" to text("{Txn Amount (Foreign Spend)}"),
                                        "Foreign currency" to text("{Txn Currency (Foreign Spend)}"),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Curve Cash earned",
                        conditions =
                            listOf(
                                Condition(value = text("{Card Name}"), isAny = listOf(text("Curve Cash"))),
                                Condition(value = text("{Type}"), blank = true),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Curve Cash"),
                                                asset =
                                                    AssetPart(
                                                        name = text("Curve Cash"),
                                                        ids = mapOf("Curve asset code" to text("CPT")),
                                                    ),
                                                amount = text("{Txn Amount (Funding Card)}"),
                                            ),
                                        "other" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("Curve Cashback"),
                                                amount = text("-{Txn Amount (Funding Card)}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Curve Cash spent",
                        conditions =
                            listOf(
                                Condition(value = text("{Card Name}"), isAny = listOf(text("Curve Cash"))),
                                Condition(value = text("{Type}"), blank = false),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Curve Cash"),
                                                asset =
                                                    AssetPart(
                                                        name = text("Curve Cash"),
                                                        ids = mapOf("Curve asset code" to text("CPT")),
                                                    ),
                                                amount = text("-{Txn Amount (Funding Card)}"),
                                            ),
                                        "other" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("{Merchant}"),
                                                amount = text("{Txn Amount (Funding Card)}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A card payment through Curve",
                        conditions =
                            listOf(
                                Condition(value = text("{Card Name}"), isAny = listOf(text("Curve Cash")), not = true),
                            ),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "card" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = described(AccountPart(cardLastFour = text("{Card Last 4 Digits}"))),
                                                asset = AssetPart(currency = text("{Txn Currency (Funding Card)}")),
                                                amount = text("-{Txn Amount (Funding Card)}"),
                                            ),
                                        "in" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = described(AccountPart(name = text("Curve"), through = listOf(CURVE_THROUGH))),
                                                asset = AssetPart(currency = text("{Txn Currency (Funding Card)}")),
                                                amount = text("{Txn Amount (Funding Card)}"),
                                            ),
                                        "out" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Curve"),
                                                asset = AssetPart(currency = text("{Txn Currency (Funding Card)}")),
                                                amount = text("-{Txn Amount (Funding Card)}"),
                                            ),
                                        "shop" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("{Merchant}"),
                                                asset = AssetPart(currency = text("{Txn Currency (Funding Card)}")),
                                                amount = text("{Txn Amount (Funding Card)}"),
                                            ),
                                    ),
                            ),
                    ),
                ),
            order = listOf("card", "in", "out", "shop"),
        )

/**
 * Curve's older export (`Transaction History <date>.csv`), which the newer one replaced: dated without a time, in the
 * merchant's amount and currency, and with no Curve Cash. Each row passes through the account "Curve" as in [CURVE_CSV]. Its
 * first column, a running row number with no heading, changes between exports, so the rest of the row identifies it.
 */
internal val CURVE_HISTORY_CSV: Strategy
    get() =
        Strategy(
            name = "Curve Transaction History CSV",
            institution = "Curve",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns =
                        listOf(
                            "Created Date",
                            "Merchant Name",
                            "Funding Card Last 4 Digits",
                            "Merchant MCC Code",
                            "Txn Currency",
                            "Txn Amount",
                        ),
                ),
            rules =
                listOf(
                    Rule(
                        name = "Nothing moved",
                        conditions =
                            listOf(
                                Condition(value = text("{Txn Amount}"), sign = Sign.POSITIVE, not = true),
                                Condition(value = text("{Txn Amount}"), sign = Sign.NEGATIVE, not = true),
                            ),
                        then = Then(skip = text("Moves nothing")),
                    ),
                    Rule(
                        then =
                            Then(
                                time = Value.Time(read = text("{Created Date}"), formats = listOf("yyyy-MM-dd")),
                                description = text("{Merchant Name}"),
                                identifiers =
                                    mapOf(
                                        "Curve history row" to
                                            text(
                                                "{Created Date} {Funding Card Last 4 Digits} {Txn Currency} {Txn " +
                                                    "Amount} {Merchant Name}",
                                            ),
                                    ),
                                attributes = mapOf("Merchant category code" to text("{Merchant MCC Code}")),
                                lines =
                                    mapOf(
                                        "card" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = described(AccountPart(cardLastFour = text("{Funding Card Last 4 Digits}"))),
                                                asset = AssetPart(currency = text("{Txn Currency}")),
                                                amount = text("-{Txn Amount}"),
                                            ),
                                        "in" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = described(AccountPart(name = text("Curve"), through = listOf(CURVE_THROUGH))),
                                                asset = AssetPart(currency = text("{Txn Currency}")),
                                                amount = text("{Txn Amount}"),
                                            ),
                                        "out" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Curve"),
                                                asset = AssetPart(currency = text("{Txn Currency}")),
                                                amount = text("-{Txn Amount}"),
                                            ),
                                        "shop" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                account = named("{Merchant Name}"),
                                                asset = AssetPart(currency = text("{Txn Currency}")),
                                                amount = text("{Txn Amount}"),
                                            ),
                                    ),
                            ),
                    ),
                ),
            order = listOf("card", "in", "out", "shop"),
        )
