package com.moneymanager.test.comparison

import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import com.moneymanager.csvimporter.importFileChecksum
import com.moneymanager.domain.model.importFileKind
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.walk
import kotlin.system.exitProcess

/**
 * Compares both apps on a person's own data: the files in a folder, and a database that the old app imported them into.
 *
 * The old balances are read from that database, so they have in them what was done there by hand. v2 gets the files that the
 * database had imported, and the downloads that it kept.
 *
 * It only prints, and neither the folder nor the database is changed. What it prints is private: none of it goes into a test,
 * a commit or a pull request. `bazel run` would send the paths to BuildBuddy, so build it and start it yourself:
 * ```
 * bazel build --config=rbe //test/comparison:real_files
 * bazel-bin/test/comparison/real_files <folder> <database>
 * ```
 */
fun main(args: Array<String>) {
    Logger.setMinSeverity(Severity.Error)
    if (args.size != 2) {
        System.err.println("usage: real_files <folder> <database>")
        exitProcess(2)
    }
    val [folder, database] = args.map { Path(it) }
    runBlocking { realFilesReport(folder, database, newApp) }.forEach(::println)
}

/** What [main] prints, line by line. [checksum] is the old app's, by which it knows a file again. */
suspend fun realFilesReport(
    folder: Path,
    database: Path,
    newApp: NewApp,
    checksum: suspend (Path) -> String = ::oldChecksum,
): List<String> {
    require(folder.isDirectory()) { "There is no folder at $folder" }
    val old = readOldDatabase(database)
    val imported = old.files.associateBy { it.checksum }
    val inFolder =
        folder
            .walk()
            .filter { it.isRegularFile() && importFileKind(it.name) != null }
            .sorted()
            .toList()
            .map { it to checksum(it) }
    val [both, onlyInFolder] = inFolder.distinctBy { it.second }.partition { it.second in imported }
    val inBoth = both.map { it.second }.toSet()
    val onlyInDatabase = old.files.filter { it.checksum !in inBoth }

    val files = both.map { [file, sum] -> Given.File(file.name, file.readBytes(), imported.getValue(sum).account) }
    val new = newApp.balances(Gift(files + old.downloads, old.cards))

    return buildList {
        add("Files: ${both.size} in both, ${onlyInFolder.size} only in the folder, ${onlyInDatabase.size} only in the database")
        onlyInFolder.forEach { add("  only in the folder: ${folder.relativize(it.first)}") }
        onlyInDatabase.map { it.name }.sorted().forEach { add("  only in the database: $it") }
        add("Downloads: ${old.downloads.size}")
        old.downloads.groupBy { it.name }.toSortedMap().forEach { [strategy, downloads] ->
            add("  $strategy: ${downloads.size}, with ${downloads.sumOf { it.answers.size }} answers")
        }
        add("Balances: ${old.balances.holdings.size} in the old app")
        if (new == null) {
            add("v2 can't read all of this yet")
        } else {
            val differences = differences(old.balances, new)
            add("${differences.size} balances differ in v2, which has ${new.holdings.size}")
            differences.forEach { add("  $it") }
        }
    }
}

private suspend fun oldChecksum(file: Path): String = importFileChecksum(requireNotNull(importFileKind(file.name)), file.readBytes())
