package com.moneymanager.reconciliation

import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.reconciliation.LegTransactionKind
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.reconciliation.ReconciliationLink
import com.moneymanager.domain.model.reconciliation.ShadowAccount
import com.moneymanager.importengineapi.CopyEnd
import com.moneymanager.importengineapi.CopyEnds
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.ReconciliationCopy
import com.moneymanager.importengineapi.feeAccounts
import kotlin.time.Instant

/** A source trade as its copy books it; [copies] is the source's own (shadow) trade. */
data class CopiedTrade(
    val copies: TransactionId,
    val timestamp: Instant,
    val description: String,
    val account: AccountId,
    val from: Money,
    val to: Money,
)

/** A source transfer as its copy books it; [copies] is the source's own (shadow) transfer. */
data class CopiedTransfer(
    val copies: TransactionId,
    val timestamp: Instant,
    val description: String,
    val from: CopyEnd,
    val to: CopyEnd,
    val amount: Money,
)

/** What copying a source movement onto the real accounts would book, or why it can't be. */
sealed interface CopyPlan {
    data class Ready(
        val trades: List<CopiedTrade>,
        val transfers: List<CopiedTransfer>,
        /** The real account a person chose for each shadow account no link decides that the transfers land on. */
        val chosen: Map<AccountId, AccountId> = emptyMap(),
    ) : CopyPlan

    /**
     * The movement reaches [shadow], an account no link decides ([CopyEnds.isUnlinked]: the source's "External", a
     * reward account), so a person chooses the real account it lands on: an existing one, or one they create.
     */
    data class NeedsAccount(
        val shadow: AccountId,
        val name: String,
    ) : CopyPlan

    data class Blocked(
        val reason: String,
    ) : CopyPlan
}

/** The [CopyEnds] of a reconciliation's [shadowAccounts] and [links]. */
fun copyEnds(
    shadowAccounts: List<ShadowAccount>,
    links: List<ReconciliationLink>,
): CopyEnds =
    CopyEnds(
        realOf = links.groupBy({ it.shadowAccountId }, { it.realAccountId }),
        walletOfFeeAccount = shadowAccounts.mapNotNull { shadow -> shadow.feeAccountFor?.let { shadow.accountId to it } }.toMap(),
    )

/**
 * Plans copying a source [movement] (its trades, and its transfers such as a trade's fee) onto the real accounts
 * ([CopyEnds]): each wallet becomes the one real account linked to it, and a wallet's fee account becomes that real
 * account's fee account. A transfer to or from an account no link decides (the source's "External" or income
 * accounts) lands on the real account [chosen] names for it, and [CopyPlan.NeedsAccount] asks for one when it names
 * none. A movement on a wallet linked to no account, or to several, is [CopyPlan.Blocked], as is one with only part of
 * a trade unmatched or one the source excludes.
 */
@Suppress("ReturnCount")
fun planCopy(
    movement: List<ReconciliationLeg>,
    shadowAccounts: List<ShadowAccount>,
    links: List<ReconciliationLink>,
    accountNames: Map<AccountId, String>,
    chosen: Map<AccountId, AccountId> = emptyMap(),
): CopyPlan {
    if (movement.isEmpty()) return CopyPlan.Blocked("Nothing to copy")
    if (movement.any { it.isExcluded }) return CopyPlan.Blocked("The source excludes this row")
    val ends = copyEnds(shadowAccounts, links)

    fun name(id: AccountId) = accountNames[id] ?: "account ${id.id}"

    fun problem(shadow: AccountId): String {
        val linked = ends.linkedAccountOf(shadow)
        return when (ends.linkCount(linked)) {
            0 -> "${name(linked)} is linked to no Money Manager account"
            1 -> "${name(shadow)} has no real account"
            else -> "${name(linked)} is linked to several Money Manager accounts"
        }
    }

    val trades = mutableListOf<CopiedTrade>()
    val transfers = mutableListOf<CopiedTransfer>()
    val used = mutableMapOf<AccountId, AccountId>()
    for ([_, legs] in movement.groupBy { it.kind to it.transactionId }) {
        val first = legs.first()
        val own = ends.end(first.accountId) as? CopyEnd.Real ?: return CopyPlan.Blocked(problem(first.accountId))
        when (first.kind) {
            LegTransactionKind.TRADE -> {
                val from = legs.singleOrNull { it.amount.isNegative() }
                val to = legs.singleOrNull { it.amount.isPositive() }
                if (from == null || to == null || legs.size != 2) return CopyPlan.Blocked("Only part of a trade is unmatched")
                trades += CopiedTrade(first.transactionRef, first.timestamp, first.description, own.account, -from.amount, to.amount)
            }

            LegTransactionKind.TRANSFER -> {
                val counterparty = first.counterpartyAccountId ?: return CopyPlan.Blocked("The transfer has no other side")
                val other =
                    ends.end(counterparty)
                        ?: chosen[counterparty]?.takeIf { ends.isUnlinked(counterparty) }?.let {
                            used[counterparty] = it
                            CopyEnd.Real(it)
                        }
                        ?: return if (ends.isUnlinked(counterparty)) {
                            CopyPlan.NeedsAccount(counterparty, name(counterparty))
                        } else {
                            CopyPlan.Blocked(problem(counterparty))
                        }
                // Two wallets linked to one account, or a side chosen to be the wallet's own account: no transfer moves money to its own account.
                if (other == own) return CopyPlan.Blocked("Both sides would be ${name(own.account)}")
                val outgoing = first.amount.isNegative()
                transfers +=
                    CopiedTransfer(
                        copies = first.transactionRef,
                        timestamp = first.timestamp,
                        description = first.description,
                        from = if (outgoing) own else other,
                        to = if (outgoing) other else own,
                        amount = if (outgoing) -first.amount else first.amount,
                    )
            }
        }
    }
    return CopyPlan.Ready(trades, transfers, used)
}

/** One source movement and the copy [planCopy] made of it. */
data class MovementCopy(
    val movement: List<ReconciliationLeg>,
    val plan: CopyPlan.Ready,
)

/**
 * What copying many source movements at once would book, how many can't be copied, by reason, and how many wait for a
 * person to choose the account a shadow account no link decides lands on ([needsAccount], by that shadow account).
 */
data class BulkCopyPlan(
    val copies: List<MovementCopy>,
    val blocked: Map<String, Int>,
    val needsAccount: Map<CopyPlan.NeedsAccount, Int> = emptyMap(),
) {
    val blockedCount: Int get() = blocked.values.sum()
}

/**
 * Plans copying each of [movements] (as [planCopy] does one), for "Copy all to Money Manager". A transaction is
 * copied once: a transfer between two linked wallets is unmatched on both, and the copy the first wallet's movement
 * makes stands for the second's as well (its match holds the transaction), so a movement whose every transaction an
 * earlier one copies is left out, and one that shares only some copies the rest. An account in [chosen] is where every
 * movement to or from that shadow account lands.
 */
fun planCopies(
    movements: List<List<ReconciliationLeg>>,
    shadowAccounts: List<ShadowAccount>,
    links: List<ReconciliationLink>,
    accountNames: Map<AccountId, String>,
    chosen: Map<AccountId, AccountId> = emptyMap(),
): BulkCopyPlan {
    val copied = mutableSetOf<TransactionId>()
    val copies = mutableListOf<MovementCopy>()
    val blocked = mutableMapOf<String, Int>()
    val needsAccount = mutableMapOf<CopyPlan.NeedsAccount, Int>()
    for (movement in movements) {
        val remaining = movement.filter { it.transactionRef !in copied }
        if (remaining.isEmpty()) continue
        when (val plan = planCopy(remaining, shadowAccounts, links, accountNames, chosen)) {
            is CopyPlan.Ready -> {
                copies += MovementCopy(remaining, plan)
                remaining.mapTo(copied) { it.transactionRef }
            }

            is CopyPlan.Blocked -> {
                blocked[plan.reason] = (blocked[plan.reason] ?: 0) + 1
            }

            is CopyPlan.NeedsAccount -> {
                needsAccount[plan] = (needsAccount[plan] ?: 0) + 1
            }
        }
    }
    return BulkCopyPlan(copies, blocked, needsAccount)
}

/**
 * Books [plan] on the real accounts and stores the copies as the match of [movement]; see the bulk
 * [copyToMoneyManager]. Returns the copies.
 */
suspend fun ImportEngine.copyToMoneyManager(
    movement: List<ReconciliationLeg>,
    plan: CopyPlan.Ready,
): List<TransactionId> = copyToMoneyManager(listOf(MovementCopy(movement, plan))).single()

/**
 * Books each of [copies] on the real accounts and stores each movement's copies as its match, so the source row they
 * copy counts as reconciled ([acceptMatches] pins the copies with the rest of the match). Each copy is
 * [ImportBatch.reconciliationCopies]' [Source.Reconciliation] transaction, observed by the source row's own record, so a
 * re-import of the source brings it up to date or removes it (#1475). One engine write books them all. Returns each
 * movement's copies, in order.
 */
suspend fun ImportEngine.copyToMoneyManager(copies: List<MovementCopy>): List<List<TransactionId>> {
    if (copies.isEmpty()) return emptyList()
    val feeOwners =
        copies
            .flatMap { copy -> copy.plan.transfers.flatMap { listOf(it.from, it.to) } }
            .filterIsInstance<CopyEnd.FeeAccountOf>()
    feeAccounts(feeOwners.mapTo(mutableSetOf()) { it.account }, Source.Reconciliation())
    val sources =
        copies.map { copy ->
            copy.plan.trades.map { ReconciliationCopy(it.copies) } +
                copy.plan.transfers.map { ReconciliationCopy(it.copies, copy.plan.chosen) }
        }
    val copied = import(ImportBatch(reconciliationCopies = sources.flatten())).copiedTransactionIds
    var next = 0
    val byMovement = sources.map { movement -> copied.subList(next, next + movement.size).also { next += movement.size } }
    acceptMatches(copies.zip(byMovement) { copy, ids -> copy.movement.map { it.transactionRef }.distinct() + ids })
    return byMovement
}
