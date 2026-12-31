package com.moneymanager.cli

import com.moneymanager.files.readText
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.SystemFileSystem
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SqlCommandTest {
    private suspend fun Fixture.sql(
        vararg argv: String,
        input: List<String> = emptyList(),
    ): SqlResultJson = mm("sql", *argv, input = input).data()

    private suspend fun Fixture.entityCount(): Long =
        (sql("SELECT COUNT(*) AS n FROM entity").rows.single().single() as JsonPrimitive).content.toLong()

    @Test
    fun sqlTimingsGoToASiblingLogFile() =
        runTest {
            val folder = TestFolder()
            try {
                val log = folder.file("mm2.log")
                val location = folder.file("test.db").toString()
                fileLedgerStore().open(location).close()

                val run = TestCli(logFile = log).run("--db", location, "sql", "SELECT 'private text' AS value")
                assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
                val sqlLog = readText(folder.file("mm2-sql.log"))
                assertContains(sqlLog, "[LedgerSql]")
                assertContains(sqlLog, "CREATE TEMP VIEW mm_read_only_sql AS <user SQL>")
                assertFalse("private text" in sqlLog)
                if (SystemFileSystem.exists(log)) assertFalse("[LedgerSql]" in readText(log))
            } finally {
                folder.delete()
            }
        }

    @Test
    fun sqlGolden() =
        withFixture {
            assertEquals(
                SQL_GOLDEN,
                json("sql", "SELECT name, NULL AS missing FROM entity WHERE kind = 'PERSON' ORDER BY id LIMIT 2"),
            )
        }

    @Test
    fun valuesKeepTheirTypes() =
        withFixture {
            val result =
                sql(
                    "WITH t(a) AS (VALUES (1)) " +
                        "SELECT 9223372036854775807 AS big, 1.5 AS real, NULL AS missing, x'00ff' AS bytes, 'a;b' AS text, a, a FROM t",
                )

            assertEquals(listOf("big", "real", "missing", "bytes", "text", "a", "a:1"), result.columns)
            assertEquals(
                listOf(
                    JsonPrimitive(Long.MAX_VALUE),
                    JsonPrimitive(1.5),
                    JsonNull,
                    JsonPrimitive("00FF"),
                    JsonPrimitive("a;b"),
                    JsonPrimitive(1L),
                    JsonPrimitive(1L),
                ),
                result.rows.single(),
            )
            assertFalse(result.truncated)
        }

    @Test
    fun limitTruncatesAndSaysSo() =
        withFixture {
            val values = "VALUES (1), (2), (3)"
            val limited = sql(values, "--limit", "2")
            assertEquals(listOf(listOf(JsonPrimitive(1L)), listOf(JsonPrimitive(2L))), limited.rows)
            assertTrue(limited.truncated)

            assertEquals(3, sql(values, "--limit", "0").rows.size)
            assertFalse(sql(values, "--limit", "3").truncated)

            val table = mm("sql", values, "--limit", "1", interactive = true)
            assertEquals(ExitCodes.OK, table.exitCode, table.stderr)
            assertContains(table.stderr, "Stopped at 1 rows")
        }

    @Test
    fun theStatementCanComeFromStdin() =
        withFixture {
            val query = "SELECT name FROM entity WHERE name = 'Bob'"
            val result = sql(input = listOf("SELECT name", "FROM entity", "WHERE name = 'Bob';"))
            assertEquals(listOf(listOf(JsonPrimitive("Bob"))), result.rows)
            assertEquals(result, sql("-", input = listOf(query)))
        }

    @Test
    fun thePasswordLineOfStdinIsNotPartOfTheStatement() =
        withFixture {
            val run = mm("--vault-password-stdin", "sql", "-", input = listOf("the password", "SELECT 1", "AS one"))

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertContains(run.stdout, "one")
        }

    @Test
    fun anythingButOneSelectIsAUsageErrorAndChangesNothing() =
        withFixture {
            val before = entityCount()
            listOf(
                "DELETE FROM entity",
                "UPDATE entity SET name = 'x'",
                "INSERT INTO comparison (name) VALUES ('x')",
                "DROP TABLE entity",
                "PRAGMA user_version = 5",
                "ATTACH DATABASE ':memory:' AS other",
                "SELECT 1; DELETE FROM entity",
                "COMMIT",
                "SELECT * FROM no_such_table",
            ).forEach { statement ->
                val run = mm("sql", statement)
                assertEquals(ExitCodes.USAGE, run.exitCode, "$statement: ${run.stderr}")
            }
            assertContains(mm("sql", "SELECT 1; DELETE FROM entity").stderr, "Only one statement")
            assertContains(mm("sql", "DELETE FROM entity").stderr, "only a single SELECT is allowed")
            assertContains(mm("sql", "SELECT * FROM entitys").stderr, Regex("Did you mean: .*\\bentity\\b"))
            assertContains(mm("sql", "SELECT * FROM nothing_like_it").stderr, Regex("""Tables: [\s\S]*\bentity\b"""))

            assertEquals(before, entityCount())
        }

    @Test
    fun tableForPeople() =
        withFixture {
            val run = mm("sql", "SELECT name, NULL AS missing FROM entity WHERE name = 'Bob'", interactive = true)

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertContains(run.stdout, Regex("│ Bob +│ NULL +│"))
        }
}
