package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.measureTime

/**
 * Implementation of [DatabaseMaintenanceService] that executes SQLite maintenance commands
 * using SQLDelight-generated queries.
 *
 * Balances are recomputed in Kotlin using arbitrary-precision [BigInteger] arithmetic: amounts are
 * stored as decimal-string TEXT (a wallet can hold e.g. 18-decimal crypto whose value overflows a
 * Long), and SQLite cannot SUM TEXT without losing precision, so the aggregation cannot live in SQL.
 * Reads stay fast because balances are materialized here and only recomputed on refresh.
 */
class DatabaseMaintenanceServiceImpl(
    database: MoneyManagerDatabaseWrapper,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : DatabaseMaintenanceService {
    private val maintenanceWriteQueries = database.maintenanceWriteQueries
    private val transferWriteQueries = database.transferWriteQueries
    private val balanceLegsQueries = database.balanceLegsSelectQueries

    override suspend fun reindex(): Duration =
        withContext(dispatcher) {
            measureTime {
                maintenanceWriteQueries.reindex()
            }
        }

    override suspend fun vacuum(): Duration =
        withContext(dispatcher) {
            measureTime {
                maintenanceWriteQueries.vacuum()
            }
        }

    override suspend fun analyze(): Duration =
        withContext(dispatcher) {
            measureTime {
                maintenanceWriteQueries.analyze()
            }
        }

    // NOTE: the `pending_materialized_view_changes` dirty-tracking is retained (triggers still fill it), but a refresh
    // doesn't trust it: the triggers don't see trades, so both entry points compute every balance and write what changed.
    override suspend fun refreshMaterializedViews(): Duration =
        withContext(dispatcher) {
            measureTime { recompute() }
        }

    override suspend fun truncateMaterializedViews(): Duration =
        withContext(dispatcher) {
            measureTime {
                transferWriteQueries.transaction {
                    transferWriteQueries.deleteAllAccountBalances()
                    transferWriteQueries.deleteAllRunningBalances()
                    transferWriteQueries.clearPendingChanges()
                    dropDerivedIndexes()
                }
            }
        }

    override suspend fun fullRefreshMaterializedViews(): Duration =
        withContext(dispatcher) {
            measureTime {
                recompute()
                createDerivedIndexes()
            }
        }

    // Secondary indexes only speed up reads, so a shrunk snapshot leaves them out and a rebuild puts them back.
    private suspend fun dropDerivedIndexes() {
        maintenanceWriteQueries.dropTransferAttributeTransactionIndex()
        maintenanceWriteQueries.dropTransferAttributeTypeIndex()
        maintenanceWriteQueries.dropTransferAttributeGroupIndex()
        maintenanceWriteQueries.dropTransferAttributeValueIndex()
    }

    private suspend fun createDerivedIndexes() {
        maintenanceWriteQueries.createTransferAttributeTransactionIndex()
        maintenanceWriteQueries.createTransferAttributeTypeIndex()
        maintenanceWriteQueries.createTransferAttributeGroupIndex()
        maintenanceWriteQueries.createTransferAttributeValueIndex()
    }

    /**
     * Brings both materialized views up to date with every transaction leg (transfer + trade), aggregated in Kotlin
     * BigInteger. The views are computed whole, as from scratch, and compared with what they hold: only the rows that
     * differ are written. A write touches a few accounts' rows, and rewriting the other few hundred thousand (each
     * through three indexes) was most of a refresh's time.
     */
    private suspend fun recompute() {
        transferWriteQueries.transaction {
            val legs = balanceLegsQueries.selectAllTransactionLegs().awaitAsList()

            // Account balances: sum signed amounts of non-excluded legs, per (account, asset).
            val sums = LinkedHashMap<Pair<Long, Long>, BigInteger>()
            for (leg in legs) {
                if (leg.is_excluded != 0L) continue
                val key = leg.account_id to leg.asset_id
                sums[key] = (sums[key] ?: BigInteger.ZERO) + signedAmount(leg.amount, leg.sign)
            }
            val balances = sums.mapValues { it.value.toString() }
            val storedBalances =
                balanceLegsQueries.selectMaterializedAccountBalances().awaitAsList().associate {
                    (it.account_id to it.asset_id) to it.balance
                }
            for (key in storedBalances.keys - balances.keys) {
                transferWriteQueries.deleteAccountBalance(key.first, key.second)
            }
            for ([key, balance] in balances) {
                val stored = storedBalances[key]
                if (stored == null) {
                    transferWriteQueries.insertAccountBalance(key.first, key.second, balance)
                } else if (stored != balance) {
                    transferWriteQueries.updateAccountBalance(balance, key.first, key.second)
                }
            }

            // Running balances: per (account, asset), ordered by (timestamp, id), cumulative sum of
            // non-excluded amounts. Excluded rows are listed but do not move the running balance.
            val running = LinkedHashMap<RunningKey, RunningRow>()
            for ([key, rows] in legs.groupBy { it.account_id to it.asset_id }) {
                var total = BigInteger.ZERO
                rows.sortedWith(compareBy({ it.timestamp }, { it.id })).forEach { row ->
                    val signed = signedAmount(row.amount, row.sign)
                    if (row.is_excluded == 0L) total += signed
                    val runningKey = RunningKey(row.id, key.first, key.second)
                    val previous =
                        running.put(
                            runningKey,
                            RunningRow(row.timestamp, row.description, signed.toString(), total.toString(), row.is_excluded),
                        )
                    // The view's primary key: a second leg of one transaction on one account and asset can't be stored.
                    check(previous == null) { "Transaction ${row.id} has two legs on account ${key.first}, asset ${key.second}" }
                }
            }
            val storedRunning =
                balanceLegsQueries.selectMaterializedRunningBalances().awaitAsList().associate {
                    RunningKey(it.id, it.account_id, it.asset_id) to
                        RunningRow(it.timestamp, it.description, it.transaction_amount, it.running_balance, it.is_excluded)
                }
            for (key in storedRunning.keys - running.keys) {
                transferWriteQueries.deleteRunningBalance(key.id, key.accountId, key.assetId)
            }
            for ([key, row] in running) {
                val stored = storedRunning[key]
                if (stored == null) {
                    transferWriteQueries.insertRunningBalance(
                        id = key.id,
                        timestamp = row.timestamp,
                        description = row.description,
                        account_id = key.accountId,
                        asset_id = key.assetId,
                        transaction_amount = row.amount,
                        running_balance = row.balance,
                        is_excluded = row.excluded,
                    )
                } else if (stored != row) {
                    transferWriteQueries.updateRunningBalance(
                        timestamp = row.timestamp,
                        description = row.description,
                        transaction_amount = row.amount,
                        running_balance = row.balance,
                        is_excluded = row.excluded,
                        id = key.id,
                        account_id = key.accountId,
                        asset_id = key.assetId,
                    )
                }
            }

            transferWriteQueries.clearPendingChanges()
        }
    }

    private data class RunningKey(
        val id: Long,
        val accountId: Long,
        val assetId: Long,
    )

    private data class RunningRow(
        val timestamp: Long,
        val description: String,
        val amount: String,
        val balance: String,
        val excluded: Long,
    )

    private fun signedAmount(
        amount: String,
        sign: Long,
    ): BigInteger {
        val value = BigInteger(amount)
        return if (sign < 0) -value else value
    }
}
