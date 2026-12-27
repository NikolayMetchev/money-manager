package com.moneymanager.test.comparison

import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import com.moneymanager.csvimporter.fileKindOf
import com.moneymanager.domain.model.rules.FileKind
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.io.path.Path
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.walk
import kotlin.system.exitProcess
import kotlin.time.toKotlinInstant

/**
 * Compares both apps on a person's own data: the files in a folder, and a database that the old app imported them into.
 *
 * The old balances are read from that database, so they have in them what was done there by hand. v2 gets the files that the
 * database had imported, and the downloads that it kept.
 *
 * Neither the input folder nor its database is changed. What it prints is private: none of it goes into a test,
 * a commit or a pull request. `bazel run` would send the paths to BuildBuddy, so build it and start it yourself:
 * ```
 * bazel build --config=rbe //test/app/comparison:real_files
 * bazel-bin/test/app/comparison/real_files <folder> <database> [--strategy <name>]… [--account <name>]… \
 *     [--include-old-ledger] [--compare-readable] [--typed-pages <json>] [--ledger-output <path>]
 * ```
 * A strategy is checked before v2 reads everything by naming it and the accounts of its own lines: v2 gets only the files that
 * the old app imported with those strategies, or downloads they made, and only the balances of those accounts are compared. The
 * other ends of their transactions are shared with other sources, so they are left out. `--include-old-ledger` also reads
 * the old database itself as Money Manager comparison evidence. `--compare-readable` prints a partial comparison if
 * files are unread, listing any omitted files. The full comparison remains strict. `--typed-pages` supplies a private JSON map
 * of old file checksums to zero-based page numbers and their transcribed lines. The originals are still retained.
 * `--ledger-output` keeps the newly replayed ledger at a new private path for inspecting its evidence and decisions.
 */
fun main(args: Array<String>) {
    Logger.setMinSeverity(Severity.Error)
    val flags = args.drop(2)
    val options = flags.filterNot { it in setOf(INCLUDE_LEDGER, COMPARE_READABLE) }.chunked(2)
    if (args.size < 2 || options.any { it.size != 2 || it.first() !in setOf(STRATEGY, ACCOUNT, TYPED_PAGES, LEDGER_OUTPUT) }) {
        System.err.println(
            "usage: real_files <folder> <database> [$STRATEGY <name>]… [$ACCOUNT <name>]… " +
                "[$INCLUDE_LEDGER] [$COMPARE_READABLE] [$TYPED_PAGES <json>] [$LEDGER_OUTPUT <path>]",
        )
        exitProcess(2)
    }
    val [folder, database] = args.take(2).map { Path(it) }
    val named = { option: String -> options.filter { it.first() == option }.map { it.last() }.toSet() }
    val typedFiles = named(TYPED_PAGES)
    require(typedFiles.size <= 1) { "Supply at most one transcription file" }
    val outputs = named(LEDGER_OUTPUT)
    require(outputs.size <= 1) { "Supply at most one output ledger" }
    val typedPages =
        typedFiles.singleOrNull()?.let { Json.decodeFromString<Map<String, Map<Int, List<String>>>>(Path(it).readText()) }.orEmpty()
    runBlocking {
        realFilesReport(
            folder,
            database,
            newApp,
            only = Only(named(STRATEGY), named(ACCOUNT)),
            includeOldLedger = INCLUDE_LEDGER in flags,
            compareReadable = COMPARE_READABLE in flags,
            progress = System.err::println,
            typedPages = typedPages,
            ledgerOutput = outputs.singleOrNull()?.let { Path(it) },
        )
    }.forEach(::println)
}

/** What [main] prints, line by line. [checksum] is the old app's, by which it knows a file again. */
suspend fun realFilesReport(
    folder: Path,
    database: Path,
    newApp: NewApp,
    checksum: (Path) -> String = ::oldChecksum,
    only: Only = Only(),
    unread: suspend (Gift) -> List<String> = { it.unreadFiles() + it.unreadDownloads() },
    includeOldLedger: Boolean = false,
    compareReadable: Boolean = false,
    progress: (String) -> Unit = {},
    typedPages: Map<String, Map<Int, List<String>>> = emptyMap(),
    ledgerOutput: Path? = null,
): List<String> {
    require(folder.isDirectory()) { "There is no folder at $folder" }
    require(ledgerOutput == null || !ledgerOutput.exists()) { "The output ledger must be a new file" }
    val old = readOldDatabase(database)
    val imported = old.files.filter { only.strategies.isEmpty() || it.strategy in only.strategies }.associateBy { it.checksum }
    val inFolder =
        folder
            .walk()
            .filter { it.isRegularFile() && it.extension.lowercase() in OLD_TEXT + OLD_BINARY }
            .sorted()
            .toList()
            .map { it to checksum(it) }
    val [both, onlyInFolder] = inFolder.distinctBy { it.second }.partition { it.second in imported }
    val inBoth = both.map { it.second }.toSet()
    val typed = imported.values.filter { it.withoutOriginal && it.checksum !in inBoth }
    val onlyInDatabase = imported.values.filter { it.checksum !in inBoth && !it.withoutOriginal }

    require(typedPages.keys.all { it in inBoth }) { "Every transcription must identify an original file in the replay" }
    require(
        typedPages.all { [sum, pages] ->
            fileKindOf(imported.getValue(sum).name) == FileKind.PDF &&
                pages.isNotEmpty() &&
                pages.keys.all { it >= 0 }
        },
    ) { "Transcriptions must identify PDF pages by their non-negative page numbers" }

    val files =
        both.map { [file, sum] ->
            val kept = imported.getValue(sum)
            Given.File(
                kept.name,
                file.readBytes(),
                kept.account,
                kept.typed + typedPages[sum].orEmpty(),
                kept.producedAt,
                kept.chosenStrategy(),
            )
        } + typed.map { Given.File(it.name, ByteArray(0), it.account, it.typed, it.producedAt, it.chosenStrategy()) } +
            if (includeOldLedger) {
                listOf(
                    Given
                        .File(
                            database.name,
                            database.readBytes(),
                            null,
                            producedAt = database.getLastModifiedTime().toInstant().toKotlinInstant(),
                        ),
                )
            } else {
                emptyList()
            }
    val downloads = old.downloads.filter { only.strategies.isEmpty() || it.name in only.strategies }
    val gift = Gift(files.sortedBy { it.producedAt } + downloads, old.cards, old.accountPatterns, old.assets)
    val partial =
        if (compareReadable || ledgerOutput != null) {
            replayReadable(gift, progress, ledgerOutput?.let { kotlinx.io.files.Path(it.toString()) }, requireComplete = !compareReadable)
        } else {
            null
        }
    val new = (if (partial == null) newApp.balances(gift) else partial.balances)?.of(only.accounts)
    val oldBalances = old.balances.of(only.accounts)

    return buildList {
        add("Files: ${both.size} in both, ${onlyInFolder.size} only in the folder, ${onlyInDatabase.size} only in the database")
        if (typed.isNotEmpty()) add("Typed documents without an original file: ${typed.size}")
        if (typedPages.isNotEmpty()) add("Documents with supplied transcriptions: ${typedPages.size}")
        onlyInFolder.forEach { add("  only in the folder: ${folder.relativize(it.first)}") }
        onlyInDatabase.map { it.name }.sorted().forEach { add("  only in the database: $it") }
        if (includeOldLedger) add("The old database is included as Money Manager comparison evidence")
        add("Downloads: ${downloads.size}")
        downloads.groupBy { it.name }.toSortedMap().forEach { [strategy, downloads] ->
            add("  $strategy: ${downloads.size}, with ${downloads.sumOf { it.answers.size }} answers")
        }
        add("Balances: ${oldBalances.holdings.size} in the old app")
        if (new == null) {
            add("v2 can't read all of this yet")
            (partial?.unread ?: unread(gift)).forEach { add("  $it") }
        } else {
            if (partial != null && partial.unread.isNotEmpty()) {
                add("Partial comparison: ${partial.unread.size} unread files omitted")
                partial.unread.forEach { add("  $it") }
            }
            partial?.setAside.orEmpty().forEach { add("Set aside: $it") }
            val differences = differences(oldBalances, new)
            add("${differences.size} balances differ in v2, which has ${new.holdings.size}")
            differences.forEach { add("  $it") }
        }
    }
}

/** The checksum the old app knew a file by: of a binary file's bytes, and of a text file's decoded content. */
internal fun oldChecksum(file: Path): String {
    val bytes = file.readBytes()
    val binary = file.extension.lowercase() in OLD_BINARY
    val hashed = if (binary) bytes else bytes.decodeToString().encodeToByteArray()
    return MessageDigest.getInstance("SHA-256").digest(hashed).toHexString()
}

/** Which files v2 gets, by the strategies that imported them, and which accounts are compared. Nothing named is everything. */
data class Only(
    val strategies: Set<String> = emptySet(),
    val accounts: Set<String> = emptySet(),
)

// What the old app imported, by how it took the checksum.
private val OLD_TEXT = setOf("csv", "qif", "ofx")
private val OLD_BINARY = setOf("xlsx", "pdf", "sqlite", "sqlite3", "db", "gnucash")

private const val STRATEGY = "--strategy"
private const val ACCOUNT = "--account"
private const val INCLUDE_LEDGER = "--include-old-ledger"
private const val COMPARE_READABLE = "--compare-readable"
private const val TYPED_PAGES = "--typed-pages"
private const val LEDGER_OUTPUT = "--ledger-output"

private fun Balances.of(accounts: Set<String>): Balances =
    if (accounts.isEmpty()) this else Balances(holdings.filter { it.account in accounts }.map { it to this[it] })

// The old ledger records the choice for the generic one-row card receipt, whose QIF format alone cannot identify the bank.
private fun KeptFile.chosenStrategy(): String? = if (strategy == "Santander (QIF)") "Santander QIF" else null
