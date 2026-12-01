package com.moneymanager.ui.screens.transactions

import com.moneymanager.domain.model.RelationshipRole
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.repository.RelationshipReadRepository
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.domain.repository.TransferSourceReadRepository
import kotlinx.coroutines.flow.first

/**
 * The items [whole] breaks down into (a payslip's earnings under its gross pay): the PRIMARY ends of the breakdown
 * links whose RELATED end is [whole], in the order they were booked.
 */
internal suspend fun breakdownItems(
    relationships: RelationshipReadRepository,
    transactions: TransactionReadRepository,
    whole: TransferId,
): List<Transfer> {
    val itemIds =
        relationships
            .getByTransaction(whole)
            .first()
            .filter { it.relationshipType.id.id == WellKnownIds.BREAKDOWN_RELATIONSHIP_TYPE_ID && it.related == whole }
            .flatMap { link -> link.members.filter { it.role == RelationshipRole.PRIMARY }.map { it.transactionId } }
            .filterIsInstance<TransferId>()
            .distinct()
    val items = transactions.getTransactionsByIds(itemIds)
    return itemIds.mapNotNull { items[it] }.sortedBy { it.id.id }
}

/** What "Break down…" edits: the [whole], its [items], and whether any came from an import, which only a re-import changes. */
internal class BreakdownEdit(
    val whole: Transfer,
    val items: List<Transfer>,
    val imported: Boolean,
)

internal suspend fun loadBreakdownEdit(
    relationships: RelationshipReadRepository,
    transactions: TransactionReadRepository,
    sources: TransferSourceReadRepository,
    whole: TransferId,
): BreakdownEdit? {
    val transfer = transactions.getTransactionById(whole.id).first() ?: return null
    val items = breakdownItems(relationships, transactions, whole)
    val imported = items.any { item -> sources.getSourcesForTransaction(item.id).any { it.source != Source.Manual } }
    return BreakdownEdit(transfer, items, imported)
}
