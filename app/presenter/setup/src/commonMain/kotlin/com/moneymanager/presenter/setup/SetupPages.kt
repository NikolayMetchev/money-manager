package com.moneymanager.presenter.setup

import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.database.Ledger
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importer.addLocalFolder
import com.moneymanager.importer.folderName
import com.moneymanager.presenter.accounts.counted
import com.moneymanager.presenter.core.APPEARANCE
import com.moneymanager.presenter.core.Appearance
import com.moneymanager.presenter.core.DEVICE_NAME
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.TEXT_SIZE
import com.moneymanager.presenter.core.TextSize
import com.moneymanager.query.SetupQueries
import com.moneymanager.strategycatalog.StoredStrategy
import com.moneymanager.strategycatalog.StrategyFiles

/** A line of the Set-up list: how many there are, and if something needs a person, that instead. */
data class HomeRow(
    val label: String,
    val says: String,
    val ref: PageRef,
    val ofDevice: Boolean,
    /** [says] is what needs a person, rather than a count. */
    val attention: Boolean = false,
)

/** What a row that another part of the app fills says, and whether it needs a person. */
data class RowSays(
    val says: String,
    val attention: Boolean = false,
)

/** A folder of the list. */
data class FolderRow(
    val id: Long,
    val name: String,
    val place: String,
    val files: String,
    /** It is on another device. */
    val elsewhere: Boolean,
)

/** This device and how the app looks on it. */
data class AppPage(
    /** Empty while it follows [computersName]. */
    val deviceName: String,
    val computersName: String,
    val appearance: Appearance,
    val textSize: TextSize,
)

/**
 * The Set-up place (docs/v2/design/ui/setup.md). It reads through `app/query`, and hands the engine one request for
 * each action. What belongs to the device is kept in [memory].
 */
class SetupPages(
    ledger: Ledger,
    private val stamp: () -> ChangeStamp,
    private val memory: DeviceMemory,
    private val computersName: String,
    /** Null where the catalogue can't be read. */
    val catalogue: CataloguePages? = null,
    /** Where the secrets of connections are. Null where there are none. */
    vault: CredentialVault? = null,
    /** Null where nothing can be shared. */
    val sharing: SharingPages? = null,
    /** Fills the rows of the database and the device, which are left out where it gives null. */
    private val deviceRows: suspend (SetupPage) -> RowSays? = { null },
    /** Hears of a new size of text, and [onAppearance] of a new look, so that each is shown at once. */
    private val onTextSize: (TextSize) -> Unit = {},
    /** Hears of a new look, so that it is shown at once. */
    private val onAppearance: (Appearance) -> Unit = {},
) {
    private val queries = SetupQueries(ledger.database)
    private val assetsRead = ledger.database.repositories.assets
    private val categoriesRead = ledger.database.repositories.categories
    private val peopleRead = ledger.database.repositories.people
    val people = PeoplePages(ledger, stamp)
    val assets = AssetPages(ledger, stamp)
    val categories = CategoryPages(ledger, stamp)
    val places = PlacePages(ledger, stamp)
    val strategies = StrategyPages(ledger.database, catalogue)
    val connections = vault?.let { ConnectionPages(ledger.database, it) }
    val names = NamesPages(ledger) { stamp().device }
    private val database = ledger.database

    suspend fun folders(): List<FolderRow> =
        queries.folders().map { folder ->
            // By the installation, as two computers may have one name, and a computer may be renamed.
            val elsewhere = folder.driveId == null && folder.installation != stamp().device.installation
            val place =
                when {
                    folder.driveId != null -> "Google Drive"
                    elsewhere -> "On ${folder.device ?: "another device"}, not here"
                    else -> "On this computer"
                }
            FolderRow(folder.id, folder.name, place, counted(folder.files, "file"), elsewhere)
        }

    /** Adds a folder of this device to look through. */
    suspend fun addFolder(
        path: String,
        called: String = path,
    ) = database.addLocalFolder(folderName(called), path, stamp().device)

    suspend fun home(): List<HomeRow> {
        val defaults = queries.defaults()

        fun row(
            page: SetupPage,
            says: String,
            needs: String? = null,
        ) = HomeRow(page.title, needs ?: says, SetupRef(page), page.ofDevice, needs != null)

        fun count(number: Int) = number.toString()

        suspend fun filled(page: SetupPage) = deviceRows(page)?.let { row(page, it.says, it.says.takeIf { _ -> it.attention }) }
        return listOfNotNull(
            row(SetupPage.PEOPLE, count(peopleRead.peopleToArrange().size)),
            row(SetupPage.ASSETS, count(assetsRead.assetsHeld().size)),
            row(SetupPage.CATEGORIES, count(categoriesRead.categories().size)),
            row(SetupPage.STRATEGIES, count(strategies.usable()), strategyNeeds()),
            row(SetupPage.CONNECTIONS, count(queries.connections().size), connectionNeeds()),
            row(SetupPage.FOLDERS, count(queries.folders().size), folderNeeds()),
            row(SetupPage.LOCATIONS, count(defaults.locations.size)),
            row(SetupPage.DEFAULTS, listOfNotNull(defaults.currency, defaults.location).joinToString()),
            filled(SetupPage.DATABASE),
            filled(SetupPage.DATABASES),
            filled(SetupPage.CREDENTIALS),
            row(SetupPage.APP, ""),
        )
    }

    private suspend fun strategyNeeds(): String? {
        val differing = sharing?.differed() ?: 0
        val unreadable = StrategyFiles(database).stored().count { it is StoredStrategy.Unreadable }
        return when {
            differing > 0 -> "$differing differ from the shared ones"
            unreadable > 0 -> "$unreadable can't be read"
            else -> null
        }
    }

    private suspend fun connectionNeeds(): String? {
        val failed = connections?.list()?.count { it.problem != null } ?: 0
        return "$failed failed to download".takeIf { failed > 0 }
    }

    private suspend fun folderNeeds(): String? {
        val away = folders().count { it.elsewhere }
        return "$away not on this device".takeIf { away > 0 }
    }

    fun app(): AppPage = AppPage(memory.device[DEVICE_NAME], computersName, memory.device[APPEARANCE], memory.device[TEXT_SIZE])

    /** Blank to follow the computer's name again. */
    fun nameDevice(name: String) {
        memory.device[DEVICE_NAME] = name.trim()
    }

    fun look(appearance: Appearance) {
        memory.device[APPEARANCE] = appearance
        onAppearance(appearance)
    }

    fun textSize(size: TextSize) {
        memory.device[TEXT_SIZE] = size
        onTextSize(size)
    }
}
