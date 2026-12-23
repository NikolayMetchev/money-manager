package com.moneymanager.pages.setup

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.pages.frame.APPEARANCE
import com.moneymanager.pages.frame.Appearance
import com.moneymanager.pages.frame.DEVICE_NAME
import com.moneymanager.pages.frame.DeviceMemory
import com.moneymanager.pages.frame.PageRef

/** A line of the Set-up list: how many there are, and if something needs a person, that instead. */
data class HomeRow(
    val label: String,
    val says: String,
    val ref: PageRef,
    val ofDevice: Boolean,
)

/** This device and how the app looks on it. */
data class AppPage(
    /** Empty while it follows [computersName]. */
    val deviceName: String,
    val computersName: String,
    val appearance: Appearance,
)

/**
 * The Set-up place (docs/v2/design/ui/setup.md). It reads through `core/queries`, and hands the engine one request for
 * each action. What belongs to the device is kept in [memory].
 */
class SetupPages(
    database: MoneyManagerDatabase,
    stamp: () -> ChangeStamp,
    private val memory: DeviceMemory,
    private val computersName: String,
    /** Null where the catalogue can't be read. */
    val catalogue: CataloguePages? = null,
    /** Hears of a new look, so that it is shown at once. */
    private val onAppearance: (Appearance) -> Unit = {},
) {
    private val queries = SetupQueries(database)
    val people = PeoplePages(database, stamp)
    val assets = AssetPages(database, stamp)
    val categories = CategoryPages(database, stamp)
    val places = PlacePages(database, stamp)

    /** The strategies in use, by name. */
    suspend fun strategies(): List<String> = queries.strategies().filterNot { it.removed }.map { it.name }

    suspend fun home(): List<HomeRow> {
        val defaults = queries.defaults()

        fun row(
            page: SetupPage,
            says: String,
        ) = HomeRow(page.title, says, SetupRef(page), page.ofDevice)

        fun count(number: Int) = number.toString()
        return listOf(
            row(SetupPage.PEOPLE, count(queries.peopleToArrange().size)),
            row(SetupPage.ASSETS, count(queries.assetsHeld().size)),
            row(SetupPage.CATEGORIES, count(queries.categories().size)),
            row(SetupPage.STRATEGIES, count(queries.strategies().count { !it.removed })),
            row(SetupPage.CONNECTIONS, count(queries.connections().size)),
            row(SetupPage.FOLDERS, count(queries.folders().size)),
            row(SetupPage.LOCATIONS, count(defaults.locations.size)),
            row(SetupPage.DEFAULTS, listOfNotNull(defaults.currency, defaults.location).joinToString()),
            row(SetupPage.APP, ""),
        )
    }

    fun app(): AppPage = AppPage(memory.device[DEVICE_NAME], computersName, memory.device[APPEARANCE])

    /** Blank to follow the computer's name again. */
    fun nameDevice(name: String) {
        memory.device[DEVICE_NAME] = name.trim()
    }

    fun look(appearance: Appearance) {
        memory.device[APPEARANCE] = appearance
        onAppearance(appearance)
    }
}
