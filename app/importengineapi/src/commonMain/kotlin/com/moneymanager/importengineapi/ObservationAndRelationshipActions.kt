package com.moneymanager.importengineapi

import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.NewAttribute
import com.moneymanager.domain.model.RelationshipId
import com.moneymanager.domain.model.RelationshipMember
import com.moneymanager.domain.model.RelationshipRole
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.calendar.HolidayCalendar
import com.moneymanager.domain.model.observation.ObservationId
import com.moneymanager.domain.model.observation.ObservationPin
import com.moneymanager.domain.model.observation.ObservationSplit
import com.moneymanager.domain.model.passthrough.PassThroughAccount
import com.moneymanager.domain.model.passthrough.PassThroughAccountId

/*
 * Convenience ImportEngine extensions mirroring the config/staging/session/settings write repositories,
 * each building a one-item ImportBatch. Callers use these instead of injecting the corresponding write
 * repository, keeping the engine the sole writer. Each create reads its generated id back from the
 * result map under a per-call read-back key derived from the input.
 */

// region Observation decisions

/**
 * "These are the same": pins every one of [observationIds] to [transactionId], then re-matches, so the matcher joins
 * them whatever its rules say and keeps them joined through re-imports.
 */
suspend fun ImportEngine.pinObservations(
    observationIds: Collection<ObservationId>,
    transactionId: TransactionId,
): ImportResult =
    import(
        ImportBatch(
            observationDecisions = observationIds.map { ObservationDecision.Pin(ObservationPin(it, transactionId)) },
            syncMatches = true,
        ),
    )

/**
 * "These are different": keeps observations [a] and [b] apart, then re-matches, so the transaction that joined them
 * splits in two and both count, now and after every re-import.
 */
suspend fun ImportEngine.separateObservations(
    a: ObservationId,
    b: ObservationId,
): ImportResult =
    import(ImportBatch(observationDecisions = listOf(ObservationDecision.Split(ObservationSplit.of(a, b))), syncMatches = true))

/** Excludes trade [tradeId] from balances with [reason], or brings it back when [reason] is null. */
suspend fun ImportEngine.setTradeExcluded(
    tradeId: TradeId,
    reason: String?,
) {
    val typeId = AttributeTypeId(WellKnownIds.EXCLUDED_ATTR_TYPE_ID)
    val mutation =
        if (reason == null) TradeAttributeMutation.Remove(tradeId, typeId) else TradeAttributeMutation.Set(tradeId, typeId, reason)
    import(ImportBatch(tradeAttributeMutations = listOf(mutation)))
}

/**
 * Excludes [transfer] from balances with [reason], or brings it back when [reason] is null: a hand edit
 * ([Source.Manual]), so it's audited and a re-import of the transfer's source puts it back.
 */
suspend fun ImportEngine.setTransferExcluded(
    transfer: Transfer,
    reason: String?,
) {
    val update = exclusionUpdate(transfer, reason) ?: return
    import(ImportBatch.manualEdits(transfers = listOf(update)))
}

/** The hand edit that gives [transfer] exactly the exclusion [reason] (none when null), or null when it already has it. */
private fun exclusionUpdate(
    transfer: Transfer,
    reason: String?,
): ImportTransfer? {
    val typeId = AttributeTypeId(WellKnownIds.EXCLUDED_ATTR_TYPE_ID)
    val current = transfer.attributes.filter { it.attributeType.id == typeId }
    if (current.map { it.value } == listOfNotNull(reason)) return null
    return ImportTransfer(
        source = Source.Manual,
        operation = ImportOperation.UPDATE,
        existingId = transfer.id,
        description = transfer.description,
        deletedAttributeIds = current.mapTo(mutableSetOf()) { it.id },
        attributes = listOfNotNull(reason?.let { NewAttribute(typeId, it) }),
    )
}

/**
 * Stores a person's statement that [members] (transfers and trades) record one movement: a "reconciliation-match"
 * relationship, every member a MEMBER, written by hand so a re-import rebuilds it.
 */
suspend fun ImportEngine.createReconciliationMatch(members: Collection<TransactionId>) = createReconciliationMatches(listOf(members))

/**
 * [createReconciliationMatch] for several movements at once. With [pinObservations], a re-import re-makes each
 * member as the transaction the match names.
 */
suspend fun ImportEngine.createReconciliationMatches(
    matches: Collection<Collection<TransactionId>>,
    pinObservations: Boolean = false,
) {
    if (matches.isEmpty()) return
    val typeId = RelationshipTypeId(WellKnownIds.RECONCILIATION_MATCH_RELATIONSHIP_TYPE_ID)
    val mutations =
        matches.map { members ->
            val distinct = members.distinct()
            require(distinct.size >= 2) { "A match needs at least two distinct transactions" }
            RelationshipMutation.Create(
                typeId = typeId,
                members = distinct.map { RelationshipMember(it, RelationshipRole.MEMBER) },
                source = Source.Manual,
                pinObservations = pinObservations,
            )
        }
    import(ImportBatch(relationshipMutations = mutations))
}

/**
 * A person's statement that [reversing] reverses [original] (a refund, or a payment returned to its sender): a
 * "reversal" relationship, [reversing] its primary, written by hand so a re-import rebuilds it. With [excludeBoth],
 * neither transfer counts towards balances either ([WellKnownIds.REVERSED_EXCLUSION_REASON]), which is what a payment
 * returned before it arrived needs: its statement names an account the money never reached, and the return comes
 * from another. All in one write.
 */
suspend fun ImportEngine.linkReversal(
    original: Transfer,
    reversing: Transfer,
    excludeBoth: Boolean,
) {
    require(original.id != reversing.id) { "A transfer can't reverse itself" }
    val link =
        RelationshipMutation.Create(
            typeId = RelationshipTypeId(WellKnownIds.REVERSAL_RELATIONSHIP_TYPE_ID),
            members =
                listOf(
                    RelationshipMember(reversing.id, RelationshipRole.PRIMARY),
                    RelationshipMember(original.id, RelationshipRole.RELATED),
                ),
            source = Source.Manual,
        )
    val exclusions =
        if (excludeBoth) {
            listOf(original, reversing).mapNotNull { exclusionUpdate(it, WellKnownIds.REVERSED_EXCLUSION_REASON) }
        } else {
            emptyList()
        }
    import(ImportBatch.manualEdits(transfers = exclusions).copy(relationshipMutations = listOf(link)))
}

/**
 * Undoes [linkReversal]: deletes the [relationshipId] link and brings back whichever of [members] it excluded (those
 * whose only exclusion reason is still [WellKnownIds.REVERSED_EXCLUSION_REASON]).
 */
suspend fun ImportEngine.unlinkReversal(
    relationshipId: RelationshipId,
    members: Collection<Transfer>,
) {
    val excludedType = AttributeTypeId(WellKnownIds.EXCLUDED_ATTR_TYPE_ID)
    val restores =
        members
            .filter { transfer ->
                transfer.attributes.filter { it.attributeType.id == excludedType }.map { it.value } ==
                    listOf(WellKnownIds.REVERSED_EXCLUSION_REASON)
            }.mapNotNull { exclusionUpdate(it, null) }
    import(ImportBatch.manualEdits(transfers = restores).copy(relationshipMutations = listOf(RelationshipMutation.Delete(relationshipId))))
}

suspend fun ImportEngine.deleteRelationship(id: RelationshipId) {
    import(ImportBatch(relationshipMutations = listOf(RelationshipMutation.Delete(id))))
}

/** Links [shadowAccountId] to exactly [realAccountIds] (see [ReconciliationLinkMutation.SetLinks]). */
suspend fun ImportEngine.setReconciliationLinks(
    shadowAccountId: AccountId,
    realAccountIds: Set<AccountId>,
) {
    import(ImportBatch(reconciliationLinkMutations = listOf(ReconciliationLinkMutation.SetLinks(shadowAccountId, realAccountIds))))
}

suspend fun ImportEngine.createPassThroughAccount(account: PassThroughAccount) {
    import(ImportBatch(passThroughMutations = listOf(PassThroughMutation.Create(account))))
}

suspend fun ImportEngine.updatePassThroughAccount(account: PassThroughAccount) {
    import(ImportBatch(passThroughMutations = listOf(PassThroughMutation.Update(account))))
}

suspend fun ImportEngine.deletePassThroughAccount(id: PassThroughAccountId) {
    import(ImportBatch(passThroughMutations = listOf(PassThroughMutation.Delete(id))))
}

suspend fun ImportEngine.setAssetAlias(
    alias: String,
    assetCode: String,
) {
    import(ImportBatch(assetAliasMutations = listOf(AssetAliasMutation.Set(alias, assetCode))))
}

suspend fun ImportEngine.removeAssetAlias(alias: String) {
    import(ImportBatch(assetAliasMutations = listOf(AssetAliasMutation.Remove(alias))))
}

suspend fun ImportEngine.upsertHolidayCalendar(calendar: HolidayCalendar) {
    import(ImportBatch(holidayCalendarMutations = listOf(HolidayCalendarMutation.Upsert(calendar))))
}

suspend fun ImportEngine.deleteHolidayCalendar(code: String) {
    import(ImportBatch(holidayCalendarMutations = listOf(HolidayCalendarMutation.Delete(code))))
}
