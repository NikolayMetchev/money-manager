package com.moneymanager.pages.wizard

import com.moneymanager.core.db.LedgerStore
import com.moneymanager.core.session.DEFAULT_DATABASE_NAME

/** Where a phone or a browser keeps its databases: among its own, by a name that is free. Nobody sees a path. */
class NamedPlaces(
    private val store: LedgerStore,
) : Places {
    override suspend fun newLocation(): String = free(DEFAULT_DATABASE_NAME.removeSuffix(".db"))

    override suspend fun locationFor(name: String): String = free(name.replace(Regex("""[\\/:*?"<>|]"""), " ").trim().ifEmpty { "money" })

    private suspend fun free(name: String): String {
        var count = 1
        while (true) {
            val location = store.canonical(if (count == 1) "$name.db" else "$name $count.db")
            if (!store.exists(location)) return location
            count++
        }
    }
}
