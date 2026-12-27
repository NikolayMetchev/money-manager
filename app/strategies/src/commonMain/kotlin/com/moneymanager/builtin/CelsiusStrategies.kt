package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.text

/**
 * Celsius Network's transaction export (`transactions-export-<uuid>.csv`): one row for each movement on the one Celsius
 * wallet, "Celsius Network", the name Koinly and Accointing give it. The amount is signed, in UTC to the minute. The header
 * has a space after each comma. A reward comes from "Celsius Rewards". A transfer in or a withdrawal never says where the coin
 * came from or went, so it is left for the other wallet's record. A withdrawal Celsius never confirmed (`Confirmed` is `No`)
 * was tried again in a new row, so it stays on record but is void. A row of a type this doesn't know can't be read, rather
 * than leaving a balance silently wrong.
 */
internal val CELSIUS_CSV: Strategy
    get() =
        Strategy(
            name = "Celsius CSV",
            institution = "Celsius Network",
            recognise =
                Recognise(
                    kind = FileKind.CSV,
                    columns =
                        listOf(
                            "Internal id",
                            "Date and time",
                            "Transaction type",
                            "Coin type",
                            "Coin amount",
                            "USD Value",
                            "Original Reward Coin",
                            "Reward Amount In Original Coin",
                            "Confirmed",
                        ),
                ),
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                time =
                                    Value.Time(
                                        read = text("{Date and time}"),
                                        formats = listOf("MMMM d, yyyy h:mm a", "MMMM d, yyyy"),
                                        zone = text("UTC"),
                                    ),
                                description = text("{Transaction type}"),
                                identifiers = mapOf("Celsius id" to text("{Internal id}")),
                                attributes =
                                    mapOf(
                                        "Celsius type" to text("{Transaction type}"),
                                        "USD value" to text("{USD Value}"),
                                        "Original reward coin" to text("{Original Reward Coin}"),
                                        "Original reward amount" to text("{Reward Amount In Original Coin}"),
                                    ),
                                lines =
                                    mapOf(
                                        "own" to
                                            LinePart(
                                                standing = LineIs.OWN,
                                                account = named("Celsius Network"),
                                                asset = AssetPart(ids = mapOf("Celsius asset code" to text("{Coin type}"))),
                                                amount = text("{Coin amount}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        name = "Not confirmed",
                        conditions = listOf(Condition(value = text("{Confirmed}"), isAny = listOf(text("No")))),
                        then = Then(void = text("Not confirmed by Celsius")),
                    ),
                    Rule(
                        name = "A reward",
                        conditions = listOf(Condition(value = text("{Transaction type}"), matches = "Reward$")),
                        then =
                            Then(
                                lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED, account = named("Celsius Rewards"))),
                            ),
                    ),
                    Rule(
                        name = "Money in or out says nothing of the other wallet",
                        conditions =
                            listOf(
                                Condition(
                                    value = text("{Transaction type}"),
                                    isAny = listOf(text("Transfer"), text("Withdrawal")),
                                ),
                            ),
                        then = Then(lines = mapOf("other" to LinePart(standing = LineIs.CLAIMED))),
                    ),
                ),
        )
