package com.moneymanager.remotestorage.testing

import com.moneymanager.remotestorage.NeedsPerson
import com.moneymanager.remotestorage.RemoteAuthException
import com.moneymanager.remotestorage.RemoteFile
import com.moneymanager.remotestorage.RemoteStorageException
import com.moneymanager.remotestorage.RemoteStorageProvider
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.remotestorage.RemoteStorageType
import com.moneymanager.remotestorage.isUnattended

/** A cloud in memory, standing in for Google Drive: no network and no sign-in. Every account sees the same folders. */
class InMemoryCloud : RemoteStorageProviderFactory {
    private val folders = mutableMapOf<String?, InMemoryFolder>()

    /** Everything fails while this is set, as without a network. */
    var offline = false

    /** The sign-in is no longer accepted, though it looks fine from here, until someone signs in again. */
    var signInRefused = false

    /** Nobody is signed in until someone signs in. */
    var signedOut = false

    /** The file that the sign-in is kept in is locked, so only a person can read it. */
    var credentialsLocked = false

    /** How many times a person was taken to sign in. */
    var signIns = 0
        private set

    internal fun signedIn() {
        signIns++
        signedOut = false
        signInRefused = false
    }

    fun folder(subfolder: String?): InMemoryFolder = folders.getOrPut(subfolder) { InMemoryFolder(this) }

    override fun types(): List<RemoteStorageType> = listOf(RemoteStorageType(ID, "In memory"))

    override fun create(
        providerId: String,
        config: String?,
        subfolder: String?,
    ): RemoteStorageProvider {
        require(providerId == ID)
        return folder(subfolder)
    }

    companion object {
        const val ID = "in-memory"
    }
}

class InMemoryFolder(
    private val cloud: InMemoryCloud,
) : RemoteStorageProvider {
    private class Stored(
        val name: String,
        val bytes: ByteArray,
    )

    private val files = mutableMapOf<String, Stored>()
    private var uploads = 0

    /** Run once before the next upload is stored, for what another device does in the meantime. */
    var beforeUpload: (suspend () -> Unit)? = null

    /** Run once before the next download, for what another program does in the meantime. */
    var beforeDownload: (suspend () -> Unit)? = null

    var failDeletes = false

    /** Run before every listing, while set. */
    var beforeList: (suspend () -> Unit)? = null

    override val id = InMemoryCloud.ID
    override val displayName = "In memory"

    fun names(): List<String> = files.values.map { it.name }

    override suspend fun isSignedIn(): Boolean {
        if (cloud.credentialsLocked && isUnattended()) throw NeedsPerson(NeedsPerson.What.CREDENTIALS_PASSWORD)
        return !cloud.signedOut
    }

    override suspend fun signIn() = cloud.signedIn()

    override suspend fun signOut() = Unit

    override suspend fun list(): List<RemoteFile> {
        reach()
        beforeList?.invoke()
        return files.map { [id, file] -> RemoteFile(id, file.name, file.bytes.size.toLong()) }
    }

    override suspend fun download(fileId: String): ByteArray {
        reach()
        beforeDownload?.let {
            beforeDownload = null
            it()
        }
        return files[fileId]?.bytes?.copyOf() ?: throw RemoteStorageException("No such file")
    }

    override suspend fun upload(
        fileId: String?,
        name: String,
        bytes: ByteArray,
    ): RemoteFile {
        reach()
        beforeUpload?.let {
            beforeUpload = null
            it()
        }
        val id = fileId ?: "file-${uploads++}"
        files[id] = Stored(name, bytes.copyOf())
        return RemoteFile(id, name, bytes.size.toLong())
    }

    override suspend fun delete(fileId: String) {
        reach()
        if (failDeletes) throw RemoteStorageException("Not deleted")
        files -= fileId
    }

    private fun reach() {
        if (cloud.offline) throw RemoteStorageException("The cloud can't be reached")
        if (cloud.signInRefused) throw RemoteAuthException("Sign in again")
    }
}
