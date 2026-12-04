package com.moneymanager.database.csv

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.RelationshipMember
import com.moneymanager.domain.model.RelationshipRole
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.repository.write.RelationshipWrite
import com.moneymanager.importengineapi.ImportBatch
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals

internal class CurveSyncE2ETest : CurveCsvFixture() {
    @Test
    fun `a sync re-links each onward leg to the movement its records are on`() =
        runDbTest {
            // The Excel export records the refund, a hold on it and the hold's reversal, all in one second; the CSV export
            // the refund and the reversal. Each record's onward leg hangs off its own movement by a pass-through link.
            val xlsx =
                stage(
                    "Card Transaction History.xlsx",
                    cardXlsxHeaders,
                    listOf(
                        cardXlsxRow("Reversal Transaction [Credit Hold Transaction- POS Signature Purchase]", "259"),
                        cardXlsxRow("Reversal Transaction [Pending Credit Transaction- POS Signature Return]", "-259"),
                        cardXlsxRow("POS Signature Return", "259"),
                    ),
                )
            val csv =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(
                        cardRow("2022-02-27 22:28:06", "Refund: Crv*3 Year Subscription", "259.0"),
                        cardRow("2022-02-27 22:28:06", "Refund reversal: Crv*3 Year Subscription", "-259.0"),
                    ),
                )
            assertEquals(0, applyAll(listOf(xlsx, csv)).filesFailed)
            val merchant =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .single { it.name.equals("3 Year Subscription", ignoreCase = true) }
            val links = passThroughLinksInto(merchant.id)
            assertEquals(3, links.size, "the two exports' records of one movement are one onward leg, linked once")

            // A match that moved a record's movement onto its twin left the record's link on the movement it was on
            // before (another refund of that second): the onward leg now hangs off two movements, and shows twice.
            val [onward, movement] = links.entries.first { [leg, _] -> isRefund(leg, merchant.id) }
            val otherMovement = links.entries.first { [leg, m] -> leg != onward && m != movement && isRefund(leg, merchant.id) }.value
            repositories.relationshipRepository.apply(
                listOf(
                    RelationshipWrite.Create(
                        RelationshipTypeId(WellKnownIds.PASS_THROUGH_RELATIONSHIP_TYPE_ID),
                        listOf(
                            RelationshipMember(otherMovement, RelationshipRole.PRIMARY),
                            RelationshipMember(onward, RelationshipRole.RELATED),
                        ),
                        Source.Reconciler,
                    ),
                ),
            )
            repositories.maintenanceService.fullRefreshMaterializedViews()
            assertEquals(4, merchantRows(merchant.id).size, "the stale link shows the onward leg twice")

            repositories.importEngine.import(ImportBatch(syncMatches = true))
            repositories.maintenanceService.fullRefreshMaterializedViews()

            assertEquals(links, passThroughLinksInto(merchant.id), "each onward leg is linked to its own movement again")
            val rows = merchantRows(merchant.id)
            assertEquals(rows.map { it.transactionId.id }.distinct(), rows.map { it.transactionId.id }, "each transaction is one row")
            assertEquals(0, countedBalance(merchant.name).compareTo(BigDecimal("-259")), "refunded once, net")
            assertCurveNetsToZero()
        }
}
