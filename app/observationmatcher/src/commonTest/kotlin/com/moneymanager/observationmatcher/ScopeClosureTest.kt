package com.moneymanager.observationmatcher

import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.observation.ImportRecordId
import com.moneymanager.domain.model.observation.ObservationContent
import com.moneymanager.domain.model.observation.ObservationId
import com.moneymanager.domain.model.observation.ObservationOwner
import com.moneymanager.domain.model.observation.ObservedAssetId
import com.moneymanager.domain.model.observation.ObservedValues
import com.moneymanager.importengineapi.DedupePolicy
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class ScopeClosureTest {
    @Test
    fun `matching the closure of any one record decides what matching everything does`() =
        runTest {
            for (seed in 1..20) {
                val random = Random(seed)
                // Three files of like payments a few hours to days apart: which twin each row takes cascades along the days.
                val all =
                    (1L..60L).map { id ->
                        transfer(
                            id,
                            container = "file-${random.nextInt(3)}",
                            amount = 10L + random.nextInt(3),
                            hour = random.nextInt(30 * 24),
                            source = 10L + random.nextInt(2),
                        )
                    }
                val whole = MATCHER.match(all)
                for (changed in all) {
                    val closure = assertNotNull(closure(all).of(setOf(changed.storedId!!)))
                    assertAgrees(whole, MATCHER.match(closure), closure, all)
                }
            }
        }

    @Test
    fun `a closure follows a cascade of twins past every time window`() =
        runTest {
            // Each day's row could pair with the other file's row of the day before or after: a change at one end moves
            // every pairing along the chain, so the closure reaches the other end however far it is.
            val chain =
                (0L until 40L).map { day ->
                    transfer(day + 1, container = if (day % 2 == 0L) "a" else "b", hour = (day * 2 * 24).toInt())
                }
            val unrelated = transfer(100, container = "a", amount = 99, hour = 0)

            val closure = assertNotNull(closure(chain + unrelated).of(setOf(chain.last().storedId!!)))

            assertEquals(chain.map { it.ref }.toSet(), closure.map { it.ref }.toSet())
        }

    @Test
    fun `a record with nothing like it is its own closure`() =
        runTest {
            val lonely = transfer(1, container = "a", amount = 7)
            val others = (2L..10L).map { transfer(it, container = "b", amount = 10, hour = it.toInt()) }

            val closure = assertNotNull(closure(others + lonely).of(setOf(lonely.storedId!!)))

            assertEquals(listOf(lonely.ref), closure.map { it.ref })
        }

    @Test
    fun `a unique key reaches its twin whenever it was booked`() =
        runTest {
            val first = transfer(1, container = "a", family = KEYED, key = "T1")
            val again = transfer(2, container = "b", family = KEYED, key = "T1", hour = 24 * 365)

            val closure = assertNotNull(closure(listOf(first, again)).of(setOf(again.storedId!!)))

            assertEquals(setOf(first.ref, again.ref), closure.map { it.ref }.toSet())
        }

    @Test
    fun `the transaction a record is on comes with it`() =
        runTest {
            // Nothing pairs these two any more (their amounts differ), but they share a transaction the sync must rebuild.
            val a = transfer(1, container = "a", amount = 10, current = 5)
            val b = transfer(2, container = "b", amount = 12, current = 5)

            val closure = assertNotNull(closure(listOf(a, b)).of(setOf(a.storedId!!)))

            assertEquals(setOf(a.ref, b.ref), closure.map { it.ref }.toSet())
        }

    @Test
    fun `a closure larger than its limit gives up`() =
        runTest {
            val chain = (1L..20L).map { transfer(it, container = if (it % 2 == 0L) "a" else "b", hour = (it * 24).toInt()) }

            assertNull(closure(chain, limit = 5).of(setOf(chain.first().storedId!!)))
        }

    private fun assertAgrees(
        whole: MatchResult,
        scoped: MatchResult,
        closure: List<MatchObservation>,
        all: List<MatchObservation>,
    ) {
        val inClosure = closure.mapTo(mutableSetOf()) { it.ref }
        for (a in closure) {
            for (b in all) {
                val together = whole.assignments[a.ref] == whole.assignments[b.ref]
                if (b.ref in inClosure) {
                    assertEquals(together, scoped.assignments[a.ref] == scoped.assignments[b.ref], "${a.recordKey} and ${b.recordKey}")
                } else {
                    assertTrue(!together, "${a.recordKey} is matched with ${b.recordKey}, outside its closure")
                }
            }
        }
    }

    private fun closure(
        all: List<MatchObservation>,
        limit: Int = Int.MAX_VALUE,
    ) = ScopeClosure(MATCHER, ShapeMatcher(ShapeWindow.elapsed(3.days)), MemoryStore(all), POLICIES.keys, limit)

    /** The stored observations, read the way the database's indexes read them. */
    private class MemoryStore(
        private val all: List<MatchObservation>,
    ) : ObservationStore {
        private val byId = all.associateBy { it.storedId!! }

        override suspend fun load(ids: Set<ObservationId>): List<MatchObservation> {
            val owners = ids.mapNotNullTo(mutableSetOf()) { byId[it]?.ref?.owner }
            return all.filter { it.ref.owner in owners }
        }

        override suspend fun onTransactions(transactions: Set<TransactionId>): Set<ObservationId> =
            all.filter { it.current in transactions }.ids()

        override suspend fun linkedTransactions(transactions: Set<TransactionId>): Set<TransactionId> = emptySet()

        override suspend fun sameAssetAmount(
            asset: ObservedAssetId,
            amount: BigInteger,
            range: ClosedRange<Instant>,
        ): Set<ObservationId> =
            transfers().filter { [_, t] -> t.assetId == asset && t.amount == amount && t.timestamp in range }.map { it.first }.ids()

        override suspend fun touching(
            account: AccountId,
            asset: ObservedAssetId,
            range: ClosedRange<Instant>,
        ): Set<ObservationId> =
            transfers()
                .filter { [_, t] -> t.assetId == asset && account in setOf(t.sourceAccountId, t.targetAccountId) && t.timestamp in range }
                .map { it.first }
                .ids()

        override suspend fun feeChargersTouching(
            account: AccountId,
            asset: ObservedAssetId,
            range: ClosedRange<Instant>,
        ): Set<ObservationId> {
            val charging = all.filter { it.ref.slot == "fee" }.mapTo(mutableSetOf()) { it.ref.owner }
            return touching(account, asset, range).filterTo(mutableSetOf()) { id ->
                byId.getValue(id).let { it.ref.slot == "main" && it.ref.owner in charging }
            }
        }

        override suspend fun tradesLike(trade: ObservedValues.Trade): Set<ObservationId> = emptySet()

        override suspend fun sameIdentity(observation: MatchObservation): Set<ObservationId> {
            val identity = observation.identity
            if (identity.apiId == null && identity.uniqueKey.isEmpty()) return emptySet()
            return all
                .filter { it.family == observation.family }
                .filter { (identity.apiId != null && it.identity.apiId == identity.apiId) || it.identity.uniqueKey == identity.uniqueKey }
                .ids()
        }

        private fun transfers() = all.mapNotNull { o -> (o.content.values as? ObservedValues.Transfer)?.let { o to it } }

        private fun List<MatchObservation>.ids() = mapTo(mutableSetOf()) { it.storedId!! }
    }

    @Suppress("LongParameterList")
    private fun transfer(
        id: Long,
        container: String,
        amount: Long = 10,
        hour: Int = 0,
        source: Long = 10,
        family: String = FAMILY,
        key: String? = null,
        current: Long? = null,
    ) = MatchObservation(
        ref = ObservationRef(ObservationOwner.Record(ImportRecordId(id)), "main"),
        storedId = ObservationId(id),
        current = current?.let(::TransferId),
        family = family,
        container = container,
        recordKey = "r-${id.toString().padStart(3, '0')}",
        content =
            ObservationContent(
                values =
                    ObservedValues.Transfer(
                        timestamp = START + hour.hours,
                        description = "Payment",
                        sourceAccountId = AccountId(source),
                        targetAccountId = AccountId(20),
                        assetId = ObservedAssetId(1),
                        amount = BigInteger(amount),
                    ),
            ),
        identity = RecordIdentity(uniqueKey = key?.let { mapOf("id" to it) }.orEmpty()),
    )

    private companion object {
        const val FAMILY = "Bank"
        const val KEYED = "Keyed"
        val START = Instant.parse("2026-03-02T09:00:00Z")
        val POLICIES = mapOf(FAMILY to DedupePolicy.FuzzyAllFields(dateTolerance = 3.days), KEYED to DedupePolicy.UniqueIdentifier())
        val MATCHER = ObservationMatcher(SameFamilyRules.forPolicies(POLICIES))
    }
}
