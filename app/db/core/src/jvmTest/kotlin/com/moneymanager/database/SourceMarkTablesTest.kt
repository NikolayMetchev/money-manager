package com.moneymanager.database

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What is read of the records is kept until the source mark changes, so a new table of what sources say has to change it.
 * A table named for records or sources either has its triggers or is named here as needing none.
 */
class SourceMarkTablesTest {
    @Test
    fun `every table of what sources say changes the source mark`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                MoneyManagerDatabase.Schema.create(driver).await()

                fun names(sql: String): List<String> =
                    driver
                        .executeQuery(null, sql, { cursor ->
                            val names = mutableListOf<String>()
                            while (cursor.next().value) names += checkNotNull(cursor.getString(0))
                            QueryResult.Value(names)
                        }, 0)
                        .value

                val tables =
                    names("SELECT name FROM sqlite_master WHERE type = 'table'")
                        .filter { ("record" in it || it.startsWith("source")) && !it.startsWith("decision_") }
                        .toSet() - "source_mark"
                val triggers =
                    names("""SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'source\_mark\_%' ESCAPE '\'""")
                val marked = triggers.map { it.removePrefix("source_mark_").substringBeforeLast('_') }.toSet()

                assertEquals(emptyList(), (tables - marked - UNMARKED).sorted(), "Add triggers to SourceMark.sq")
                assertEquals(emptyList(), (UNMARKED - (tables - marked)).sorted(), "No longer unmarked")
                val expected =
                    marked.flatMap { table ->
                        // A source with no records is none of what sources said, and one isn't deleted.
                        val operations = if (table == "source") listOf("update") else listOf("insert", "update", "delete")
                        operations.map { "source_mark_${table}_$it" }
                    }
                assertEquals(expected.sorted(), triggers.sorted())
            }
        }

    private companion object {
        // What is kept is what recordsForMatching, allIdentifiers, recordOrders and matchingLineRows read. Nothing of
        // these is in it, except a line's account and asset, which are recognised again at every load.
        val UNMARKED =
            setOf(
                "account_record_owner",
                "account_record_through",
                "asset_record_decimals",
                "asset_record_kind",
                "entity_record",
                "entity_record_entity",
                "entity_record_fact",
                "entity_record_fact_cell",
                "entity_record_fact_json_path",
                "entity_record_identifier",
                "entity_record_name",
                "order_record",
                "order_record_attribute",
                "order_record_cell",
                "order_record_json_path",
                "order_record_limit",
                "order_record_quantity",
                "record_all_balances",
                "record_attribute",
                "record_gap",
                "record_line_account",
                "record_line_asset",
                "record_line_asset_record",
                "record_line_cell",
                "record_line_comparison_account",
                "record_line_exchanged",
                "record_line_fee",
                "record_line_figure",
                "record_line_json_path",
                "record_line_match",
                "record_line_through",
                "record_only_itemises",
                "record_pay_period",
                "record_refund",
                "record_sub_line",
                "record_sub_line_figure",
                "source_api_download",
                "source_catalog",
                "source_institution",
                "source_reading",
                "source_reading_account",
                "source_reading_institution",
                "source_reading_matching_window",
                "source_strategy",
                "suggestion_record",
                "transaction_record_match",
                "typed_entity_record",
                "typed_record_content",
                "void_record",
            )
    }
}
