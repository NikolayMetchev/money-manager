package com.moneymanager.remotestorage.sync

import com.moneymanager.credentialvault.CredentialVaultImpl
import com.moneymanager.credentialvault.StoredApiCredential
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.credentialvault.VaultStorage
import com.moneymanager.remotestorage.RemoteFile
import com.moneymanager.remotestorage.RemoteStorageProvider
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.remotestorage.testing.InMemoryCloud
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val FILE = "money-manager.credentials"

private class MemoryStorage : VaultStorage {
    private val files = mutableMapOf<String, ByteArray>()

    override fun exists(path: String): Boolean = path in files

    override fun read(path: String): ByteArray = files.getValue(path)

    override fun writeAtomically(
        path: String,
        bytes: ByteArray,
    ) {
        files[path] = bytes
    }

    override fun delete(path: String) {
        files -= path
    }
}

/** A device with a credentials file of its own, and the cloud that all of them share. */
private class Keys(
    cloud: RemoteStorageProviderFactory,
) {
    private val settings = MapSettings()
    val vault = CredentialVaultImpl(MemoryStorage(), { "/home/$it/$FILE" }, settings).also { it.bindToDatabase("jo") }
    val backup = CredentialBackup(vault, cloud, settings)

    suspend fun make(password: String = PASSWORD) = vault.create(checkNotNull(vault.defaultPath()), password)

    suspend fun add(connection: String) =
        vault.update("add") { it.withApiCredential(StoredApiCredential(connection, "a token", createdAtEpochMillis = 1)) }

    val connections: List<String>
        get() =
            (vault.state.value as VaultState.Unlocked)
                .bundle.apiCredentials
                .map { it.strategyName }
                .sorted()
}

/** A cloud that names a revision of each file, as Google Drive does, so that what didn't change isn't looked into. */
private class Revisioned(
    private val cloud: InMemoryCloud,
) : RemoteStorageProviderFactory by cloud {
    private val revisions = mutableMapOf<String, Int>()
    var downloads = 0
        private set

    override fun create(
        providerId: String,
        config: String?,
        subfolder: String?,
    ): RemoteStorageProvider {
        val folder = cloud.create(providerId, config, subfolder)
        return object : RemoteStorageProvider by folder {
            override suspend fun list() = folder.list().map(::revised)

            override suspend fun stat(fileId: String) = list().firstOrNull { it.id == fileId }

            override suspend fun download(fileId: String): ByteArray {
                downloads++
                return folder.download(fileId)
            }

            override suspend fun upload(
                fileId: String?,
                name: String,
                bytes: ByteArray,
            ): RemoteFile {
                val sent = folder.upload(fileId, name, bytes)
                revisions[sent.id] = revisions.getOrElse(sent.id) { 0 } + 1
                return revised(sent)
            }
        }
    }

    private fun revised(file: RemoteFile) = file.copy(revisionId = revisions[file.id]?.toString())
}

class CredentialBackupTest {
    private val cloud = InMemoryCloud()
    private val account = CloudAccount(InMemoryCloud.ID)

    @Test
    fun another_device_takes_the_backup() =
        runTest {
            val first = Keys(cloud)
            first.make()
            first.add("Monzo")
            first.backup.turnOn(account)
            val second = Keys(cloud)
            second.make()

            second.backup.turnOn(account)

            assertEquals(BackupState.UpToDate(joined = true), second.backup.state.value)
            assertEquals(listOf("Monzo"), second.connections)
        }

    @Test
    fun changes_on_both_devices_are_joined() =
        runTest {
            val first = Keys(cloud)
            first.make()
            first.backup.turnOn(account)
            val second = Keys(cloud)
            second.make()
            second.backup.turnOn(account)
            first.add("Monzo")
            first.backup.sync()
            second.add("Wise")

            second.backup.sync()
            first.backup.sync()

            assertEquals(listOf("Monzo", "Wise"), first.connections)
            assertEquals(listOf("Monzo", "Wise"), second.connections)
            assertEquals(BackupState.UpToDate(), first.backup.state.value)
        }

    @Test
    fun a_backup_with_another_password_asks_for_it() =
        runTest {
            val first = Keys(cloud)
            first.make()
            first.add("Monzo")
            first.backup.turnOn(account)
            val second = Keys(cloud)
            second.make("another password")

            second.backup.turnOn(account)
            assertEquals(BackupState.NeedsPassword(), second.backup.state.value)
            second.backup.sync("not it")
            assertEquals(BackupState.NeedsPassword(wrong = true), second.backup.state.value)
            second.backup.sync(PASSWORD)

            assertEquals(BackupState.UpToDate(joined = true), second.backup.state.value)
            assertEquals(listOf("Monzo"), second.connections)
        }

    @Test
    fun a_locked_file_and_a_backup_that_is_off_are_left_alone() =
        runTest {
            val device = Keys(cloud)
            device.make()
            device.backup.sync()
            assertEquals(BackupState.Off, device.backup.state.value)
            device.vault.lock()

            device.backup.turnOn(account)
            assertEquals(BackupState.Waiting, device.backup.state.value)
            assertEquals(emptyList(), cloud.folder("Credentials").list())

            device.backup.turnOff()
            assertEquals(BackupState.Off, device.backup.state.value)
        }

    @Test
    fun a_cloud_that_cant_be_reached_is_said() =
        runTest {
            val device = Keys(cloud)
            device.make()
            device.backup.turnOn(account)
            device.add("Monzo")
            cloud.offline = true

            device.backup.sync()

            assertEquals(true, device.backup.state.value is BackupState.Failed)
        }

    @Test
    fun only_what_changed_is_sent_or_fetched() =
        runTest {
            val named = Revisioned(cloud)
            val first = Keys(named)
            first.make()
            first.backup.turnOn(account)
            val second = Keys(named)
            second.make()
            second.backup.turnOn(account)
            first.backup.sync()
            val fetched = named.downloads

            second.backup.sync()
            assertEquals(fetched, named.downloads)
            assertEquals(BackupState.UpToDate(joined = true), second.backup.state.value)
            first.add("Monzo")
            first.backup.sync()
            assertEquals(fetched, named.downloads)
            second.backup.sync()

            assertEquals(listOf("Monzo"), second.connections)
            assertEquals(BackupState.UpToDate(), second.backup.state.value)
        }

    @Test
    fun a_sign_in_that_is_refused_is_asked_for_again() =
        runTest {
            val device = Keys(cloud)
            device.make()
            device.backup.signInAgain()
            device.backup.turnOn(account)
            cloud.signInRefused = true

            device.backup.sync()
            assertEquals(BackupState.NeedsSignIn("Sign in again"), device.backup.state.value)
            device.backup.signInAgain()

            assertEquals(BackupState.UpToDate(), device.backup.state.value)
        }

    @Test
    fun keeping_up_sends_each_change_and_takes_nobody_to_sign_in() =
        runTest {
            val device = Keys(cloud)
            device.make()
            device.backup.turnOn(account)
            val sent = CompletableDeferred<Unit>()
            cloud.folder("Credentials").beforeUpload = { sent.complete(Unit) }
            backgroundScope.launch { device.backup.keepUp() }
            device.add("Monzo")
            // Awaited, not timed: a browser encrypts in real time, which the test's clock doesn't wait for.
            sent.await()
            // Waits for the sync that is sending it.
            device.backup.sync()

            val other = Keys(cloud)
            other.make()
            other.backup.turnOn(account)
            assertEquals(listOf("Monzo"), other.connections)

            cloud.signedOut = true
            val signIns = cloud.signIns
            device.add("Wise")
            val asked = device.backup.state.first { it is BackupState.NeedsSignIn }

            assertEquals(BackupState.NeedsSignIn("Sign in to back the file up"), asked)
            assertEquals(signIns, cloud.signIns)
        }
}
