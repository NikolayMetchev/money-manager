package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** The sources of the facts of some entities, to say who says each. */
internal class FactsSaid(
    private val givers: Map<Long, List<Giver>>,
) {
    fun said(facts: List<Long>): Said {
        val rows = facts.flatMap { givers[it].orEmpty() }
        return Said(
            rows
                .filter { !it.typed }
                .map { it.name }
                .filter { it.isNotEmpty() }
                .distinct(),
            rows.any { it.typed },
            // A source that says it in several records is one, opened where it says where.
            rows
                .sortedByDescending { it.placed }
                .distinctBy { it.source }
                .sortedWith(compareByDescending<Giver> { it.at }.thenByDescending { it.source }),
        )
    }
}

internal suspend fun factsSaid(
    database: MoneyManagerDatabase,
    entities: List<Long>,
): FactsSaid =
    FactsSaid(
        entities
            .chunked(IN_LIMIT)
            .flatMap { database.accountPagesQueries.factSources(it).awaitAsList() }
            .groupBy({ it.fact_id }) {
                Giver(it.fact_id, it.source_id, it.name, it.produced_at, it.typed, it.placed)
            },
    )
