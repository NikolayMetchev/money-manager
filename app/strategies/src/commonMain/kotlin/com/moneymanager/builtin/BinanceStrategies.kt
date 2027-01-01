package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.GapKindPart
import com.moneymanager.domain.model.rules.GapPart
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.RecordKey
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.text

/** What a Binance row or item moves in, as Binance names it: a coin, or a currency such as GBP. */
private val BINANCE_ASSET = AssetPart(ids = mapOf("Binance asset code" to text("{Coin}")))

/** A fee as Binance signs it, either way: what goes to the fee account. */
private val BINANCE_FEE =
    Value.Cases(
        read = text("{Change}"),
        cases = listOf(Case(matches = "^-?(.+)$", gives = text("$1"))),
    )

/**
 * Binance's transaction history export: `User_ID, UTC_Time, Account, Operation, Coin, Change, Remark`, one signed row for
 * every movement of the one account "Binance". Binance names its exports with bare ids, so a file is known by its columns
 * and a numeric `User_ID`: an export from before 2022, which has no `User_ID` and other names for the same operations, is
 * not read rather than read twice under two names. Rows have no id, and the same row can come day after day (a flat
 * interest), so a row is not one by its content: exports that overlap are joined by the engine.
 *
 * `Operation` says who the other side is. Earn, staking, the vault, Launchpool, Launchpad, distributions, commission,
 * liquidity farming and dual savings are each an account of Binance's; a deposit or a withdrawal never says from or to
 * whom, so it is left for a record that does. Dual Savings can pay back another coin than was put in, and its
 * settlement row says only what it paid, so that row is half of an exchange that a person completes. A trade is a row
 * for each coin of each fill and for its fee, all in the same second: one record, whose lines of one coin add up. A
 * sweep of small balances into BNB debits each coin and credits BNB, a second or so apart, and is one trade with a line
 * for each coin. A withdrawal whose fee is included says what left, but not what the fee was.
 */
internal val BINANCE_CSV: Strategy
    get() =
        Strategy(
            name = "Binance CSV",
            institution = "Binance",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns = listOf("User_ID", "UTC_Time", "Account", "Operation", "Coin", "Change", "Remark"),
                    conditions = listOf(Condition(value = text("{User_ID}"), matches = """^\s*\d+\s*$""")),
                ),
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                time =
                                    Value.Time(
                                        read = text("{UTC_Time}"),
                                        formats = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"),
                                        zone = text("UTC"),
                                    ),
                                description = text("{Operation}"),
                                attributes =
                                    mapOf(
                                        "Binance user id" to text("{User_ID}"),
                                        "Binance operation" to text("{Operation}"),
                                        "Binance remark" to text("{Remark}"),
                                    ),
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Binance"),
                                                asset = BINANCE_ASSET,
                                                amount = text("{Change}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "A fill of a trade, or its fee",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Operation}"),
                                    matches =
                                        "^(?:Buy|Sell|Transaction (?:Buy|Spend|Sold|Revenue|Related|Fee)|" +
                                            "Binance Convert)$",
                                ),
                            ),
                        then =
                            Then(
                                record = RecordKey(text("trade {UTC_Time}")),
                                lines = mapOf("own" to LinePart(exchanged = true)),
                            ),
                    ),
                    Rule(
                        name = "A sweep of small balances into BNB",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Operation}"),
                                    matches = """^Small Assets Exchange BNB(?: \(Spot\))?$""",
                                ),
                            ),
                        then =
                            Then(
                                record = RecordKey(key = text("small balances"), within = 2),
                                lines = mapOf("own" to LinePart(exchanged = true)),
                            ),
                    ),
                    Rule(
                        name = "A fee",
                        conditions = listOf(Condition(value = text("{Operation}"), matches = "^(?:Fee|Transaction Fee)$")),
                        then = Then(lines = mapOf("fee" to LinePart(standing = LineIs.FEE, feeOf = "own", amount = BINANCE_FEE))),
                    ),
                    Rule(
                        name = "A withdrawal whose fee is included",
                        conditions = listOf(Condition(value = text("{Remark}"), matches = "fee is included")),
                        then = Then(gaps = listOf(GapPart(name = "Withdrawal fee", kind = GapKindPart.PART))),
                    ),
                    Rule(
                        name = "What Dual Savings paid, which never says for how much of which coin",
                        conditions = listOf(Condition(value = text("{Operation}"), matches = "^Dual Savings Settlement$")),
                        then =
                            Then(
                                lines = mapOf("own" to LinePart(exchanged = true)),
                                gaps = listOf(GapPart(name = "What went into Dual Savings for it", kind = GapKindPart.PART)),
                            ),
                    ),
                    Rule(
                        name = "Binance's own products",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Operation}"),
                                    matches =
                                        "^(?:Buy|Sell|Transaction .+|Binance Convert|Small Assets " +
                                            "Exchange BNB.*|Fee|Deposit|Withdraw|Fiat Deposit|Fiat Withdrawal|" +
                                            "Dual Savings Settlement)$",
                                    not = true,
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
                                                                    read = text("{Operation}"),
                                                                    cases =
                                                                        listOf(
                                                                            Case(
                                                                                matches =
                                                                                    "^Simple Earn (?:Flexible|Locked) " +
                                                                                        "(?:Subscription|Redemption)$",
                                                                                gives = text("Binance Earn"),
                                                                            ),
                                                                            Case(
                                                                                matches =
                                                                                    "^Simple Earn (?:Flexible " +
                                                                                        "(?:Interest|Airdrop)|Locked Rewards)$",
                                                                                gives = text("Binance Earn Rewards"),
                                                                            ),
                                                                            Case(
                                                                                matches = "^Staking (?:Purchase|Redemption)$",
                                                                                gives = text("Binance Staking"),
                                                                            ),
                                                                            Case(
                                                                                matches = "^Staking Rewards$",
                                                                                gives = text("Binance Staking Rewards"),
                                                                            ),
                                                                            Case(
                                                                                matches = "^BNB Vault Rewards$",
                                                                                gives = text("Binance Vault Rewards"),
                                                                            ),
                                                                            Case(
                                                                                matches = "^Launchpool Subscription/Redemption$",
                                                                                gives = text("Binance Launchpool"),
                                                                            ),
                                                                            Case(
                                                                                matches = "^Launchpool (?:Interest|Earnings Withdrawal)$",
                                                                                gives = text("Binance Launchpool Rewards"),
                                                                            ),
                                                                            Case(
                                                                                matches = "^Launchpad (?:Subscribe|Token Distribution)$",
                                                                                gives = text("Binance Launchpad"),
                                                                            ),
                                                                            Case(
                                                                                matches = "^(?:Distribution|Rewards Distribution)$",
                                                                                gives = text("Binance Distribution"),
                                                                            ),
                                                                            Case(
                                                                                matches = "^Commission (?:History|Rebate)$",
                                                                                gives = text("Binance Commission"),
                                                                            ),
                                                                            Case(
                                                                                matches = "^(?:Liquid Swap Add|Liquidity Farming Remove)$",
                                                                                gives = text("Binance Liquid Swap"),
                                                                            ),
                                                                            Case(
                                                                                matches = "^Dual Savings Purchase$",
                                                                                gives = text("Binance Dual Savings"),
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
                        name = "A deposit or a withdrawal, which never says whose",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Operation}"),
                                    matches = "^(?:Deposit|Withdraw|Fiat Deposit|Fiat Withdrawal)$",
                                ),
                                Condition(value = text("{Remark}"), matches = "fee is included", not = true),
                            ),
                        then = Then(lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED))),
                    ),
                ),
        )
