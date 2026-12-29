package com.moneymanager.presenter.wizard

import com.moneymanager.database.Ledger
import com.moneymanager.importer.finishSetup
import com.moneymanager.importer.readablePath
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.afterWizard
import com.moneymanager.presenter.setup.PlacePages
import com.moneymanager.presenter.status.Connected
import com.moneymanager.presenter.status.databaseName
import com.moneymanager.presenter.status.keepCopy
import com.moneymanager.query.SetupQueries
import com.moneymanager.query.StatusQueries
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.strategycatalog.StoredStrategy
import com.moneymanager.strategycatalog.StrategyFiles
import com.moneymanager.tasks.Progress

/** The steps of the wizard, in order. */
enum class WizardStep(
    val title: String,
    val why: String,
) {
    DATABASE("Database", "Where it is kept."),
    STRATEGIES("Strategies", "A strategy says how to read the files of one bank, card or exchange."),
    DEFAULTS("Defaults", "Used when nothing else says."),
    FOLDERS("Folders", "Where statements are found."),
    CONNECTIONS("Connections", "Logins, for the banks and exchanges that are downloaded from."),
    CLOUD("Copy in the cloud", "So that your other devices can have this database."),
}

/** The steps that there are, and which of them have been done. */
data class Wizard(
    val steps: List<WizardStep>,
    val done: Set<WizardStep>,
)

/** A folder that statements are found in. */
data class WizardFolder(
    val path: String,
)

/**
 * The wizard (docs/v2/design/ui/wizard.md, "The wizard"). Its steps are Set-up's pages, and what a step does is saved at
 * once. It has no forms of its own besides the copy in the cloud.
 */
class WizardPages(
    private val ledger: Ledger,
    private val cloud: CloudDatabases,
    private val account: CloudAccount?,
    private val memory: DeviceMemory,
    private val places: PlacePages,
) {
    private val queries = SetupQueries(ledger.database)

    private val hasCopy: Boolean get() = cloud.binding(ledger.location) != null

    /** [credentialsFile] says that there is a credentials file, which may know of connections also while it is locked. */
    suspend fun wizard(credentialsFile: Boolean = false): Wizard {
        val downloads =
            StrategyFiles(ledger.database)
                .stored()
                .any { it is StoredStrategy.Readable && it.strategy.api != null }
        val steps =
            WizardStep.entries
                .filter { it != WizardStep.CONNECTIONS || downloads || credentialsFile }
                .filter { it != WizardStep.CLOUD || (account != null && !hasCopy) }
        val status = StatusQueries(ledger.database).status()
        val connected = queries.connections().isNotEmpty()
        val done =
            buildSet {
                add(WizardStep.DATABASE)
                if (status.counts.strategies > 0) add(WizardStep.STRATEGIES)
                if (queries.defaults().currency != null) add(WizardStep.DEFAULTS)
                if (status.counts.folders > 0) add(WizardStep.FOLDERS)
                if (connected) add(WizardStep.CONNECTIONS)
                if (hasCopy) add(WizardStep.CLOUD)
            }
        return Wizard(steps, done)
    }

    /**
     * Fills in the defaults that aren't chosen yet from what the device says of itself: the currency of its country, and
     * the location of its time zone, if what those name has been added.
     */
    suspend fun fillIn(
        currency: String?,
        timeZone: String,
    ) {
        val page = places.defaults()
        if (page.currency == null) {
            page.currencies.firstOrNull { it.name == currency }?.let { places.defaultCurrency(it.id) }
        }
        if (page.location == null) {
            page.locations.singleOrNull { it.about == timeZone }?.let { places.defaultLocation(it.id) }
        }
    }

    suspend fun folders(): List<WizardFolder> = queries.folders().map { WizardFolder(it.localPath?.let(::readablePath) ?: it.name) }

    /** The name that the copy would have, which is the database's. */
    fun suggestedName(): String = databaseName(ledger.location)

    /** Keeps a copy in the cloud under [name]. [replace] writes over what has the name, which is then set aside. */
    suspend fun connect(
        name: String,
        password: String,
        replace: Boolean = false,
        onProgress: (Progress) -> Unit = {},
    ): Connected = cloud.keepCopy(ledger, checkNotNull(account), name, password, replace, onProgress)

    /** Finishes or skips: the database is set up, and the app opens on the overview. */
    suspend fun finish() {
        ledger.database.finishSetup()
        val _ = afterWizard(memory)
    }
}
