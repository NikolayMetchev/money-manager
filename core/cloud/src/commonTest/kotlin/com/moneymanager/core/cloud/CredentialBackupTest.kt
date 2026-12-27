package com.moneymanager.core.cloud

import com.moneymanager.credentialvault.CredentialVaultImpl
import com.moneymanager.credentialvault.StoredApiCredential
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.credentialvault.VaultStorage
import com.moneymanager.test.core.cloud.InMemoryCloud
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
    cloud: InMemoryCloud,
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
}
