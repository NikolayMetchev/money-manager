package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importer.removeImportStrategy
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.remotestorage.RemoteFile
import com.moneymanager.remotestorage.RemoteStorageProvider
import com.moneymanager.strategycatalog.KeepSide
import com.moneymanager.strategycatalog.LibraryItem
import com.moneymanager.strategycatalog.LibraryState
import com.moneymanager.strategycatalog.StoredStrategy
import com.moneymanager.strategycatalog.StrategyFiles
import com.moneymanager.strategycatalog.StrategyLibrary
import com.moneymanager.strategycatalog.differences
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StrategySharingTest {
    private fun strategy(
        name: String,
        bank: String = "Bank",
    ): String = StrategyJson.write(csvStrategy(listOf("Date", "Amount"), rules(bank)).copy(name = name))

    private fun rules(bank: String): String =
        """[{"then":{"time":{"read":"{Date}","formats":["yyyy-MM-dd"]},
            "lines":{"own":{"is":"own","account":{"name":"$bank"},"asset":{"currency":"GBP"},"amount":"{Amount}"},
            "other":{"is":"claimed","account":{"name":"Shop"}}}}}]"""

    @Test
    fun `a strategy is written the same way every time with its name in front`() =
        runTest {
            withInMemoryLedger { database ->
                val files = StrategyFiles(database)
                val text = strategy("Example Bank")
                files.add(text)
                val exported = files.export("example bank")
                assertEquals(text, exported)
                assertEquals(exported, files.export("Example Bank"))
                assertTrue(
                    requireNotNull(exported)
                        .trimStart()
                        .removePrefix("{")
                        .trimStart()
                        .startsWith("\"name\""),
                )
                assertNull(files.export("Another"))
            }
        }

    @Test
    fun `a file with a field this version lacks is refused and says which`() =
        runTest {
            withInMemoryLedger { database ->
                val text = strategy("Example Bank").replaceFirst("{", """{ "newerSetting": 1,""")
                val error = assertFailsWith<StrategyException> { StrategyFiles(database).preview(text) }
                assertTrue(error.problems.single().contains("newerSetting"), error.problems.toString())
            }
        }

    @Test
    fun `adding a strategy whose name exists shows what differs and replaces it`() =
        runTest {
            withInMemoryLedger { database ->
                val files = StrategyFiles(database)
                files.add(strategy("Example Bank"))
                assertTrue(files.preview(strategy("Example Bank")).unchanged)
                val changed = files.preview(strategy("EXAMPLE BANK", bank = "Savings"))
                assertEquals(listOf("rules[0].then.lines.own.account.name"), changed.differences)
                files.add(strategy("EXAMPLE BANK", bank = "Savings"))
                assertEquals(1, files.stored().size)
                assertTrue(files.preview(strategy("Example Bank", bank = "Savings")).unchanged)
                assertNull(files.preview(strategy("New one")).replaces)
            }
        }

    @Test
    fun `adding a removed strategy brings it back and an unreadable one is listed to be replaced`() =
        runTest {
            withInMemoryLedger { database ->
                val files = StrategyFiles(database)
                files.add(strategy("Example Bank"))
                database.removeImportStrategy("Example Bank")
                assertTrue(files.stored().isEmpty())
                files.add(strategy("Example Bank"))
                assertEquals(listOf("Example Bank"), files.stored().map { it.name })
                database.saveImportStrategy("Old", """{"recognise":{"kind":"csv","columns":["A"]},"gone":true}""")
                val old = files.stored().single { it.name == "Old" }
                assertTrue(old is StoredStrategy.Unreadable && old.problems.single().contains("gone"))
            }
        }

    @Test
    fun `two databases share their strategies through the library`() =
        runTest {
            val folder = FakeFolder()
            withInMemoryLedger { first ->
                withInMemoryLedger { second ->
                    StrategyFiles(first).add(strategy("Example Bank"))
                    StrategyFiles(second).add(strategy("Other Bank"))
                    val one = StrategyLibrary(first, folder)
                    val two = StrategyLibrary(second, folder)
                    assertEquals(listOf(LibraryState.ADDED_HERE), one.status().map { it.state })
                    one.sync()
                    assertEquals(
                        listOf(LibraryItem("Example Bank", LibraryState.ADDED_THERE), LibraryItem("Other Bank", LibraryState.ADDED_HERE)),
                        two.status(),
                    )
                    two.sync()
                    one.sync()
                    assertEquals(setOf("Example Bank.json", "Other Bank.json"), folder.names())
                    for (database in listOf(first, second)) {
                        assertEquals(listOf("Example Bank", "Other Bank"), StrategyFiles(database).stored().map { it.name })
                    }
                    assertTrue((one.status() + two.status()).all { it.state == LibraryState.SAME })
                }
            }
        }

    @Test
    fun `the side that changed wins and a change on both is a conflict until a person keeps one`() =
        runTest {
            val folder = FakeFolder()
            withInMemoryLedger { first ->
                withInMemoryLedger { second ->
                    StrategyFiles(first).add(strategy("Example Bank"))
                    val one = StrategyLibrary(first, folder)
                    val two = StrategyLibrary(second, folder)
                    one.sync()
                    two.sync()

                    StrategyFiles(second).add(strategy("Example Bank", bank = "Savings"))
                    assertEquals(LibraryState.CHANGED_HERE, two.status().single().state)
                    two.sync()
                    assertEquals(LibraryState.CHANGED_THERE, one.status().single().state)
                    one.sync()
                    assertEquals(strategy("Example Bank", bank = "Savings"), StrategyFiles(first).export("Example Bank"))

                    StrategyFiles(first).add(strategy("Example Bank", bank = "Current"))
                    StrategyFiles(second).add(strategy("Example Bank", bank = "Joint"))
                    two.sync()
                    val conflict = one.sync().single()
                    assertEquals(LibraryState.CONFLICT, conflict.state)
                    assertEquals(listOf("rules[0].then.lines.own.account.name"), conflict.differences)
                    assertEquals(strategy("Example Bank", bank = "Current"), StrategyFiles(first).export("Example Bank"))
                    one.sync(mapOf("example bank" to KeepSide.THERE))
                    assertEquals(strategy("Example Bank", bank = "Joint"), StrategyFiles(first).export("Example Bank"))
                    assertEquals(LibraryState.SAME, one.status().single().state)
                }
            }
        }

    @Test
    fun `a strategy removed on one side is removed on the other`() =
        runTest {
            val folder = FakeFolder()
            withInMemoryLedger { first ->
                withInMemoryLedger { second ->
                    StrategyFiles(first).add(strategy("Example Bank"))
                    StrategyFiles(first).add(strategy("Other Bank"))
                    val one = StrategyLibrary(first, folder)
                    val two = StrategyLibrary(second, folder)
                    one.sync()
                    two.sync()
                    first.removeImportStrategy("Example Bank")
                    assertEquals(LibraryState.REMOVED_HERE, one.status().first().state)
                    one.sync()
                    assertEquals(setOf("Other Bank.json"), folder.names())
                    assertEquals(LibraryState.REMOVED_THERE, two.status().first().state)
                    two.sync()
                    assertEquals(listOf("Other Bank"), StrategyFiles(second).stored().map { it.name })
                    assertEquals(
                        listOf("Other Bank"),
                        second.read.strategiesQueries
                            .libraryBaselines()
                            .awaitAsList()
                            .map { it.name },
                    )
                }
            }
        }

    @Test
    fun `a library file from a newer version is left alone until a person keeps this copy`() =
        runTest {
            val folder = FakeFolder()
            withInMemoryLedger { database ->
                StrategyFiles(database).add(strategy("Example Bank"))
                val library = StrategyLibrary(database, folder)
                library.sync()
                val newer = strategy("Example Bank").replaceFirst("{", """{ "newerSetting": 1,""")
                folder.put("Example Bank.json", newer)
                folder.put("Other Bank.json", strategy("Other Bank"))
                StrategyFiles(database).add(strategy("Example Bank", bank = "Savings"))
                val items = library.sync()
                assertEquals(listOf(LibraryState.UNREADABLE, LibraryState.SAME), items.map { it.state })
                assertTrue(
                    items
                        .first()
                        .problems
                        .single()
                        .contains("newerSetting"),
                )
                assertEquals(newer, folder.text("Example Bank.json"))
                assertEquals(listOf("Example Bank", "Other Bank"), StrategyFiles(database).stored().map { it.name })

                folder.put("Example Bank.json", strategy("Example Bank"))
                assertEquals(LibraryState.CHANGED_HERE, library.status().first().state)
                folder.put("Example Bank.json", newer)
                library.sync(mapOf("Example Bank" to KeepSide.HERE))
                assertEquals(strategy("Example Bank", bank = "Savings"), folder.text("Example Bank.json"))
                assertEquals(LibraryState.SAME, library.status().first().state)
            }
        }

    @Test
    fun `the same strategy on both sides is the same whatever the file was last written by`() =
        runTest {
            val folder = FakeFolder()
            withInMemoryLedger { database ->
                StrategyFiles(database).add(strategy("Example Bank"))
                folder.put("Example Bank.json", strategy("Example Bank"))
                val library = StrategyLibrary(database, folder)
                assertEquals(LibraryState.SAME, library.status().single().state)
                library.sync()
                folder.put("Example Bank.json", strategy("Example Bank").replace("\n  ", "\n    "))
                assertEquals(LibraryState.SAME, library.status().single().state)
                StrategyFiles(database).add(strategy("Example Bank", bank = "Savings"))
                assertEquals(LibraryState.CHANGED_HERE, library.status().single().state)
                library.sync()
                assertEquals(strategy("Example Bank", bank = "Savings"), folder.text("Example Bank.json"))
            }
        }

    @Test
    fun `rules in another order are another strategy`() {
        val rule = { bank: String -> rules(bank).trim().removePrefix("[").removeSuffix("]") }
        val first = csvStrategy(listOf("Date", "Amount"), "[${rule("Bank")}, ${rule("Savings")}]")
        val second = csvStrategy(listOf("Date", "Amount"), "[${rule("Savings")}, ${rule("Bank")}]")
        assertEquals(
            listOf("rules[0].then.lines.own.account.name", "rules[1].then.lines.own.account.name"),
            differences(first, second),
        )
        assertTrue(StrategyJson.write(first) != StrategyJson.write(second))
    }
}

/** A cloud folder in memory: files by id, each named, with a new revision on every write. */
private class FakeFolder : RemoteStorageProvider {
    private class Stored(
        val name: String,
        val bytes: ByteArray,
        val revision: Int,
    )

    private val files = mutableMapOf<String, Stored>()
    private var next = 0

    override val id: String = "fake"
    override val displayName: String = "Fake"

    override suspend fun isSignedIn(): Boolean = true

    override suspend fun signIn() = Unit

    override suspend fun signOut() = Unit

    override suspend fun list(): List<RemoteFile> = files.map { [id, file] -> RemoteFile(id, file.name, revisionId = "${file.revision}") }

    override suspend fun download(fileId: String): ByteArray = files.getValue(fileId).bytes

    override suspend fun upload(
        fileId: String?,
        name: String,
        bytes: ByteArray,
    ): RemoteFile {
        val id = fileId ?: "file${next++}"
        files[id] = Stored(name, bytes, next++)
        return RemoteFile(id, name)
    }

    override suspend fun delete(fileId: String) {
        files.remove(fileId)
    }

    fun names(): Set<String> = files.values.map { it.name }.toSet()

    fun put(
        name: String,
        text: String,
    ) {
        val id = files.entries.firstOrNull { it.value.name == name }?.key ?: "file${next++}"
        files[id] = Stored(name, text.encodeToByteArray(), next++)
    }

    fun text(name: String): String =
        files.values
            .single { it.name == name }
            .bytes
            .decodeToString()
}
