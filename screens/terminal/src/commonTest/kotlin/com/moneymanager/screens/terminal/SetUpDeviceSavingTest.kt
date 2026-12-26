package com.moneymanager.screens.terminal

import com.moneymanager.core.model.CatalogueEntry
import com.moneymanager.core.model.CatalogueIndex
import com.moneymanager.core.model.CatalogueKind
import com.moneymanager.core.model.catalogueJson
import com.moneymanager.core.strategy.HttpReply
import com.moneymanager.core.strategy.HttpTransport
import com.moneymanager.pages.setup.SetupPage
import com.moneymanager.pages.setup.SetupRef
import kotlin.test.Test
import kotlin.test.assertEquals

private const val STRATEGY =
    """{"name":"Example Bank","recognise":{"kind":"csv","columns":["Date","Amount"]},"rules":[{"then":{"time":""" +
        """{"read":"{Date}","formats":["yyyy-MM-dd"]},"lines":{"own":{"is":"own","account":{"name":"Bank"},"asset":""" +
        """{"currency":"GBP"},"amount":"{Amount}"},"other":{"is":"claimed","account":{"name":"Shop"}}}}}]}"""

private const val CHECKSUM = "d8732411dffbd3a128e5fd0d7f6df2e07d2172a0c5d6352f5af66070ec845adc"

private val PUBLISHED =
    HttpTransport { call ->
        val index =
            CatalogueIndex(listOf(CatalogueEntry("Example Bank", CatalogueKind.STRATEGY, "example.json", CHECKSUM)))
        HttpReply(200, if (call.url.endsWith("index.json")) catalogueJson.encodeToString(index) else STRATEGY)
    }

class SetUpDeviceSavingTest {
    @Test
    fun aStrategyIsAddedFromTheCatalogue() =
        driven(published = PUBLISHED) {
            session.open(SetupRef(SetupPage.CATALOGUE))
            settle()
            see("Example Bank")
            enter("[Add]")
            saved("the strategy") {
                pages.setupPages.strategies
                    .list()
                    .any { it.name == "Example Bank" }
            }
        }

    @Test
    fun aDatabaseIsMadeWithSampleDataAndTheOldOneForgotten() =
        driven {
            val first = ledger.location
            var shown = session
            session.open(SetupRef(SetupPage.DATABASES))
            settle()
            see("Databases")
            enter("New, with sample data")
            // The pages are new ones once the terminal has taken the database up.
            until("the new database") { controller.database?.session?.let { it !== shown } == true }
            see("0 Set-up")
            sayNoError()

            session.open(SetupRef(SetupPage.DATABASES))
            settle()
            see("Take off the list")
            enter("Take off the list")
            until("the old one to go") { first !in text() }

            shown = session
            enter("New …")
            val typed = host.places.locationFor("typed")
            answer(typed, to = "Path of the new database")
            until("the typed one") { controller.database?.session?.let { it !== shown } == true && ledger.location == typed }
            sayNoError()

            session.open(SetupRef(SetupPage.DATABASES))
            settle()
            see("Delete …")
            enter("Delete …")
            until("the name to be asked") { controller.prompter.request != null }
            val asked = checkNotNull(controller.prompter.request).label
            answer(asked.substringAfterLast("Type ").substringBefore(" to delete"), to = "to delete it")
            until("it to be deleted") { "Delete …" !in text() }
            sayNoError()
            assertEquals(ledger.location, typed)
        }
}
