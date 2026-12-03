package com.moneymanager.database.csv

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.RelationshipMember
import com.moneymanager.domain.model.RelationshipRole
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.SourceType
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.observation.COPY_SLOT_PREFIX
import com.moneymanager.domain.model.observation.ObservationOwner
import com.moneymanager.domain.model.reconciliation.IGNORED_IN_RECONCILIATION
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportTransfer
import com.moneymanager.importengineapi.RelationshipMutation
import com.moneymanager.importengineapi.createAccount
import com.moneymanager.importengineapi.createReconciliationMatch
import com.moneymanager.importengineapi.feeAccounts
import com.moneymanager.importengineapi.setReconciliationLinks
import com.moneymanager.importengineapi.setTransferExcluded
import com.moneymanager.reconciliation.CopyPlan
import com.moneymanager.reconciliation.copyToMoneyManager
import com.moneymanager.reconciliation.planAutoLinks
import com.moneymanager.reconciliation.planCopy
import com.moneymanager.reconciliation.realAccounts
import com.moneymanager.reconciliation.reconcile
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

internal class KoinlyReconciliationLinksE2ETest : KoinlyReconciliationFixture() {
    @Test
    fun aHandMadeLinkIsRebuiltOverTheReimportedTransactions() =
        runDbTest {
            val file = stage("a.csv", listOf(coinbaseDeposit, coinbaseTrade))
            applyAll(listOf(file))
            val real = repositories.importEngine.createAccount(Account(id = AccountId(0), name = "Bank", openingDate = now), Source.Manual)
            val other = repositories.importEngine.createAccount(Account(id = AccountId(0), name = "Shop", openingDate = now), Source.Manual)
            val gbp = assertNotNull(repositories.currencyRepository.getCurrencyByCode("GBP").first())
            repositories.importEngine.import(
                ImportBatch(
                    transfers =
                        listOf(
                            ImportTransfer(
                                source = Source.Manual,
                                timestamp = Instant.parse("2020-07-03T08:22:32Z"),
                                description = "Card payment",
                                fromAccount = AccountRef.Existing(real),
                                toAccount = AccountRef.Existing(other),
                                amount = Money.fromDisplayValue(BigDecimal("500"), gbp),
                            ),
                        ),
                ),
            )
            val realTransfer = transfersOn(real).single().id
            val koinlyTransfer = koinlyDeposit()
            val trade = koinlyTrade()
            val typeId = repositories.relationshipTypeRepository.getOrCreate("hand-match")
            repositories.importEngine.import(
                ImportBatch(
                    relationshipMutations =
                        listOf(
                            RelationshipMutation.Create(
                                typeId,
                                listOf(
                                    RelationshipMember(trade.id, RelationshipRole.MEMBER),
                                    RelationshipMember(koinlyTransfer.id, RelationshipRole.MEMBER),
                                    RelationshipMember(realTransfer, RelationshipRole.MEMBER),
                                ),
                                Source.Manual,
                            ),
                        ),
                ),
            )

            val result = reimport(file)

            assertTrue(result.plan.releasedOverrides.isEmpty(), "${result.plan}")
            val newTrade = koinlyTrade()
            val newTransfer = koinlyDeposit()
            assertEquals(koinlyTransfer.id, newTransfer.id, "the re-import gave the transfer its id back")
            assertEquals(trade.id, newTrade.id, "the re-import gave the trade its id back")
            val rebuilt = repositories.relationshipRepository.getMadeByTransactions(listOf(realTransfer), SourceType.MANUAL).single()
            assertEquals(typeId, rebuilt.relationshipType.id)
            assertEquals(
                setOf(newTrade.id.id, newTransfer.id.id, realTransfer.id),
                rebuilt.members.map { it.transactionId.id }.toSet(),
            )
            assertEquals(1, repositories.relationshipRepository.getByTransactions(listOf(realTransfer)).size, "the old one is gone")
        }

    @Test
    fun aStoredMatchAndAnIgnoredRowSurviveReimportingTheSource() =
        runDbTest {
            val file = stage("a.csv", listOf(coinbaseDeposit, coinbaseTrade))
            applyAll(listOf(file))
            val real = repositories.importEngine.createAccount(Account(id = AccountId(0), name = "Bank", openingDate = now), Source.Manual)
            val other = repositories.importEngine.createAccount(Account(id = AccountId(0), name = "Shop", openingDate = now), Source.Manual)
            val gbp = assertNotNull(repositories.currencyRepository.getCurrencyByCode("GBP").first())
            repositories.importEngine.import(
                ImportBatch(
                    transfers =
                        listOf(
                            ImportTransfer(
                                source = Source.Manual,
                                timestamp = Instant.parse("2020-07-03T08:22:32Z"),
                                description = "Card payment",
                                fromAccount = AccountRef.Existing(real),
                                toAccount = AccountRef.Existing(other),
                                amount = Money.fromDisplayValue(BigDecimal("500"), gbp),
                            ),
                        ),
                ),
            )
            val realTransfer = transfersOn(real).single().id
            repositories.importEngine.createReconciliationMatch(listOf(koinlyTrade().id, realTransfer))
            repositories.importEngine.setTransferExcluded(koinlyDeposit(), IGNORED_IN_RECONCILIATION)

            reimport(file)

            val legs = repositories.reconciliationLinkRepository.getLegs(shadowIds())
            val tradeLegs = legs.filter { it.transactionId == koinlyTrade().id.id }
            val depositLegs = legs.filter { it.transactionId == koinlyDeposit().id.id }
            val matchId = tradeLegs.flatMap { it.matchIds }.toSet().single()
            assertEquals(
                setOf(matchId),
                repositories.reconciliationLinkRepository
                    .getLegs(setOf(real))
                    .single()
                    .matchIds,
            )
            assertTrue(depositLegs.isNotEmpty() && depositLegs.all { it.isIgnored }, "$depositLegs")
        }

    @Test
    fun anExclusionWithoutAReasonStillReadsAsExcluded() =
        runDbTest {
            applyAll(listOf(stage("a.csv", listOf(coinbaseDeposit))))
            repositories.importEngine.setTransferExcluded(koinlyDeposit(), "")

            val legs = repositories.reconciliationLinkRepository.getLegs(shadowIds())

            assertTrue(legs.isNotEmpty() && legs.all { it.isExcluded && it.excludedReason == "" }, "$legs")
        }

    @Test
    fun removingAWalletsLastLinkStopsAutoLinkingIt() =
        runDbTest {
            applyAll(listOf(stage("transactions.csv", listOf(binanceReward))))
            val shadow = assertNotNull(accountByName("Koinly · Binance")).id
            val binance =
                repositories.importEngine.createAccount(
                    Account(id = AccountId(0), name = "Binance", openingDate = now),
                    Source.Manual,
                )
            val reconciliation = repositories.reconciliationLinkRepository

            suspend fun declined() =
                reconciliation
                    .getShadowAccounts()
                    .first()
                    .single { it.accountId == shadow }
                    .autoLinkDeclined

            repositories.importEngine.setReconciliationLinks(shadow, setOf(binance))
            assertEquals(false, declined())

            repositories.importEngine.setReconciliationLinks(shadow, emptySet())
            assertTrue(declined())
            val source = reconciliation.getSources().first().single { it.name == "Koinly" }
            val real = realAccounts(repositories.accountRepository.getAllAccounts().first(), reconciliation.getShadowAccounts().first())
            assertEquals(
                emptyMap(),
                planAutoLinks(source, reconciliation.getShadowAccounts().first(), reconciliation.getLinks().first(), real),
            )

            repositories.importEngine.setReconciliationLinks(shadow, setOf(binance))
            assertEquals(false, declined())
        }

    @Test
    fun aWalletsFeeAccountIsNotAWalletToLink() =
        runDbTest {
            applyAll(listOf(stage("transactions.csv", listOf(coinbaseDeposit, coinbaseTrade))))
            // A real account named like the fee account would be linked to it, were the fee account taken for a wallet.
            repositories.importEngine.createAccount(Account(id = AccountId(0), name = "Coinbase Fees", openingDate = now), Source.Manual)
            val reconciliation = repositories.reconciliationLinkRepository
            val shadows = reconciliation.getShadowAccounts().first()
            val wallet = shadows.single { it.name == "Koinly · Coinbase" }
            val feeAccount = shadows.single { it.name == "Koinly · Coinbase Fees" }

            assertEquals(wallet.accountId, feeAccount.feeAccountFor)
            val source = reconciliation.getSources().first().single { it.name == "Koinly" }
            assertEquals(false, source.isLinkable(feeAccount))
            val real = realAccounts(repositories.accountRepository.getAllAccounts().first(), shadows)
            assertTrue(feeAccount.accountId !in planAutoLinks(source, shadows, reconciliation.getLinks().first(), real))
        }

    @Test
    fun copyingATradeBooksItOnTheRealAccountWithItsFeeAndMatchesIt() =
        runDbTest {
            val file = stage("transactions.csv", listOf(coinbaseTrade))
            applyAll(listOf(file))
            val coinbase =
                repositories.importEngine.createAccount(
                    Account(id = AccountId(0), name = "Coinbase", openingDate = now),
                    Source.Manual,
                )
            val coinbaseFees = repositories.importEngine.feeAccounts(setOf(coinbase), Source.Manual).getValue(coinbase)
            val wallet = assertNotNull(accountByName("Koinly · Coinbase")).id
            repositories.importEngine.setReconciliationLinks(wallet, setOf(coinbase))
            val reconciliation = repositories.reconciliationLinkRepository
            val movement = reconcileKoinly().missingInMm.filter { it.walletAccountId == wallet }.map { it.leg }
            // The trade's two legs and its fee.
            assertEquals(3, movement.size)

            val plan =
                planCopy(
                    movement,
                    reconciliation.getShadowAccounts().first(),
                    reconciliation.getLinks().first(),
                    repositories.accountRepository
                        .getAllAccounts()
                        .first()
                        .associate { it.id to it.name },
                )
            val copies =
                repositories.importEngine.copyToMoneyManager(
                    movement,
                    assertIs<CopyPlan.Ready>(plan),
                )

            val trade =
                repositories.tradeRepository
                    .getTradesByAccount(coinbase)
                    .first()
                    .single()
            assertEquals(coinbase, trade.fromAccountId)
            assertEquals("GBP" to "KNC", trade.from.asset.code to trade.to.asset.code)
            assertEquals(0, trade.from.toDisplayValue().compareTo(BigDecimal("492.66")))
            assertEquals(0, trade.to.toDisplayValue().compareTo(BigDecimal("358.32414347")))
            // The fee goes to the account's existing fee account, found by its tag.
            assertEquals("7.34", balanceOf("Coinbase Fees", "GBP"))
            assertEquals(
                coinbase.id.toString(),
                repositories.accountAttributeRepository
                    .getByAccount(coinbaseFees)
                    .first()
                    .single { it.attributeType.id.id == WellKnownIds.ACCOUNT_FEE_ACCOUNT_FOR_ATTR_TYPE_ID }
                    .value,
            )
            val fee = copies.filterIsInstance<TransferId>().single()
            // Its provenance names the Koinly row it copies, which the audit trail links to.
            assertEquals(
                listOf(Source.Reconciliation(copiedFrom = Source.Csv(file.id, 1))),
                repositories.transferSourceRepository.getSourcesForTransaction(fee).map { it.source },
            )
            // A copy is said by the source row it copies (#1475), in a copy slot, and the match pins every member's observations.
            val copied = copies.flatMap { repositories.observationRepository.getObservationsOfTransaction(it) }
            assertEquals(copies.size, copied.size)
            assertTrue(copied.all { it.owner is ObservationOwner.Record && it.slot.startsWith(COPY_SLOT_PREFIX) }, "$copied")
            val members = movement.map { it.transactionRef }.distinct() + copies
            assertEquals(
                members.flatMap { repositories.observationRepository.getObservationsOfTransaction(it) }.map { it.id }.toSet(),
                repositories.personOverrideRepository
                    .getPinsOnTransactions(members)
                    .map { it.observationId }
                    .toSet(),
            )
            // The copy is stored as the source row's match, so nothing is left to reconcile.
            val after = reconcileKoinly()
            assertTrue(after.missingInMm.isEmpty())
            assertTrue(after.missingInSource.isEmpty())
            assertEquals(
                1,
                after.matches
                    .mapNotNull { it.matchId }
                    .distinct()
                    .size,
            )
        }

    @Test
    fun aMovementThroughAnAccountNoLinkDecidesAsksWhereItGoes() =
        runDbTest {
            applyAll(listOf(stage("transactions.csv", listOf(withdrawal))))
            val coinbase =
                repositories.importEngine.createAccount(
                    Account(id = AccountId(0), name = "Coinbase", openingDate = now),
                    Source.Manual,
                )
            val wallet = assertNotNull(accountByName("Koinly · Coinbase")).id
            repositories.importEngine.setReconciliationLinks(wallet, setOf(coinbase))
            val reconciliation = repositories.reconciliationLinkRepository
            val movement = reconcileKoinly().missingInMm.filter { it.walletAccountId == wallet }.map { it.leg }

            val plan =
                planCopy(
                    movement,
                    reconciliation.getShadowAccounts().first(),
                    reconciliation.getLinks().first(),
                    repositories.accountRepository
                        .getAllAccounts()
                        .first()
                        .associate { it.id to it.name },
                )

            val external = assertNotNull(accountByName("Koinly: External")).id
            assertEquals(CopyPlan.NeedsAccount(external, "Koinly: External"), plan)
        }

    @Test
    fun aRealAccountWithTheShadowNameIsNeverReused() =
        runDbTest {
            val real =
                repositories.importEngine.createAccount(
                    Account(id = AccountId(0), name = "Koinly · Binance", openingDate = now),
                    Source.Manual,
                )

            applyAll(listOf(stage("transactions.csv", listOf(binanceReward))))

            assertTrue(real !in shadowIds())
            assertEquals(0, repositories.accountRepository.countTransfersByAccount(real))
        }
}
