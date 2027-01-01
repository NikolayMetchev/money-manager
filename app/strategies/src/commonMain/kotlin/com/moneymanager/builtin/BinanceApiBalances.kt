package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.RecordKey
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.Window
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.sum
import com.moneymanager.domain.model.rules.text

/** A daily account snapshot weighs 2,400 of the address's 12,000: five a minute. */
private const val BINANCE_SNAPSHOT_INTERVAL_MILLIS = 12_500L

/** What the spot wallet holds, all of it, when Binance answers. */
internal val BINANCE_HOLDINGS
    get() =
        Request(
            name = "holdings",
            path = "/sapi/v3/asset/getUserAsset",
            method = "POST",
            items = "[*]",
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                time = Value.Time(read = text("{@responded}"), formats = listOf("iso")),
                                description = text("What the spot wallet holds"),
                                record = RecordKey(text("balances")),
                                allBalances = true,
                                lines =
                                    mapOf(
                                        "balance" to
                                            LinePart(
                                                standing = LineIs.BALANCE,
                                                account = named("Binance"),
                                                asset = binanceAsset("asset"),
                                                amount =
                                                    sum(
                                                        text("{free}"),
                                                        text("{locked}"),
                                                        text("{freeze}"),
                                                        text("{withdrawing}"),
                                                        text("{ipoable}"),
                                                    ),
                                            ),
                                    ),
                            ),
                    ),
                ),
        )

/**
 * What the spot wallet held at the end of each day, all of it. Binance serves the latest month, less than 30 days at a
 * time, and 7 days unless `limit` asks for up to 30. A day's snapshot appears some time after the time it is stamped with,
 * so the next download starts after the newest snapshot rather than where the last one asked to.
 */
internal val BINANCE_SNAPSHOTS
    get() =
        Request(
            name = "accountSnapshots",
            path = "/sapi/v1/accountSnapshot",
            every = BINANCE_SNAPSHOT_INTERVAL_MILLIS,
            query = mapOf("type" to text("SPOT"), "limit" to text("30")),
            items = "snapshotVos[*].data.balances",
            ok = listOf(Condition(value = text("{code}"), isAny = listOf(text("200")))),
            window =
                Window(
                    from = "startTime",
                    to = "endTime",
                    goBack = 29,
                    format = "milliseconds",
                    overlap = 0,
                    reached = binanceTime("@up.updateTime"),
                ),
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                time = binanceTime("@up.updateTime"),
                                description = text("What the spot wallet held at the day's end"),
                                identifiers = mapOf("Binance account snapshot" to text("{@up.updateTime}")),
                                record = RecordKey(text("snapshot {@up.updateTime}")),
                                allBalances = true,
                                lines =
                                    mapOf(
                                        "balance" to
                                            LinePart(
                                                standing = LineIs.BALANCE,
                                                account = named("Binance"),
                                                asset = binanceAsset("asset"),
                                                amount = sum(text("{free}"), text("{locked}")),
                                            ),
                                    ),
                            ),
                    ),
                ),
        )
