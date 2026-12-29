package com.moneymanager.presenter.setup

import com.moneymanager.domain.model.AssetKind
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.presenter.core.APPEARANCE
import com.moneymanager.presenter.core.Appearance
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek.SATURDAY
import kotlinx.datetime.DayOfWeek.SUNDAY
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private class Remembered : LocalSettings {
    private val values = mutableMapOf<String, String>()

    override fun getString(key: String): String? = values[key]

    override fun putString(
        key: String,
        value: String,
    ) {
        values[key] = value
    }

    override fun remove(key: String) {
        values -= key
    }
}

private class Arranging(
    val pages: SetupPages,
    val memory: DeviceMemory,
    val looks: MutableList<Appearance>,
)

private fun arranging(test: suspend Arranging.() -> Unit) =
    runTest {
        withTestLedger { ledger ->
            val database = ledger.database
            generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
            var later = 0L
            val memory = DeviceMemory(Remembered())
            val looks = mutableListOf<Appearance>()
            val pages =
                SetupPages(
                    ledger,
                    { Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice() },
                    memory,
                    "desk",
                ) { looks += it }
            Arranging(pages, memory, looks).test()
        }
    }

/** Says yes to whatever is asked. */
private suspend fun SaveOutcome<Preview>.agreed() {
    when (this) {
        is SaveOutcome.Saved -> {
        }

        is SaveOutcome.Asks -> {
            assertIs<SaveOutcome.Saved<Preview>>(confirm())
        }

        is SaveOutcome.Refused -> {
            error(reason)
        }
    }
}

class SetupPagesTest {
    @Test
    fun `a new database has no people or assets or categories`() =
        runTest {
            withTestLedger { ledger ->
                val pages = SetupPages(ledger, { NOW.onTestDevice() }, DeviceMemory(Remembered()), "desk") {}
                assertEquals(emptyList(), pages.people.list())
                assertEquals(emptyList(), pages.assets.list())
                assertEquals(emptyList(), pages.categories.tree().lines)
            }
        }

    @Test
    fun `the list counts what there is in both halves`() =
        arranging {
            val rows = pages.home().associate { it.label to it.says }
            assertEquals(
                pages.people
                    .list()
                    .size
                    .toString(),
                rows["People"],
            )
            assertEquals("GBP, London", rows["Defaults"])
            assertTrue(pages.home().single { it.label == "The app" }.ofDevice)
        }

    @Test
    fun `a person is added and renamed and keeps the old name and can be a favourite`() =
        arranging {
            pages.people.add("Sam").agreed()
            val id = assertNotNull(pages.people.named("Sam"))
            val added = assertNotNull(pages.people.page(id))
            assertEquals("No account is theirs yet", added.verdict)
            assertTrue(added.deletable)

            pages.people.rename(id, "Sam Bloggs").agreed()
            pages.people.favourite(id, true).agreed()
            val renamed = assertNotNull(pages.people.page(id))
            assertEquals("Sam Bloggs", renamed.name)
            assertEquals(listOf("Sam"), renamed.names.map { it.value })
            assertTrue(renamed.favourite)
            assertTrue(
                pages.people
                    .list()
                    .first { it.id == id }
                    .favourite,
            )

            pages.people.removeFact(id, TypedFact.Name("Sam")).agreed()
            assertEquals(emptyList(), assertNotNull(pages.people.page(id)).names)
            pages.people.setDetail(id, "Note", "a friend").agreed()
            assertEquals(listOf(DetailLine("Note", "a friend")), assertNotNull(pages.people.page(id)).details)
        }

    @Test
    fun `merging two people is shown first and can be undone`() =
        arranging {
            pages.people.add("Sam").agreed()
            pages.people.add("S Bloggs").agreed()
            val sam = assertNotNull(pages.people.named("Sam"))
            val other = assertNotNull(pages.people.named("S Bloggs"))

            val merge = assertIs<SaveOutcome.Asks<Preview>>(pages.people.merge(sam, other))
            assertTrue(merge.preview.lines.any { "can be undone" in it })
            merge.agreed()
            val merged = assertNotNull(pages.people.page(sam))
            assertEquals(listOf("S Bloggs"), merged.merged.map { it.name })
            assertFalse(pages.people.list().any { it.id == other })

            pages.people.undoMerge(merged.merged.single().decision).agreed()
            assertTrue(pages.people.list().any { it.id == other })
        }

    @Test
    fun `a person that only typing describes is deleted after a yes`() =
        arranging {
            pages.people.add("Nobody").agreed()
            val id = assertNotNull(pages.people.named("Nobody"))
            assertIs<SaveOutcome.Asks<Preview>>(pages.people.delete(id)).agreed()
            assertFalse(pages.people.list().any { it.id == id })
        }

    @Test
    fun `assets are grouped by kind with the default currency first`() =
        arranging {
            val pounds = assertNotNull(pages.assets.named("GBP"))
            pages.assets.add("CHF", "Swiss franc", AssetKind.CURRENCY).agreed()
            pages.assets.setKind(pounds, AssetKind.CURRENCY).agreed()
            val groups = pages.assets.list()
            assertEquals("Currencies", groups.first().title)
            assertEquals(
                "GBP",
                groups
                    .first()
                    .rows
                    .first()
                    .symbol,
            )
            assertTrue(
                groups
                    .first()
                    .rows
                    .first()
                    .matches("sterling"),
            )
        }

    @Test
    fun `an added asset has its kind and names and another is merged into it`() =
        arranging {
            pages.assets.add("CHF", "Swiss franc", AssetKind.CURRENCY).agreed()
            val franc = assertNotNull(pages.assets.named("CHF"))
            pages.assets.setDecimals(franc, 2).agreed()
            val symbol = assertNotNull(pages.assets.page(franc)).symbols.single()
            pages.assets.showAs(franc, symbol).agreed()
            assertEquals(symbol.value, assertNotNull(pages.assets.page(franc)).symbol)
            pages.assets.add("FRANC", "", AssetKind.PROPERTY).agreed()
            val other = assertNotNull(pages.assets.named("FRANC"))

            assertIs<SaveOutcome.Asks<Preview>>(pages.assets.merge(franc, other)).agreed()
            val page = assertNotNull(pages.assets.page(franc))
            assertEquals(2, page.decimals)
            assertEquals(AssetKind.CURRENCY, page.kind)
            assertTrue(page.names.any { it.value == "FRANC" })
            assertEquals(listOf("FRANC"), page.merged.map { it.name })
        }

    @Test
    fun `a name of an asset finds it until it is taken away`() =
        arranging {
            val coin = assertNotNull(pages.assets.named("BTC"))

            suspend fun found() =
                pages.assets
                    .list()
                    .flatMap { it.rows }
                    .any { it.matches("xbt") }
            pages.assets.addFact(coin, TypedFact.Name("XBT")).agreed()
            assertTrue(found())
            pages.assets.removeFact(coin, TypedFact.Name("XBT")).agreed()
            assertFalse(found())

            pages.assets.add("WRONG", "", AssetKind.CRYPTO).agreed()
            val wrong = assertNotNull(pages.assets.named("WRONG"))
            assertIs<SaveOutcome.Asks<Preview>>(pages.assets.delete(wrong)).agreed()
            assertNull(pages.assets.page(wrong))
        }

    @Test
    fun `assets that were exchanged for each other are not merged`() =
        arranging {
            val assets = pages.assets.list().flatMap { it.rows }
            val pounds = assets.single { it.symbol == "GBP" }.id
            val coin = assets.single { it.symbol == "BTC" }.id
            val refused = assertIs<SaveOutcome.Refused>(pages.assets.merge(pounds, coin))
            assertTrue("exchanged" in refused.reason, refused.reason)
        }

    @Test
    fun `categories are added inside each other and moved and removed`() =
        arranging {
            pages.categories.add("Outgoings", null).agreed()
            val spending =
                pages.categories
                    .tree()
                    .lines
                    .single { it.name == "Outgoings" }
                    .id
            pages.categories.add("Meals", spending).agreed()
            pages.categories.add("Espresso", null).agreed()
            var tree = pages.categories.tree()
            val coffee = tree.lines.single { it.name == "Espresso" }.id
            val food = tree.lines.single { it.name == "Meals" }.id
            assertTrue(tree.taken("meals", spending))
            assertFalse(tree.canMove(spending, food))
            assertFalse(tree.places(spending).any { it.id == food || it.id == spending })
            assertIs<SaveOutcome.Refused>(pages.categories.add("Meals", spending))

            pages.categories.change(coffee, "Espresso", food).agreed()
            tree = pages.categories.tree()
            assertEquals("Outgoings › Meals › Espresso", tree.path(coffee))
            assertEquals(tree.lines.size - 2, tree.shown(setOf(spending)).size)
            pages.categories.change(coffee, "Ristretto", food).agreed()
            assertEquals("Outgoings › Meals › Ristretto", pages.categories.tree().path(coffee))
            pages.categories.change(coffee, "Espresso", food).agreed()

            pages.categories.remove(food, null).agreed()
            assertEquals("Outgoings › Espresso", pages.categories.tree().path(coffee))
        }

    @Test
    fun `a location is added with its days and one in use is kept`() =
        arranging {
            assertIs<SaveOutcome.Refused>(pages.places.save("Madrid", "Nowhere/Town", emptySet(), setOf(SATURDAY, SUNDAY)))
            pages.places.save("Madrid", "Europe/Madrid", setOf(LocalDate(2026, 1, 6)), setOf(SUNDAY)).agreed()
            val madrid = assertNotNull(pages.places.named("Madrid"))
            val page = assertNotNull(pages.places.page(madrid))
            assertEquals(setOf(SUNDAY), page.weekend)
            assertEquals(listOf(2026), page.years.map { it.first })
            assertNull(page.kept)

            val london = assertNotNull(pages.places.named("London"))
            assertEquals("It is the default location", assertNotNull(pages.places.page(london)).kept)
            assertIs<SaveOutcome.Refused>(pages.places.remove(london))

            pages.places.defaultLocation(madrid).agreed()
            assertEquals(
                "Madrid",
                pages.places
                    .defaults()
                    .location
                    ?.name,
            )
            pages.places.defaultLocation(london).agreed()
            pages.places.remove(madrid).agreed()
            assertNull(pages.places.page(madrid))
        }

    @Test
    fun `the default currency is one of the currencies`() =
        arranging {
            val euro =
                pages.places
                    .defaults()
                    .currencies
                    .single { it.name == "EUR" }
            pages.places.defaultCurrency(euro.id).agreed()
            assertEquals(
                "EUR",
                pages.places
                    .defaults()
                    .currency
                    ?.name,
            )
            assertEquals(
                "EUR",
                pages.assets
                    .list()
                    .first()
                    .rows
                    .first()
                    .symbol,
            )
        }

    @Test
    fun `the device keeps its name and looks`() =
        arranging {
            assertEquals("", pages.app().deviceName)
            pages.nameDevice(" laptop ")
            pages.look(Appearance.DARK)
            assertEquals("laptop", pages.app().deviceName)
            assertEquals(Appearance.DARK, memory.device[APPEARANCE])
            assertEquals(listOf(Appearance.DARK), looks)
        }
}
