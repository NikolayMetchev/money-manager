package com.moneymanager.importengineapi

import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.NewAttribute
import com.moneymanager.domain.model.RelationshipMember
import com.moneymanager.domain.model.RelationshipRole
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** One item a person broke a transaction down into: what it was (a line on a receipt) and how much of the whole it is. */
data class BreakdownItemInput(
    val description: String,
    val amount: Money,
)

/**
 * Breaks [whole] down by hand into [items] (a grocery bill into the shopping on its receipt), in place of [replacing]:
 * the hand-made items it had, which are deleted. With no [items] the breakdown is removed.
 *
 * Each item is a [Source.Manual] transfer between the whole's accounts at the whole's time, excluded from balances
 * ([WellKnownIds.BREAKDOWN_EXCLUSION_REASON]) because the whole already counts it, and linked to the whole by a
 * breakdown relationship: the item PRIMARY, the whole RELATED, the shape an imported breakdown (a payslip's earnings)
 * has. The items need not add up to the whole; that is for the person to decide.
 *
 * Returns the new items' ids, in the order of [items].
 */
suspend fun ImportEngine.setBreakdown(
    whole: Transfer,
    items: List<BreakdownItemInput>,
    replacing: Collection<TransferId> = emptyList(),
): List<TransferId> {
    items.forEach { item ->
        require(item.amount.asset == whole.amount.asset) { "A breakdown item must be in ${whole.amount.asset.code}" }
        require(item.amount.isPositive()) { "A breakdown item's amount must be positive" }
    }
    val deletes = replacing.map { ImportTransfer(source = Source.Manual, operation = ImportOperation.DELETE, existingId = it) }
    if (items.isEmpty()) {
        if (deletes.isNotEmpty()) import(ImportBatch(transfers = deletes, dedupePolicy = DedupePolicy.None))
        return emptyList()
    }
    val exclusion =
        listOf(NewAttribute(AttributeTypeId(WellKnownIds.EXCLUDED_ATTR_TYPE_ID), WellKnownIds.BREAKDOWN_EXCLUSION_REASON))
    val created =
        import(
            ImportBatch(
                transfers =
                    items.mapIndexed { index, item ->
                        ImportTransfer(
                            source = Source.Manual,
                            rowKey = ImportRowKey.Manual(index.toLong()),
                            fromAccount = AccountRef.Existing(whole.sourceAccountId),
                            toAccount = AccountRef.Existing(whole.targetAccountId),
                            timestamp = whole.timestamp,
                            description = item.description,
                            amount = item.amount,
                            attributes = exclusion,
                        )
                    },
                dedupePolicy = DedupePolicy.None,
            ),
        )
    val itemIds =
        items.indices.map { requireNotNull(created.createdTransferIds[ImportRowKey.Manual(it.toLong())]) { "Item $it was not created" } }
    // The links need the items' ids, so they are a second write, which also deletes the items replaced: until it
    // succeeds the old breakdown stands, and if it fails the new items go, so a retry doesn't book them twice.
    var linked = false
    try {
        val links =
            itemIds.map { itemId ->
                RelationshipMutation.Create(
                    typeId = RelationshipTypeId(WellKnownIds.BREAKDOWN_RELATIONSHIP_TYPE_ID),
                    members =
                        listOf(
                            RelationshipMember(itemId, RelationshipRole.PRIMARY),
                            RelationshipMember(whole.id, RelationshipRole.RELATED),
                        ),
                    source = Source.Manual,
                )
            }
        import(ImportBatch(transfers = deletes, dedupePolicy = DedupePolicy.None, relationshipMutations = links))
        linked = true
    } finally {
        if (!linked) {
            withContext(NonCancellable) {
                import(
                    ImportBatch(
                        transfers =
                            itemIds.map {
                                ImportTransfer(
                                    source = Source.Manual,
                                    operation = ImportOperation.DELETE,
                                    existingId = it,
                                )
                            },
                        dedupePolicy = DedupePolicy.None,
                    ),
                )
            }
        }
    }
    return itemIds
}
