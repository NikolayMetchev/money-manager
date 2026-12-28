package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.feeAccountsInForce
import com.moneymanager.database.writer.write
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.feeAccountName

/**
 * The fee account of the account [charged]. If it has none yet, the charged account's id with a minus stands in for the one
 * that will be opened, so that events are worked out as they will be once it is there: apart from any other account of that name.
 */
internal fun Map<Long, FeeAccount>.feesOf(charged: Movement): FeeAccount =
    charged.accountId?.let(::get) ?: FeeAccount(charged.accountId?.unaryMinus(), feeAccountName(charged.account))

internal suspend fun LedgerDatabase.feeAccounts(): Map<Long, FeeAccount> {
    val names =
        read.entitiesQueries
            .entitiesOfKind(EntityKind.ACCOUNT.name)
            .awaitAsList()
            .associate { it.id to it.name }
    return feeAccountsInForce().mapValues { [_, fees] -> FeeAccount(fees, names.getValue(fees)) }
}

/** Opens the fee accounts that these conclusions still need. Only a fee that counts opens one. */
internal suspend fun LedgerDatabase.openFeeAccounts(
    conclusions: List<Conclusion>,
    change: Long,
): List<Conclusion> {
    val opened = mutableMapOf<Long, Long>()
    return conclusions.map { conclusion ->
        if (conclusion.movements.none { it.awaitsFeeAccount }) return@map conclusion
        conclusion.copy(
            legs =
                conclusion.legs.map { leg ->
                    val movement = leg.movement
                    if (!movement.awaitsFeeAccount) return@map leg
                    val charged = -checkNotNull(movement.accountId)
                    leg.copy(movement = movement.copy(accountId = opened.getOrPut(charged) { openFeeAccount(charged, change) }))
                },
        )
    }
}

private val Movement.awaitsFeeAccount: Boolean get() = accountId?.let { it < 0 } == true

/** The fee account of an account as it is after merges, opened if it has none. */
internal suspend fun LedgerDatabase.feeAccountOf(
    account: Long,
    change: Long,
): Long {
    require(kindOf(account) == EntityKind.ACCOUNT) { "Only an account has a fee account" }
    val charged = followEntityMerge(account, activeMerges())
    return feeAccountsInForce()[charged] ?: openFeeAccount(charged, change)
}

/** Makes a fee account for an account that has none in force, called after it. */
internal suspend fun LedgerDatabase.openFeeAccount(
    account: Long,
    change: Long,
): Long {
    val reads = read.entitiesQueries
    val writes = write.entitiesQueries
    val name = feeAccountName(reads.entityName(account).awaitAsOne())
    writes.insertEntity(EntityKind.ACCOUNT.name, name)
    val fees = read.ledgerQueries.lastId().awaitAsOne()
    writes.insertAccount(fees)
    writes.addNameHistory(change, fees, "ADDED", name)
    // A person may have merged the one it had into the account itself.
    for (link in reads.feeAccountLinksOf(account).awaitAsList().filter { it.account_id == account }) {
        removeFeeAccountLink(link.account_id, link.fee_account_id, change)
    }
    writes.insertFeeAccountLink(account, fees)
    writes.addEntityHistory(change, account, "ADDED", FEE_ACCOUNT, FEE_ACCOUNT_LABEL, fees.toString())
    return fees
}

/** An account that goes takes its place as a fee account, and its own fee account, with it. */
internal suspend fun LedgerDatabase.removeFeeAccountLinks(
    account: Long,
    change: Long,
) {
    for (link in read.entitiesQueries.feeAccountLinksOf(account).awaitAsList()) {
        removeFeeAccountLink(link.account_id, link.fee_account_id, change)
    }
}

private suspend fun LedgerDatabase.removeFeeAccountLink(
    account: Long,
    fees: Long,
    change: Long,
) {
    write.entitiesQueries.deleteFeeAccountLink(account)
    write.entitiesQueries.addEntityHistory(change, account, "REMOVED", FEE_ACCOUNT, FEE_ACCOUNT_LABEL, fees.toString())
}

/** A fee account that nobody has named is called after the account whose fees it takes now, so it follows a rename. */
internal suspend fun LedgerDatabase.nameFeeAccounts(change: Long) {
    val reads = read.entitiesQueries
    val writes = write.entitiesQueries
    val unnamed = reads.unnamedFeeAccounts().awaitAsList()
    if (unnamed.isEmpty()) return
    val names = reads.entitiesOfKind(EntityKind.ACCOUNT.name).awaitAsList().associate { it.id to it.name }
    val chargedNow = feeAccountsInForce().entries.groupBy({ it.value }, { it.key }).mapValues { [_, accounts] -> accounts.min() }
    for (link in unnamed) {
        val name = feeAccountName(names.getValue(chargedNow[link.fee_account_id] ?: link.account_id))
        val old = names.getValue(link.fee_account_id)
        if (name == old) continue
        writes.addNameHistory(change, link.fee_account_id, "REMOVED", old)
        writes.setEntityName(name, link.fee_account_id)
        writes.addNameHistory(change, link.fee_account_id, "ADDED", name)
    }
}

private const val FEE_ACCOUNT = "FEE_ACCOUNT"
private const val FEE_ACCOUNT_LABEL = "Fee account"
