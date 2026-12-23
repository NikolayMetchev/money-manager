package com.moneymanager.core.cloud

import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.remotestorage.RemoteStorageProvider

/**
 * The folder in the cloud that version 2's databases are kept in, beside the strategy library. Version 1's copies are
 * in the folder above, so neither app sees the other's.
 */
const val CLOUD_FOLDER = "Databases 2"

private const val SUFFIX = ".mm2"

// Neither a mark nor, as is checked, a database's name in the cloud has one.
private const val SEPARATOR = '~'

/** One file in the cloud: a database named [database] as it was when its mark was [mark]. */
data class CloudCopy(
    val fileId: String,
    val database: String,
    val mark: String,
    /** The marks of the copies that this one was uploaded to take the place of. */
    val replaces: List<String>,
    val sizeBytes: Long?,
)

/**
 * The copies in [folder]. The mark is in a file's name, so that two copies are compared without downloading either, and
 * a name can't disagree with its content, as the two are written together.
 *
 * A provider can't write on condition that nothing changed, so no file is ever written over: an upload adds one, and then
 * deletes the ones that it was made to replace. Two devices that upload at once leave two copies, which is seen at the
 * next comparison, and nothing is lost.
 */
internal class CloudCopies(
    private val folder: RemoteStorageProvider,
) {
    /** Every file of [database], including any that a later one replaced and that wasn't deleted. */
    suspend fun files(database: String): List<CloudCopy> = all().filter { it.database == database }

    suspend fun all(): List<CloudCopy> =
        folder.list().mapNotNull { file ->
            if (!file.name.endsWith(SUFFIX)) return@mapNotNull null
            val parts = file.name.removeSuffix(SUFFIX).split(SEPARATOR)
            if (parts.size < 2) return@mapNotNull null
            CloudCopy(file.id, parts[0], parts[1], parts.drop(2), file.sizeBytes)
        }

    suspend fun download(copy: CloudCopy): ByteArray = folder.download(copy.fileId)

    /** Adds a copy, then deletes [files], which it replaces. */
    suspend fun upload(
        database: String,
        mark: String,
        bytes: ByteArray,
        files: List<CloudCopy>,
    ) {
        val replaced = files.map { it.mark }.distinct() - mark
        val name = (listOf(database, mark) + replaced).joinToString(SEPARATOR.toString(), postfix = SUFFIX)
        folder.upload(fileId = null, name = name, bytes = bytes)
        // One that stays is known by its mark to be replaced, so failing to delete it costs space and nothing else.
        files.forEach { runCatchingCancellable { folder.delete(it.fileId) } }
    }
}

/** The copies that no other one replaced: more than one when devices uploaded without seeing each other. */
internal fun List<CloudCopy>.current(): List<CloudCopy> {
    val replaced = flatMapTo(mutableSetOf()) { it.replaces }
    return filter { it.mark !in replaced }.ifEmpty { this }.distinctBy { it.mark }
}

internal fun requireDatabaseName(name: String) {
    require(name.isNotBlank() && SEPARATOR !in name) { "A database in the cloud needs a name without $SEPARATOR" }
}
