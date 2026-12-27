package com.moneymanager.cli

import com.github.ajalt.clikt.core.context
import com.github.ajalt.clikt.core.terminal
import com.github.ajalt.mordant.rendering.AnsiLevel
import com.github.ajalt.mordant.terminal.Terminal
import com.github.ajalt.mordant.terminal.TerminalRecorder
import com.moneymanager.browser.BrowserLauncher
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.CredentialVaultImpl
import com.moneymanager.credentialvault.FileVaultStorage
import com.moneymanager.credentialvault.testing.InMemoryLocalSettings
import com.moneymanager.credentialvault.vaultPathBesideDatabaseFile
import com.moneymanager.csvimporter.HttpTransport
import com.moneymanager.database.LedgerStore
import com.moneymanager.database.saveImportStrategy
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.terminal.Interrupts
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random

internal class MmRun(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

/** `mm` with settings in memory and no log file, so that a test touches nothing of the person's. */
internal class TestCli(
    val settings: InMemoryLocalSettings = InMemoryLocalSettings(),
    val cloud: InMemoryCloud = InMemoryCloud(),
    http: HttpTransport = HttpTransport { error("No server in this test") },
    store: LedgerStore = fileLedgerStore(),
    logFile: Path? = null,
    interrupts: Interrupts = Interrupts { _, _ -> AutoCloseable {} },
) {
    private val platform =
        CliPlatform(
            store,
            { settings },
            { logFile },
            version = "9.9.9",
            cloud = { _, _ -> cloud },
            http = { http },
            interrupts = interrupts,
            stderrIsTerminal = { false },
            systemBrowser = { BrowserLauncher { error("No browser in this test") } },
        )

    suspend fun run(
        vararg argv: String,
        interactive: Boolean = false,
        input: List<String> = emptyList(),
        env: Map<String, String> = emptyMap(),
    ): MmRun {
        val recorder =
            TerminalRecorder(ansiLevel = AnsiLevel.NONE, width = 200, outputInteractive = interactive, inputInteractive = interactive)
        recorder.inputLines = input.toMutableList()
        val command = MmCommand(platform)
        command.context {
            terminal = Terminal(terminalInterface = recorder)
            readEnvvar = { env[it] }
        }
        val code = command.execute(argv.asList())
        return MmRun(code, recorder.stdout(), recorder.stderr())
    }
}

/** A folder of its own, so that nothing else is found beside a database in it. */
internal class TestFolder {
    private val folder = Path(SystemTemporaryDirectory, "mm2-cli-${Random.nextLong().toULong()}")

    init {
        SystemFileSystem.createDirectories(folder)
    }

    fun file(name: String): Path = Path(folder, name)

    val path: String get() = folder.toString()

    fun delete() = delete(folder)

    private fun delete(path: Path) {
        if (SystemFileSystem.metadataOrNull(path)?.isDirectory == true) SystemFileSystem.list(path).forEach(::delete)
        SystemFileSystem.delete(path)
    }
}

internal const val CLOUD_PASSWORD = "cloud password"

/** The credentials file beside the database at [location], as `mm` finds it. */
internal fun fileVault(location: String): CredentialVault =
    CredentialVaultImpl(FileVaultStorage(), ::vaultPathBesideDatabaseFile, InMemoryLocalSettings()).apply {
        bindToDatabase(location)
    }

private fun TestCli.cloudDatabases(): CloudDatabases = CloudDatabases(fileLedgerStore(), settings, cloud, { "another computer" })

/** Puts a copy of this database into the cloud, as the app's screens do. */
internal suspend fun Fixture.connectToCloud() {
    fileLedgerStore().open(location).use {
        cli.cloudDatabases().connect(it, CloudAccount(InMemoryCloud.ID), "books", CLOUD_PASSWORD)
    }
}

/** Another device takes the copy, adds an account in it and uploads it, so that this one is behind. */
internal suspend fun Fixture.uploadFromAnotherDevice() {
    val folder = TestFolder()
    try {
        val settings = InMemoryLocalSettings()
        val store = fileLedgerStore()
        val cloud = CloudDatabases(store, settings, cli.cloud, { "another computer" })
        val copy =
            cloud
                .browse(CloudAccount(InMemoryCloud.ID))
                .single()
                .copies
                .single()
        val there =
            cloud.openFromCloud(CloudAccount(InMemoryCloud.ID), copy, folder.file("other.db").toString(), CLOUD_PASSWORD)
        store.open(there).use {
            it.database.saveImportStrategy("Elsewhere", ELSEWHERE_STRATEGY)
            cloud.upload(it)
        }
    } finally {
        folder.delete()
    }
}

private const val ELSEWHERE_STRATEGY =
    """{"name":"Elsewhere","recognise":{"kind":"csv","columns":["Date"]},"rules":[{"then":{
      "time":{"read":"{Date}","formats":["yyyy-MM-dd"]},"description":"x",
      "lines":{"own":{"is":"own","account":{"name":"A"},"asset":{"currency":"GBP"},"amount":"1"},
               "other":{"is":"claimed","account":{"name":"B"}}}}}]}"""
