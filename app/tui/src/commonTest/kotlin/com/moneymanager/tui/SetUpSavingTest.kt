package com.moneymanager.tui

import com.moneymanager.domain.model.AssetKind
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.setup.AssetPageRef
import com.moneymanager.presenter.setup.CategoryRef
import com.moneymanager.presenter.setup.LocationRef
import com.moneymanager.presenter.setup.PersonRef
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.presenter.setup.SetupRef
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertNotNull

class SetUpSavingTest {
    @Test
    fun aPersonIsAddedRenamedGivenNamesAndDetailsMergedAndDeleted() =
        driven {
            val people = pages.setupPages.people
            go(SetupRef(SetupPage.PEOPLE), "Alex Morgan")

            enter("[Add a person]")
            answer("Sam Example", to = "Name")
            saved("the person") { people.named("Sam Example") != null }
            enter("[Add a person]")
            answer("Pat Example", to = "Name")
            saved("the other person") { people.named("Pat Example") != null }
            val sam = assertNotNull(people.named("Sam Example"))

            go(PersonRef(sam), "[Rename]")
            enter("[Rename]")
            answer("Sam Sample", to = "Name")
            saved("the new name") { people.page(sam)?.name == "Sam Sample" }
            enter("Favourite")
            saved("the favourite") { people.page(sam)?.favourite == true }
            enter("[Add a name]")
            answer("S Sample", to = "Name")
            saved("the other name") {
                people
                    .page(sam)
                    ?.names
                    .orEmpty()
                    .any { it.value == "S Sample" }
            }
            enter("[Add a detail]")
            answer("Nickname", to = "Name of the detail")
            answer("Sammy", to = "Value of Nickname")
            saved("the detail") {
                people
                    .page(sam)
                    ?.details
                    .orEmpty()
                    .any { it.name == "Nickname" && it.value == "Sammy" }
            }
            enter("[Take Nickname away]")
            saved("the detail to go") {
                people
                    .page(sam)
                    ?.details
                    .orEmpty()
                    .isEmpty()
            }
            enter("[Merge another into this one]")
            pick("Pat Example", title = "same person")
            saved("the merge") { people.named("Pat Example") == null }
            enter("[Undo the merge]")
            saved("the merge to be undone") { people.named("Pat Example") != null }
            val pat = assertNotNull(people.named("Pat Example"))

            go(PersonRef(pat), "[Delete]")
            enter("[Delete]")
            saved("the person to go") { people.named("Pat Example") == null }
        }

    @Test
    fun anAssetIsAddedAndChanged() =
        driven {
            val assets = pages.setupPages.assets
            go(SetupRef(SetupPage.ASSETS), "[Add an asset]")

            enter("[Add an asset]")
            answer("WDGT", to = "Code")
            answer("Widget shares", to = "Name")
            pick("security", title = "Kind")
            saved("the asset") { assets.named("WDGT") != null }
            val id = assertNotNull(assets.named("WDGT"))

            go(AssetPageRef(id), "[Rename]")
            enter("[Rename]")
            answer("Widget stock", to = "Name")
            saved("the new name") { assets.page(id)?.name == "Widget stock" }
            enter("Kind:")
            pick("property", title = "Kind")
            saved("the kind") { assets.page(id)?.kind == AssetKind.PROPERTY }
            enter("Decimal places:")
            answer("3", to = "Decimal places")
            saved("the decimals") { assets.page(id)?.decimals == 3 }
            enter("[Add a ticker]")
            answer("WDG", to = "Ticker")
            saved("the ticker") { assets.named("WDG") == id }
            enter("[Add a name]")
            answer("Widgets", to = "Name")
            saved("the other name") {
                assets
                    .page(id)
                    ?.names
                    .orEmpty()
                    .any { it.value == "Widgets" }
            }
        }

    @Test
    fun aCategoryIsAddedMovedAndRemoved() =
        driven {
            val categories = pages.setupPages.categories

            suspend fun line(name: String) = categories.tree().lines.firstOrNull { it.name == name }
            go(SetupRef(SetupPage.CATEGORIES), "[Add a category]")

            enter("[Add a category]")
            answer("Hobbies", to = "Name")
            saved("the category") { line("Hobbies") != null }
            val id = assertNotNull(line("Hobbies")).id

            go(CategoryRef(id), "[Rename]")
            enter("[Rename]")
            answer("Pastimes", to = "Name")
            saved("the new name") { line("Pastimes") != null }
            enter("[Add one inside it]")
            answer("Sailing", to = "Name")
            saved("the category inside") { line("Sailing")?.parent == id }
            val inner = assertNotNull(line("Sailing")).id
            go(CategoryRef(inner), "[Put it inside another]")
            enter("[Put it inside another]")
            pick("At the top", title = "Inside")
            saved("the move") { line("Sailing")?.parent == null }
            enter("[Remove]")
            pick("No category", title = "payments go to")
            saved("the removal") { line("Sailing") == null }
        }

    @Test
    fun aLocationIsAddedChangedMadeTheDefaultAndRemoved() =
        driven {
            val places = pages.setupPages.places
            go(SetupRef(SetupPage.LOCATIONS), "[Add a location]")

            enter("[Add a location]")
            answer("Office", to = "Name")
            answer("Europe/London", to = "Time zone")
            saved("the location") { places.named("Office") != null }
            val id = assertNotNull(places.named("Office"))

            go(LocationRef(id), "Time zone:")
            enter("Time zone:")
            answer("Europe/Paris", to = "Time zone")
            saved("the time zone") { places.page(id)?.zone == "Europe/Paris" }
            enter("Monday")
            saved("the weekend") { DayOfWeek.MONDAY in places.page(id)!!.weekend }
            enter("[Add a holiday]")
            answer("2026-12-24", to = "Holiday")
            saved("the holiday") { LocalDate(2026, 12, 24) in places.page(id)!!.holidays }
            enter("[Take 2026-12-24 away]")
            saved("the holiday to go") { places.page(id)!!.holidays.isEmpty() }
            enter("The default location")
            saved("the default") { places.page(id)!!.isDefault }
            go(SetupRef(SetupPage.DEFAULTS), "Default location:")
            enter("Default location:")
            pick("London", title = "Default location")
            saved("another default") { !places.page(id)!!.isDefault }
            enter("Default currency:")
            pick("EUR", title = "Default currency")
            saved("the currency") { places.defaults().currency?.name == "EUR" }
            go(LocationRef(id), "[Remove the location]")
            enter("[Remove the location]")
            saved("the location to go") { places.named("Office") == null }
            go(Place.SET_UP)
        }
}
