package com.moneymanager.csvimporter

import com.moneymanager.domain.model.SourceRow
import com.moneymanager.importengineapi.DatabaseRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.sqlite.SQLiteConnection
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.io.path.readBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.time.Instant

class SqliteTest {
    private val gnuCash =
        StrategyJson.read(
            """{ "name": "GnuCash", "comparison": "GnuCash",
                 "recognise": { "kind": "sqlite", "tables": ["accounts", "splits", "transactions"] },
                 "query": "$QUERY",
                 "rowsFrom": { "splits": [{ "guid": "{split}" }, { "guid": "{other}" }], "transactions": { "guid": "{tx}" } },
                 "rules": [{ "then": { "time": { "read": "{date}", "formats": ["yyyy-MM-dd HH:mm:ss"] }, "description": "{description}",
                                       "lines": { "own": { "is": "own", "account": { "name": "{account}" }, "asset": { "currency": "GBP" },
                                                           "amount": "{amount}" },
                                                  "other": { "is": "own", "account": { "name": "{otherAccount}" }, "amount": "{otherAmount}" } } } }] }""",
        )

    private val ledger =
        database(
            "CREATE TABLE accounts(guid TEXT, parent_guid TEXT, name TEXT, commodity_guid TEXT)",
            "CREATE TABLE commodities(guid TEXT, mnemonic TEXT)",
            "CREATE TABLE transactions(guid TEXT, post_date TEXT, description TEXT)",
            "CREATE TABLE splits(guid TEXT, tx_guid TEXT, account_guid TEXT, quantity_num INTEGER, quantity_denom INTEGER)",
            "INSERT INTO commodities VALUES ('c','GBP')",
            "INSERT INTO accounts VALUES ('root',NULL,'Root',NULL), ('a','root','Cash','c'), ('b','root','Food','c')",
            "INSERT INTO transactions VALUES ('tx','2024-01-02 12:00:00','Lunch')",
            "INSERT INTO splits VALUES ('d','tx','a',-1085,100), ('r','tx','b',1085,100)",
        )

    @Test
    fun `a GnuCash transfer links back to the original transaction and both postings`() =
        runTest {
            val reading = readFile(SourceFile("ledger.gnucash", ledger), NOW, listOf(gnuCash))
            val file = assertIs<FileReading.Read>(reading).file
            assertEquals(
                listOf("Cash" to "-10.85", "Food" to "10.85"),
                file.batch.records
                    .single()
                    .amounts(),
            )
            assertEquals(
                setOf(
                    DatabaseRow("splits", """{"guid":"d"}"""),
                    DatabaseRow("splits", """{"guid":"r"}"""),
                    DatabaseRow("transactions", """{"guid":"tx"}"""),
                ),
                file.databaseRows.getValue(SourceRow(0, 0)),
            )
            // "Why?" opens the stored bytes again, at the row the key names.
            val debit =
                JdbcSqliteFiles.open(file.original) { database ->
                    val splits = database.rows("splits")
                    splits.rows.single { it[splits.columns.indexOf("guid")] == "d" }[splits.columns.indexOf("quantity_num")]
                }
            assertEquals("-1085", debit)
        }

    @Test
    fun `the GnuCash built-in projects the original posting keys`() =
        runTest {
            val file = assertIs<FileReading.Read>(readFile(SourceFile("ledger.gnucash", ledger), NOW)).file
            assertEquals("GnuCash", file.batch.comparison)
            assertEquals(
                listOf("Cash" to "-10.85", "Food" to "10.85"),
                file.batch.records
                    .single()
                    .amounts(),
            )
            assertEquals(3, file.databaseRows.getValue(SourceRow(0, 0)).size)
        }

    @Test
    fun `the Money Manager built-in distinguishes transfer and trade row keys`() =
        runTest {
            val original =
                database(
                    "CREATE TABLE account(id INTEGER, name TEXT)",
                    "CREATE TABLE asset_details(id INTEGER, code TEXT, scale_factor TEXT)",
                    "CREATE TABLE transfer(id INTEGER, timestamp INTEGER, description TEXT, source_account_id INTEGER, " +
                        "target_account_id INTEGER, amount TEXT, asset_id INTEGER)",
                    "CREATE TABLE trade(id INTEGER, timestamp INTEGER, description TEXT, from_account_id INTEGER, " +
                        "to_account_id INTEGER, from_amount TEXT, from_asset_id INTEGER, to_amount TEXT, to_asset_id INTEGER)",
                    "CREATE TABLE transfer_attribute(transaction_id INTEGER, attribute_type_id INTEGER)",
                    "CREATE TABLE trade_attribute(trade_id INTEGER, attribute_type_id INTEGER)",
                    "INSERT INTO account VALUES (1,'Cash'),(2,'Savings')",
                    "INSERT INTO asset_details VALUES (1,'GBP','100'),(2,'BTC','1000000000000000000')",
                    "INSERT INTO transfer VALUES (1,1704196800000,'Payment',1,2,'1085',1)",
                    "INSERT INTO trade VALUES (1,1704196801000,'Trade',2,2,'100',1,'1234567890123456789',2)",
                )
            val file = assertIs<FileReading.Read>(readFile(SourceFile("ledger.db", original), NOW)).file
            assertEquals("Money Manager", file.batch.comparison)
            assertEquals(listOf("Cash" to "-10.85", "Savings" to "10.85"), file.batch.records[0].amounts())
            assertEquals(listOf("Savings" to "-1", "Savings" to "1.234567890123456789"), file.batch.records[1].amounts())
            assertEquals(setOf(DatabaseRow("transfer", """{"id":"1"}""")), file.databaseRows.getValue(SourceRow(0, 0)))
            assertEquals(setOf(DatabaseRow("trade", """{"id":"1"}""")), file.databaseRows.getValue(SourceRow(0, 1)))
        }

    @Test
    fun `an unknown schema is browsable without any strategy`() =
        runTest {
            val bytes = database("CREATE TABLE \"a b\"(code TEXT PRIMARY KEY) WITHOUT ROWID", "INSERT INTO \"a b\" VALUES ('x''y')")
            JdbcSqliteFiles.open(bytes) { database ->
                assertEquals(listOf("a b"), database.tables())
                assertEquals(listOf(listOf<String?>("x'y")), database.rows("a b").rows)
            }
            assertEquals(FileReading.NotRecognised, readFile(SourceFile("unknown.db", bytes), NOW, listOf(gnuCash)))
        }

    @Test
    fun `decimal_ratio divides exactly`() =
        runTest {
            val result =
                JdbcSqliteFiles.open(ledger) { database ->
                    database.query("SELECT decimal_ratio(1085, 100), decimal_ratio(1, 3), decimal_ratio(-5, 1), decimal_ratio(NULL, 1)")
                }
            assertEquals(listOf("10.85", "0.333333333333333333", "-5", null), result.rows.single())
        }

    @Test
    fun `a query can only read`() =
        runTest {
            JdbcSqliteFiles.open(ledger) { database ->
                assertFailsWith<IllegalArgumentException> { database.query("DELETE FROM splits") }
                assertFailsWith<IllegalArgumentException> { database.query("WITH x AS (SELECT 1) DELETE FROM splits") }
                assertFailsWith<IllegalArgumentException> { database.query("SELECT 1; DELETE FROM splits") }
                assertEquals(2, database.rows("splits").rows.size)
            }
        }

    @Test
    fun `a file whose tables can't answer the query isn't the strategy's`() =
        runTest {
            val other =
                database("CREATE TABLE accounts(guid TEXT)", "CREATE TABLE splits(guid TEXT)", "CREATE TABLE transactions(guid TEXT)")
            assertEquals(FileReading.NotRecognised, readFile(SourceFile("other.gnucash", other), NOW, listOf(gnuCash)))
        }

    @Test
    fun `bytes that aren't a SQLite file can't be read`() =
        runTest {
            assertIs<FileReading.CannotRead>(readFile(SourceFile("ledger.gnucash", byteArrayOf(1, 2, 3)), NOW, listOf(gnuCash)))
        }

    @Test
    fun `a database written in WAL mode is read`() =
        runTest {
            val directory = withContext(Dispatchers.IO) { Files.createTempDirectory("sqlite-test") }
            val path = directory.resolve("ledger.db")
            try {
                DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
                    connection.createStatement().use { statement ->
                        statement.execute("PRAGMA journal_mode = WAL")
                        statement.execute("CREATE TABLE t(v TEXT)")
                        statement.execute("INSERT INTO t VALUES ('kept')")
                        statement.execute("PRAGMA wal_checkpoint(TRUNCATE)")
                    }
                }
                val bytes = path.readBytes()
                assertEquals(2.toByte(), bytes[18])
                assertEquals(listOf(listOf<String?>("kept")), JdbcSqliteFiles.open(bytes) { it.rows("t").rows })
            } finally {
                directory.toFile().deleteRecursively()
            }
        }

    private fun database(vararg sql: String): ByteArray =
        DriverManager.getConnection("jdbc:sqlite::memory:").unwrap(SQLiteConnection::class.java).use { connection ->
            connection.createStatement().use { statement -> sql.forEach { statement.execute(it) } }
            connection.serialize("main")
        }

    private companion object {
        val QUERY =
            listOf(
                "SELECT s.guid AS split, r.guid AS other, t.guid AS tx, t.post_date AS date, t.description AS description,",
                "a.name AS account, b.name AS otherAccount, decimal_ratio(s.quantity_num, s.quantity_denom) AS amount,",
                "decimal_ratio(r.quantity_num, r.quantity_denom) AS otherAmount",
                "FROM splits s JOIN transactions t ON t.guid = s.tx_guid JOIN accounts a ON a.guid = s.account_guid",
                "JOIN splits r ON r.tx_guid = t.guid AND r.guid <> s.guid JOIN accounts b ON b.guid = r.account_guid",
                "WHERE s.quantity_num < 0",
            ).joinToString(" ")
        val NOW = Instant.parse("2026-12-19T00:00:00Z")
    }
}
