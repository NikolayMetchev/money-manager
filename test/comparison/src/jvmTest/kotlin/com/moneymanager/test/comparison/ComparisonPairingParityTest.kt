package com.moneymanager.test.comparison

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.engine.ComparedLeg
import com.moneymanager.core.engine.ComparedPair
import com.moneymanager.core.engine.PairedBy
import com.moneymanager.core.engine.pairComparison
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CryptoAsset
import com.moneymanager.domain.model.CryptoId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.reconciliation.LegTransactionKind
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.reconciliation.ReconciliationLink
import com.moneymanager.reconciliation.reconcile
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * E13: comparing gives the same pairs, and the same legs left over, as `main`'s `reconcile()`. Both get the same legs, in
 * random scenarios built to hit every pass: legs at one second, near in time, several legs of one movement, splits a
 * moment apart, trade fees, amounts cut short, a person's matches and assets only the source has.
 */
class ComparisonPairingParityTest {
    @Test
    fun `random scenarios pair and leave over the same legs as on main`() {
        val seen = mutableSetOf<String>()
        repeat(SCENARIOS) { seed -> seen += assertSameOutcome(Scenario(Random(seed))) }
        // Otherwise the scenarios could agree only on the easy passes.
        assertEquals(setOf("stored", "near", "bundle", "split", "unknown asset"), seen)
    }

    /** One link group of two wallets and two of our accounts, and a group of one each. */
    private class Scenario(
        random: Random,
    ) {
        val links =
            listOf(
                ReconciliationLink(WALLET_A, REAL_A),
                ReconciliationLink(WALLET_B, REAL_A),
                ReconciliationLink(WALLET_B, REAL_B),
                ReconciliationLink(WALLET_C, REAL_C),
            )
        private var nextId = 1L
        val source = mutableListOf<ReconciliationLeg>()
        val real = mutableListOf<ReconciliationLeg>()

        init {
            repeat(random.nextInt(4, 24)) { event(random) }
        }

        private fun event(random: Random) {
            val wallet = listOf(WALLET_A, WALLET_B, WALLET_C).random(random)
            val account = if (wallet == WALLET_C) REAL_C else listOf(REAL_A, REAL_B).random(random)
            val asset = ASSETS.random(random)
            val amount = AMOUNTS.random(random)
            val at = START + random.nextInt(0, 3 * 24 * 60).minutes
            val trade = random.nextInt(4) == 0
            val sourceMovement = "s${nextId++}"
            val realMovement = "r${nextId++}"
            val match = if (random.nextInt(8) == 0) nextId++ else null

            fun theirs(
                amount: String,
                at: Instant,
                movement: String = sourceMovement,
            ) = source.add(leg(wallet, amount, at, asset, trade, movement, match))

            fun ours(
                amount: String,
                at: Instant,
                movement: String = realMovement,
            ) = real.add(leg(account, amount, at, asset, trade, movement, match))
            when (random.nextInt(9)) {
                0 -> {
                    theirs(amount, at)
                }

                1 -> {
                    ours(amount, at)
                }

                2 -> {
                    theirs(amount, at)
                    ours(amount, at)
                }

                3 -> {
                    theirs(amount, at)
                    ours(amount, at + random.nextInt(1, 30).hours)
                }

                4 -> {
                    // The source books the fee apart, as one movement.
                    val [net, fee] = split(amount)
                    theirs(net, at)
                    theirs(fee, at)
                    ours(amount, at + random.nextInt(0, 2).hours)
                }

                5 -> {
                    // An order's fills a moment apart.
                    val [first, second] = split(amount)
                    theirs(amount, at)
                    ours(first, at + random.nextInt(0, 10).minutes, "r${nextId++}")
                    ours(second, at + random.nextInt(0, 10).minutes, "r${nextId++}")
                }

                6 -> {
                    // A trade's fees, booked once by the source and per fill by us.
                    theirs(amount, at)
                    ours(amount, at)
                    if (trade) {
                        theirs("-0.02", at, "s${nextId++}")
                        ours("-0.01", at, "r${nextId++}")
                        ours("-0.01", at, "r${nextId++}")
                    }
                }

                7 -> {
                    // The source keeps fewer decimals.
                    theirs(cut(amount, 4), at)
                    ours(amount, at + random.nextInt(0, 3).hours)
                }

                else -> {
                    theirs(amount, at + random.nextInt(0, 2).seconds)
                }
            }
        }

        private fun split(amount: String): List<String> {
            val whole = BigDecimal(amount)
            val part = BigDecimal(cut((whole * BigDecimal("0.25")).toString(), 8))
            return listOf((whole - part).toString(), part.toString())
        }

        private fun leg(
            account: AccountId,
            amount: String,
            at: Instant,
            asset: CryptoAsset,
            trade: Boolean,
            movement: String,
            match: Long?,
        ) = ReconciliationLeg(
            transactionId = nextId++,
            kind = if (trade) LegTransactionKind.TRADE else LegTransactionKind.TRANSFER,
            timestamp = at,
            description = "",
            accountId = account,
            counterpartyAccountId = null,
            amount = Money.fromDisplayValue(BigDecimal(amount), asset),
            movementKey = movement,
            matchIds = setOfNotNull(match),
        )
    }

    /** Asserts both give the same outcome, and returns which passes it reached. */
    private fun assertSameOutcome(scenario: Scenario): Set<String> {
        val old = reconcile(scenario.source, scenario.links, scenario.real)
        val movements = mutableMapOf<String, Long>()

        fun compared(
            leg: ReconciliationLeg,
            group: AccountId,
        ) = ComparedLeg(
            leg.transactionId,
            movements.getOrPut(leg.movementKey) { movements.size.toLong() },
            group.id,
            leg.amount.asset.id.id,
            leg.amount.toDisplayValue(),
            leg.timestamp,
            leg.kind == LegTransactionKind.TRADE,
            leg.matchIds,
        )
        val theirs = scenario.source.map { compared(it, GROUPS.getValue(it.accountId)) }
        val ours = scenario.real.map { compared(it, GROUPS.getValue(it.accountId)) }
        val new = pairComparison(theirs, ours, old.sourceRange)

        assertEquals(
            old.matches.map { match -> Triple(match.sourceLegs.ids(), match.realLegs.ids(), match.matchId) }.toSet(),
            new.pairs.map { pair -> Triple(pair.theirs.map { it.id }.sorted(), pair.ours.map { it.id }.sorted(), pair.match) }.toSet(),
        )
        assertEquals(old.missingInMm.map { it.leg.transactionId }.sorted(), new.onlyTheirs.map { it.id }.sorted())
        assertEquals(old.missingInSource.map { it.leg.transactionId }.sorted(), new.onlyOurs.map { it.id }.sorted())
        assertEquals(
            old.missingInMm
                .filter { it.assetUnknownToMm }
                .map { it.leg.transactionId }
                .toSet(),
            new.unknownAssets,
        )
        assertEquals(old.nearMatches.size, new.pairs.count { !it.agrees })
        return setOfNotNull(
            "stored".takeIf { new.pairs.any { pair -> pair.match != null } },
            "near".takeIf { new.pairs.any { pair -> !pair.agrees } },
            "bundle".takeIf { new.pairs.any { pair -> pair.theirs.size > 1 } },
            "split".takeIf { new.pairs.any { pair -> pair.ours.size > 1 } },
            "unknown asset".takeIf { new.unknownAssets.isNotEmpty() },
        )
    }

    /** The one match of a pair that a person made: `main` has one for each. */
    private val ComparedPair.match: Long?
        get() = (by as? PairedBy.Person)?.decisions?.single()

    private fun List<ReconciliationLeg>.ids() = map { it.transactionId }.sorted()

    private companion object {
        const val SCENARIOS = 400
        val START = Instant.parse("2026-01-01T00:00:00Z")
        val WALLET_A = AccountId(100)
        val WALLET_B = AccountId(101)
        val WALLET_C = AccountId(102)
        val REAL_A = AccountId(1)
        val REAL_B = AccountId(2)
        val REAL_C = AccountId(3)

        // Each account's link group, named by its lowest wallet, as `reconcile` names them.
        val GROUPS =
            mapOf(
                WALLET_A to WALLET_A,
                WALLET_B to WALLET_A,
                REAL_A to WALLET_A,
                REAL_B to WALLET_A,
                WALLET_C to WALLET_C,
                REAL_C to WALLET_C,
            )
        val ASSETS =
            listOf(
                CryptoAsset(id = CryptoId(1), code = "ADA", name = "Cardano"),
                CryptoAsset(id = CryptoId(2), code = "SPAM", name = "Spam"),
            )
        val AMOUNTS = listOf("1", "2", "-1", "0.5", "-0.25", "1.234567891234567891", "-3.14159265358979", "0.00051544")
    }
}

/** Cuts a decimal to [places], as a source that keeps fewer decimals does. */
private fun cut(
    amount: String,
    places: Int,
): String {
    val point = amount.indexOf('.')
    return if (point < 0 || amount.length - point - 1 <= places) amount else amount.substring(0, point + 1 + places)
}
