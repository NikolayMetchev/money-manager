package com.moneymanager.importer

import com.moneymanager.database.removeHolidayCalendar
import com.moneymanager.database.saveHolidayCalendar
import com.moneymanager.database.setLedgerDefaultCurrency
import com.moneymanager.database.setLedgerDefaultLocation
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importengineapi.Edit

/**
 * Locations and defaults are settings without a history, yet they decide which payments are matched. So changing one is a
 * change of the engine, after which everything is matched again (docs/v2/design/ui/setup-imports.md, "Locations"). A change
 * that leaves every payment as it was is taken out again.
 */
internal suspend fun MoneyManagerDatabase.placeEdit(
    edit: Edit,
    at: ChangeStamp,
) {
    entityEdit(at) {
        when (edit) {
            is Edit.SaveLocation -> saveHolidayCalendar(edit.name, edit.zone, edit.holidays, edit.weekend)
            is Edit.RemoveLocation -> removeHolidayCalendar(edit.location)
            is Edit.DefaultLocation -> setLedgerDefaultLocation(edit.location)
            is Edit.DefaultCurrency -> setLedgerDefaultCurrency(edit.asset)
            else -> error("$edit does not arrange a place")
        }
    }
}
