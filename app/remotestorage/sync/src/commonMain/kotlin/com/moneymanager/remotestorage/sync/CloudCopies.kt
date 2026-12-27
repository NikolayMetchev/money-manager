package com.moneymanager.remotestorage.sync

import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.remotestorage.RemoteStorageProvider
import kotlin.time.Instant

/**
 * The folder in the cloud that version 2's databases are kept in, beside the strategy library. Version 1's copies are
 * in the folder above, so neither app sees the other's.
 */
const val CLOUD_FOLDER = "Databases 2"

private const val SUFFIX = ".mm2"

// Neither a mark nor, as is checked, a database's name in the cloud has one.
private const val SEPARATOR = '~'

/** The database, the mark, the time and the device, before the marks that were replaced. */
private const val NAMED_PARTS = 4
private const val MAX_DEVICE_LENGTH = 60

private fun deviceInName(device: String): String =
    device
        .map { if (it == SEPARATOR || it.isISOControl()) '-' else it }
        .joinToString("")
        .take(MAX_DEVICE_LENGTH)

/** One file in the cloud: a database named [database] as it was when its mark was [mark]. */
data class CloudCopy(
    val fileId: String,
    val database: String,
    val mark: String,
    /** The marks of the copies that this one was uploaded to take the place of. */
    val replaces: List<String>,
    val sizeBytes: Long?,
    /** What the device that uploaded it is called. */
    val device: String,
    val uploadedAt: Instant,
)

/**
 * The copies in [folder]. A file's name holds the mark, so that two copies are compared without downloading either, and
 * what tells them apart for a person: when and from which device. A name can't disagree with its content, as the two are
 * written together.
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
            if (parts.size < NAMED_PARTS) return@mapNotNull null
            val uploadedAt = parts[2].toLongOrNull() ?: return@mapNotNull null
            CloudCopy(
                fileId = file.id,
                database = parts[0],
                mark = parts[1],
                replaces = parts.drop(NAMED_PARTS),
                sizeBytes = file.sizeBytes,
                device = parts[NAMED_PARTS - 1],
                uploadedAt = Instant.fromEpochMilliseconds(uploadedAt),
            )
        }

    suspend fun download(copy: CloudCopy): ByteArray = folder.download(copy.fileId)

    /** Adds a copy, then deletes [files], which it replaces. */
    suspend fun upload(
        database: String,
        mark: String,
        device: String,
        uploadedAt: Instant,
        bytes: ByteArray,
        files: List<CloudCopy>,
    ) {
        val replaced = files.map { it.mark }.distinct() - mark
        val parts = listOf(database, mark, uploadedAt.toEpochMilliseconds().toString(), deviceInName(device)) + replaced
        val name = parts.joinToString(SEPARATOR.toString(), postfix = SUFFIX)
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
