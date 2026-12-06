package com.moneymanager.observationmatcher

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.calendar.AccountCalendars
import com.moneymanager.domain.model.observation.ImportRecordId
import com.moneymanager.domain.model.observation.ObservationContent
import com.moneymanager.domain.model.observation.ObservationEnd
import com.moneymanager.domain.model.observation.ObservationFacts
import com.moneymanager.domain.model.observation.ObservationId
import com.moneymanager.domain.model.observation.ObservationOwner
import com.moneymanager.domain.model.observation.ObservedAssetId
import com.moneymanager.domain.model.observation.ObservedValues
import com.moneymanager.domain.model.rules.SettlementWindow
import com.moneymanager.importengineapi.AccountBridge
import com.moneymanager.importengineapi.DedupePolicy
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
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
            val unrelated = transfer(100, container = "a", amount = 99)

            val closure = assertNotNull(closure(chain + unrelated).of(setOf(chain.last().storedId!!)))

            assertEquals(chain.map { it.ref }.toSet(), closure.map { it.ref }.toSet())
        }

    @Test
    fun `a record with nothing like it is its own closure`() =
        runTest {
            val lonely = transfer(1, container = "a", amount = 7)
            val others = (2L..10L).map { transfer(it, container = "b", hour = it.toInt()) }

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
            val a = transfer(1, container = "a", current = 5)
            val b = transfer(2, container = "b", amount = 12, current = 5)

            val closure = assertNotNull(closure(listOf(a, b)).of(setOf(a.storedId!!)))

            assertEquals(setOf(a.ref, b.ref), closure.map { it.ref }.toSet())
        }

    @Test
    fun `a bridge reaches the other end of an internal transfer at another amount`() =
        runTest {
            // The exchange books 1000 in, the app 1005 out: no amount, account or key is shared, only the bridge.
            val exchange = bridged(1, EXCHANGE, from = OUTSIDE, to = EXCHANGE_ACCOUNT, amount = 1000, own = ObservationEnd.TARGET)
            val app = bridged(2, APP, from = APP_ACCOUNT, to = ADDRESS, amount = 1005, hour = 1, own = ObservationEnd.SOURCE)

            val closure = assertNotNull(crossSourceClosure(listOf(exchange, app)).of(setOf(exchange.storedId!!)))

            assertEquals(setOf(exchange.ref, app.ref), closure.map { it.ref }.toSet())
        }

    @Test
    fun `an approximately dated record is reached from a precise one inside its span`() =
        runTest {
            // The statement dates its row at the start of a day the record may fall anywhere in, 20 hours before the precise one:
            // further than any window reaches, so only the stored span brings it in.
            val precise = bridged(1, EXCHANGE, from = WALLET, to = SHOP, hour = 20)
            val approximate = bridged(2, STATEMENT, from = WALLET, to = SHOP, approximateUntil = START + 24.hours)

            val closure = assertNotNull(crossSourceClosure(listOf(precise, approximate)).of(setOf(precise.storedId!!)))

            assertEquals(setOf(precise.ref, approximate.ref), closure.map { it.ref }.toSet())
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

        override suspend fun longestApproximateSpan(): Duration =
            transfers().maxOfOrNull { [o, t] -> (o.crossSource.approximateUntil ?: t.timestamp) - t.timestamp } ?: Duration.ZERO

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

    private fun crossSourceClosure(all: List<MatchObservation>) =
        ScopeClosure(CROSS_SOURCE, ShapeMatcher(ShapeWindow.elapsed(1.hours)), MemoryStore(all), CROSS_SOURCE_POLICIES.keys, Int.MAX_VALUE)

    @Suppress("LongParameterList")
    private fun bridged(
        id: Long,
        family: String,
        from: AccountId,
        to: AccountId,
        amount: Long = 500,
        hour: Int = 0,
        own: ObservationEnd? = null,
        approximateUntil: Instant? = null,
    ) = transfer(id, container = family, amount = amount, hour = hour, family = family).let { base ->
        base.copy(
            content =
                ObservationContent(
                    values = (base.content.values as ObservedValues.Transfer).copy(sourceAccountId = from, targetAccountId = to),
                    facts = ObservationFacts(approximateTime = approximateUntil != null, ownEnd = own),
                ),
            crossSource = CrossSourceFacts(approximateUntil = approximateUntil),
        )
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

        const val EXCHANGE = "Exchange"
        const val APP = "App"
        const val STATEMENT = "Statement"
        val WALLET = AccountId(11)
        val SHOP = AccountId(12)
        val OUTSIDE = AccountId(13)
        val EXCHANGE_ACCOUNT = AccountId(14)
        val APP_ACCOUNT = AccountId(15)
        val ADDRESS = AccountId(16)
        private val EXCLUSION = AttributeTypeId(-20)
        private val RELATIONSHIP = RelationshipTypeId(1)
        val CROSS_SOURCE_POLICIES =
            mapOf(
                EXCHANGE to
                    DedupePolicy.ApiMultiKey(
                        reconcileWindow = SettlementWindow.Elapsed(2 * 3600),
                        reconciledExclusionAttributeTypeId = EXCLUSION,
                        reconciledRelationshipTypeId = RELATIONSHIP,
                        internalTransferBridges = listOf(AccountBridge(exchangeAccountId = EXCHANGE_ACCOUNT, appAccountId = APP_ACCOUNT)),
                        internalTransferWindow = SettlementWindow.Elapsed(6 * 3600),
                        internalTransferAmountTolerance = BigDecimal("1"),
                    ),
                APP to
                    DedupePolicy.UniqueIdentifier(
                        reconcileWindow = SettlementWindow.Elapsed(2 * 3600),
                        reconciledExclusionAttributeTypeId = EXCLUSION,
                        reconciledRelationshipTypeId = RELATIONSHIP,
                    ),
                STATEMENT to
                    DedupePolicy.FuzzyAllFields(
                        reconcileWindow = SettlementWindow.Elapsed(2 * 3600),
                        reconciledExclusionAttributeTypeId = EXCLUSION,
                        reconciledRelationshipTypeId = RELATIONSHIP,
                    ),
            )
        val CROSS_SOURCE =
            ObservationMatcher(
                SameFamilyRules.forPolicies(CROSS_SOURCE_POLICIES) +
                    CrossSourceRules.forPolicies(CROSS_SOURCE_POLICIES, emptyMap(), AccountCalendars.WEEKENDS_ONLY),
            )
    }
}
