package com.moneymanager.presenter.setup

import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.Ledger
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.AssetKind
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.setup.AssetEntry
import com.moneymanager.importengineapi.Edit
import com.moneymanager.presenter.accounts.Saving
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.query.SetupQueries
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext

/** Locations, and what is used where nothing else says. */
class PlacePages internal constructor(
    ledger: Ledger,
    stamp: () -> ChangeStamp,
) : Requests(Saving(ledger), stamp) {
    private val database = ledger.database
    private val queries = SetupQueries(database)

    suspend fun list(): List<LocationRow> = locationRows(queries.locations())

    suspend fun page(id: Long): LocationPage? = queries.locations().firstOrNull { it.id == id }?.let(::locationPage)

    /** Adds a location, or changes the days of the one of this name, and matches everything again. */
    suspend fun save(
        name: String,
        zone: String,
        holidays: Set<LocalDate>,
        weekend: Set<DayOfWeek>,
    ): SaveOutcome<Preview> {
        val timeZone =
            try {
                TimeZoneContext.System.get(zone.trim())
            } catch (_: IllegalArgumentException) {
                return SaveOutcome.Refused("There is no time zone ${zone.trim()}. One is like Europe/London")
            }
        return save(Edit.SaveLocation(name.trim(), timeZone, holidays, weekend))
    }

    /** The location that has [name], to open what was just added. */
    suspend fun named(name: String): Long? =
        database.read.settingsQueries
            .calendarByName(name.trim())
            .awaitAsOneOrNull()
            ?.id

    suspend fun remove(location: Long): SaveOutcome<Preview> = save(Edit.RemoveLocation(location))

    suspend fun defaults(): DefaultsPage {
        val currencies =
            database.repositories.assets
                .assetsHeld()
                .filter { held -> held.asset.isCurrency() }
                .map { Option(it.asset.id, it.asset.symbol, it.asset.name) }
                .sortedBy { it.name }
        val locations = queries.locations()
        val symbol = queries.defaults().currency
        return DefaultsPage(
            currencies.firstOrNull { it.name == symbol },
            locations.firstOrNull { it.isDefault }?.let { Option(it.id, it.name, it.zone) },
            currencies,
            locations.map { Option(it.id, it.name, it.zone) },
        )
    }

    // A file names a currency by its code, and may not say that it is one.
    private fun AssetEntry.isCurrency(): Boolean = kind == AssetKind.CURRENCY.name || identifiers.any { it.type == "Currency code" }

    suspend fun defaultCurrency(asset: Long): SaveOutcome<Preview> = save(Edit.DefaultCurrency(asset))

    suspend fun defaultLocation(location: Long): SaveOutcome<Preview> = save(Edit.DefaultLocation(location))
}
