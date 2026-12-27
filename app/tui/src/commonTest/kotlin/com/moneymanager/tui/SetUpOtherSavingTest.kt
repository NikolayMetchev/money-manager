package com.moneymanager.tui

import com.moneymanager.credentialvault.VaultState
import com.moneymanager.files.isRegularFile
import com.moneymanager.presenter.setup.ConnectionRef
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.presenter.setup.SetupRef
import com.moneymanager.presenter.setup.StrategyPageRef
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.test.di.temporaryFile
import kotlinx.io.files.Path
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private val CLOUD = CloudAccount(InMemoryCloud.ID)

class SetUpOtherSavingTest {
    @Test
    fun aStrategyIsExportedRemovedAndAddedFromTheFile() =
        driven {
            val strategies = pages.setupPages.strategies
            val name = strategies.list().first().name
            val file = temporaryFile("strategy.json")
            go(StrategyPageRef(name), "Export it as a file")

            enter("Export it as a file")
            answer(file, to = "Where to write it")
            until("the file") { isRegularFile(Path(file)) }
            enter("[Remove]")
            yes("Remove $name")
            saved("the strategy to go") { strategies.list().none { it.name == name } }

            go(SetupRef(SetupPage.STRATEGIES), "[Add one from a file]")
            enter("[Add one from a file]")
            answer(file, to = "Path of the strategy")
            agree()
            saved("the strategy back") { strategies.list().any { it.name == name } }
        }

    @Test
    fun theStrategiesAreSharedSyncedAndNoLongerShared() =
        driven(account = CLOUD) {
            val sharing = assertNotNull(pages.setupPages.sharing)
            go(SetupRef(SetupPage.STRATEGIES), "[Add one from a file]")

            // One redraw may not have reached the end yet, which a slow machine shows.
            until("the line that shares") {
                key("End")
                "[Share the strategies]" in text()
            }
            enter("[Share the strategies]")
            saved("sharing to be on") { sharing.page().on }
            enter("[Sync now]")
            settle()
            enter("[Stop sharing]")
            saved("sharing to be off") { !sharing.page().on }
        }

    @Test
    fun aConnectionIsAddedChangedAndRemoved() =
        driven {
            val connections = assertNotNull(pages.setupPages.connections)
            val provider = connections.providers().first()
            go(SetupRef(SetupPage.CONNECTIONS), "[Add a connection]")

            enter("[Add a connection]")
            pick(provider.strategy, title = "To what?")
            if (provider.page != null || provider.steps.isNotEmpty()) read()
            answer("My bank", to = "Name")
            provider.secrets.forEach { answer("secret of $it", to = it) }
            answer("vault password")
            saved("the connection") { connections.list().any { it.name == "My bank" } }
            val id = connections.list().first { it.name == "My bank" }.id

            go(ConnectionRef(id), "[Rename]")
            enter("Download when nobody is asked")
            saved("the tick") { connections.page(id)?.unasked == true }
            enter("[Rename]")
            answer("Other bank", to = "Name")
            saved("the new name") { connections.page(id)?.name == "Other bank" }
            enter("[Replace its secrets]")
            provider.secrets.forEach { answer("another secret of $it", to = it) }
            settle()
            sayNoError()
            enter("[Remove]")
            yes("Remove Other bank")
            saved("the connection to go") { connections.list().none { it.id == id } }
        }

    @Test
    fun aFolderIsAddedAndTheDeviceNamedAndTheNamesSaved() =
        driven {
            val setup = pages.setupPages
            val folder = SystemTemporaryDirectory.toString()
            go(SetupRef(SetupPage.FOLDERS), "[Add a folder of this device]")
            val before = setup.folders().size
            enter("[Add a folder of this device]")
            answer(folder, to = "Path of the folder")
            saved("the folder") { setup.folders().size == before + 1 }

            go(SetupRef(SetupPage.APP), "Name of this device")
            enter("Name of this device")
            answer("The study", to = "Name of this device")
            see("Name of this device: The study")
            val names = temporaryFile("names.json")
            enter("Save the names to a file")
            answer(names, to = "Where to write them")
            read()
            assertTrue(isRegularFile(Path(names)))
            enter("[Add names from a file]")
            answer(names, to = "Path of the file")
            see("Esc")
        }

    @Test
    fun theDatabaseIsTidiedCopiedAndKeptInTheCloud() =
        driven(account = CLOUD) {
            go(SetupRef(SetupPage.DATABASE), "[Tidy up]")

            enter("[Tidy up]")
            until("the tidying") { session.databaseState.said != null }
            sayNoError()
            val copy = temporaryFile("copy.db")
            enter("Save a copy")
            answer(copy, to = "Where to write it")
            saved("the copy") { isRegularFile(Path(copy)) }
            enter("[Keep a copy in the cloud]")
            answer("Household", to = "Name of the copy")
            answer("cloud password", to = "lock it")
            answer("cloud password", to = "again")
            saved("the cloud copy") { checkNotNull(controller.database).opened.cloud.binding(ledger.location) != null }
        }

    @Test
    fun theCredentialsFileIsMadeLockedUnlockedMovedAndGivenAnotherPassword() =
        driven {
            val vault = host.vault
            go(SetupRef(SetupPage.CREDENTIALS), "Make one")

            enter("Make one")
            answer("first password")
            saved("the file") { vault.state.value is VaultState.Unlocked }
            enter("Lock now")
            saved("the lock") { vault.state.value !is VaultState.Unlocked }
            enter("Unlock")
            answer("first password")
            saved("the unlock") { vault.state.value is VaultState.Unlocked }
            enter("Change the password")
            answer("second password", to = "The new password")
            answer("second password", to = "again")
            settle()
            sayNoError()
            enter("Lock now")
            saved("the lock") { vault.state.value !is VaultState.Unlocked }
            enter("Unlock")
            answer("second password")
            saved("the unlock with the new one") { vault.state.value is VaultState.Unlocked }
            val moved = temporaryFile("moved.credentials")
            enter("Move it")
            answer(moved, to = "Where to")
            saved("the move") { moved in vault.state.value.toString() }
        }
}
