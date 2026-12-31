package com.moneymanager.database

import app.cash.sqldelight.db.SqlDriver
import com.moneymanager.files.absolutePath
import com.moneymanager.files.isRegularFile
import com.moneymanager.files.readBytes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlin.random.Random

// What the platforms that keep a database in a file share.

private val SQLITE_HEADER = "SQLite format 3\u0000".encodeToByteArray()

internal fun absoluteLocation(location: String): String = absolutePath(Path(location)).toString()

/** Whether there is a file at [path]. Anything else there, such as a folder, can be neither opened nor replaced. */
internal fun ledgerFileExists(path: Path): Boolean {
    if (isRegularFile(path)) return true
    if (SystemFileSystem.exists(path)) throw LedgerOpenException("This file is not a Money Manager database.")
    return false
}

/** Looked at before SQLite is, which would make an empty or unrelated file into an error of its own. */
internal fun hasSqliteHeader(path: Path): Boolean =
    SystemFileSystem.source(path).buffered().use {
        it.request(SQLITE_HEADER.size.toLong()) && it.readByteArray(SQLITE_HEADER.size).contentEquals(SQLITE_HEADER)
    }

internal fun createParentDirectories(path: Path) {
    path.parent?.let { SystemFileSystem.createDirectories(it) }
}

internal fun deleteLedgerFiles(path: Path) {
    listOf("", "-journal", "-wal", "-shm").forEach {
        SystemFileSystem.delete(Path("$path$it"), mustExist = false)
    }
}

/** A compacted copy of the database in the file at [path], through a file beside it that is gone again afterwards. */
internal suspend fun fileImage(
    driver: SqlDriver,
    path: Path,
): ByteArray {
    val copy = Path("$path.${Random.nextLong().toULong()}.image")
    try {
        compactLedger(driver, copy.toString())
        return readBytes(copy)
    } finally {
        SystemFileSystem.delete(copy, mustExist = false)
    }
}

/**
 * Writes [image] beside the database and renames it over, so a failure at any point leaves the old one. [recover] opens
 * and reads the old one first: a journal or log that a crash left is SQLite's to finish, and would spoil the new file.
 */
internal suspend fun replaceLedgerFile(
    path: Path,
    image: ByteArray,
    format: (Path) -> LedgerFormat,
    recover: suspend () -> Unit,
) {
    createParentDirectories(path)
    val incoming = Path("$path.incoming")
    try {
        SystemFileSystem.sink(incoming).buffered().use { it.write(image) }
        if (format(incoming) != LedgerFormat.V2) throw LedgerOpenException(NOT_AN_IMAGE)
        if (ledgerFileExists(path) && listOf("-journal", "-wal").any { SystemFileSystem.exists(Path("$path$it")) }) recover()
        listOf("-journal", "-wal", "-shm").forEach { SystemFileSystem.delete(Path("$path$it"), mustExist = false) }
        SystemFileSystem.atomicMove(incoming, path)
    } finally {
        SystemFileSystem.delete(incoming, mustExist = false)
    }
}

/** The file of a database called [name] in the folder of the one at [location]. */
internal fun besideFile(
    location: String,
    name: String,
): String = Path(Path(location).parent ?: Path("."), "$name.db").toString()

/** Databases in files. A platform says how one is connected to and what kind of file it is. */
abstract class FileBackedLedgerStore internal constructor(
    private val dispatcher: CoroutineDispatcher,
    private val onCreate: suspend (LedgerDatabase) -> Unit,
) : LedgerStore {
    override fun canonical(location: String): String = absoluteLocation(location)

    internal abstract fun connect(path: Path): SqlDriver

    internal abstract fun detectFormat(path: Path): LedgerFormat

    override suspend fun exists(location: String): Boolean = ledgerFileExists(Path(canonical(location)))

    override suspend fun open(location: String): Ledger {
        val path = Path(canonical(location))
        return openLedger(
            store = this,
            location = path.toString(),
            format = if (ledgerFileExists(path)) detectFormat(path) else null,
            connect = {
                createParentDirectories(path)
                connect(path)
            },
            delete = { deleteLedgerFiles(path) },
            onCreate = onCreate,
            image = { fileImage(it, path) },
            dispatcher = dispatcher,
        )
    }

    override suspend fun replace(
        location: String,
        image: ByteArray,
    ) {
        replaceLedgerFile(Path(canonical(location)), image, ::detectFormat) { open(location).use { it.mark() } }
    }

    override suspend fun copy(
        ledger: Ledger,
        location: String,
    ) = compactLedger(ledger.driver, canonical(location))

    override suspend fun delete(location: String) = deleteLedgerFiles(Path(canonical(location)))

    override fun beside(
        location: String,
        name: String,
    ): String = besideFile(canonical(location), name)
}
