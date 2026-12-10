package com.moneymanager.domain.repository

import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.SourceRecord
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransferId

/**
 * Read-only access to transfer source records.
 * Tracks the provenance of each transfer modification.
 */
interface TransferSourceReadRepository {
    /**
     * Gets all sources for a specific transaction (across all revisions).
     *
     * @param transactionId The transaction ID
     * @return List of sources ordered by revision descending
     */
    suspend fun getSourcesForTransaction(transactionId: TransferId): List<SourceRecord>

    /**
     * Gets the source for a specific revision of a transaction.
     *
     * @param transactionId The transaction ID
     * @param revisionId The revision ID
     * @return The source or null if not found
     */
    suspend fun getSourceByRevision(
        transactionId: TransferId,
        revisionId: Long,
    ): SourceRecord?

    /**
     * The file rows that record [transactionId] now, the earliest first: every row whose import observes it, whatever
     * [getSourcesForTransaction] says created it (a re-import keeps the creator a row that is now a duplicate).
     */
    suspend fun getFileRowsRecording(transactionId: TransferId): List<Source.Csv>

    /**
     * The still-existing transfers [importSource] created (not merely updated), each with the record it
     * came from: [Source.Csv] with its row, [Source.Api] with its request
     * and JSON path. [importSource] names a whole import or session; any other source created none.
     */
    suspend fun getTransfersCreatedBy(importSource: Source): Map<TransferId, Source>

    /**
     * As [getTransfersCreatedBy], for trades. A trade several records made up is keyed by the first of them,
     * the same one whenever the source is imported again.
     */
    suspend fun getTradesCreatedBy(importSource: Source): Map<TradeId, Source>
}
