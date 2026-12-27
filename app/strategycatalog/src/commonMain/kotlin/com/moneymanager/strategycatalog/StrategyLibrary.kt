package com.moneymanager.strategycatalog

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.csvimporter.StrategyException
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.csvimporter.fileChecksum
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.remotestorage.RemoteFile
import com.moneymanager.remotestorage.RemoteStorageProvider

/** Where a strategy stands between this database and the library in the cloud. */
enum class LibraryState {
    SAME,
    ADDED_HERE,
    ADDED_THERE,
    CHANGED_HERE,
    CHANGED_THERE,
    REMOVED_HERE,
    REMOVED_THERE,

    /** Both sides changed it since they last agreed, or both added it differently: a person says which to keep. */
    CONFLICT,

    /** One side can't be read, by this version or at all. Nothing is done to it unless a person keeps this side's copy. */
    UNREADABLE,
}

enum class KeepSide { HERE, THERE }

data class LibraryItem(
    val name: String,
    val state: LibraryState,
    /** For a conflict, where the cloud's copy differs from this database's. */
    val differences: List<String> = emptyList(),
    val problems: List<String> = emptyList(),
    /** [differences] with what each side has there. */
    val parts: List<DifferingPart> = emptyList(),
)

/**
 * A folder of strategy files that several databases share, each file named for its strategy. Each database remembers what
 * the folder held when the two last agreed, so a sync knows which side changed: that side wins, and a strategy both sides
 * changed is a conflict until a person keeps one.
 */
class StrategyLibrary(
    private val database: LedgerDatabase,
    private val folder: RemoteStorageProvider,
) {
    private val files = StrategyFiles(database)

    suspend fun status(): List<LibraryItem> = compare().map { it.item }

    /** Brings both sides up to date, and each conflict that [keep] names. Returns where everything stands afterwards. */
    suspend fun sync(keep: Map<String, KeepSide> = emptyMap()): List<LibraryItem> {
        for (pair in compare()) {
            val side = keep.entries.firstOrNull { it.key.equals(pair.name, ignoreCase = true) }?.value
            when (pair.item.state) {
                LibraryState.SAME -> agree(pair.name, pair.here)
                LibraryState.ADDED_HERE, LibraryState.CHANGED_HERE -> upload(pair)
                LibraryState.ADDED_THERE, LibraryState.CHANGED_THERE -> download(pair)
                LibraryState.REMOVED_HERE -> remove(pair)
                LibraryState.REMOVED_THERE -> removeHere(pair.name)
                LibraryState.CONFLICT -> side?.let { resolve(pair, it) }
                LibraryState.UNREADABLE -> if (side == KeepSide.HERE && pair.here != null) upload(pair)
            }
        }
        return status()
    }

    private suspend fun resolve(
        pair: Entry,
        side: KeepSide,
    ) {
        when {
            side == KeepSide.HERE && pair.here != null -> upload(pair)
            side == KeepSide.HERE -> remove(pair)
            pair.there != null -> download(pair)
            else -> removeHere(pair.name)
        }
    }

    private suspend fun upload(pair: Entry) {
        val here = requireNotNull(pair.here)
        folder.upload(pair.remote?.id, fileName(pair.name), here.file.encodeToByteArray())
        agree(pair.name, here)
    }

    private suspend fun download(pair: Entry) {
        val there = requireNotNull(pair.there)
        files.save(there.strategy)
        agree(pair.name, there)
    }

    private suspend fun remove(pair: Entry) {
        folder.delete(requireNotNull(pair.remote).id)
        database.write.strategiesQueries.forgetLibraryBaseline(pair.name)
    }

    private suspend fun removeHere(name: String) {
        files.remove(name)
        database.write.strategiesQueries.forgetLibraryBaseline(name)
    }

    private suspend fun agree(
        name: String,
        copy: StoredStrategy.Readable?,
    ) {
        val queries = database.write.strategiesQueries
        if (copy == null) {
            queries.forgetLibraryBaseline(name)
        } else {
            queries.saveLibraryBaseline(name, fileChecksum(copy.file.encodeToByteArray()))
        }
    }

    private class Entry(
        val name: String,
        val item: LibraryItem,
        val here: StoredStrategy.Readable? = null,
        val there: StoredStrategy.Readable? = null,
        val remote: RemoteFile? = null,
    )

    private suspend fun compare(): List<Entry> {
        val local = files.stored().associateBy { it.name.lowercase() }
        val remote =
            folder
                .list()
                .filter { it.name.endsWith(SUFFIX) }
                .associateBy { it.name.removeSuffix(SUFFIX).lowercase() }
        val saved =
            database.read.strategiesQueries
                .libraryBaselines()
                .awaitAsList()
                .associateBy { it.name.lowercase() }
        val baselines = saved.mapValues { it.value.checksum }
        return (local.keys + remote.keys + baselines.keys).distinct().sorted().map { key ->
            val file = remote[key]
            val name = local[key]?.name ?: file?.name?.removeSuffix(SUFFIX) ?: saved.getValue(key).name
            pair(name, local[key], file?.let { read(name, it) }, file, baselines[key])
        }
    }

    private suspend fun read(
        name: String,
        file: RemoteFile,
    ): StoredStrategy =
        try {
            val strategy = StrategyJson.read(folder.download(file.id).decodeToString())
            if (strategy.name.equals(name, ignoreCase = true)) {
                StoredStrategy.Readable(strategy)
            } else {
                StoredStrategy.Unreadable(name, listOf("${file.name} holds the strategy ${strategy.name}"))
            }
        } catch (e: StrategyException) {
            StoredStrategy.Unreadable(name, e.problems)
        }

    private suspend fun pair(
        name: String,
        local: StoredStrategy?,
        there: StoredStrategy?,
        file: RemoteFile?,
        baseline: String?,
    ): Entry {
        val unreadable = listOfNotNull(local as? StoredStrategy.Unreadable, there as? StoredStrategy.Unreadable)
        if (unreadable.isNotEmpty()) {
            val item = LibraryItem(name, LibraryState.UNREADABLE, problems = unreadable.flatMap { it.problems })
            return Entry(name, item, here = local as? StoredStrategy.Readable, remote = file)
        }
        val here = local as? StoredStrategy.Readable
        val remote = there as? StoredStrategy.Readable
        val hereSum = here?.let { fileChecksum(it.file.encodeToByteArray()) }
        val thereSum = remote?.let { fileChecksum(it.file.encodeToByteArray()) }
        val state =
            when {
                hereSum == thereSum -> LibraryState.SAME
                baseline == null && thereSum == null -> LibraryState.ADDED_HERE
                baseline == null && hereSum == null -> LibraryState.ADDED_THERE
                baseline == null -> LibraryState.CONFLICT
                thereSum == baseline -> if (hereSum == null) LibraryState.REMOVED_HERE else LibraryState.CHANGED_HERE
                hereSum == baseline -> if (thereSum == null) LibraryState.REMOVED_THERE else LibraryState.CHANGED_THERE
                else -> LibraryState.CONFLICT
            }
        val parts =
            if (state == LibraryState.CONFLICT && here != null && remote != null) {
                differingParts(here.strategy, remote.strategy)
            } else {
                emptyList()
            }
        return Entry(name, LibraryItem(name, state, parts.map { it.path }, parts = parts), here, remote, file)
    }

    private companion object {
        const val SUFFIX = ".json"

        fun fileName(name: String): String = name + SUFFIX
    }
}
