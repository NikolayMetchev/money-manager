package com.moneymanager.presenter.setup

import com.moneymanager.apiimporter.HttpCall
import com.moneymanager.apiimporter.HttpReply
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetKind
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.CatalogueEntry
import com.moneymanager.domain.model.CatalogueIndex
import com.moneymanager.domain.model.CatalogueKind
import com.moneymanager.domain.model.CatalogueLocation
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.EntityCatalogue
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.catalogueJson
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.testing.InMemoryCloud
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.strategycatalog.Catalogue
import com.moneymanager.strategycatalog.CatalogueState
import com.moneymanager.strategycatalog.KeepSide
import com.moneymanager.test.database.TEST_DEVICE
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.test.runTest
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val ADDED_AT = Instant.parse("2026-12-20T00:00:00Z")

private class InwardsSettings : LocalSettings {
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

/** A catalogue of files held in memory, which can be turned off. */
private class Published(
    var files: Map<String, Pair<CatalogueKind, Pair<String, String>>>,
) : HttpTransport {
    var offline = false

    override suspend fun send(call: HttpCall): HttpReply {
        if (offline) return HttpReply(503, "")
        val name = call.url.substringAfterLast('/')
        if (name == "index.json") {
            val entries =
                files.map { [file, about] ->
                    CatalogueEntry(about.second.first, about.first, file, checksum(about.second.second))
                }
            return HttpReply(200, catalogueJson.encodeToString(CatalogueIndex(entries)))
        }
        return files[name]?.let { HttpReply(200, it.second.second) } ?: HttpReply(404, "")
    }

    private fun checksum(text: String): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(text.encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
}

// As the catalogue publishes it, so that it is known again once it is added.
private fun strategy(
    bank: String,
    name: String = "Example Bank",
): String =
    StrategyJson.write(
        StrategyJson.read(
            """{"name":"$name","recognise":{"kind":"csv","columns":["Date","Amount"]},"rules":[{"then":{"time":{"read":"{Date}",
    "formats":["yyyy-MM-dd"]},"lines":{"own":{"is":"own","account":{"name":"$bank"},"asset":{"currency":"GBP"},
    "amount":"{Amount}"},"other":{"is":"claimed","account":{"name":"Shop"}}}}}]}""",
        ),
    )

private fun inwards(
    seed: Boolean = true,
    test: suspend (Ledger, CredentialVault) -> Unit,
) = runTest {
    withTestLedger { ledger ->
        if (seed) generateSampleData(ledger.database, SampleSize(0), seed = 1, now = ADDED_AT)
        test(ledger, unlockedCredentialVault())
    }
}

private fun pages(
    ledger: Ledger,
    vault: CredentialVault,
    catalogue: CataloguePages? = null,
    sharing: SharingPages? = null,
): SetupPages {
    var later = 0L
    return SetupPages(
        ledger,
        { Instant.fromEpochMilliseconds(ADDED_AT.toEpochMilliseconds() + ++later).onTestDevice() },
        DeviceMemory(InwardsSettings()),
        "desk",
        catalogue,
        vault,
        sharing,
    )
}

private fun sharing(
    ledger: Ledger,
    cloud: InMemoryCloud,
) = SharingPages(ledger.database, DeviceMemory(InwardsSettings()).device, CloudAccount(InMemoryCloud.ID), cloud)

class SetupInwardsTest {
    @Test
    fun `a connection is made with its secrets and renamed and removed`() =
        inwards(seed = false) { ledger, vault ->
            val connections = assertNotNull(pages(ledger, vault).connections)
            val provider = connections.providers().first { it.secrets.isNotEmpty() && !it.signs }
            val secrets = provider.secrets.associateWith { "test-$it" }

            assertIs<SaveOutcome.Saved<Preview>>(connections.add("Mine", provider.strategy, secrets))
            assertIs<SaveOutcome.Refused>(connections.add("mine", provider.strategy, secrets))
            val row = connections.list().single()
            assertEquals("Mine", row.name)
            assertEquals("Not downloaded yet", row.says)
            val page = assertNotNull(connections.page(row.id))
            assertEquals(provider.strategy, page.provider.strategy)
            assertEquals(emptyList(), page.downloads)

            assertIs<SaveOutcome.Saved<Preview>>(connections.rename(row.id, "Ours"))
            assertIs<SaveOutcome.Saved<Preview>>(connections.setUnasked(row.id, true))
            assertTrue(assertNotNull(connections.page(row.id)).unasked)
            assertIs<SaveOutcome.Saved<Preview>>(connections.setUnasked(row.id, false))
            assertFalse(assertNotNull(connections.page(row.id)).unasked)
            assertIs<SaveOutcome.Saved<Preview>>(connections.setUnasked(row.id, true))
            // The strategy that came with the app is now this database's own, and is used.
            val used = pages(ledger, vault).strategies.list().single { it.name == provider.strategy }
            assertTrue(used.inUse)

            assertIs<SaveOutcome.Saved<Preview>>(connections.remove(row.id))
            assertEquals(emptyList(), connections.list())
        }

    @Test
    fun `a connection with a secret missing is refused and says why`() =
        inwards(seed = false) { ledger, vault ->
            val connections = assertNotNull(pages(ledger, vault).connections)
            val provider = connections.providers().first { it.secrets.isNotEmpty() && !it.signs }
            assertIs<SaveOutcome.Refused>(connections.add("Mine", provider.strategy, provider.secrets.associateWith { "" }))
        }

    @Test
    fun `a strategy file says what it replaces part by part before it is added`() =
        inwards { ledger, vault ->
            val strategies = pages(ledger, vault).strategies
            val first = strategies.preview(strategy("Bank"))
            assertEquals("Example Bank will be added", first.says)
            strategies.add(first.text)
            assertEquals("Files", assertNotNull(strategies.page("Example Bank")).says)

            val second = strategies.preview(strategy("Savings"))
            assertEquals(listOf("Bank" to "Savings"), second.parts.map { it.here to it.there })
            assertNull(second.problem)
            assertNotNull(strategies.preview("{}").problem)

            assertEquals(strategy("Bank").replace("\\s".toRegex(), ""), strategies.export("Example Bank")?.replace("\\s".toRegex(), ""))
            strategies.remove("Example Bank")
            assertNull(strategies.page("Example Bank"))
        }

    @Test
    fun `sharing puts both databases strategies on both and a person keeps one side of a conflict`() =
        runTest {
            val cloud = InMemoryCloud()
            withTestLedger { one ->
                withTestLedger { two ->
                    val vault = unlockedCredentialVault()
                    val here = sharing(one, cloud)
                    val there = sharing(two, cloud)
                    assertEquals(false, here.page().on)
                    pages(one, vault).strategies.add(strategy("Bank"))

                    assertEquals("1 added to the folder", here.turnOn().says)
                    assertEquals("1 added here", there.turnOn().says)
                    assertEquals("Nothing to do", there.sync().says)

                    pages(one, vault).strategies.add(strategy("Current"))
                    pages(two, vault).strategies.add(strategy("Joint"))
                    there.sync()
                    here.sync()
                    val conflict = here.page().differing.single()
                    assertTrue(conflict.conflict)
                    assertEquals(listOf("Current" to "Joint"), conflict.parts.map { it.here to it.there })
                    assertEquals(1, here.differed())

                    here.sync(mapOf("Example Bank" to KeepSide.THERE))
                    assertEquals(emptyList(), here.page().differing)
                    assertEquals(0, here.differed())
                    here.turnOff()
                    assertEquals(false, here.page().on)
                }
            }
        }

    @Test
    fun `a sign-in that is refused is said and signing in again syncs`() =
        inwards { ledger, vault ->
            val cloud = InMemoryCloud()
            val pages = sharing(ledger, cloud)
            pages(ledger, vault).strategies.add(strategy("Bank"))
            val _ = pages.turnOn()

            cloud.signInRefused = true
            assertNotNull(pages.page().problem)
            assertTrue(pages.sync().failed)
            assertEquals("Nothing to do", pages.signIn().says)
            assertNull(pages.page().problem)
        }

    @Test
    fun `the catalogue offers what is new and changed and shows what was last seen without a network`() =
        inwards(seed = false) { ledger, vault ->
            val published = Published(mapOf("a.json" to (CatalogueKind.STRATEGY to ("Example Bank" to strategy("Bank")))))
            val memory = DeviceMemory(InwardsSettings())
            val catalogue =
                CataloguePages(ledger, { TEST_DEVICE }, memory, { ADDED_AT }) { Catalogue(published, "https://example.invalid") }
            val pages = pages(ledger, vault, catalogue)

            val line = catalogue.page().lines.single()
            assertEquals("Add", line.offers)
            assertNull(catalogue.add(listOf(line)))
            assertEquals(
                null,
                catalogue
                    .page()
                    .lines
                    .single()
                    .offers,
            )

            published.files = mapOf("a.json" to (CatalogueKind.STRATEGY to ("Example Bank" to strategy("Savings"))))
            val newer = catalogue.page(refresh = true).lines.single()
            assertEquals("Update", newer.offers)
            assertEquals(listOf("Bank" to "Savings"), catalogue.differences(newer).map { it.here to it.there })
            assertTrue(
                pages.strategies
                    .list()
                    .single { it.name == "Example Bank" }
                    .update,
            )

            pages.strategies.add(strategy("Mine"))
            assertEquals(
                "Compare",
                catalogue
                    .page()
                    .lines
                    .single()
                    .offers,
            )

            published.offline = true
            val offline = CataloguePages(ledger, { TEST_DEVICE }, memory) { Catalogue(published, "https://example.invalid") }.page()
            assertEquals(
                CatalogueState.BOTH_CHANGED,
                offline.lines
                    .single()
                    .item.state,
            )
            assertTrue("This is what was there on" in assertNotNull(offline.problem))
        }

    @Test
    fun `adding the catalogue makes currencies available for defaults on an empty database`() =
        inwards(seed = false) { ledger, vault ->
            val sterling =
                AssetRecord(
                    names = listOf(Fact("Pound Sterling")),
                    identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))),
                    kind = Fact(AssetKind.CURRENCY),
                )
            val bitcoin =
                AssetRecord(
                    names = listOf(Fact("Bitcoin")),
                    identifiers = listOf(Fact(AssetIdentifier.Ticker("BTC"))),
                    kind = Fact(AssetKind.CRYPTO),
                )
            val assets = catalogueJson.encodeToString(EntityCatalogue("Assets", listOf(sterling, bitcoin)))
            val published =
                Published(
                    mapOf(
                        "bank.json" to (CatalogueKind.STRATEGY to ("Example Bank" to strategy("Bank"))),
                        "assets.json" to (CatalogueKind.ASSETS to ("Assets" to assets)),
                    ),
                )
            val catalogue = CataloguePages(ledger, { TEST_DEVICE }) { Catalogue(published, "https://example.invalid") }
            val setup = pages(ledger, vault, catalogue)
            assertTrue(
                setup.places
                    .defaults()
                    .currencies
                    .isEmpty(),
            )

            assertNull(catalogue.add(catalogue.page().addable))

            val currency =
                setup.places
                    .defaults()
                    .currencies
                    .single()
            assertEquals("GBP", currency.name)
            assertEquals("Pound Sterling", currency.about)
            assertNull(setup.assets.named("BTC"))
            assertIs<SaveOutcome.Saved<Preview>>(setup.places.defaultCurrency(currency.id))
            assertEquals(currency, setup.places.defaults().currency)
            assertTrue(catalogue.page().addable.isEmpty())
        }

    @Test
    fun `a location from the catalogue is added and replaced like any change`() =
        inwards(seed = false) { ledger, vault ->
            fun location(holiday: String) =
                catalogueJson.encodeToString(
                    CatalogueLocation("Europe/Oslo", "Europe/Oslo", listOf(holiday), listOf("SATURDAY", "SUNDAY")),
                )
            val published = Published(mapOf("oslo.json" to (CatalogueKind.LOCATION to ("Europe/Oslo" to location("2026-05-01")))))
            val catalogue = CataloguePages(ledger, { TEST_DEVICE }) { Catalogue(published, "https://example.invalid") }

            assertNull(catalogue.add(catalogue.page().lines))
            assertEquals(
                CatalogueState.HAVE,
                catalogue
                    .page()
                    .lines
                    .single()
                    .item.state,
            )
            published.files = mapOf("oslo.json" to (CatalogueKind.LOCATION to ("Europe/Oslo" to location("2026-05-17"))))
            val newer = catalogue.page(refresh = true).lines.single()
            assertEquals(CatalogueState.NEWER, newer.item.state)
            assertNull(catalogue.add(listOf(newer)))
            assertEquals(
                CatalogueState.HAVE,
                catalogue
                    .page()
                    .lines
                    .single()
                    .item.state,
            )
            assertTrue(pages(ledger, vault).places.list().any { it.name == "Europe/Oslo" })
        }

    @Test
    fun `names are taken from one database and added to another`() =
        runTest {
            withTestLedger { one ->
                generateSampleData(one.database, SampleSize(0), seed = 1, now = ADDED_AT)
                val export = NamesPages(one) { TEST_DEVICE }.export()
                assertTrue(export.people > 0)
                withTestLedger { two ->
                    val names = NamesPages(two) { TEST_DEVICE }
                    val change = names.add(export.json)
                    assertEquals(RequestStatus.SAVED, change.confirm().status)
                }
            }
        }

    @Test
    fun `a folder of another computer says so`() =
        inwards { ledger, vault ->
            val pages = pages(ledger, vault)
            pages.addFolder("/tmp/statements/")
            val row = pages.folders().first { it.name == "statements" }
            assertEquals("On this computer", row.place)
            assertEquals(false, row.elsewhere)

            // A computer that was renamed is still the same one.
            val renamed = ChangeStamp(ADDED_AT, TEST_DEVICE.copy(name = "Renamed"))
            val later = SetupPages(ledger, { renamed }, DeviceMemory(InwardsSettings()), "desk")
            assertEquals(false, later.folders().first { it.name == "statements" }.elsewhere)
            // The folder of the sample data is on the made-up computer, which is named.
            val away = pages.folders().single { it.elsewhere }
            assertTrue(Regex("On .+, not here").matches(away.place), away.place)

            val home = pages.home().single { it.label == "Folders" }
            assertTrue(home.attention)
            assertEquals("1 not on this device", home.says)
        }
}
