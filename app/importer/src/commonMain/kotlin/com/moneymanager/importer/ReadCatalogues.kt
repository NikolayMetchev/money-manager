package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.EntityCatalogue
import com.moneymanager.domain.model.catalogueJson

/**
 * The catalogues read so far, by the id of their source. What a source's file says never changes, so one change that
 * recognises several kinds of entity decodes each once.
 */
internal class ReadCatalogues {
    private val bySource = mutableMapOf<Long, EntityCatalogue>()

    suspend fun of(
        database: LedgerDatabase,
        source: Long,
    ): EntityCatalogue =
        bySource[source]
            ?: catalogueJson
                .decodeFromString<EntityCatalogue>(
                    database.read.filesQueries
                        .originalFile(source)
                        .awaitAsOne()
                        .decodeToString(),
                ).also { bySource[source] = it }
}
