package com.moneymanager.ui.screens.reconciliation

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CryptoAsset
import com.moneymanager.domain.model.CryptoId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.reconciliation.LegTransactionKind
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.reconciliation.LegMatch
import com.moneymanager.reconciliation.ReconciliationResult
import com.moneymanager.reconciliation.UnmatchedRealLeg
import com.moneymanager.reconciliation.UnmatchedSourceLeg
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class ReconciliationModelTest {
    @Test
    fun groupsByWalletNameThenMonth() {
        val binance = AccountId(1)
        val coinbase = AccountId(2)
        val items =
            listOf(
                binance to "2021-05-15T00:00:00Z",
                coinbase to "2020-06-01T00:00:00Z",
                binance to "2021-04-30T23:59:59Z",
                binance to "2021-05-01T00:00:00Z",
            ).map { [wallet, at] -> wallet to Instant.parse(at) }

        val groups =
            groupByWalletAndMonth(items, { it.first }, { it.second }) { if (it == binance) "Binance" else "Coinbase" }

        assertEquals(listOf("Binance", "Coinbase"), groups.map { it.walletName })
        assertEquals(listOf("2021-04" to 1, "2021-05" to 2), groups[0].months.map { it.month to it.items.size })
        assertEquals(3, groups[0].count)
    }

    private val ada = CryptoAsset(id = CryptoId(1), code = "ADA", name = "Cardano")
    private val eth = CryptoAsset(id = CryptoId(2), code = "ETH", name = "Ether")
    private val wallet = AccountId(100)
    private val otherWallet = AccountId(200)
    private val binance = AccountId(1)
    private val t0 = Instant.parse("2024-01-10T12:00:00Z")
    private var nextId = 1L

    private fun leg(
        account: AccountId,
        amount: String,
        at: Instant,
        asset: CryptoAsset = ada,
        movement: String? = null,
    ) = (nextId++).let { id ->
        ReconciliationLeg(
            transactionId = id,
            kind = LegTransactionKind.TRANSFER,
            timestamp = at,
            description = "",
            accountId = account,
            counterpartyAccountId = AccountId(999),
            amount = Money.fromDisplayValue(BigDecimal(amount), asset),
            movementKey = movement ?: "m$id",
        )
    }

    @Test
    fun pickerListsUnclaimedLegsOfTheWalletWithinTheWindowOldestFirst() {
        val koinly = leg(wallet, "5", t0)
        val near = leg(binance, "5", t0 + 1.hours)
        val nearSource = leg(wallet, "5", t0 - 1.hours)
        val far = leg(binance, "4", t0 + 5.days)
        val close = leg(binance, "4.9", t0 - 2.hours)
        val otherAsset = leg(binance, "1", t0 + 3.hours, asset = eth)
        val otherGroup = leg(AccountId(2), "4.9", t0)
        val result =
            ReconciliationResult(
                sourceRange = null,
                matches = listOf(LegMatch(nearSource, near)),
                missingInMm = listOf(UnmatchedSourceLeg(koinly, wallet, assetUnknownToMm = false)),
                missingInSource = emptyList(),
                unclaimedReal =
                    listOf(
                        UnmatchedRealLeg(far, wallet),
                        UnmatchedRealLeg(close, wallet),
                        UnmatchedRealLeg(otherAsset, wallet),
                        UnmatchedRealLeg(otherGroup, otherWallet),
                    ),
            )

        val sameAsset = result.pickerCandidates(listOf(koinly), wallet, window = 3.days, sameAssetOnly = true)
        assertEquals(listOf(close to true, near to false), sameAsset.map { it.leg to it.selectable })

        val anyAsset = result.pickerCandidates(listOf(koinly), wallet, window = 7.days, sameAssetOnly = false)
        assertEquals(listOf(close, near, otherAsset, far), anyAsset.map { it.leg })
    }

    @Test
    fun pickerShowsALegASiblingWalletsNearMatchClaims() {
        val sibling = AccountId(101)
        val koinly = leg(wallet, "5", t0)
        val siblingSource = leg(sibling, "5", t0 - 1.hours)
        val claimed = leg(binance, "5", t0 + 1.hours)
        val result =
            ReconciliationResult(
                sourceRange = null,
                matches = listOf(LegMatch(siblingSource, claimed)),
                missingInMm = listOf(UnmatchedSourceLeg(koinly, wallet, assetUnknownToMm = false)),
                missingInSource = emptyList(),
                groupOfWallet = mapOf(wallet to wallet, sibling to wallet),
            )

        val candidates = result.pickerCandidates(listOf(koinly), wallet, window = 3.days, sameAssetOnly = true)

        assertEquals(listOf(claimed to false), candidates.map { it.leg to it.selectable })
    }

    @Test
    fun pickerShowsExactAndStoredMatchesWithoutAllowingReselection() {
        val fee = leg(wallet, "-0.001", t0)
        val exact = LegMatch(leg(wallet, "-1", t0), leg(binance, "-1", t0))
        val stored =
            LegMatch(
                listOf(leg(wallet, "-0.001", t0)),
                listOf(leg(binance, "-0.001", t0 + 1.hours)),
                matchId = 42,
            )
        val result = ReconciliationResult(null, listOf(exact, stored), emptyList(), emptyList())

        val shown = result.pickerCandidates(listOf(fee), wallet, 3.days, sameAssetOnly = true)
        assertEquals(listOf(exact.realLeg to false, stored.realLeg to false), shown.map { it.leg to it.selectable })
        assertEquals(emptyList(), result.pickerCandidates(listOf(fee), wallet, 3.days, sameAssetOnly = true, showMatched = false))
    }

    @Test
    fun aMovementIsEveryUnmatchedLegOfItsRowOnTheWallet() {
        val trade = leg(wallet, "5", t0, movement = "c1:3")
        val fee = leg(wallet, "-0.1", t0, movement = "c1:3")
        val other = leg(wallet, "7", t0, movement = "c1:4")
        val unmatched = listOf(trade, fee, other).map { UnmatchedSourceLeg(it, wallet, assetUnknownToMm = false) }
        val result = ReconciliationResult(null, emptyList(), unmatched, emptyList())

        assertEquals(listOf(trade, fee), result.movementOf(unmatched[0]))
    }

    @Test
    fun eachMovementIsListedOnceWithAllItsUnmatchedLegs() {
        val trade = leg(wallet, "5", t0, movement = "c1:3")
        val fee = leg(wallet, "-0.1", t0, movement = "c1:3")
        val other = leg(wallet, "7", t0, movement = "c1:4")
        val unmatched = listOf(trade, fee, other).map { UnmatchedSourceLeg(it, wallet, assetUnknownToMm = false) }
        val result = ReconciliationResult(null, emptyList(), unmatched, emptyList())

        assertEquals(listOf(listOf(trade, fee), listOf(other)), result.eachMovementOf(listOf(unmatched[1], unmatched[2], unmatched[0])))
    }

    @Test
    fun selectionTotalsArePerAsset() {
        val movement = listOf(leg(wallet, "5", t0), leg(wallet, "-0.1", t0, asset = eth))
        val selected = listOf(leg(binance, "3", t0), leg(binance, "1.5", t0))

        val totals = selectionTotals(movement, selected)

        assertEquals(listOf("ADA", "ETH"), totals.map { it.asset.code })
        assertEquals(Money.fromDisplayValue(BigDecimal("-0.5"), ada), totals[0].difference)
        assertEquals(Money.fromDisplayValue(BigDecimal("0.1"), eth), totals[1].difference)
    }

    @Test
    fun missingFeeIsTheOutflowTheSourceTookOnTopOfTheSelection() {
        val movement = listOf(leg(wallet, "-100", t0))
        val selected = listOf(leg(binance, "-99.9", t0 + 1.hours))

        val fee = missingFee(movement, selected)

        assertEquals(Money.fromDisplayValue(BigDecimal("0.1"), ada), fee?.fee)
        assertEquals(binance, fee?.account)
        assertEquals(t0 + 1.hours, fee?.timestamp)
    }

    @Test
    fun noMissingFeeWhenBalancedOrSelectionIsLarger() {
        val movement = listOf(leg(wallet, "-100", t0))

        assertEquals(null, missingFee(movement, listOf(leg(binance, "-100", t0))))
        assertEquals(null, missingFee(movement, listOf(leg(binance, "-100.5", t0))))
        assertEquals(null, missingFee(movement, emptyList()))
        assertEquals(null, missingFee(listOf(leg(wallet, "100", t0)), listOf(leg(binance, "99.9", t0))))
    }

    @Test
    fun noMissingFeeWhenTheOutflowsSpanSeveralAccounts() {
        val movement = listOf(leg(wallet, "-10", t0))
        val selected = listOf(leg(binance, "-6", t0), leg(AccountId(2), "-3", t0 + 1.hours))

        assertEquals(null, missingFee(movement, selected))
        assertEquals(binance, missingFee(movement, listOf(leg(binance, "-6", t0), leg(binance, "-3", t0 + 1.hours)))?.account)
    }
}
