@file:Suppress("MagicNumber") // Made-up amounts and days are the data itself.

package com.moneymanager.sampledata

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.addEntityFacts
import com.moneymanager.importer.createEntity
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn

internal const val ALEX = "Alex Morgan"
internal const val JO = "Jo Rivers"
internal const val HOUSE = "House"
internal const val TESCO_STORES = "TESCO STORES"

/** Owners, the many names and numbers one account goes by, two records of one shop merged, and a house with a worth. */
internal suspend fun SampleContext.addPeopleAndAccounts() {
    val alex = database.createEntity(EntityKind.PERSON, ALEX, now)
    val jo =
        database.read.entitiesQueries
            .entitiesOfKind("PERSON")
            .awaitAsList()
            .firstOrNull { it.name == JO }
            ?.id
            ?: database.createEntity(EntityKind.PERSON, JO, now)
    val monzo = account("Monzo")
    val santander = account("Santander")
    database.addEntityFacts(
        monzo,
        listOf(
            TypedFact.Owner(alex),
            TypedFact.Name("Monzo current account"),
            TypedFact.AccountId(AccountIdentifier.CardLastFour("4321")),
            TypedFact.AccountId(AccountIdentifier.BankAccount("GB", "040004", "12345678")),
            // The sort code changed once, so the account has had two identities.
            TypedFact.AccountId(AccountIdentifier.BankAccount("GB", "040003", "12345678")),
        ),
        now,
    )
    database.addEntityFacts(
        santander,
        listOf(
            TypedFact.Owner(alex),
            TypedFact.Owner(jo),
            TypedFact.AccountId(AccountIdentifier.Iban("GB29NWBK60161331926819")),
            TypedFact.AccountId(AccountIdentifier.CardLastFour("1142")),
        ),
        now,
    )
    apply(
        ImportRequest(
            time = now,
            edits =
                listOf(
                    Edit.Pattern(account("Corner Coffee"), "(?i)corner coffee.*"),
                    Edit.InstitutionName(account("Home Store"), "Monzo", "HOMESTORE LTD"),
                    Edit.Merge(account(TESCO_STORES), account("Tesco")),
                    Edit.NotSame(account("Amazon"), account("AMZN Mktp UK")),
                ),
        ),
    )
    for ([symbol, name] in listOf("GBP" to "Pound Sterling", "BTC" to "Bitcoin", "ETH" to "Ether")) {
        database.addEntityFacts(asset(symbol), listOf(TypedFact.Name(name)), now)
    }
    val house = database.createEntity(EntityKind.ACCOUNT, HOUSE, now)
    database.addEntityFacts(house, listOf(TypedFact.Owner(jo)), now)
    val pounds = asset("GBP")
    apply(
        ImportRequest(
            time = now,
            decisions =
                listOf(
                    RequestDecision.TypeWorth(house, pounds, BigDecimal("250000"), dates.daysAgo(100).atStartOfDayIn(TimeZone.UTC)),
                ),
        ),
    )
}
