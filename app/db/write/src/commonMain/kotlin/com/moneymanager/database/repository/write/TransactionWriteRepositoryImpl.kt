package com.moneymanager.database.repository.write

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.mapper.TransferMapper
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.database.write.insertRelationship
import com.moneymanager.database.write.recordSource
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.model.EntityType
import com.moneymanager.domain.model.NewAttribute
import com.moneymanager.domain.model.NewRelationship
import com.moneymanager.domain.model.RelationshipRole
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.domain.repository.write.TransactionWriteRepository
import com.moneymanager.domain.repository.write.TransferEdit
import com.moneymanager.domain.repository.write.TransferUpdate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_TRANSFER_DELETE_IDS = 999

class TransactionWriteRepositoryImpl(
    private val database: MoneyManagerDatabaseWrapper,
    private val deviceId: DeviceId,
    reader: TransactionReadRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : TransactionWriteRepository,
    TransactionReadRepository by reader {
    private val transferSelectQueries = database.transferSelectQueries
    private val transferWriteQueries = database.transferWriteQueries
    private val transactionIdWriteQueries = database.transactionIdWriteQueries
    private val transferAttributeSelectQueries = database.transferAttributeSelectQueries
    private val transferAttributeWriteQueries = database.transferAttributeWriteQueries

    override suspend fun createTransfers(
        transfers: List<Transfer>,
        newAttributes: Map<TransferId, List<NewAttribute>>,
        sources: List<Source>,
        batchSize: Int,
        onProgress: (suspend (created: Int, total: Int) -> Unit)?,
    ): List<TransferId> =
        withContext(dispatcher) {
            require(sources.size == transfers.size) { "sources must align 1:1 with transfers" }
            val total = transfers.size
            val createdIds = mutableListOf<TransferId>()

            // Use caller-provided batching strategy.
            val effectiveBatchSize = batchSize.coerceAtLeast(1)
            var created = 0

            for (batchStart in transfers.indices step effectiveBatchSize) {
                val batchEnd = minOf(batchStart + effectiveBatchSize, transfers.size)
                val batch = transfers.subList(batchStart, batchEnd)
                val batchSources = sources.subList(batchStart, batchEnd)

                transferWriteQueries.transaction {
                    // Enable creation mode so attribute triggers record audit but don't bump revision.
                    // This allows initial attributes to be recorded at revision 1.
                    database.beginCreationMode()
                    try {
                        createdIds += insertNewTransfers(batch, newAttributes, newRelationships = emptyMap(), batchSources)
                    } finally {
                        // Always restore normal trigger behavior
                        database.endCreationMode()
                    }
                }

                created += batch.size
                onProgress?.invoke(created, total)
            }

            createdIds
        }

    override suspend fun updateTransfers(edits: List<TransferEdit>): Unit =
        withContext(dispatcher) {
            transferWriteQueries.transaction { edits.forEach { applyEdit(it) } }
        }

    /** Applies one [TransferEdit]. Must be called inside an open transaction. */
    private suspend fun applyEdit(edit: TransferEdit) {
        val transfer = edit.transfer
        val deletedAttributeIds = edit.deletedAttributeIds
        val updatedAttributes = edit.updatedAttributes
        val newAttributes = edit.newAttributes
        val hasAttributeChanges =
            deletedAttributeIds.isNotEmpty() ||
                updatedAttributes.isNotEmpty() ||
                newAttributes.isNotEmpty()

        // Use transfer.id when available, fall back to transactionId for attribute-only updates
        val effectiveTransactionId = transfer?.id ?: edit.transactionId

        // Step 1: Update transfer if provided (bumps revision via trigger)
        if (transfer != null) {
            transferWriteQueries.update(
                timestamp = transfer.timestamp.toEpochMilliseconds(),
                description = transfer.description,
                source_account_id = transfer.sourceAccountId.id,
                target_account_id = transfer.targetAccountId.id,
                asset_id = transfer.amount.asset.id.id,
                amount = transfer.amount.amount.toString(),
                id = transfer.id.id,
            )
        } else if (hasAttributeChanges) {
            // No transfer change but has attribute changes - need to bump revision first
            transferWriteQueries.bumpRevisionOnly(effectiveTransactionId.id)
        }

        // Step 2: Apply attribute changes in creation mode (record audit but don't bump again)
        if (hasAttributeChanges) {
            database.beginCreationMode()
            try {
                // Delete attributes
                deletedAttributeIds.forEach { id ->
                    transferAttributeWriteQueries.deleteById(id)
                }

                // Update attributes
                updatedAttributes.forEach { [id, attr] ->
                    // Check if type changed (requires delete + insert)
                    val current = transferAttributeSelectQueries.selectById(id).awaitAsOneOrNull()
                    val slot = current?.let { it.attribute_type_id to it.group_key }
                    if (slot != null && slot != (attr.typeId.id to attr.groupKey)) {
                        // Type or group changed: the row belongs in a different UNIQUE slot, so
                        // delete and recreate rather than UPDATE it where it sits.
                        transferAttributeWriteQueries.deleteById(id)
                        transferAttributeWriteQueries.insert(
                            transaction_id = effectiveTransactionId.id,
                            attribute_type_id = attr.typeId.id,
                            attribute_value = attr.value,
                            group_key = attr.groupKey,
                        )
                    } else {
                        // Only value changed
                        transferAttributeWriteQueries.updateValue(attr.value, id)
                    }
                }

                // Insert new attributes
                newAttributes.forEach { attr ->
                    transferAttributeWriteQueries.insert(
                        transaction_id = effectiveTransactionId.id,
                        attribute_type_id = attr.typeId.id,
                        attribute_value = attr.value,
                        group_key = attr.groupKey,
                    )
                }
            } finally {
                database.endCreationMode()
            }
        }

        // Record the source against the new revision.
        val persisted = transferSelectQueries.selectById(effectiveTransactionId.id, TransferMapper::mapRaw).awaitAsOne()
        database.recordSource(
            deviceId,
            EntityType.TRANSFER,
            persisted.id.id,
            persisted.revisionId,
            edit.source,
        )
    }

    override suspend fun importTransfers(
        transfers: List<Transfer>,
        newAttributes: Map<TransferId, List<NewAttribute>>,
        newRelationships: Map<TransferId, List<NewRelationship>>,
        sources: List<Source>,
        updates: List<TransferUpdate>,
        updateSources: List<Source>,
        reusedIds: Map<TransferId, TransferId>,
        joinedIds: Map<TransferId, TransferId>,
    ): List<TransferId> =
        withContext(dispatcher) {
            require(sources.size == transfers.size) { "sources must align 1:1 with transfers" }
            require(updateSources.size == updates.size) { "updateSources must align 1:1 with updates" }
            transferWriteQueries.transactionWithResult {
                val createdIds = mutableListOf<TransferId>()

                // Create new transfers in creation mode so initial attributes don't bump revision.
                if (transfers.isNotEmpty()) {
                    database.beginCreationMode()
                    try {
                        createdIds += insertNewTransfers(transfers, newAttributes, newRelationships, sources, reusedIds, joinedIds)
                    } finally {
                        database.endCreationMode()
                    }
                }

                // Apply updates: the field update bumps the revision; new attributes are added in
                // creation mode so they don't bump it again.
                updates.forEachIndexed { index, update ->
                    val updatedTransfer = update.transfer
                    transferWriteQueries.update(
                        timestamp = updatedTransfer.timestamp.toEpochMilliseconds(),
                        description = updatedTransfer.description,
                        source_account_id = updatedTransfer.sourceAccountId.id,
                        target_account_id = updatedTransfer.targetAccountId.id,
                        asset_id = updatedTransfer.amount.asset.id.id,
                        amount = updatedTransfer.amount.amount.toString(),
                        id = updatedTransfer.id.id,
                    )
                    if (update.removedAttributes.isNotEmpty()) {
                        val removable = update.removedAttributes.mapKeys { it.key.id }
                        val rowIds =
                            transferAttributeSelectQueries
                                .selectByTransaction(updatedTransfer.id.id) { rowId, _, typeId, value, _, _, _ ->
                                    Triple(rowId, typeId, value)
                                }.awaitAsList()
                                .filter { [_, typeId, value] ->
                                    typeId in removable && removable[typeId].let { values -> values == null || value in values }
                                }.map { [rowId, typeId, _] -> rowId to typeId }
                        // In creation mode, like the additions below: the field update already bumped the
                        // revision once for this update.
                        database.beginCreationMode()
                        try {
                            rowIds.forEach { [rowId, _] -> transferAttributeWriteQueries.deleteById(rowId) }
                        } finally {
                            database.endCreationMode()
                        }
                    }
                    if (update.newAttributes.isNotEmpty()) {
                        // The existing transfer may already carry some of these attribute types (e.g. a
                        // cross-source reconciliation added one, so a re-import of an otherwise-unchanged
                        // row is classified UPDATED). Upsert by (transaction_id, attribute_type_id,
                        // group_key) — update a changed value, insert a genuinely new slot — instead of
                        // blindly inserting, which would violate the
                        // UNIQUE(transaction_id, attribute_type_id, group_key) constraint on the slots
                        // already present. The group is part of the key: two attributes of the same type in
                        // different groups are distinct rows, so keying on the type alone would make the
                        // second one invisible here and silently drop it.
                        val existingBySlot =
                            transferAttributeSelectQueries
                                .selectByTransaction(updatedTransfer.id.id) { rowId, _, typeId, value, groupKey, _, _ ->
                                    (typeId to groupKey) to (rowId to value)
                                }.awaitAsList()
                                .toMap()
                        database.beginCreationMode()
                        try {
                            // Deduplicate by slot first: a transfer holds one value per (type, group), and
                            // [existingBySlot] is a snapshot, so two incoming attributes in the same slot would
                            // both take the insert path and hit the
                            // UNIQUE(transaction_id, attribute_type_id, group_key) constraint. Last value wins,
                            // matching how the attribute would be stored.
                            update.newAttributes.associateBy { it.typeId.id to it.groupKey }.forEach { [slot, attr] ->
                                val [typeId, groupKey] = slot
                                val existing = existingBySlot[slot]
                                when {
                                    existing == null -> {
                                        transferAttributeWriteQueries.insert(
                                            transaction_id = updatedTransfer.id.id,
                                            attribute_type_id = typeId,
                                            attribute_value = attr.value,
                                            group_key = groupKey,
                                        )
                                    }

                                    existing.second != attr.value -> {
                                        transferAttributeWriteQueries.updateValue(attr.value, existing.first)
                                    }
                                    // Same value already present: nothing to do.
                                }
                            }
                        } finally {
                            database.endCreationMode()
                        }
                    }
                    // Record the source against the new revision.
                    val revision = transferSelectQueries.selectRevisionById(updatedTransfer.id.id).awaitAsOne()
                    database.recordSource(
                        deviceId,
                        EntityType.TRANSFER,
                        updatedTransfer.id.id,
                        revision,
                        updateSources[index],
                    )
                }

                createdIds
            }
        }

    /**
     * Inserts new transfers with their attributes and records their source. Must be called inside an
     * open transaction with creation mode active. Returns the generated ids in input order.
     */
    private suspend fun insertNewTransfers(
        transfers: List<Transfer>,
        newAttributes: Map<TransferId, List<NewAttribute>>,
        newRelationships: Map<TransferId, List<NewRelationship>>,
        sources: List<Source>,
        reusedIds: Map<TransferId, TransferId> = emptyMap(),
        joinedIds: Map<TransferId, TransferId> = emptyMap(),
    ): List<TransferId> {
        val createdIds = mutableListOf<TransferId>()
        // Pass 1: insert transfers + attributes and record source, building the input(temp) id -> real id
        // map so relationships can reference siblings created in the same batch (e.g. a fee transfer).
        val idMap = mutableMapOf<TransferId, TransferId>()
        transfers.forEachIndexed { index, transfer ->
            val joined = joinedIds[transfer.id]
            if (joined != null) {
                createdIds += joined
                idMap[transfer.id] = joined
                return@forEachIndexed
            }
            val reused = reusedIds[transfer.id]
            if (reused != null && retake(reused, transfer, newAttributes[transfer.id].orEmpty(), sources[index])) {
                createdIds += reused
                idMap[transfer.id] = reused
                return@forEachIndexed
            }
            val generatedId =
                reused?.id ?: run {
                    transactionIdWriteQueries.insert()
                    transactionIdWriteQueries.lastInsertedId().awaitAsOne()
                }
            val realId = TransferId(generatedId)
            createdIds += realId
            idMap[transfer.id] = realId
            val revision =
                if (transfer.id in reusedIds) {
                    database.entitySourceSelectQueries.selectNextRevision(EntityType.TRANSFER.id, generatedId).awaitAsOne()
                } else {
                    transfer.revisionId
                }
            transferWriteQueries.insert(
                id = generatedId,
                revision_id = revision,
                timestamp = transfer.timestamp.toEpochMilliseconds(),
                description = transfer.description,
                source_account_id = transfer.sourceAccountId.id,
                target_account_id = transfer.targetAccountId.id,
                asset_id = transfer.amount.asset.id.id,
                amount = transfer.amount.amount.toString(),
            )
            newAttributes[transfer.id].orEmpty().forEach { attr ->
                transferAttributeWriteQueries.insert(
                    transaction_id = generatedId,
                    attribute_type_id = attr.typeId.id,
                    attribute_value = attr.value,
                    group_key = attr.groupKey,
                )
            }
            database.recordSource(deviceId, EntityType.TRANSFER, realId.id, revision, sources[index])
        }
        // Pass 2: insert relationships now that every in-batch transfer has a real id. The owning transfer
        // is the primary member; the related one may be a pre-existing transfer (reconciliation) or a sibling
        // created in this same batch (a fee transfer), resolved via [idMap]. The relationship's provenance is
        // its owning transfer's source.
        transfers.forEachIndexed { index, transfer ->
            val primaryId = idMap.getValue(transfer.id).id
            newRelationships[transfer.id].orEmpty().forEach { rel ->
                val relatedId = idMap[rel.relatedTransferId]?.id ?: rel.relatedTransferId.id
                database.insertRelationship(
                    deviceId = deviceId,
                    typeId = rel.typeId.id,
                    members = listOf(primaryId to RelationshipRole.PRIMARY, relatedId to RelationshipRole.RELATED),
                    source = sources[index],
                )
            }
        }
        return createdIds
    }

    /**
     * Takes back [id], a transfer a re-run kept standing (#1510), as [transfer] with [attributes], writing only what
     * changed: nothing at all when the record says what it said before. False when [id] has no row to take back. Must be
     * called inside an open transaction with creation mode active, so the attribute changes don't bump the revision again.
     */
    private suspend fun retake(
        id: TransferId,
        transfer: Transfer,
        attributes: List<NewAttribute>,
        source: Source,
    ): Boolean {
        val current = transferSelectQueries.selectById(id.id, TransferMapper::mapRaw).awaitAsList().singleOrNull() ?: return false
        val stored =
            transferAttributeSelectQueries
                .selectByTransaction(id.id) { rowId, _, typeId, value, groupKey, _, _ -> (typeId to groupKey) to (rowId to value) }
                .awaitAsList()
                .toMap()
        val wanted = attributes.associate { (it.typeId.id to it.groupKey) to it.value }
        val sameFields =
            current.timestamp.toEpochMilliseconds() == transfer.timestamp.toEpochMilliseconds() &&
                current.description == transfer.description &&
                current.sourceAccountId == transfer.sourceAccountId &&
                current.targetAccountId == transfer.targetAccountId &&
                current.amount.asset.id == transfer.amount.asset.id &&
                current.amount.amount == transfer.amount.amount
        // What else it carries (another record's attributes, a link's exclusion) the materializer settles after the import.
        if (sameFields && wanted.all { [slot, value] -> stored[slot]?.second == value }) return true
        transferWriteQueries.update(
            timestamp = transfer.timestamp.toEpochMilliseconds(),
            description = transfer.description,
            source_account_id = transfer.sourceAccountId.id,
            target_account_id = transfer.targetAccountId.id,
            asset_id = transfer.amount.asset.id.id,
            amount = transfer.amount.amount.toString(),
            id = id.id,
        )
        wanted.forEach { [slot, value] ->
            val row = stored[slot]
            when {
                row == null -> {
                    transferAttributeWriteQueries.insert(
                        transaction_id = id.id,
                        attribute_type_id = slot.first,
                        attribute_value = value,
                        group_key = slot.second,
                    )
                }

                row.second != value -> {
                    transferAttributeWriteQueries.updateValue(value, row.first)
                }
            }
        }
        val revision = transferSelectQueries.selectRevisionById(id.id).awaitAsOne()
        database.recordSource(deviceId, EntityType.TRANSFER, id.id, revision, source)
        return true
    }

    override suspend fun deleteTransactions(ids: Collection<TransferId>): Unit =
        withContext(dispatcher) {
            if (ids.isEmpty()) return@withContext
            transferWriteQueries.transaction {
                ids.chunked(MAX_TRANSFER_DELETE_IDS).forEach { chunk ->
                    transferWriteQueries.deleteByIds(chunk.map { it.id })
                }
            }
        }
}
